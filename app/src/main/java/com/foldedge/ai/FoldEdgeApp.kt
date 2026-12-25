package com.foldedge.ai

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.foldedge.ai.data.ChatRepository
import com.foldedge.ai.engine.HybridEngineManager
import com.foldedge.ai.engine.LiteRtLmEngine
import com.foldedge.ai.engine.LlamaCppEngine
import com.foldedge.ai.models.HuggingFaceClient
import com.foldedge.ai.models.ModelDownloadManager
import com.foldedge.ai.server.LocalOpenAiServer
import com.foldedge.ai.system.HardwareTelemetryMonitor
import com.foldedge.ai.system.MemoryGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    val memoryGuard = MemoryGuard(context)
    val telemetryMonitor = HardwareTelemetryMonitor(context, memoryGuard)
    val liteRtLmEngine = LiteRtLmEngine(context)
    val llamaCppEngine = LlamaCppEngine()
    val engineManager = HybridEngineManager(
        liteRtEngine = liteRtLmEngine,
        llamaCppEngine = llamaCppEngine,
        memoryGuard = memoryGuard,
        telemetryMonitor = telemetryMonitor
    )
    val hfClient = HuggingFaceClient()
    val downloadManager = ModelDownloadManager(context)
    val chatRepository = ChatRepository(context)
    val localApiServer = LocalOpenAiServer(engineManager, telemetryMonitor)
}

class FoldEdgeApp : Application() {
    companion object {
        private const val TAG = "FoldEdgeApp"
    }

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Guard 12GB Fold 8 against Android LMKD kills when backgrounded under severe memory pressure
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            Log.w(TAG, "System memory critical (level=$level) — clearing KV cache to protect process")
            appScope.launch {
                container.engineManager.clearContext()
            }
        }
    }
}
