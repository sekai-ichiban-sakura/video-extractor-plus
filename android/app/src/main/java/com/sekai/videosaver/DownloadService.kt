package com.sekai.videosaver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * 下载前台服务。
 *
 * 作用只有一个：让下载在退到后台、锁屏时继续跑。
 * 没有前台服务，Android 会在进程被回收时把下载一起掐掉。
 */
class DownloadService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            val active = DownloadEngine.snapshot().filter { it.isActive }
            if (active.isEmpty()) {
                stopSelf()
                return
            }
            notifyProgress(active)
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = DownloadEngine.snapshot().filter { it.isActive }
        val notification = buildNotification(active)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFY_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFY_ID, notification)
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_STICKY
    }

    /**
     * 用户在最近任务里把 App 划掉时触发。
     * 这里不做任何处理，服务继续跑——下载不该因为划掉界面而停。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val active = DownloadEngine.snapshot().filter { it.isActive }
        if (active.isNotEmpty()) {
            notifyProgress(active)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "下载任务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "视频下载进度"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(active: List<DownloadTask>): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val main = active.firstOrNull { it.status == DownloadTask.Status.RUNNING }
            ?: active.firstOrNull()

        val title = if (active.size > 1) {
            "正在下载 " + active.size + " 项"
        } else {
            main?.fileName ?: "正在下载"
        }

        builder.setContentTitle(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)

        if (main != null && main.totalBytes > 0) {
            builder.setProgress(100, main.progress, false)
            builder.setContentText(
                main.progress.toString() + "%  ·  " +
                    DownloadTask.human(main.downloadedBytes) + " / " +
                    DownloadTask.human(main.totalBytes)
            )
        } else {
            builder.setProgress(0, 0, true)
            builder.setContentText("准备中…")
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.setContentIntent(pending)
        return builder.build()
    }

    private fun notifyProgress(active: List<DownloadTask>) {
        try {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFY_ID, buildNotification(active))
        } catch (e: Exception) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFY_ID = 1001

        fun start(context: Context) {
            try {
                val intent = Intent(context, DownloadService::class.java)
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
            }
        }
    }
}
