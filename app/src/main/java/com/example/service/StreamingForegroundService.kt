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
import com.example.OmniChatApplication
import com.example.R

/**
 * Lightweight dataSync foreground service started only while one or more AI
 * streaming / workspace repair tasks are actively running AND the app has a
 * foreground Activity (Android 12-17+ compliance).
 *
 * Updates an already-running foreground notification directly via
 * NotificationManager instead of calling startForegroundService repeatedly,
 * preventing RemoteServiceException / ForegroundServiceStartNotAllowedException.
 */
class StreamingForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val wasPendingStart = pendingStartSent
        pendingStartSent = false

        val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, desiredActiveCount)
            ?.coerceAtLeast(1) ?: desiredActiveCount.coerceAtLeast(1)

        if (action == ACTION_STOP || desiredActiveCount <= 0) {
            // Android contract: if this delivery came from startForegroundService(),
            // promote to foreground first before stopping so the OS never throws
            // ForegroundServiceDidNotStartInTimeException.
            if (!isForegroundActive && wasPendingStart) {
                runCatching { startForegroundCompat(buildNotification(this, 1)) }
            }
            stopForegroundAndSelf(startId)
            return START_NOT_STICKY
        }

        val notification = buildNotification(this, activeCount)
        val started = runCatching {
            startForegroundCompat(notification)
        }.onFailure { err ->
            OmniChatApplication.recordNonFatal(this, "StreamingFGS.startForeground", err)
        }.isSuccess

        if (!started) {
            isForegroundActive = false
            stopForegroundAndSelf(startId)
        } else {
            isForegroundActive = true
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        desiredActiveCount = 0
        pendingStartSent = false
        stopForegroundAndSelf(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        desiredActiveCount = 0
        pendingStartSent = false
        stopForegroundAndSelf(startId)
    }

    override fun onDestroy() {
        isForegroundActive = false
        pendingStartSent = false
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

    private fun stopForegroundAndSelf(startId: Int? = null) {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        isForegroundActive = false
        pendingStartSent = false
        if (startId != null) {
            stopSelf(startId)
        } else {
            stopSelf()
        }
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
        private var pendingStartSent: Boolean = false

        @Volatile
        private var desiredActiveCount: Int = 0

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val nm = context.getSystemService(NotificationManager::class.java) ?: return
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
        }

        private fun buildNotification(context: Context, activeCount: Int): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val contentText = if (activeCount > 1) {
                "正在保持 $activeCount 个对话/任务连接，切回即可查看"
            } else {
                "正在保持当前对话连接，切回即可查看"
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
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

        fun startOrUpdate(context: Context, activeCount: Int) {
            val safeCount = activeCount.coerceAtLeast(1)
            desiredActiveCount = safeCount
            val appContext = context.applicationContext

            // If already active, just refresh the notification text — never re-invoke startForegroundService()
            if (isForegroundActive) {
                runCatching {
                    ensureChannel(appContext)
                    val nm = appContext.getSystemService(NotificationManager::class.java)
                    nm?.notify(NOTIFICATION_ID, buildNotification(appContext, safeCount))
                }
                return
            }

            // Never call startForegroundService() from background states on Android 12+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !OmniChatApplication.isAppInForeground) {
                return
            }
            if (pendingStartSent) {
                return
            }

            val intent = Intent(appContext, StreamingForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_ACTIVE_COUNT, safeCount)
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
                pendingStartSent = true
            } catch (t: Throwable) {
                pendingStartSent = false
                OmniChatApplication.recordNonFatal(appContext, "StreamingFGS.startOrUpdate", t)
            }
        }

        fun stop(context: Context) {
            desiredActiveCount = 0
            if (!isForegroundActive && !pendingStartSent) return
            val appContext = context.applicationContext
            val intent = Intent(appContext, StreamingForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            // If startForegroundService() was already fired and is in flight, delivering ACTION_STOP
            // via startService() can fail on backgrounded apps; onStartCommand checks desiredActiveCount <= 0 anyway.
            runCatching {
                appContext.startService(intent)
            }.onFailure {
                if (isForegroundActive) {
                    runCatching {
                        appContext.stopService(Intent(appContext, StreamingForegroundService::class.java))
                    }
                }
            }
        }
    }
}
