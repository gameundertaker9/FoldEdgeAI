package com.foldedge.ai.engine

import android.util.Log

/**
 * Direct JNI bridge to libfoldedge_llama.so (llama.cpp + libmtmd VLM + Vulkan GPU + ARMv8.7 CPU).
 */
object LlamaJniBridge {
    private const val TAG = "LlamaJniBridge"

    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("foldedge_llama")
            isLoaded = true
        } catch (t: Throwable) {
            loadError = t.message ?: t.javaClass.simpleName
            Log.e(TAG, "Failed to load native library libfoldedge_llama.so", t)
        }
    }

    interface TokenCallback {
        fun onToken(piece: String)
        fun onComplete(
            ttftMs: Double,
            prefillTokens: Int,
            prefillTps: Double,
            decodeTokens: Int,
            decodeTps: Double,
            kvUsedTokens: Int
        )
        fun onError(message: String)
    }

    external fun nativeInitBackend()

    external fun nativeGetBackendInfo(): String

    external fun nativeLoadModel(
        modelPath: String,
        mmprojPath: String?,
        nCtx: Int,
        nBatch: Int,
        nThreads: Int,
        nGpuLayers: Int,
        kvQuant: String,
        useMmap: Boolean,
        useFlashAttn: Boolean,
        useDirectIo: Boolean,
        lazyMode: Boolean,
        moeCacheSizeMb: Int,
        moeCacheCpuShare: Float
    ): Long

    external fun nativeUnloadModel(handle: Long)

    external fun nativeCancel(handle: Long)

    external fun nativeClearKvCache(handle: Long)

    external fun nativeGetModelMetadata(handle: Long): String

    external fun nativeGenerate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        images: Array<ByteArray>?,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        seed: Int,
        callback: TokenCallback
    )
}
