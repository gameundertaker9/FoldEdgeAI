package com.foldedge.ai.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.foldedge.ai.FoldEdgeApp
import com.foldedge.ai.data.AppSettings
import com.foldedge.ai.data.ChatConversation
import com.foldedge.ai.data.StoredChatMessage
import com.foldedge.ai.engine.BackendCapabilityReport
import com.foldedge.ai.engine.BenchmarkRunResult
import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.EngineKind
import com.foldedge.ai.engine.EngineLoadConfig
import com.foldedge.ai.engine.EngineRuntimeStatus
import com.foldedge.ai.engine.GenerationEvent
import com.foldedge.ai.engine.GenerationMetrics
import com.foldedge.ai.engine.InferenceTurn
import com.foldedge.ai.engine.KvCacheQuant
import com.foldedge.ai.engine.SamplingParams
import com.foldedge.ai.models.CuratedModelPreset
import com.foldedge.ai.models.DownloadTaskState
import com.foldedge.ai.models.HfModelFile
import com.foldedge.ai.models.HfModelSummary
import com.foldedge.ai.models.LocalModelEntry
import com.foldedge.ai.server.InferenceServerService
import com.foldedge.ai.server.LocalServerStatus
import com.foldedge.ai.server.ServerRequestLog
import com.foldedge.ai.system.DeviceHardwareProfile
import com.foldedge.ai.system.LiveTelemetrySnapshot
import com.foldedge.ai.system.MemoryLoadAssessment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

data class PendingAttachment(
    val id: String = UUID.randomUUID().toString(),
    val filePath: String,
    val jpegBytes: ByteArray
)

data class HfBrowserState(
    val query: String = "Qwen3 GGUF",
    val formatFilter: String = "gguf",
    val isLoading: Boolean = false,
    val results: List<HfModelSummary> = emptyList(),
    val selectedRepoId: String? = null,
    val repoFiles: List<HfModelFile> = emptyList(),
    val isLoadingFiles: Boolean = false,
    val error: String? = null
)

class FoldEdgeViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as FoldEdgeApp).container
    private val engineManager = container.engineManager
    private val downloadManager = container.downloadManager
    private val chatRepo = container.chatRepository
    private val hfClient = container.hfClient

    val engineStatus: StateFlow<EngineRuntimeStatus> = engineManager.status
    val lastMetrics: StateFlow<GenerationMetrics?> = engineManager.lastMetrics
    val localModels: StateFlow<List<LocalModelEntry>> = downloadManager.localModels
    val downloads: StateFlow<Map<String, DownloadTaskState>> = downloadManager.downloads
    val serverStatus: StateFlow<LocalServerStatus> = container.localApiServer.status
    val serverLogs: StateFlow<List<ServerRequestLog>> = container.localApiServer.logs

    val hardwareProfile: DeviceHardwareProfile = container.telemetryMonitor.inspectHardwareProfile()
    val liveTelemetry: StateFlow<LiveTelemetrySnapshot> = container.telemetryMonitor
        .observeTelemetry(1500L)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000L),
            container.telemetryMonitor.readLiveSnapshot()
        )

    private val _capabilities = MutableStateFlow<List<BackendCapabilityReport>>(emptyList())
    val capabilities: StateFlow<List<BackendCapabilityReport>> = _capabilities.asStateFlow()

    private val _settings = MutableStateFlow(chatRepo.loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _conversations = MutableStateFlow(chatRepo.loadConversations())
    val conversations: StateFlow<List<ChatConversation>> = _conversations.asStateFlow()

    private val _activeConversationId = MutableStateFlow(_conversations.value.first().id)
    val activeConversationId: StateFlow<String> = _activeConversationId.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<PendingAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<PendingAttachment>> = _pendingAttachments.asStateFlow()

    private val _hfState = MutableStateFlow(HfBrowserState())
    val hfState: StateFlow<HfBrowserState> = _hfState.asStateFlow()

    private val _benchmarkResults = MutableStateFlow<List<BenchmarkRunResult>>(emptyList())
    val benchmarkResults: StateFlow<List<BenchmarkRunResult>> = _benchmarkResults.asStateFlow()

    private val _isBenchmarking = MutableStateFlow(false)
    val isBenchmarking: StateFlow<Boolean> = _isBenchmarking.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var activeGenerationJob: Job? = null

    init {
        viewModelScope.launch {
            _capabilities.value = engineManager.probeAllCapabilities()
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showNotice(msg: String) {
        _snackbarMessage.value = msg
    }

    // --- Settings ---
    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _settings.update { cur ->
            val updated = transform(cur)
            chatRepo.saveSettings(updated)
            updated
        }
    }

    fun updateSampling(transform: (SamplingParams) -> SamplingParams) {
        updateSettings { it.copy(sampling = transform(it.sampling)) }
    }

    // --- Conversations & Chat ---
    fun selectConversation(id: String) {
        _activeConversationId.value = id
        viewModelScope.launch { engineManager.clearContext() }
    }

    fun createNewConversation() {
        val conv = ChatConversation()
        _conversations.update { list ->
            val updated = listOf(conv) + list
            chatRepo.saveConversations(updated)
            updated
        }
        _activeConversationId.value = conv.id
        _pendingAttachments.value = emptyList()
        viewModelScope.launch { engineManager.clearContext() }
    }

    fun deleteConversation(id: String) {
        _conversations.update { list ->
            val remaining = list.filterNot { it.id == id }.ifEmpty { listOf(ChatConversation()) }
            chatRepo.saveConversations(remaining)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = remaining.first().id
            }
            remaining
        }
    }

    fun updateSystemPrompt(prompt: String) {
        val id = _activeConversationId.value
        _conversations.update { list ->
            val updated = list.map { if (it.id == id) it.copy(systemPrompt = prompt) else it }
            chatRepo.saveConversations(updated)
            updated
        }
        viewModelScope.launch { engineManager.clearContext() }
    }

    fun clearActiveKvCache() {
        viewModelScope.launch {
            engineManager.clearContext()
            showNotice("KV 캐시를 초기화했습니다.")
        }
    }

    fun attachImageFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val rawBytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("이미지를 읽을 수 없습니다.")
                val scaledJpeg = downscaleImageForVlm(rawBytes, maxEdgePx = 1024)
                val savedPath = chatRepo.persistAttachmentImage(scaledJpeg)
                _pendingAttachments.update { it + PendingAttachment(filePath = savedPath, jpegBytes = scaledJpeg) }
            }.onFailure { err ->
                showNotice("이미지 첨부 실패: ${err.message}")
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.update { list -> list.filterNot { it.id == id } }
    }

    fun sendChatMessage(rawText: String) {
        val text = rawText.trim()
        val attachments = _pendingAttachments.value
        if (text.isEmpty() && attachments.isEmpty()) return

        if (engineManager.currentLoadedState() == null) {
            showNotice("먼저 [모델] 탭에서 로컬 모델을 로드해 주세요.")
            return
        }

        val convId = _activeConversationId.value
        val userMsg = StoredChatMessage(
            role = "user",
            text = text.ifEmpty { "이 이미지를 분석해 주세요." },
            imagePaths = attachments.map { it.filePath }
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val assistantPlaceholder = StoredChatMessage(
            id = assistantMsgId,
            role = "assistant",
            text = ""
        )

        _pendingAttachments.value = emptyList()

        _conversations.update { list ->
            val updated = list.map { conv ->
                if (conv.id == convId) {
                    val nextTitle = if (conv.messages.isEmpty()) {
                        userMsg.text.take(28)
                    } else conv.title
                    conv.copy(
                        title = nextTitle,
                        messages = conv.messages + userMsg + assistantPlaceholder,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else conv
            }
            chatRepo.saveConversations(updated)
            updated
        }

        val activeConv = _conversations.value.first { it.id == convId }
        val turns = buildList {
            if (activeConv.systemPrompt.isNotBlank()) {
                add(InferenceTurn("system", activeConv.systemPrompt))
            }
            activeConv.messages
                .filter { it.id != assistantMsgId }
                .forEach { msg ->
                    val imgBytes = if (msg.id == userMsg.id) {
                        attachments.map { it.jpegBytes }
                    } else {
                        msg.imagePaths.mapNotNull { path ->
                            File(path).takeIf { it.exists() }?.readBytes()
                        }
                    }
                    add(InferenceTurn(msg.role, msg.text, imgBytes))
                }
        }

        activeGenerationJob?.cancel()
        activeGenerationJob = viewModelScope.launch {
            val sb = StringBuilder()
            engineManager.generateStream(turns, _settings.value.sampling).collect { ev ->
                when (ev) {
                    is GenerationEvent.Token -> {
                        sb.append(ev.text)
                        updateAssistantMessage(convId, assistantMsgId, sb.toString(), null, persist = false)
                    }
                    is GenerationEvent.Completed -> {
                        updateAssistantMessage(convId, assistantMsgId, sb.toString(), ev.metrics, persist = true)
                    }
                    is GenerationEvent.Error -> {
                        val content = if (sb.isEmpty()) "오류: ${ev.message}" else "${sb}\n\n[오류: ${ev.message}]"
                        updateAssistantMessage(convId, assistantMsgId, content, null, persist = true)
                    }
                }
            }
        }
    }

    fun stopGeneration() {
        viewModelScope.launch {
            engineManager.cancelGeneration()
            activeGenerationJob?.cancel()
        }
    }

    private fun updateAssistantMessage(
        convId: String,
        msgId: String,
        text: String,
        metrics: GenerationMetrics?,
        persist: Boolean
    ) {
        _conversations.update { list ->
            val updated = list.map { conv ->
                if (conv.id == convId) {
                    conv.copy(
                        messages = conv.messages.map { m ->
                            if (m.id == msgId) m.copy(text = text, metrics = metrics ?: m.metrics) else m
                        },
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else conv
            }
            if (persist) chatRepo.saveConversations(updated)
            updated
        }
    }

    // --- Models & Loading ---
    fun shouldAutoEnableMoeStreaming(entry: LocalModelEntry): Boolean {
        if (entry.engineKind != EngineKind.LLAMA_CPP) return false
        val lower = entry.name.lowercase() + " " + entry.filePath.lowercase()
        return entry.sizeBytes >= 6_000_000_000L ||
            lower.contains("qwen4") ||
            lower.contains("a3b") ||
            lower.contains("moe")
    }

    fun buildLoadConfig(
        entry: LocalModelEntry,
        backendOverride: ComputeBackend? = null,
        moeFlashStreaming: Boolean = shouldAutoEnableMoeStreaming(entry),
        moeCacheMbOverride: Int? = null
    ): EngineLoadConfig {
        val s = _settings.value
        val cacheMb = moeCacheMbOverride ?: s.moeCacheSizeMb
        return EngineLoadConfig(
            modelId = entry.id,
            modelName = entry.name,
            modelPath = entry.filePath,
            mmprojPath = entry.mmprojPath,
            engineKind = entry.engineKind,
            preferredBackend = backendOverride ?: s.preferredBackend,
            contextLength = s.contextLength,
            batchSize = 512,
            threads = s.threads,
            gpuLayers = if ((backendOverride ?: s.preferredBackend) == ComputeBackend.CPU) 0 else 99,
            kvCacheQuant = s.kvCacheQuant,
            useMmap = s.useMmap,
            useFlashAttn = s.useFlashAttn,
            enableVision = entry.supportsVision,
            moeFlashStreaming = moeFlashStreaming,
            useDirectIo = moeFlashStreaming,
            lazyEngramMode = true,
            moeCacheSizeMb = if (moeFlashStreaming) cacheMb else 0,
            moeCacheCpuShare = s.moeCacheCpuShare
        )
    }

    fun assessModelRam(
        entry: LocalModelEntry,
        backendOverride: ComputeBackend? = null,
        moeFlashStreaming: Boolean = shouldAutoEnableMoeStreaming(entry),
        moeCacheMbOverride: Int? = null
    ): MemoryLoadAssessment =
        engineManager.assessMemory(buildLoadConfig(entry, backendOverride, moeFlashStreaming, moeCacheMbOverride))

    fun loadLocalModel(
        entry: LocalModelEntry,
        backendOverride: ComputeBackend? = null,
        allowCriticalRamOverride: Boolean = false,
        moeFlashStreaming: Boolean = shouldAutoEnableMoeStreaming(entry),
        moeCacheMbOverride: Int? = null
    ) {
        val config = buildLoadConfig(entry, backendOverride, moeFlashStreaming, moeCacheMbOverride)
        viewModelScope.launch {
            val res = engineManager.loadModel(config, allowCriticalRamOverride)
            res.onSuccess { loaded ->
                val note = loaded.fallbackNote?.let { " ($it)" }.orEmpty()
                showNotice("${loaded.config.modelName} 로드 완료 · ${loaded.resolvedBackend.shortLabel}$note")
            }.onFailure { err ->
                showNotice("로드 실패: ${err.message}")
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            engineManager.unload()
            showNotice("모델을 메모리에서 해제했습니다.")
        }
    }

    fun downloadPreset(preset: CuratedModelPreset) {
        downloadManager.startPresetDownload(preset, _settings.value.hfToken.takeIf { it.isNotBlank() })
        showNotice("${preset.name} 다운로드를 시작합니다.")
    }

    fun downloadHfFile(file: HfModelFile) {
        downloadManager.enqueueDownload(
            id = "${file.repoId}/${file.path}",
            displayName = "${file.repoId.substringAfter('/')} (${file.quantizationTag})",
            filename = file.path.substringAfterLast('/'),
            url = file.downloadUrl,
            expectedSizeBytes = file.sizeBytes,
            hfToken = _settings.value.hfToken.takeIf { it.isNotBlank() }
        )
        showNotice("${file.path.substringAfterLast('/')} 다운로드 시작")
    }

    fun pauseDownload(id: String) = downloadManager.pauseDownload(id)
    fun cancelDownload(id: String) = downloadManager.cancelAndDeleteDownload(id)
    fun deleteLocalModel(entry: LocalModelEntry) {
        viewModelScope.launch {
            if (engineManager.currentLoadedState()?.config?.modelPath == entry.filePath) {
                engineManager.unload()
            }
            downloadManager.deleteLocalModel(entry)
            showNotice("${entry.name} 삭제 완료")
        }
    }

    fun importLocalFile(uri: Uri) {
        viewModelScope.launch {
            downloadManager.importLocalUri(uri)
                .onSuccess { showNotice("모델 가져오기 완료: ${it.name}") }
                .onFailure { showNotice("가져오기 실패: ${it.message}") }
        }
    }

    // --- Hugging Face Hub Explorer ---
    fun updateHfQuery(query: String, formatFilter: String = _hfState.value.formatFilter) {
        _hfState.update { it.copy(query = query, formatFilter = formatFilter) }
    }

    fun searchHuggingFace() {
        val cur = _hfState.value
        viewModelScope.launch {
            _hfState.update { it.copy(isLoading = true, error = null, selectedRepoId = null, repoFiles = emptyList()) }
            hfClient.searchModels(cur.query, cur.formatFilter, 20, _settings.value.hfToken)
                .onSuccess { list ->
                    _hfState.update { it.copy(isLoading = false, results = list) }
                }
                .onFailure { err ->
                    _hfState.update { it.copy(isLoading = false, error = err.message) }
                }
        }
    }

    fun inspectHfRepo(repoId: String) {
        viewModelScope.launch {
            _hfState.update { it.copy(selectedRepoId = repoId, isLoadingFiles = true, repoFiles = emptyList(), error = null) }
            hfClient.listRepoModelFiles(repoId, _settings.value.hfToken)
                .onSuccess { files ->
                    _hfState.update { it.copy(isLoadingFiles = false, repoFiles = files) }
                }
                .onFailure { err ->
                    _hfState.update { it.copy(isLoadingFiles = false, error = err.message) }
                }
        }
    }

    // --- Profiler & Benchmark ---
    fun runHardwareBenchmark() {
        val loaded = engineManager.currentLoadedState()
        if (loaded == null) {
            showNotice("벤치마크를 실행할 모델을 먼저 로드해 주세요.")
            return
        }
        if (_isBenchmarking.value) return

        val targets = when (loaded.config.engineKind) {
            EngineKind.LITERT_LM -> listOf(ComputeBackend.NPU, ComputeBackend.GPU, ComputeBackend.CPU)
            EngineKind.LLAMA_CPP -> listOf(ComputeBackend.GPU, ComputeBackend.CPU)
        }

        viewModelScope.launch {
            _isBenchmarking.value = true
            try {
                val results = engineManager.runBackendBenchmark(loaded.config, targets)
                _benchmarkResults.value = results
                showNotice("하드웨어 벤치마크 완료 (${results.size}개 백엔드 측정)")
            } finally {
                _isBenchmarking.value = false
            }
        }
    }

    // --- Local OpenAI Server ---
    fun startLocalApiServer() {
        val s = _settings.value
        val app = getApplication<Application>()
        val intent = Intent(app, InferenceServerService::class.java).apply {
            action = InferenceServerService.ACTION_START
            putExtra(InferenceServerService.EXTRA_HOST, s.serverHost)
            putExtra(InferenceServerService.EXTRA_PORT, s.serverPort)
            putExtra(InferenceServerService.EXTRA_API_KEY, s.serverApiKey)
        }
        ContextCompat.startForegroundService(app, intent)
    }

    fun stopLocalApiServer() {
        val app = getApplication<Application>()
        val intent = Intent(app, InferenceServerService::class.java).apply {
            action = InferenceServerService.ACTION_STOP
        }
        app.startService(intent)
    }

    fun clearServerLogs() = container.localApiServer.clearLogs()

    private fun downscaleImageForVlm(rawBytes: ByteArray, maxEdgePx: Int): ByteArray {
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
        val w = decoded.width
        val h = decoded.height
        val longest = maxOf(w, h)
        val scaled = if (longest > maxEdgePx) {
            val ratio = maxEdgePx.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(decoded, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
        } else decoded
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return out.toByteArray()
    }
}
