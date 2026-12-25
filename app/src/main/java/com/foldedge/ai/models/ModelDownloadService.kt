package com.foldedge.ai.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.foldedge.ai.FoldEdgeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ModelDownloadService : Service() {
    companion object {
        private const val CHANNEL_ID = "foldedge_model_downloads"
        private const val NOTIFICATION_ID = 2001
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "모델 다운로드", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("FoldEdge AI 모델 다운로드")
            .setContentText("모델 파일을 백그라운드에서 내려받는 중...")
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)

        val app = application as? FoldEdgeApp
        if (app != null) {
            serviceScope.launch {
                app.container.downloadManager.downloads.collect { map ->
                    val active = map.values.filter {
                        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
                    }
                    if (active.isEmpty()) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        val first = active.first()
                        val pct = (first.progress * 100).toInt()
                        val updated = NotificationCompat.Builder(this@ModelDownloadService, CHANNEL_ID)
                            .setSmallIcon(android.R.drawable.stat_sys_download)
                            .setContentTitle("다운로드 중 (${active.size}건)")
                            .setContentText("${first.displayName} · $pct%")
                            .setProgress(100, pct, first.totalBytes <= 0L)
                            .setOngoing(true)
                            .build()
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, updated)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
