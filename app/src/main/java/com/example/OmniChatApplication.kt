package com.example

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks real foreground Activity lifecycle so foreground services are never started
 * from restricted background states (Android 12-17+), and records sanitized crash
 * stack traces locally so users can copy the exact cause if a ROM-specific crash occurs.
 */
class OmniChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount.incrementAndGet()
            }
            override fun onActivityResumed(activity: Activity) {
                resumedActivityCount.incrementAndGet()
            }
            override fun onActivityPaused(activity: Activity) {
                resumedActivityCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            }
            override fun onActivityStopped(activity: Activity) {
                startedActivityCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        private const val PREFS_NAME = "omnichat_crash_log"
        private const val KEY_LAST_CRASH = "last_crash_report"

        private val startedActivityCount = AtomicInteger(0)
        private val resumedActivityCount = AtomicInteger(0)

        val isAppInForeground: Boolean
            get() = startedActivityCount.get() > 0 || resumedActivityCount.get() > 0

        @Volatile
        private var crashHandlerInstalled = false

        private val SECRET_REGEX = Regex(
            """(sk-[A-Za-z0-9_\-]{12,}|AIza[0-9A-Za-z_\-]{20,}|Bearer\s+[A-Za-z0-9._\-]{12,})"""
        )

        private fun installCrashRecorder(context: Context) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
            val appCtx = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    saveCrashReport(appCtx, thread.name, throwable)
                }
                previous?.uncaughtException(thread, throwable)
            }
        }

        fun formatCrashReport(
            threadName: String,
            throwable: Throwable,
            timestampMs: Long = System.currentTimeMillis()
        ): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val sanitizedTrace = sanitizeSecrets(sw.toString())
                .lineSequence()
                .take(26)
                .joinToString("\n")
            return buildString {
                appendLine("OmniChat v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("时间: ${fmt.format(Date(timestampMs))}")
                appendLine("线程: $threadName")
                appendLine("异常: ${throwable.javaClass.simpleName}: ${sanitizeSecrets(throwable.message.orEmpty()).take(240)}")
                appendLine("---")
                append(sanitizedTrace)
            }.trim()
        }

        fun sanitizeSecrets(raw: String): String =
            raw.replace(SECRET_REGEX, "***REDACTED***")

        fun saveCrashReport(context: Context, threadName: String, throwable: Throwable) {
            val report = formatCrashReport(threadName, throwable)
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LAST_CRASH, report)
                .commit() // synchronous commit because process may terminate immediately
        }

        fun recordNonFatal(context: Context, source: String, throwable: Throwable) {
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (prefs.getString(KEY_LAST_CRASH, null).isNullOrBlank()) {
                    val report = formatCrashReport(source, throwable)
                    prefs.edit().putString(KEY_LAST_CRASH, report).apply()
                }
            }
        }

        fun getLastCrashReport(context: Context): String? = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LAST_CRASH, null)
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun clearLastCrashReport(context: Context) {
            runCatching {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LAST_CRASH)
                    .apply()
            }
        }
    }
}
