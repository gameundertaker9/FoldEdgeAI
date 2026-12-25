package com.foldedge.ai.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class HuggingFaceClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun searchModels(
        query: String,
        formatFilter: String = "gguf", // "gguf", "litertlm", or "all"
        limit: Int = 20,
        hfToken: String? = null
    ): Result<List<HfModelSummary>> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            val filterParam = when (formatFilter) {
                "gguf" -> "&filter=gguf"
                "litertlm" -> "&search=${URLEncoder.encode("${query.trim()} litertlm", "UTF-8")}"
                else -> ""
            }
            val url = if (formatFilter == "litertlm") {
                "https://huggingface.co/api/models?sort=downloads&direction=-1&limit=$limit$filterParam"
            } else {
                "https://huggingface.co/api/models?search=$encoded&sort=downloads&direction=-1&limit=$limit$filterParam"
            }

            val reqBuilder = Request.Builder().url(url).get()
            if (!hfToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                check(resp.isSuccessful) { "Hugging Face 검색 실패 (HTTP ${resp.code})" }
                val body = resp.body?.string().orEmpty()
                parseSearchResponse(body)
            }
        }
    }

    suspend fun listRepoModelFiles(
        repoId: String,
        hfToken: String? = null
    ): Result<List<HfModelFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://huggingface.co/api/models/$repoId/tree/main"
            val reqBuilder = Request.Builder().url(url).get()
            if (!hfToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer ${hfToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                check(resp.isSuccessful) { "파일 목록 조회 실패 (HTTP ${resp.code})" }
                val body = resp.body?.string().orEmpty()
                parseTreeResponse(repoId, body)
            }
        }
    }

    internal fun parseSearchResponse(body: String): List<HfModelSummary> {
        val arr = json.parseToJsonElement(body).jsonArray
        return arr.mapNotNull { el ->
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val downloads = obj["downloads"]?.jsonPrimitive?.intOrNull ?: 0
            val likes = obj["likes"]?.jsonPrimitive?.intOrNull ?: 0
            val tags = obj["tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
            val gated = obj["gated"]?.jsonPrimitive?.booleanOrNull
                ?: (obj["gated"]?.jsonPrimitive?.content?.equals("false", ignoreCase = true) == false)
            HfModelSummary(repoId = id, downloads = downloads, likes = likes, tags = tags, gated = gated)
        }
    }

    internal fun parseTreeResponse(repoId: String, body: String): List<HfModelFile> {
        val arr = json.parseToJsonElement(body).jsonArray
        return arr.mapNotNull { el ->
            val obj = el.jsonObject
            val path = obj["path"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val lower = path.lowercase()
            if (!lower.endsWith(".gguf") && !lower.endsWith(".litertlm") && !lower.endsWith(".task")) {
                return@mapNotNull null
            }
            val lfsSize = obj["lfs"]?.jsonObject?.get("size")?.jsonPrimitive?.longOrNull
            val size = lfsSize ?: obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
            val kind = Fold8ModelCatalog.inferEngineKind(path)
            HfModelFile(
                repoId = repoId,
                path = path,
                sizeBytes = size,
                downloadUrl = "https://huggingface.co/$repoId/resolve/main/$path",
                engineKind = kind,
                isMmproj = lower.contains("mmproj"),
                quantizationTag = Fold8ModelCatalog.detectQuantizationTag(path)
            )
        }.sortedBy { it.sizeBytes }
    }
}
