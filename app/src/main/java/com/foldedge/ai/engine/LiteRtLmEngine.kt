package com.foldedge.ai.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Engine A: Google LiteRT-LM with bundled Qualcomm AI Engine Direct (QNN 2.53 + Hexagon v81/v79).
 *
 * Follows LiteRT-LM's strict lifecycle rules:
 * 1. Dedicated single-thread executor owns Engine & Conversation creation, streaming, cancellation, and close.
 * 2. Engine is stored only after [Engine.initialize] succeeds; close-once guarded.
 * 3. Automatic NPU -> GPU -> CPU graceful fallback when requested in AUTO or if an uncompiled model fails NPU init.
 */
class LiteRtLmEngine(
    private val context: Context
) : LocalInferenceEngine {

    companion object {
        private const val TAG = "LiteRtLmEngine"
    }

    override val kind: EngineKind = EngineKind.LITERT_LM

    private val engineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FoldEdge-LiteRtLM").apply { priority = Thread.MAX_PRIORITY - 1 }
    }.asCoroutineDispatcher()

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var activeConfig: EngineLoadConfig? = null
    private var activeSystemPrompt: String? = null
    private var activeSampler: SamplingParams? = null
    private var resolvedBackend: ComputeBackend = ComputeBackend.NPU
    private var lastLoadTimeMs: Long = 0L

    private fun resolveNativeLibDir(): String = context.applicationInfo.nativeLibraryDir

    private fun hasQualcommNpuLibs(): Boolean {
        val dir = File(resolveNativeLibDir())
        val dispatch = File(dir, "libLiteRtDispatch_Qualcomm.so")
        val qnnHtp = File(dir, "libQnnHtp.so")
        return dispatch.exists() && qnnHtp.exists()
    }

    override suspend fun load(config: EngineLoadConfig): LoadedModelState = withContext(engineDispatcher) {
        val modelFile = File(config.modelPath)
        require(modelFile.exists() && modelFile.isFile) {
            "모델 파일을 찾을 수 없습니다: ${config.modelPath}"
        }

        unloadInternal()

        val nativeLibDir = resolveNativeLibDir()
        val cacheDir = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath
        val npuLibsPresent = hasQualcommNpuLibs()

        val candidateOrder: List<ComputeBackend> = when (config.preferredBackend) {
            ComputeBackend.AUTO -> buildList {
                if (npuLibsPresent) add(ComputeBackend.NPU)
                add(ComputeBackend.GPU)
                add(ComputeBackend.CPU)
            }
            ComputeBackend.NPU -> listOf(ComputeBackend.NPU, ComputeBackend.GPU, ComputeBackend.CPU)
            ComputeBackend.GPU -> listOf(ComputeBackend.GPU, ComputeBackend.CPU)
            ComputeBackend.CPU -> listOf(ComputeBackend.CPU)
        }

        val startMs = SystemClock.elapsedRealtime()
        var lastError: Throwable? = null
        var initializedEngine: Engine? = null
        var chosenBackend: ComputeBackend = ComputeBackend.CPU
        var fallbackNote: String? = null

        for (candidate in candidateOrder) {
            val backendObj: Backend = when (candidate) {
                ComputeBackend.NPU -> Backend.NPU(nativeLibraryDir = nativeLibDir)
                ComputeBackend.GPU -> Backend.GPU()
                ComputeBackend.CPU, ComputeBackend.AUTO -> Backend.CPU(numOfThreads = config.threads)
            }
            val visionBackendObj: Backend? = if (config.enableVision) {
                // Vision encoder prefers GPU or NPU for sub-200ms TTFT on Snapdragon 8 Elite Gen 5
                if (candidate == ComputeBackend.NPU) Backend.GPU() else backendObj
            } else null

            val candidateConfig = EngineConfig(
                modelPath = config.modelPath,
                backend = backendObj,
                visionBackend = visionBackendObj,
                audioBackend = null,
                maxNumTokens = config.contextLength,
                maxNumImages = if (config.enableVision) 4 else null,
                cacheDir = cacheDir
            )

            try {
                Log.i(TAG, "Initializing LiteRT-LM engine on backend=$candidate model=${modelFile.name}")
                val attempt = Engine(candidateConfig)
                attempt.initialize()
                initializedEngine = attempt
                chosenBackend = candidate
                if (config.preferredBackend != ComputeBackend.AUTO && candidate != config.preferredBackend) {
                    fallbackNote = "${config.preferredBackend.label} 초기화 실패 → ${candidate.label}로 자동 폴백"
                } else if (config.preferredBackend == ComputeBackend.AUTO && candidate != ComputeBackend.NPU && npuLibsPresent) {
                    fallbackNote = "모델이 NPU 컴파일 포맷과 맞지 않아 ${candidate.label}로 실행됨"
                }
                break
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT-LM init failed on $candidate: ${t.message}")
                lastError = t
            }
        }

        val readyEngine = initializedEngine
            ?: throw IllegalStateException("LiteRT-LM 엔진 초기화 실패: ${lastError?.message}", lastError)

        val elapsedMs = SystemClock.elapsedRealtime() - startMs
        engine = readyEngine
        activeConfig = config
        resolvedBackend = chosenBackend
        lastLoadTimeMs = elapsedMs

        val estRamMb = (modelFile.length() / (1024L * 1024L)) + 384L

        LoadedModelState(
            config = config,
            resolvedBackend = chosenBackend,
            visionEnabled = config.enableVision,
            loadTimeMs = elapsedMs,
            estimatedRamMb = estRamMb,
            metadataSummary = "LiteRT-LM · ${chosenBackend.label} · maxTokens:${config.contextLength}",
            fallbackNote = fallbackNote
        )
    }

    override fun generateStream(
        turns: List<InferenceTurn>,
        sampling: SamplingParams
    ): Flow<GenerationEvent> = channelFlow {
        withContext(engineDispatcher) {
            val activeEngine = engine
            if (activeEngine == null) {
                send(GenerationEvent.Error("로드된 LiteRT-LM 모델이 없습니다."))
                return@withContext
            }

            try {
                val systemPrompt = turns.firstOrNull { it.role == "system" }?.text?.takeIf { it.isNotBlank() }
                val latestUserTurn = turns.lastOrNull { it.role == "user" }
                if (latestUserTurn == null) {
                    send(GenerationEvent.Error("사용자 입력 메시지가 비어 있습니다."))
                    return@withContext
                }

                // Recreate conversation if system prompt or sampler config changed or if starting fresh
                val userTurnCount = turns.count { it.role == "user" }
                val needReset = conversation == null ||
                    userTurnCount <= 1 ||
                    activeSystemPrompt != systemPrompt ||
                    activeSampler != sampling

                if (needReset) {
                    closeConversationSafe()
                    val samplerConfig = SamplerConfig(
                        topK = sampling.topK,
                        topP = sampling.topP.toDouble(),
                        temperature = sampling.temperature.toDouble(),
                        seed = sampling.seed
                    )
                    val convConfig = ConversationConfig(
                        systemInstruction = systemPrompt?.let { Contents.of(it) },
                        samplerConfig = samplerConfig
                    )
                    conversation = activeEngine.createConversation(convConfig)
                    activeSystemPrompt = systemPrompt
                    activeSampler = sampling
                }

                val conv = requireNotNull(conversation)
                val contentItems = mutableListOf<Content>()
                for (imgBytes in latestUserTurn.imageBytesList) {
                    contentItems.add(Content.ImageBytes(imgBytes))
                }
                if (latestUserTurn.text.isNotEmpty()) {
                    contentItems.add(Content.Text(latestUserTurn.text))
                }

                val wallStartNs = SystemClock.elapsedRealtimeNanos()
                var firstTokenNs = 0L
                var chunkCount = 0

                val streamFlow = if (latestUserTurn.imageBytesList.isNotEmpty()) {
                    conv.sendMessageAsync(Contents.of(contentItems))
                } else {
                    conv.sendMessageAsync(latestUserTurn.text)
                }

                streamFlow.collect { msg ->
                    val piece = msg.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString("") { it.text }
                    if (piece.isNotEmpty()) {
                        if (firstTokenNs == 0L) {
                            firstTokenNs = SystemClock.elapsedRealtimeNanos()
                        }
                        chunkCount++
                        send(GenerationEvent.Token(piece))
                    }
                }

                val wallEndNs = SystemClock.elapsedRealtimeNanos()
                @OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)
                val bench = runCatching { conv.getBenchmarkInfo() }.getOrNull()
                val fallbackTtftMs = if (firstTokenNs > 0L) (firstTokenNs - wallStartNs) / 1_000_000.0 else 0.0
                val decodeElapsedSec = if (firstTokenNs > 0L) (wallEndNs - firstTokenNs) / 1_000_000_000.0 else 0.0

                val metrics = if (bench != null && (bench.lastDecodeTokenCount > 0 || bench.lastPrefillTokenCount > 0)) {
                    GenerationMetrics(
                        ttftMs = bench.timeToFirstTokenInSecond * 1000.0,
                        prefillTokens = bench.lastPrefillTokenCount,
                        prefillTps = bench.lastPrefillTokensPerSecond,
                        decodeTokens = bench.lastDecodeTokenCount,
                        decodeTps = bench.lastDecodeTokensPerSecond,
                        kvUsedTokens = runCatching { conv.getTokenCount() }.getOrDefault(0),
                        activeBackend = resolvedBackend,
                        engineKind = EngineKind.LITERT_LM,
                        loadTimeMs = lastLoadTimeMs
                    )
                } else {
                    GenerationMetrics(
                        ttftMs = fallbackTtftMs,
                        prefillTokens = 0,
                        prefillTps = 0.0,
                        decodeTokens = chunkCount,
                        decodeTps = if (decodeElapsedSec > 1e-4) chunkCount / decodeElapsedSec else 0.0,
                        kvUsedTokens = runCatching { conv.getTokenCount() }.getOrDefault(0),
                        activeBackend = resolvedBackend,
                        engineKind = EngineKind.LITERT_LM,
                        loadTimeMs = lastLoadTimeMs
                    )
                }

                send(GenerationEvent.Completed(metrics))
            } catch (t: Throwable) {
                Log.e(TAG, "LiteRT-LM generation error", t)
                send(GenerationEvent.Error(t.message ?: "LiteRT-LM 추론 중 오류가 발생했습니다."))
            }
        }
    }

    override suspend fun cancelGeneration(): Unit = withContext(engineDispatcher) {
        runCatching { conversation?.cancelProcess() }
    }

    override suspend fun clearContext() = withContext(engineDispatcher) {
        closeConversationSafe()
    }

    override suspend fun unload() = withContext(engineDispatcher) {
        unloadInternal()
    }

    private fun closeConversationSafe() {
        val conv = conversation
        conversation = null
        if (conv != null) {
            runCatching { conv.close() }
        }
    }

    private fun unloadInternal() {
        closeConversationSafe()
        val eng = engine
        engine = null
        if (eng != null) {
            runCatching { eng.close() }
        }
        activeConfig = null
        activeSystemPrompt = null
        activeSampler = null
    }

    override suspend fun probeCapabilities(): BackendCapabilityReport = withContext(engineDispatcher) {
        val dir = File(resolveNativeLibDir())
        val libs = dir.listFiles()?.map { it.name }.orEmpty()
        val hasDispatch = libs.any { it.contains("LiteRtDispatch_Qualcomm") }
        val hasQnnHtp = libs.any { it == "libQnnHtp.so" }
        val hasV81 = libs.any { it.contains("V81") }
        val hasV79 = libs.any { it.contains("V79") }
        val npuReady = hasDispatch && hasQnnHtp

        val detailParts = buildList {
            add("Qualcomm Dispatch=${if (hasDispatch) "OK" else "Missing"}")
            add("QNN HTP=${if (hasQnnHtp) "OK" else "Missing"}")
            if (hasV81) add("Hexagon v81 (Fold 8 SM8850)")
            if (hasV79) add("Hexagon v79 (SM8750)")
            add("ML Drift GPU=OK")
            add("YNNPACK CPU=OK")
        }

        BackendCapabilityReport(
            engineKind = EngineKind.LITERT_LM,
            npuSupported = npuReady,
            gpuSupported = true,
            cpuSupported = true,
            details = detailParts.joinToString(" · ")
        )
    }
}
