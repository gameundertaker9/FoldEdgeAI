package com.foldedge.ai.engine

import android.os.SystemClock
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class LlamaCppEngine : LocalInferenceEngine {
    override val kind: EngineKind = EngineKind.LLAMA_CPP

    private val nativeExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FoldEdge-LlamaCpp").apply { priority = Thread.MAX_PRIORITY - 1 }
    }
    private val nativeDispatcher = nativeExecutorService.asCoroutineDispatcher()

    private val handleRef = AtomicLong(0L)
    @Volatile
    private var activeConfig: EngineLoadConfig? = null
    @Volatile
    private var resolvedBackend: ComputeBackend = ComputeBackend.CPU
    @Volatile
    private var lastLoadTimeMs: Long = 0L

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun load(config: EngineLoadConfig): LoadedModelState = withContext(nativeDispatcher) {
        check(LlamaJniBridge.isLoaded) {
            "네이티브 llama.cpp 엔진(libfoldedge_llama.so)을 로드할 수 없습니다: ${LlamaJniBridge.loadError}"
        }
        val modelFile = File(config.modelPath)
        require(modelFile.exists() && modelFile.isFile) {
            "모델 파일을 찾을 수 없습니다: ${config.modelPath}"
        }

        unloadInternal()
        LlamaJniBridge.nativeInitBackend()

        val backendInfoJson = LlamaJniBridge.nativeGetBackendInfo()
        val vulkanReady = runCatching {
            json.parseToJsonElement(backendInfoJson).jsonObject["vulkanDeviceAvailable"]?.jsonPrimitive?.booleanOrNull ?: false
        }.getOrDefault(false)

        var fallbackNote: String? = null
        val effectiveGpuLayers = when (config.preferredBackend) {
            ComputeBackend.CPU -> 0
            ComputeBackend.GPU -> {
                if (vulkanReady) config.gpuLayers else {
                    fallbackNote = "Vulkan GPU 장치 미감지 → Oryon V3 ARMv9 CPU로 전환"
                    0
                }
            }
            ComputeBackend.NPU -> {
                // GGUF path on Fold 8 uses Vulkan Adreno 840 GPU when NPU is requested (LiteRT-LM handles Hexagon v81 NPU)
                if (vulkanReady) {
                    fallbackNote = "GGUF 모델은 Vulkan Adreno 840 GPU로 가속 (Hexagon NPU는 .litertlm 모델에서 활성화)"
                    config.gpuLayers
                } else {
                    fallbackNote = "GGUF 모델 CPU(ARMv9 i8mm) 모드로 실행"
                    0
                }
            }
            ComputeBackend.AUTO -> if (vulkanReady) config.gpuLayers else 0
        }

        val effectiveMmproj = if (config.enableVision && !config.mmprojPath.isNullOrBlank() && File(config.mmprojPath).exists()) {
            config.mmprojPath
        } else {
            null
        }

        val startMs = SystemClock.elapsedRealtime()
        val effectiveDirectIo = config.moeFlashStreaming || config.useDirectIo
        val effectiveLazy = config.moeFlashStreaming || config.lazyEngramMode
        val effectiveMoeCacheMb = if (config.moeFlashStreaming) config.moeCacheSizeMb.coerceAtLeast(1536) else config.moeCacheSizeMb
        val handle = LlamaJniBridge.nativeLoadModel(
            modelPath = config.modelPath,
            mmprojPath = effectiveMmproj,
            nCtx = config.contextLength,
            nBatch = config.batchSize,
            nThreads = config.threads,
            nGpuLayers = effectiveGpuLayers,
            kvQuant = config.kvCacheQuant.cliValue,
            useMmap = config.useMmap,
            useFlashAttn = config.useFlashAttn,
            useDirectIo = effectiveDirectIo,
            lazyMode = effectiveLazy,
            moeCacheSizeMb = effectiveMoeCacheMb,
            moeCacheCpuShare = config.moeCacheCpuShare
        )
        val elapsedMs = SystemClock.elapsedRealtime() - startMs

        if (handle == 0L) {
            throw IllegalStateException("GGUF 모델 로드 실패: ${modelFile.name} (메모리 부족 또는 손상된 파일)")
        }

        handleRef.set(handle)
        activeConfig = config
        lastLoadTimeMs = elapsedMs
        resolvedBackend = if (effectiveGpuLayers > 0 && vulkanReady) ComputeBackend.GPU else ComputeBackend.CPU

        val metaJson = LlamaJniBridge.nativeGetModelMetadata(handle)
        val metaObj = runCatching { json.parseToJsonElement(metaJson).jsonObject }.getOrNull()
        val visionLoaded = metaObj?.get("visionSupported")?.jsonPrimitive?.booleanOrNull ?: false
        val desc = metaObj?.get("description")?.jsonPrimitive?.content ?: modelFile.name
        val kvMb = ((config.contextLength.toLong() * config.kvCacheQuant.bytesPerElement * 256.0) / (1024.0 * 1024.0)).toLong()
        val estimatedMb = if (config.moeFlashStreaming) {
            1600L + effectiveMoeCacheMb.toLong() + kvMb
        } else {
            (modelFile.length() / (1024L * 1024L)) + kvMb + 256L
        }
        val moeTag = if (config.moeFlashStreaming) " · MoE-Stream(${effectiveMoeCacheMb}MB+DirectIO)" else ""

        LoadedModelState(
            config = config,
            resolvedBackend = resolvedBackend,
            visionEnabled = visionLoaded,
            loadTimeMs = elapsedMs,
            estimatedRamMb = estimatedMb,
            metadataSummary = "$desc · KV:${config.kvCacheQuant.cliValue} · ctx:${config.contextLength}$moeTag",
            fallbackNote = fallbackNote
        )
    }

    override fun generateStream(
        turns: List<InferenceTurn>,
        sampling: SamplingParams
    ): Flow<GenerationEvent> = callbackFlow {
        val handle = handleRef.get()
        if (handle == 0L) {
            trySend(GenerationEvent.Error("로드된 GGUF 모델이 없습니다."))
            close()
            return@callbackFlow
        }

        val roles = turns.map { it.role }.toTypedArray()
        val contents = turns.map { it.text }.toTypedArray()
        val latestImages = turns.lastOrNull { it.imageBytesList.isNotEmpty() }?.imageBytesList
        val imageArray = if (!latestImages.isNullOrEmpty()) latestImages.toTypedArray() else null

        val job = nativeExecutorService.submit {
            LlamaJniBridge.nativeGenerate(
                handle = handle,
                roles = roles,
                contents = contents,
                images = imageArray,
                maxTokens = sampling.maxTokens,
                temperature = sampling.temperature,
                topP = sampling.topP,
                topK = sampling.topK,
                minP = sampling.minP,
                repeatPenalty = sampling.repeatPenalty,
                seed = sampling.seed,
                callback = object : LlamaJniBridge.TokenCallback {
                    override fun onToken(piece: String) {
                        trySend(GenerationEvent.Token(piece))
                    }

                    override fun onComplete(
                        ttftMs: Double,
                        prefillTokens: Int,
                        prefillTps: Double,
                        decodeTokens: Int,
                        decodeTps: Double,
                        kvUsedTokens: Int
                    ) {
                        trySend(
                            GenerationEvent.Completed(
                                GenerationMetrics(
                                    ttftMs = ttftMs,
                                    prefillTokens = prefillTokens,
                                    prefillTps = prefillTps,
                                    decodeTokens = decodeTokens,
                                    decodeTps = decodeTps,
                                    kvUsedTokens = kvUsedTokens,
                                    activeBackend = resolvedBackend,
                                    engineKind = EngineKind.LLAMA_CPP,
                                    loadTimeMs = lastLoadTimeMs
                                )
                            )
                        )
                        close()
                    }

                    override fun onError(message: String) {
                        trySend(GenerationEvent.Error(message))
                        close()
                    }
                }
            )
        }

        awaitClose {
            LlamaJniBridge.nativeCancel(handle)
            job.cancel(false)
        }
    }

    override suspend fun cancelGeneration() {
        val handle = handleRef.get()
        if (handle != 0L) {
            LlamaJniBridge.nativeCancel(handle)
        }
    }

    override suspend fun clearContext() = withContext(nativeDispatcher) {
        val handle = handleRef.get()
        if (handle != 0L) {
            LlamaJniBridge.nativeClearKvCache(handle)
        }
    }

    override suspend fun unload() = withContext(nativeDispatcher) {
        unloadInternal()
    }

    private fun unloadInternal() {
        val h = handleRef.getAndSet(0L)
        if (h != 0L) {
            LlamaJniBridge.nativeUnloadModel(h)
        }
        activeConfig = null
    }

    override suspend fun probeCapabilities(): BackendCapabilityReport = withContext(nativeDispatcher) {
        if (!LlamaJniBridge.isLoaded) {
            return@withContext BackendCapabilityReport(
                engineKind = EngineKind.LLAMA_CPP,
                npuSupported = false,
                gpuSupported = false,
                cpuSupported = false,
                details = "네이티브 라이브러리 로드 실패: ${LlamaJniBridge.loadError}"
            )
        }
        LlamaJniBridge.nativeInitBackend()
        val infoJson = LlamaJniBridge.nativeGetBackendInfo()
        val obj = runCatching { json.parseToJsonElement(infoJson).jsonObject }.getOrNull()
        val hasVulkan = obj?.get("vulkanDeviceAvailable")?.jsonPrimitive?.booleanOrNull ?: false
        val hasFastRpc = obj?.get("hexagonFastRpcPresent")?.jsonPrimitive?.booleanOrNull ?: false
        val devices = obj?.get("devices")?.jsonArray?.mapNotNull { el ->
            val d = el.jsonObject
            "${d["name"]?.jsonPrimitive?.content} (${d["type"]?.jsonPrimitive?.content})"
        }?.joinToString(", ") ?: "CPU"

        BackendCapabilityReport(
            engineKind = EngineKind.LLAMA_CPP,
            npuSupported = false,
            gpuSupported = hasVulkan,
            cpuSupported = true,
            details = "Devices: $devices · FastRPC cDSP=${if (hasFastRpc) "Detected" else "Unavailable"}"
        )
    }
}
