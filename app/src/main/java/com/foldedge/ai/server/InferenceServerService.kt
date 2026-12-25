package com.foldedge.ai.server

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.foldedge.ai.FoldEdgeApp

class InferenceServerService : Service() {
    companion object {
        const val ACTION_START = "com.foldedge.ai.server.START"
        const val ACTION_STOP = "com.foldedge.ai.server.STOP"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_API_KEY = "api_key"

        private const val CHANNEL_ID = "foldedge_local_api_server"
        private const val NOTIFICATION_ID = 2002
    }

    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "로컬 OpenAI API 서버", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? FoldEdgeApp ?: return START_NOT_STICKY
        val server = app.container.localApiServer

        if (intent?.action == ACTION_STOP) {
            releaseWakeLock()
            server.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val host = intent?.getStringExtra(EXTRA_HOST) ?: "127.0.0.1"
        val port = intent?.getIntExtra(EXTRA_PORT, 11434) ?: 11434
        val apiKey = intent?.getStringExtra(EXTRA_API_KEY) ?: ""

        acquireWakeLock()

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("FoldEdge AI 외부 추론 엔진 실행 중")
            .setContentText("USB/로컬 API · http://$host:$port/v1")
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)

        server.start(ServerConfig(host = host, port = port, apiKey = apiKey))
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        (application as? FoldEdgeApp)?.container?.localApiServer?.stop()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(android.os.PowerManager::class.java)
        wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "FoldEdgeAI::UsbEngineServer").apply {
            setReferenceCounted(false)
            acquire(6L * 60L * 60L * 1000L) // Up to 6h continuous USB serving session
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
