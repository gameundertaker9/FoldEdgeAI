package com.foldedge.ai.models

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadStatus {
    QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELED
}

data class DownloadTaskState(
    val id: String,
    val displayName: String,
    val filename: String,
    val url: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

class ModelDownloadManager(
    private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _downloads = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val downloads: StateFlow<Map<String, DownloadTaskState>> = _downloads.asStateFlow()

    private val _localModels = MutableStateFlow<List<LocalModelEntry>>(emptyList())
    val localModels: StateFlow<List<LocalModelEntry>> = _localModels.asStateFlow()

    init {
        refreshLocalModels()
    }

    fun refreshLocalModels() {
        _localModels.value = Fold8ModelCatalog.scanLocalModels(modelsDir)
    }

    fun startPresetDownload(preset: CuratedModelPreset, hfToken: String?) {
        enqueueDownload(
            id = preset.id,
            displayName = preset.name,
            filename = preset.filename,
            url = preset.downloadUrl,
            expectedSizeBytes = preset.sizeBytes,
            hfToken = hfToken
        )
        if (preset.mmprojFilename != null && preset.mmprojDownloadUrl != null) {
            enqueueDownload(
                id = "${preset.id}-mmproj",
                displayName = "${preset.name} (Vision mmproj)",
                filename = preset.mmprojFilename,
                url = preset.mmprojDownloadUrl,
                expectedSizeBytes = preset.mmprojSizeBytes,
                hfToken = hfToken
            )
        }
    }

    fun enqueueDownload(
        id: String,
        displayName: String,
        filename: String,
        url: String,
        expectedSizeBytes: Long = 0L,
        hfToken: String? = null
    ) {
        if (activeJobs[id]?.isActive == true) return

        val safeFileName = filename.substringAfterLast('/')
        val partFile = File(modelsDir, "$safeFileName.part")
        val finalFile = File(modelsDir, safeFileName)
        if (finalFile.exists() && finalFile.length() > 1024) {
            refreshLocalModels()
            return
        }

        _downloads.update { map ->
            map + (id to DownloadTaskState(
                id = id,
                displayName = displayName,
                filename = safeFileName,
                url = url,
                downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
                totalBytes = expectedSizeBytes,
                status = DownloadStatus.QUEUED
            ))
        }

        // Notify foreground service to keep downloads alive when backgrounded
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ModelDownloadService::class.java)
            )
        }

        val job = scope.launch {
            executeResumableDownload(id, safeFileName, url, partFile, finalFile, expectedSizeBytes, hfToken)
        }
        activeJobs[id] = job
    }

    private fun executeResumableDownload(
        id: String,
        safeFileName: String,
        url: String,
        partFile: File,
        finalFile: File,
        expectedSizeBytes: Long,
        hfToken: String?
    ) {
        try {
            var existingBytes = if (partFile.exists()) partFile.length() else 0L
            val reqBuilder = Request.Builder().url(url).get()
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }
            if (!hfToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw IllegalStateException("접근 권한 필요 (HTTP ${resp.code}): Gated 모델은 설정에서 Hugging Face 토큰을 입력하세요.")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("다운로드 실패 (HTTP ${resp.code})")
                }

                val isPartial = resp.code == 206
                if (!isPartial) {
                    existingBytes = 0L
                }
                val body = resp.body ?: throw IllegalStateException("응답 본문이 비어 있습니다.")
                val contentLen = body.contentLength()
                val totalBytes = when {
                    contentLen > 0L -> existingBytes + contentLen
                    expectedSizeBytes > 0L -> expectedSizeBytes
                    else -> 0L
                }

                updateTask(id) {
                    it.copy(
                        downloadedBytes = existingBytes,
                        totalBytes = totalBytes,
                        status = DownloadStatus.DOWNLOADING,
                        error = null
                    )
                }

                val buffer = ByteArray(128 * 1024)
                var downloaded = existingBytes
                var lastReportMs = System.currentTimeMillis()
                var bytesSinceReport = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isPartial).use { output ->
                        while (true) {
                            if (activeJobs[id]?.isActive == false) {
                                updateTask(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
                                return
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            bytesSinceReport += read

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastReportMs
                            if (elapsed >= 350L) {
                                val speed = (bytesSinceReport * 1000L) / elapsed.coerceAtLeast(1L)
                                updateTask(id) {
                                    it.copy(
                                        downloadedBytes = downloaded,
                                        totalBytes = maxOf(totalBytes, downloaded),
                                        speedBytesPerSec = speed
                                    )
                                }
                                lastReportMs = now
                                bytesSinceReport = 0L
                            }
                        }
                        output.flush()
                    }
                }

                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                updateTask(id) {
                    it.copy(
                        downloadedBytes = finalFile.length(),
                        totalBytes = finalFile.length(),
                        speedBytesPerSec = 0L,
                        status = DownloadStatus.COMPLETED
                    )
                }
                refreshLocalModels()
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) {
                updateTask(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
            } else {
                updateTask(id) {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        error = t.message ?: "알 수 없는 오류"
                    )
                }
            }
        } finally {
            activeJobs.remove(id)
        }
    }

    fun pauseDownload(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        updateTask(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
    }

    fun cancelAndDeleteDownload(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        val task = _downloads.value[id]
        if (task != null) {
            File(modelsDir, "${task.filename}.part").delete()
        }
        _downloads.update { it - id }
    }

    fun deleteLocalModel(entry: LocalModelEntry) {
        File(entry.filePath).delete()
        entry.mmprojPath?.let { File(it).delete() }
        refreshLocalModels()
    }

    suspend fun importLocalUri(uri: Uri): Result<LocalModelEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveDisplayName(uri)
                ?: "imported_model_${System.currentTimeMillis()}.gguf"
            val dest = File(modelsDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            } ?: throw IllegalStateException("선택한 파일을 열 수 없습니다.")

            refreshLocalModels()
            _localModels.value.firstOrNull { it.filePath == dest.absolutePath }
                ?: LocalModelEntry(
                    id = dest.name,
                    name = dest.nameWithoutExtension,
                    filePath = dest.absolutePath,
                    sizeBytes = dest.length(),
                    engineKind = Fold8ModelCatalog.inferEngineKind(dest.name),
                    supportsVision = dest.name.lowercase().contains("vl"),
                    quantization = Fold8ModelCatalog.detectQuantizationTag(dest.name)
                )
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun updateTask(id: String, transform: (DownloadTaskState) -> DownloadTaskState) {
        _downloads.update { map ->
            val current = map[id] ?: return@update map
            map + (id to transform(current))
        }
    }
}
