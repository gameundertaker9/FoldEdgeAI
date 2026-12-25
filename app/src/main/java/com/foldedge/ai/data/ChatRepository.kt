package com.foldedge.ai.data

import android.content.Context
import com.foldedge.ai.engine.ComputeBackend
import com.foldedge.ai.engine.GenerationMetrics
import com.foldedge.ai.engine.KvCacheQuant
import com.foldedge.ai.engine.SamplingParams
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class StoredChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user", "assistant", "system"
    val text: String,
    val imagePaths: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val metrics: GenerationMetrics? = null
)

@Serializable
data class ChatConversation(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "새 대화",
    val systemPrompt: String = "You are FoldEdge AI, a fast and helpful on-device assistant running locally on a Samsung Galaxy Z Fold 8.",
    val messages: List<StoredChatMessage> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Serializable
data class AppSettings(
    val hfToken: String = "",
    val preferredBackend: ComputeBackend = ComputeBackend.AUTO,
    val contextLength: Int = 4096,
    val kvCacheQuant: KvCacheQuant = KvCacheQuant.Q8_0,
    val threads: Int = 6,
    val useMmap: Boolean = true,
    val useFlashAttn: Boolean = true,
    val moeCacheSizeMb: Int = 2560,
    val moeCacheCpuShare: Float = 0.25f,
    val sampling: SamplingParams = SamplingParams(),
    val serverHost: String = "127.0.0.1",
    val serverPort: Int = 11434,
    val serverApiKey: String = ""
)

class ChatRepository(context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val conversationsFile = File(context.filesDir, "conversations_v1.json")
    private val settingsFile = File(context.filesDir, "settings_v1.json")
    val attachmentsDir: File = File(context.filesDir, "vlm_attachments").apply { mkdirs() }

    fun loadConversations(): List<ChatConversation> {
        if (!conversationsFile.exists()) return listOf(ChatConversation())
        return runCatching {
            val list = json.decodeFromString<List<ChatConversation>>(conversationsFile.readText())
            list.ifEmpty { listOf(ChatConversation()) }
        }.getOrElse { listOf(ChatConversation()) }
    }

    fun saveConversations(conversations: List<ChatConversation>) {
        runCatching {
            conversationsFile.writeText(json.encodeToString(conversations))
        }
    }

    fun loadSettings(): AppSettings {
        if (!settingsFile.exists()) return AppSettings()
        return runCatching {
            json.decodeFromString<AppSettings>(settingsFile.readText())
        }.getOrElse { AppSettings() }
    }

    fun saveSettings(settings: AppSettings) {
        runCatching {
            settingsFile.writeText(json.encodeToString(settings))
        }
    }

    fun persistAttachmentImage(bytes: ByteArray): String {
        val file = File(attachmentsDir, "img_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg")
        file.writeBytes(bytes)
        return file.absolutePath
    }
}
