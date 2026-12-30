package com.example.routing

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

enum class ModelHealthStatus(val label: String) {
    HEALTHY("正常"),
    COOLDOWN("禁闭3小时"),
    DAILY_PAUSED("禁闭1天"),
    QUARANTINED("长周期禁闭"),
    DUE_RECHECK("待复测"),
    DISABLED("手动禁用")
}

enum class RecheckInterval(val hours: Int, val label: String) {
    HOURS_6(6, "每 6 小时"),
    HOURS_24(24, "每 1 天"),
    DAYS_3(72, "每 3 天"),
    DAYS_7(168, "每 7 天"),
    MANUAL(0, "仅手动");

    val durationMs: Long
        get() = if (hours <= 0) Long.MAX_VALUE else hours * 3600_000L

    companion object {
        fun fromHours(hours: Int): RecheckInterval =
            entries.firstOrNull { it.hours == hours } ?: HOURS_24
    }
}

data class ModelHealthRecord(
    val key: String,
    val providerId: String,
    val model: String,
    val failureCount: Int,
    val lastFailureAt: Long,
    val cooldownUntil: Long,
    val lastCooldownDurationMs: Long,
    val lastError: String,
    val lastProbeAt: Long = 0L,
    val firstFailureAt: Long = lastFailureAt,
    val permanentlyDisabled: Boolean = false,
    val dailySlotDate: String = "",
    val dailySlotFailures: Int = 0,
    val lastDailySlotAt: Long = 0L,
    val failedDays: Int = 0,
    val inSevenDayCycle: Boolean = false,
    /**
     * Exact escalating lock stage:
     * 1 -> 3 hours (Day 1 first failure)
     * 2 -> 1 day   (Day 1 4th-hour+ failure)
     * 3 -> 3 hours (Day 2 first failure)
     * 4 -> 7 days  (Day 2 4th-hour+ failure)
     * 5 -> 15 days (still failing after 7-day lock; Day 16+ resets back to stage 1)
     */
    val quarantineStage: Int = 0
) {
    fun status(nowMs: Long = System.currentTimeMillis()): ModelHealthStatus {
        if (permanentlyDisabled) return ModelHealthStatus.DISABLED
        if (failureCount <= 0) return ModelHealthStatus.HEALTHY
        if (cooldownUntil <= nowMs) return ModelHealthStatus.DUE_RECHECK
        return when {
            quarantineStage >= 4 || inSevenDayCycle -> ModelHealthStatus.QUARANTINED
            quarantineStage == 2 -> ModelHealthStatus.DAILY_PAUSED
            else -> ModelHealthStatus.COOLDOWN
        }
    }

    fun stageLabel(nowMs: Long = System.currentTimeMillis()): String {
        val st = status(nowMs)
        return when {
            st == ModelHealthStatus.DISABLED -> "手动禁用"
            st == ModelHealthStatus.HEALTHY -> "正常"
            st == ModelHealthStatus.DUE_RECHECK -> "待复测"
            quarantineStage == 5 -> "禁闭15天"
            quarantineStage == 4 || inSevenDayCycle -> "禁闭7天"
            quarantineStage == 2 -> "禁闭1天"
            else -> "禁闭3小时"
        }
    }

    fun effectiveDailySlots(nowMs: Long = System.currentTimeMillis()): Int {
        val today = ModelHealthManager.formatLocalDate(nowMs)
        return if (dailySlotDate == today) dailySlotFailures else 0
    }

    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (permanentlyDisabled) Long.MAX_VALUE else (cooldownUntil - nowMs).coerceAtLeast(0L)

    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("providerId", providerId)
        put("model", model)
        put("failureCount", failureCount)
        put("lastFailureAt", lastFailureAt)
        put("cooldownUntil", cooldownUntil)
        put("lastCooldownDurationMs", lastCooldownDurationMs)
        put("lastError", lastError)
        put("lastProbeAt", lastProbeAt)
        put("firstFailureAt", firstFailureAt)
        put("permanentlyDisabled", permanentlyDisabled)
        put("dailySlotDate", dailySlotDate)
        put("dailySlotFailures", dailySlotFailures)
        put("lastDailySlotAt", lastDailySlotAt)
        put("failedDays", failedDays)
        put("inSevenDayCycle", inSevenDayCycle)
        put("quarantineStage", quarantineStage)
    }

    companion object {
        fun fromJson(obj: JSONObject): ModelHealthRecord? {
            val providerId = obj.optString("providerId")
            val model = obj.optString("model")
            if (providerId.isBlank() || model.isBlank()) return null
            val key = obj.optString("key").ifBlank { ModelHealthManager.makeKey(providerId, model) }
            val lastFail = obj.optLong("lastFailureAt", 0L)
            val savedCooldownDur = obj.optLong("lastCooldownDurationMs", 0L)
            val failCount = obj.optInt("failureCount", 0)
            val savedFailedDays = obj.optInt("failedDays", if (failCount > 0) 1 else 0)
            val savedSevenDay = obj.optBoolean(
                "inSevenDayCycle",
                savedCooldownDur >= ModelHealthManager.SEVEN_DAYS_MS
            )
            val savedStage = if (obj.has("quarantineStage")) {
                obj.optInt("quarantineStage", 0)
            } else {
                when {
                    savedCooldownDur >= ModelHealthManager.FIFTEEN_DAYS_MS -> 5
                    savedSevenDay || savedCooldownDur >= ModelHealthManager.SEVEN_DAYS_MS -> 4
                    savedCooldownDur >= ModelHealthManager.DAY_MS -> 2
                    failCount > 0 -> 1
                    else -> 0
                }
            }
            return ModelHealthRecord(
                key = key,
                providerId = providerId,
                model = model,
                failureCount = failCount,
                lastFailureAt = lastFail,
                cooldownUntil = obj.optLong("cooldownUntil", 0L),
                lastCooldownDurationMs = savedCooldownDur,
                lastError = obj.optString("lastError"),
                lastProbeAt = obj.optLong("lastProbeAt", 0L),
                firstFailureAt = obj.optLong("firstFailureAt", lastFail),
                permanentlyDisabled = obj.optBoolean("permanentlyDisabled", false),
                dailySlotDate = obj.optString("dailySlotDate"),
                dailySlotFailures = obj.optInt("dailySlotFailures", 0),
                lastDailySlotAt = obj.optLong("lastDailySlotAt", 0L),
                failedDays = savedFailedDays,
                inSevenDayCycle = savedSevenDay || savedStage >= 4,
                quarantineStage = savedStage
            )
        }
    }
}

