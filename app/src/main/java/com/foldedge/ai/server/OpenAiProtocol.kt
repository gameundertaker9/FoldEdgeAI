package com.foldedge.ai.server

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

@Serializable
data class OpenAiChatRequest(
    val model: String = "foldedge-local",
    val messages: List<OpenAiMessage>,
    val temperature: Float? = null,
    @SerialName("top_p") val topP: Float? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    val stream: Boolean = false,
    val seed: Int? = null
)

@Serializable
data class OpenAiMessage(
    val role: String,
    val content: JsonElement
)

@Serializable
data class OpenAiChatCompletionResponse(
    val id: String,
    val `object`: String = "chat.completion",
    val created: Long,
    val model: String,
    val choices: List<OpenAiChoice>,
    val usage: OpenAiUsage
)

@Serializable
data class OpenAiChoice(
    val index: Int = 0,
    val message: OpenAiResponseMessage,
    @SerialName("finish_reason") val finishReason: String = "stop"
)

@Serializable
data class OpenAiResponseMessage(
    val role: String = "assistant",
    val content: String
)

@Serializable
data class OpenAiUsage(
    @SerialName("prompt_tokens") val promptTokens: Int,
    @SerialName("completion_tokens") val completionTokens: Int,
    @SerialName("total_tokens") val totalTokens: Int
)

@Serializable
data class OpenAiChatChunk(
    val id: String,
    val `object`: String = "chat.completion.chunk",
    val created: Long,
    val model: String,
    val choices: List<OpenAiChunkChoice>
)

@Serializable
data class OpenAiChunkChoice(
    val index: Int = 0,
    val delta: OpenAiDelta,
    @SerialName("finish_reason") val finishReason: String? = null
)

@Serializable
data class OpenAiDelta(
    val role: String? = null,
    val content: String? = null
)

@Serializable
data class OpenAiModelListResponse(
    val `object`: String = "list",
    val data: List<OpenAiModelObject>
)

@Serializable
data class OpenAiModelObject(
    val id: String,
    val `object`: String = "model",
    val created: Long,
    @SerialName("owned_by") val ownedBy: String = "foldedge-local"
)

@Serializable
data class TelemetryApiResponse(
    val status: String,
    val activeModel: String?,
    val engine: String?,
    val backend: String?,
    val visionEnabled: Boolean,
    val ramTotalMb: Long,
    val ramAvailableMb: Long,
    val appPssMb: Long,
    val thermalStatus: String,
    val batteryTempC: Float,
    val lastTtftMs: Double?,
    val lastDecodeTps: Double?
)

@Serializable
data class OpenAiErrorEnvelope(
    val error: OpenAiErrorDetail
)

@Serializable
data class OpenAiErrorDetail(
    val message: String,
    val type: String = "invalid_request_error"
)

/**
 * Extracts plain text and optional base64 data-URI images from an OpenAI message content element
 * (supports both string content and multimodal content-part arrays).
 */
object OpenAiContentParser {
    data class ParsedContent(
        val text: String,
        val images: List<ByteArray>
    )

    fun parse(content: JsonElement): ParsedContent {
        if (content is JsonPrimitive) {
            return ParsedContent(text = content.content, images = emptyList())
        }
        val textParts = mutableListOf<String>()
        val imageList = mutableListOf<ByteArray>()
        runCatching {
            for (item in content.jsonArray) {
                val obj = item.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content ?: continue
                when (type) {
                    "text" -> obj["text"]?.jsonPrimitive?.content?.let { textParts.add(it) }
                    "image_url" -> {
                        val url = obj["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.content
                            ?: obj["image_url"]?.jsonPrimitive?.content
                        if (url != null && url.startsWith("data:image/")) {
                            val b64 = url.substringAfter("base64,", "")
                            if (b64.isNotEmpty()) {
                                runCatching {
                                    imageList.add(Base64.getDecoder().decode(b64))
                                }
                            }
                        }
                    }
                }
            }
        }
        return ParsedContent(text = textParts.joinToString("\n"), images = imageList)
    }
}
