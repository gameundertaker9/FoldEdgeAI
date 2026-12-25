package com.foldedge.ai.engine

import kotlinx.coroutines.flow.Flow

/**
 * Unified local inference contract implemented by both:
 * - [LiteRtLmEngine] (Google LiteRT-LM + Qualcomm QNN Hexagon v81 NPU / ML Drift GPU / YNNPACK CPU)
 * - [LlamaCppEngine] (Native C++ llama.cpp + libmtmd VLM + Adreno Vulkan GPU / ARMv9 CPU)
 */
interface LocalInferenceEngine {
    val kind: EngineKind

    suspend fun load(config: EngineLoadConfig): LoadedModelState

    fun generateStream(
        turns: List<InferenceTurn>,
        sampling: SamplingParams
    ): Flow<GenerationEvent>

    suspend fun cancelGeneration()

    suspend fun clearContext()

    suspend fun unload()

    suspend fun probeCapabilities(): BackendCapabilityReport
}