interface HealthPersistence {
    fun loadJson(): String?
    fun saveJson(json: String)
}

/**
 * Low-overhead escalating model quarantine cycle (applies uniformly to all models):
 * - Manual disable ([ModelHealthStatus.DISABLED]): skipped forever, never auto-retested.
 * - Stage 1 (Day 1, 1st fail/timeout): lock 3 hours — smart routing skips immediately.
 * - Stage 2 (Day 1, 4th hour+ still fails): lock 1 day (24 hours) — retest next day.
 * - Stage 3 (Day 2, 1st fail after 1-day lock): lock 3 hours.
 * - Stage 4 (Day 2, 4th hour+ still fails): lock 7 full days (no probing during lock).
 * - Stage 5 (still fails after 7-day lock): lock 15 full days (no probing during lock).
 * - Day 16+ (after 15-day lock expires): resets back to Stage 1 (3 hours) and repeats cycle.
 * - Any success immediately clears the record back to HEALTHY.
 */
class ModelHealthManager(
    private val persistence: HealthPersistence,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val _records = MutableStateFlow<Map<String, ModelHealthRecord>>(loadFromPersistence())
    val records: StateFlow<Map<String, ModelHealthRecord>> = _records.asStateFlow()

    @Synchronized
    fun recordFailure(providerId: String, model: String, errorMessage: String): ModelHealthRecord? {
        if (!shouldRecordFailure(errorMessage)) return null
        val key = makeKey(providerId, model)
        val now = clock()
        val prev = _records.value[key]
        // Preserve explicit user manual disable forever (never auto-retest).
        if (prev?.permanentlyDisabled == true) {
            return prev
        }
        val today = formatLocalDate(now)
        val firstFail = prev?.firstFailureAt?.takeIf { it > 0L } ?: now
        val nextFailures = (prev?.failureCount ?: 0) + 1

        // If still inside an active lock window, keep stage & lock expiration intact
        // so accidental manual probes or concurrent requests never double-escalate.
        if (prev != null && prev.cooldownUntil > now && prev.quarantineStage in 1..5) {
            val refreshed = prev.copy(
                failureCount = nextFailures,
                lastFailureAt = now,
                lastError = "${errorMessage.take(110)}（${prev.stageLabel(now)}中）"
            )
            val updated = _records.value.toMutableMap().apply { put(key, refreshed) }
            _records.value = updated
            persist(updated)
            return refreshed
        }

        val prevStage = prev?.quarantineStage ?: 0
        // Cycle: 0 -> 1 (3h) -> 2 (1d) -> 3 (3h) -> 4 (7d) -> 5 (15d) -> 1 (3h, Day 16+ restart)
        val nextStage = when (prevStage) {
            1 -> 2
            2 -> 3
            3 -> 4
            4 -> 5
            5 -> 1
            else -> 1
        }
        val lockDurationMs = durationForStage(nextStage)
        val cooldownUntil = now + lockDurationMs
        val nextInLongCycle = nextStage >= 4
        val sameDay = prev != null && prev.dailySlotDate == today
        val nextSlots = if (sameDay) prev.dailySlotFailures + 1 else 1
        val nextFailedDays = when {
            nextStage == 1 -> 1
            !sameDay -> (prev?.failedDays ?: 0).coerceAtLeast(1) + 1
            else -> (prev?.failedDays ?: 1).coerceAtLeast(1)
        }
        val stageNote = when (nextStage) {
            1 -> "已禁闭3小时，3小时后自动恢复候选"
            2 -> "第4小时起仍无响应，已禁闭1天"
            3 -> "次日重试仍无响应，已禁闭3小时"
            4 -> "仍无响应，已禁闭7天（期间不再调用）"
            5 -> "满7天仍不可用，已禁闭15天（第16天重新循环）"
            else -> "已进入冷却"
        }
        val summaryError = "${errorMessage.take(100)}（$stageNote）"

        val record = ModelHealthRecord(
            key = key,
            providerId = providerId,
            model = model,
            failureCount = nextFailures,
            lastFailureAt = now,
            cooldownUntil = cooldownUntil,
            lastCooldownDurationMs = lockDurationMs,
            lastError = summaryError,
            lastProbeAt = prev?.lastProbeAt ?: 0L,
            firstFailureAt = firstFail,
            permanentlyDisabled = false,
            dailySlotDate = today,
            dailySlotFailures = nextSlots,
            lastDailySlotAt = now,
            failedDays = nextFailedDays,
            inSevenDayCycle = nextInLongCycle,
            quarantineStage = nextStage
        )
        val updated = _records.value.toMutableMap().apply { put(key, record) }
        _records.value = updated
        persist(updated)
        return record
    }

    @Synchronized
    fun disableModel(
        providerId: String,
        model: String,
        reason: String = "用户手动禁用"
    ): ModelHealthRecord {
        val key = makeKey(providerId, model)
        val now = clock()
        val prev = _records.value[key]
        val record = ModelHealthRecord(
            key = key,
            providerId = providerId,
            model = model,
            failureCount = prev?.failureCount ?: 0,
            lastFailureAt = prev?.lastFailureAt ?: now,
            cooldownUntil = Long.MAX_VALUE,
            lastCooldownDurationMs = Long.MAX_VALUE,
            lastError = reason.take(160),
            lastProbeAt = prev?.lastProbeAt ?: 0L,
            firstFailureAt = prev?.firstFailureAt?.takeIf { it > 0L } ?: now,
            permanentlyDisabled = true
        )
        val updated = _records.value.toMutableMap().apply { put(key, record) }
        _records.value = updated
        persist(updated)
        return record
    }

    @Synchronized
    fun disableModels(
        targets: List<Pair<String, String>>,
        reason: String = "用户手动禁用"
    ): Int {
        if (targets.isEmpty()) return 0
        val now = clock()
        val updated = _records.value.toMutableMap()
        var changed = 0
        targets.distinctBy { makeKey(it.first, it.second) }.forEach { (providerId, model) ->
            val key = makeKey(providerId, model)
            val prev = updated[key]
            if (prev?.permanentlyDisabled != true) changed++
            updated[key] = ModelHealthRecord(
                key = key,
                providerId = providerId,
                model = model,
                failureCount = prev?.failureCount ?: 0,
                lastFailureAt = prev?.lastFailureAt ?: now,
                cooldownUntil = Long.MAX_VALUE,
                lastCooldownDurationMs = Long.MAX_VALUE,
                lastError = reason.take(160),
                lastProbeAt = prev?.lastProbeAt ?: 0L,
                firstFailureAt = prev?.firstFailureAt?.takeIf { it > 0L } ?: now,
                permanentlyDisabled = true
            )
        }
        _records.value = updated
        persist(updated)
        return changed
    }

    @Synchronized
    fun recordSuccess(providerId: String, model: String): Boolean {
        val key = makeKey(providerId, model)
        if (!_records.value.containsKey(key)) return false
        val updated = _records.value.toMutableMap().apply { remove(key) }
        _records.value = updated
        persist(updated)
        return true
    }

    @Synchronized
    fun markProbed(key: String) {
        val prev = _records.value[key] ?: return
        val updated = _records.value.toMutableMap().apply {
            put(key, prev.copy(lastProbeAt = clock()))
        }
        _records.value = updated
        persist(updated)
    }

    @Synchronized
    fun releaseModel(key: String) {
        if (!_records.value.containsKey(key)) return
        val updated = _records.value.toMutableMap().apply { remove(key) }
        _records.value = updated
        persist(updated)
    }

    @Synchronized
    fun releaseAllCooldowns(keepManualDisabled: Boolean = true) {
        val updated = if (keepManualDisabled) {
            _records.value.filterValues { it.permanentlyDisabled }
        } else {
            emptyMap()
        }
        _records.value = updated
        persist(updated)
    }

    @Synchronized
    fun releaseAll() {
        _records.value = emptyMap()
        persist(emptyMap())
    }

    @Synchronized
    fun removeProviderRecords(providerId: String) {
        val updated = _records.value.filterValues { it.providerId != providerId }
        if (updated.size != _records.value.size) {
            _records.value = updated
            persist(updated)
        }
    }

    fun getRecord(providerId: String, model: String): ModelHealthRecord? =
        _records.value[makeKey(providerId, model)]

    /**
     * Returns only models whose current lock (3h / 1d / 7d / 15d) has fully expired.
     * Manually disabled models are NEVER returned for auto-recheck.
     */
    fun getModelsDueForRecheck(
        recheckIntervalMs: Long,
        nowMs: Long = clock(),
        maxBatch: Int = 8
    ): List<ModelHealthRecord> {
        return _records.value.values
            .filterNot { it.permanentlyDisabled }
            .filter { it.cooldownUntil <= nowMs }
            .sortedWith(compareBy<ModelHealthRecord> { it.lastProbeAt }.thenBy { it.cooldownUntil })
            .take(maxBatch)
    }

    private fun loadFromPersistence(): Map<String, ModelHealthRecord> {
        val raw = persistence.loadJson() ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            buildMap {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val rec = ModelHealthRecord.fromJson(obj) ?: continue
                    put(rec.key, rec)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun persist(map: Map<String, ModelHealthRecord>) {
        val arr = JSONArray()
        map.values.forEach { arr.put(it.toJson()) }
        persistence.saveJson(arr.toString())
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60 * MINUTE_MS
        const val THREE_HOURS_MS = 3 * HOUR_MS
        const val MIN_SLOT_GAP_MS = THREE_HOURS_MS
        const val SIX_HOURS_MS = 6 * HOUR_MS
        const val DAY_MS = 24 * HOUR_MS
        const val SEVEN_DAYS_MS = 7 * DAY_MS
        const val FIFTEEN_DAYS_MS = 15 * DAY_MS
        const val QUARANTINE_FAILURE_THRESHOLD = 5
        const val SEVEN_DAY_QUARANTINE_DAYS = 7
        const val MAX_DAILY_SPACED_FAILURES = 2

        fun durationForStage(stage: Int): Long = when (stage) {
            1 -> THREE_HOURS_MS
            2 -> DAY_MS
            3 -> THREE_HOURS_MS
            4 -> SEVEN_DAYS_MS
            5 -> FIFTEEN_DAYS_MS
            else -> THREE_HOURS_MS
        }

        fun makeKey(providerId: String, model: String): String = "$providerId::${model.trim()}"

        fun formatLocalDate(timeMs: Long): String {
            val cal = Calendar.getInstance().apply { timeInMillis = timeMs }
            return String.format(
                Locale.US,
                "%04d-%02d-%02d",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        fun nextLocalMidnightMs(timeMs: Long): Long {
            val cal = Calendar.getInstance().apply {
                timeInMillis = timeMs
                add(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 5)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }

        fun computeCooldownDurationMs(failureCount: Int, isNotFound404: Boolean): Long {
            val stage = when (failureCount) {
                1 -> 1
                2 -> 2
                3 -> 3
                4 -> 4
                else -> 5
            }
            return durationForStage(stage)
        }

        fun isNotFoundError(errorMessage: String): Boolean {
            val m = errorMessage.lowercase()
            return m.contains("404") || m.contains("不存在") || m.contains("model_not_found") || m.contains("not found") ||
                (m.contains("400") && (
                    m.contains("model id") || m.contains("invalid model") || m.contains("unknown model") ||
                        m.contains("model not") || m.contains("does not exist") || m.contains("not supported") ||
                        m.contains("not available") || m.contains("not a valid model") || m.contains("no such model")
                    ))
        }

        /**
         * Avoid blaming a specific model when the error is a user auth typo (e.g. 401 bad key).
         * 403 permission/region/tier restrictions and 400 invalid model-ID errors DO vary per model.
         */
        fun shouldRecordFailure(errorMessage: String): Boolean {
            val m = errorMessage.lowercase()
            if (m.contains("401") || m.contains("api key 无效") || m.contains("未授权") || m.contains("unauthorized")) {
                return false
            }
            return isNotFoundError(m) ||
                m.contains("402") || m.contains("payment required") || m.contains("credit") ||
                m.contains("403") || m.contains("forbidden") || m.contains("权限") || m.contains("受限") ||
                m.contains("429") ||
                m.contains("500") || m.contains("502") || m.contains("503") || m.contains("504") ||
                m.contains("频繁") || m.contains("余额") || m.contains("额度") || m.contains("配额") ||
                m.contains("quota") || m.contains("rate limit") ||
                m.contains("overloaded") || m.contains("unavailable") ||
                m.contains("timeout") || m.contains("超时")
        }

        fun formatDurationCompact(ms: Long): String {
            if (ms == Long.MAX_VALUE || ms >= 3650L * DAY_MS) return "长期"
            if (ms <= 0L) return "已到期"
            val totalMinutes = (ms / MINUTE_MS).coerceAtLeast(1L)
            val days = totalMinutes / (60 * 24)
            val hours = (totalMinutes % (60 * 24)) / 60
            val minutes = totalMinutes % 60
            return when {
                days >= 1 && hours > 0 -> "${days}天${hours}时"
                days >= 1 -> "${days}天"
                hours >= 1 && minutes > 0 -> "${hours}时${minutes}分"
                hours >= 1 -> "${hours}小时"
                else -> "${minutes}分钟"
            }
        }

        fun createAndroid(context: Context): ModelHealthManager {
            val prefs = context.applicationContext.getSharedPreferences(
                "omnichat_model_health",
                Context.MODE_PRIVATE
            )
            return ModelHealthManager(
                persistence = object : HealthPersistence {
                    override fun loadJson(): String? = prefs.getString("records_json", null)
                    override fun saveJson(json: String) {
                        prefs.edit().putString("records_json", json).apply()
                    }
                }
            )
        }
    }
}
