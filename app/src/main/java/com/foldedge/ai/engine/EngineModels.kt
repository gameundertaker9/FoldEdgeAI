package com.foldedge.ai.engine

import kotlinx.serialization.Serializable

@Serializable
enum class EngineKind(val displayName: String, val fileExtensions: List<String>) {
    LITERT_LM("LiteRT-LM (QNN NPU)", listOf(".litertlm", ".task")),
    LLAMA_CPP("llama.cpp (GGUF)", listOf(".gguf"))
}

@Serializable
enum class ComputeBackend(val label: String, val shortLabel: String) {
    AUTO("Auto (NPU → GPU → CPU)", "AUTO"),
    NPU("Hexagon v81 NPU", "NPU"),
    GPU("Adreno 840 GPU", "GPU"),
    CPU("Oryon V3 CPU", "CPU")
}

@Serializable
enum class KvCacheQuant(val cliValue: String, val bytesPerElement: Double, val label: String) {
    F16("F16", 2.0, "FP16 (최고 품질)"),
    Q8_0("Q8_0", 1.06, "Q8_0 (12GB 권장)"),
    Q4_0("Q4_0", 0.56, "Q4_0 (최대 컨텍스트)")
}

@Serializable
data class SamplingParams(
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val maxTokens: Int = 1024,
    val seed: Int = -1
)

@Serializable
data class EngineLoadConfig(
    val modelId: String,
    val modelName: String,
    val modelPath: String,
    val mmprojPath: String? = null,
    val engineKind: EngineKind,
    val preferredBackend: ComputeBackend = ComputeBackend.AUTO,
    val contextLength: Int = 4096,
    val batchSize: Int = 512,
    val threads: Int = 6,
    val gpuLayers: Int = 99,
    val kvCacheQuant: KvCacheQuant = KvCacheQuant.Q8_0,
    val useMmap: Boolean = true,
    val useFlashAttn: Boolean = true,
    val enableVision: Boolean = true,
    // Strata-style MoE Flash Streaming & Qwen4 Engram Lazy UFS Offloading
    val moeFlashStreaming: Boolean = false,
    val useDirectIo: Boolean = false,
    val lazyEngramMode: Boolean = true,
    val moeCacheSizeMb: Int = 0,
    val moeCacheCpuShare: Float = 0.25f
)

@Serializable
data class GenerationMetrics(
    val ttftMs: Double = 0.0,
    val prefillTokens: Int = 0,
    val prefillTps: Double = 0.0,
    val decodeTokens: Int = 0,
    val decodeTps: Double = 0.0,
    val kvUsedTokens: Int = 0,
    val activeBackend: ComputeBackend = ComputeBackend.CPU,
    val engineKind: EngineKind = EngineKind.LLAMA_CPP,
    val loadTimeMs: Long = 0L
)

data class InferenceTurn(
    val role: String, // "system", "user", "assistant"
    val text: String,
    val imageBytesList: List<ByteArray> = emptyList()
)

sealed interface GenerationEvent {
    data class Token(val text: String) : GenerationEvent
    data class Completed(val metrics: GenerationMetrics) : GenerationEvent
    data class Error(val message: String) : GenerationEvent
}

data class LoadedModelState(
    val config: EngineLoadConfig,
    val resolvedBackend: ComputeBackend,
    val visionEnabled: Boolean,
    val loadTimeMs: Long,
    val estimatedRamMb: Long,
    val metadataSummary: String,
    val fallbackNote: String? = null
)

sealed interface EngineRuntimeStatus {
    data object Idle : EngineRuntimeStatus
    data class Loading(val modelName: String, val backend: ComputeBackend, val stage: String) : EngineRuntimeStatus
    data class Ready(val state: LoadedModelState) : EngineRuntimeStatus
    data class Generating(val state: LoadedModelState) : EngineRuntimeStatus
    data class Error(val message: String) : EngineRuntimeStatus
}

@Serializable
data class BackendCapabilityReport(
    val engineKind: EngineKind,
    val npuSupported: Boolean,
    val gpuSupported: Boolean,
    val cpuSupported: Boolean,
    val details: String
)
