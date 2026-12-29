package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Lightweight dataSync foreground service started only while one or more AI
 * streaming / workspace repair tasks are actively running. Prevents Android
 * 12-15+ and vendor ROMs from immediately freezing sockets when the user
 * switches to another app for 1-2 minutes.
 */
class StreamingForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP || desiredActiveCount <= 0) {
            // Satisfy startForeground contract if Android delivered a pending start intent
            if (!isForegroundActive) {
                runCatching { startForegroundCompat(buildNotification(1)) }
            }
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, desiredActiveCount)
            ?.coerceAtLeast(1) ?: desiredActiveCount.coerceAtLeast(1)
        val notification = buildNotification(activeCount)

        val started = runCatching {
            startForegroundCompat(notification)
        }.isSuccess

        if (!started) {
            isForegroundActive = false
            stopSelf()
        } else {
            isForegroundActive = true
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 (API 35) dataSync timeout compliance: stop gracefully.
        desiredActiveCount = 0
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        isForegroundActive = false
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun stopForegroundAndSelf() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        isForegroundActive = false
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "后台对话保活",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "在切换应用期间保持正在生成的对话与代码任务连接"
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(activeCount: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (activeCount > 1) {
            "正在保持 $activeCount 个对话/任务连接，切回即可查看"
        } else {
            "正在保持当前对话连接，切回即可查看"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_omnichat)
            .setContentTitle("OmniChat 后台运行中")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "omnichat_bg_stream"
        private const val NOTIFICATION_ID = 4108
        private const val ACTION_START_OR_UPDATE = "com.example.action.STREAM_FGS_START"
        private const val ACTION_STOP = "com.example.action.STREAM_FGS_STOP"
        private const val EXTRA_ACTIVE_COUNT = "extra_active_count"

        @Volatile
        private var isForegroundActive: Boolean = false

        @Volatile
        private var desiredActiveCount: Int = 0

        fun startOrUpdate(context: Context, activeCount: Int) {
            val safeCount = activeCount.coerceAtLeast(1)
            desiredActiveCount = safeCount
            val appContext = context.applicationContext
            val intent = Intent(appContext, StreamingForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_ACTIVE_COUNT, safeCount)
            }
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }
        }

        fun stop(context: Context) {
            desiredActiveCount = 0
            if (!isForegroundActive) return
            val appContext = context.applicationContext
            val intent = Intent(appContext, StreamingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                appContext.startService(intent)
            }.onFailure {
                runCatching {
                    appContext.stopService(Intent(appContext, StreamingForegroundService::class.java))
                }
            }
        }
    }
}
