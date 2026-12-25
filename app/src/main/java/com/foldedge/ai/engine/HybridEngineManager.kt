package com.foldedge.ai.engine

import com.foldedge.ai.system.HardwareTelemetryMonitor
import com.foldedge.ai.system.MemoryGuard
import com.foldedge.ai.system.MemoryLoadAssessment
import com.foldedge.ai.system.MemorySafetyLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class BenchmarkRunResult(
    val modelName: String,
    val engineKind: EngineKind,
    val requestedBackend: ComputeBackend,
    val resolvedBackend: ComputeBackend,
    val loadTimeMs: Long,
    val ttftMs: Double,
    val prefillTokens: Int,
    val prefillTps: Double,
    val decodeTokens: Int,
    val decodeTps: Double,
    val peakAppPssMb: Long,
    val endBatteryTempC: Float,
    val error: String? = null
)

/**
 * Coordinates both LiteRT-LM (Hexagon v81 NPU) and llama.cpp (GGUF Vulkan/CPU) behind a unified API,
 * enforces the 12GB RAM Guard, and ensures only one model is resident in memory at a time.
 */
class HybridEngineManager(
    private val liteRtEngine: LocalInferenceEngine,
    private val llamaCppEngine: LocalInferenceEngine,
    private val memoryGuard: MemoryGuard?,
    private val telemetryMonitor: HardwareTelemetryMonitor?
) {
    private val lifecycleMutex = Mutex()

    private val _status = MutableStateFlow<EngineRuntimeStatus>(EngineRuntimeStatus.Idle)
    val status: StateFlow<EngineRuntimeStatus> = _status.asStateFlow()

    private val _lastMetrics = MutableStateFlow<GenerationMetrics?>(null)
    val lastMetrics: StateFlow<GenerationMetrics?> = _lastMetrics.asStateFlow()

    @Volatile
    private var activeEngine: LocalInferenceEngine? = null
    @Volatile
    private var activeLoadedState: LoadedModelState? = null

    fun resolveEngineKind(path: String): EngineKind {
        val lower = path.lowercase()
        return if (lower.endsWith(".litertlm") || lower.endsWith(".task")) {
            EngineKind.LITERT_LM
        } else {
            EngineKind.LLAMA_CPP
        }
    }

    fun assessMemory(config: EngineLoadConfig): MemoryLoadAssessment =
        memoryGuard?.assessModelLoad(
            modelPath = config.modelPath,
            mmprojPath = config.mmprojPath,
            engineKind = config.engineKind,
            contextLength = config.contextLength,
            kvQuant = config.kvCacheQuant,
            useMmap = config.useMmap,
            moeFlashStreaming = config.moeFlashStreaming,
            moeCacheSizeMb = config.moeCacheSizeMb
        ) ?: com.foldedge.ai.system.MemoryBudgetCalculator.assess(
            ram = com.foldedge.ai.system.RamSnapshot(12_288L, 6_400L, 128L, false),
            modelFileBytes = java.io.File(config.modelPath).takeIf { it.exists() }?.length() ?: 0L,
            mmprojFileBytes = config.mmprojPath?.let { java.io.File(it).takeIf { f -> f.exists() }?.length() } ?: 0L,
            engineKind = config.engineKind,
            contextLength = config.contextLength,
            kvQuant = config.kvCacheQuant,
            useMmap = config.useMmap,
            moeFlashStreaming = config.moeFlashStreaming,
            moeCacheSizeMb = config.moeCacheSizeMb
        )

    suspend fun loadModel(
        config: EngineLoadConfig,
        allowCriticalRamOverride: Boolean = false
    ): Result<LoadedModelState> = lifecycleMutex.withLock {
        runCatching {
            // Unload existing engine first so RAM snapshot reflects freed memory
            unloadInternal()

            val assessment = assessMemory(config)
            if (assessment.safetyLevel == MemorySafetyLevel.CRITICAL_OOM_RISK && !allowCriticalRamOverride) {
                throw IllegalStateException(assessment.advisoryMessage)
            }

            _status.value = EngineRuntimeStatus.Loading(
                modelName = config.modelName,
                backend = config.preferredBackend,
                stage = when (config.engineKind) {
                    EngineKind.LITERT_LM -> "Qualcomm Hexagon NPU / LiteRT-LM 그래프 초기화 중..."
                    EngineKind.LLAMA_CPP -> "GGUF mmap 매핑 및 Vulkan/CPU 컨텍스트 할당 중..."
                }
            )

            val engine = when (config.engineKind) {
                EngineKind.LITERT_LM -> liteRtEngine
                EngineKind.LLAMA_CPP -> llamaCppEngine
            }

            val loaded = engine.load(config)
            activeEngine = engine
            activeLoadedState = loaded
            _status.value = EngineRuntimeStatus.Ready(loaded)
            loaded
        }.onFailure { err ->
            _status.value = EngineRuntimeStatus.Error(err.message ?: "모델 로드 실패")
        }
    }

    fun generateStream(
        turns: List<InferenceTurn>,
        sampling: SamplingParams
    ): Flow<GenerationEvent> = flow {
        val engine = activeEngine
        val loaded = activeLoadedState
        if (engine == null || loaded == null) {
            emit(GenerationEvent.Error("먼저 모델 허브에서 로컬 모델을 로드해 주세요."))
            return@flow
        }

        _status.value = EngineRuntimeStatus.Generating(loaded)
        try {
            engine.generateStream(turns, sampling).collect { event ->
                if (event is GenerationEvent.Completed) {
                    _lastMetrics.value = event.metrics
                }
                emit(event)
            }
        } finally {
            if (activeLoadedState == loaded) {
                _status.value = EngineRuntimeStatus.Ready(loaded)
            }
        }
    }

    suspend fun cancelGeneration() {
        activeEngine?.cancelGeneration()
    }

    suspend fun clearContext() {
        activeEngine?.clearContext()
    }

    suspend fun unload() = lifecycleMutex.withLock {
        unloadInternal()
        _status.value = EngineRuntimeStatus.Idle
    }

    private suspend fun unloadInternal() {
        activeEngine?.cancelGeneration()
        activeEngine?.unload()
        activeEngine = null
        activeLoadedState = null
    }

    fun currentLoadedState(): LoadedModelState? = activeLoadedState

    suspend fun probeAllCapabilities(): List<BackendCapabilityReport> = listOf(
        liteRtEngine.probeCapabilities(),
        llamaCppEngine.probeCapabilities()
    )

    /**
     * Runs a controlled NPU vs GPU vs CPU comparison benchmark on the currently loaded model
     * (or provided base config) using a fixed deterministic prompt.
     */
    suspend fun runBackendBenchmark(
        baseConfig: EngineLoadConfig,
        backends: List<ComputeBackend>,
        prompt: String = "Explain in 4 concise bullet points how a mobile NPU accelerates transformer prefill and quantized decode on Snapdragon smartphones."
    ): List<BenchmarkRunResult> {
        val results = mutableListOf<BenchmarkRunResult>()
        val sampling = SamplingParams(temperature = 0.0f, topK = 1, maxTokens = 96, seed = 42)

        for (backend in backends) {
            val testConfig = baseConfig.copy(
                preferredBackend = backend,
                gpuLayers = if (backend == ComputeBackend.CPU) 0 else 99
            )
            val loadRes = loadModel(testConfig, allowCriticalRamOverride = true)
            if (loadRes.isFailure) {
                results.add(
                    BenchmarkRunResult(
                        modelName = baseConfig.modelName,
                        engineKind = baseConfig.engineKind,
                        requestedBackend = backend,
                        resolvedBackend = backend,
                        loadTimeMs = 0L,
                        ttftMs = 0.0,
                        prefillTokens = 0,
                        prefillTps = 0.0,
                        decodeTokens = 0,
                        decodeTps = 0.0,
                        peakAppPssMb = memoryGuard?.readSnapshot()?.appPssMb ?: 0L,
                        endBatteryTempC = telemetryMonitor?.readLiveSnapshot()?.batteryTempC ?: 0f,
                        error = loadRes.exceptionOrNull()?.message ?: "로드 실패"
                    )
                )
                continue
            }

            val loaded = loadRes.getOrThrow()
            var finalMetrics: GenerationMetrics? = null
            var genError: String? = null
            var peakPss = memoryGuard?.readSnapshot()?.appPssMb ?: 0L

            generateStream(
                turns = listOf(InferenceTurn("user", prompt)),
                sampling = sampling
            ).collect { ev ->
                when (ev) {
                    is GenerationEvent.Token -> {
                        val cur = memoryGuard?.readSnapshot()?.appPssMb ?: 0L
                        if (cur > peakPss) peakPss = cur
                    }
                    is GenerationEvent.Completed -> finalMetrics = ev.metrics
                    is GenerationEvent.Error -> genError = ev.message
                }
            }

            val snap = telemetryMonitor?.readLiveSnapshot()
            val m = finalMetrics
            results.add(
                BenchmarkRunResult(
                    modelName = baseConfig.modelName,
                    engineKind = baseConfig.engineKind,
                    requestedBackend = backend,
                    resolvedBackend = loaded.resolvedBackend,
                    loadTimeMs = loaded.loadTimeMs,
                    ttftMs = m?.ttftMs ?: 0.0,
                    prefillTokens = m?.prefillTokens ?: 0,
                    prefillTps = m?.prefillTps ?: 0.0,
                    decodeTokens = m?.decodeTokens ?: 0,
                    decodeTps = m?.decodeTps ?: 0.0,
                    peakAppPssMb = maxOf(peakPss, snap?.ram?.appPssMb ?: 0L),
                    endBatteryTempC = snap?.batteryTempC ?: 0f,
                    error = genError
                )
            )
        }
        return results
    }
}
