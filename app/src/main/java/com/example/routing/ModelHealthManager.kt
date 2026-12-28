package com.example.routing

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ModelHealthStatus(val label: String) {
    HEALTHY("正常"),
    COOLDOWN("冷冻中"),
    QUARANTINED("小黑屋"),
    DUE_RECHECK("待复检"),
    DISABLED("已永久禁用")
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
    val permanentlyDisabled: Boolean = false
) {
    fun status(nowMs: Long = System.currentTimeMillis()): ModelHealthStatus {
        if (permanentlyDisabled) return ModelHealthStatus.DISABLED
        if (failureCount <= 0) return ModelHealthStatus.HEALTHY
        if (cooldownUntil <= nowMs) return ModelHealthStatus.DUE_RECHECK
        return if (failureCount >= ModelHealthManager.QUARANTINE_FAILURE_THRESHOLD ||
            lastCooldownDurationMs >= ModelHealthManager.SEVEN_DAYS_MS
        ) {
            ModelHealthStatus.QUARANTINED
        } else {
            ModelHealthStatus.COOLDOWN
        }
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
    }

    companion object {
        fun fromJson(obj: JSONObject): ModelHealthRecord? {
            val providerId = obj.optString("providerId")
            val model = obj.optString("model")
            if (providerId.isBlank() || model.isBlank()) return null
            val key = obj.optString("key").ifBlank { ModelHealthManager.makeKey(providerId, model) }
            val lastFail = obj.optLong("lastFailureAt", 0L)
            return ModelHealthRecord(
                key = key,
                providerId = providerId,
                model = model,
                failureCount = obj.optInt("failureCount", 0),
                lastFailureAt = lastFail,
                cooldownUntil = obj.optLong("cooldownUntil", 0L),
                lastCooldownDurationMs = obj.optLong("lastCooldownDurationMs", 0L),
                lastError = obj.optString("lastError"),
                lastProbeAt = obj.optLong("lastProbeAt", 0L),
                firstFailureAt = obj.optLong("firstFailureAt", lastFail),
                permanentlyDisabled = obj.optBoolean("permanentlyDisabled", false)
            )
        }
    }
}

interface HealthPersistence {
    fun loadJson(): String?
    fun saveJson(json: String)
}

/**
 * Persistent escalating cooldown, quarantine ("小黑屋"), and permanent disable circuit breaker.
 *
 * Ladder for standard failures (429 / 5xx / timeout / quota):
 *   1st: 5 min -> 2nd: 30 min -> 3rd: 2 h -> 4th: 1 day -> 5-6th: 7 days (小黑屋)
 *   -> 7-9th: 30 days -> 10+ (or 5+ spanning 3+ days): permanently disabled
 *
 * Accelerated ladder for repeated 404 (model deleted / unavailable):
 *   1st: 30 min -> 2nd: 6 h -> 3rd: 7 days (小黑屋) -> 4th: 30 days -> 5+ (or 3+ days): permanently disabled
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
        if (prev?.permanentlyDisabled == true) {
            return prev
        }
        val firstFail = prev?.firstFailureAt?.takeIf { it > 0L } ?: now
        val nextFailures = (prev?.failureCount ?: 0) + 1
        val is404 = isNotFoundError(errorMessage)
        val failingSpanMs = (now - firstFail).coerceAtLeast(0L)
        val shouldAutoDisable = nextFailures >= AUTO_DISABLE_FAILURE_THRESHOLD ||
            (nextFailures >= QUARANTINE_FAILURE_THRESHOLD && failingSpanMs >= AUTO_DISABLE_SPAN_MS)
        val durationMs = if (shouldAutoDisable) Long.MAX_VALUE else computeCooldownDurationMs(nextFailures, is404)
        val finalError = if (shouldAutoDisable) {
            "${errorMessage.take(120)}（已自动永久禁用）"
        } else {
            errorMessage.take(160)
        }
        val record = ModelHealthRecord(
            key = key,
            providerId = providerId,
            model = model,
            failureCount = nextFailures,
            lastFailureAt = now,
            cooldownUntil = if (shouldAutoDisable) Long.MAX_VALUE else now + durationMs,
            lastCooldownDurationMs = durationMs,
            lastError = finalError,
            lastProbeAt = prev?.lastProbeAt ?: 0L,
            firstFailureAt = firstFail,
            permanentlyDisabled = shouldAutoDisable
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
        reason: String = "用户指令永久禁用"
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
        reason: String = "用户指令永久禁用"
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
     * Returns models whose cooldown timer has expired and should be automatically probed.
     * Permanently disabled models are never auto-rechecked until the user restores them.
     */
    fun getModelsDueForRecheck(
        recheckIntervalMs: Long,
        nowMs: Long = clock(),
        maxBatch: Int = 8
    ): List<ModelHealthRecord> {
        return _records.value.values
            .filterNot { it.permanentlyDisabled }
            .filter { rec ->
                val expired = rec.cooldownUntil <= nowMs
                val periodicDue = recheckIntervalMs < Long.MAX_VALUE &&
                    rec.status(nowMs) == ModelHealthStatus.QUARANTINED &&
                    (nowMs - maxOf(rec.lastProbeAt, rec.lastFailureAt)) >= recheckIntervalMs
                expired || periodicDue
            }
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
        const val DAY_MS = 24 * HOUR_MS
        const val THREE_DAYS_MS = 3 * DAY_MS
        const val SEVEN_DAYS_MS = 7 * DAY_MS
        const val THIRTY_DAYS_MS = 30 * DAY_MS
        const val SIXTY_DAYS_MS = 60 * DAY_MS
        const val QUARANTINE_FAILURE_THRESHOLD = 5
        const val AUTO_DISABLE_FAILURE_THRESHOLD = 10
        const val AUTO_DISABLE_SPAN_MS = THREE_DAYS_MS

        fun makeKey(providerId: String, model: String): String = "$providerId::${model.trim()}"

        fun computeCooldownDurationMs(failureCount: Int, isNotFound404: Boolean): Long {
            if (isNotFound404) {
                return when {
                    failureCount <= 1 -> 30 * MINUTE_MS
                    failureCount == 2 -> 6 * HOUR_MS
                    failureCount == 3 -> SEVEN_DAYS_MS
                    failureCount == 4 -> THIRTY_DAYS_MS
                    else -> SIXTY_DAYS_MS
                }
            }
            return when {
                failureCount <= 1 -> 5 * MINUTE_MS
                failureCount == 2 -> 30 * MINUTE_MS
                failureCount == 3 -> 2 * HOUR_MS
                failureCount == 4 -> DAY_MS
                failureCount in 5..6 -> SEVEN_DAYS_MS
                failureCount in 7..9 -> THIRTY_DAYS_MS
                else -> SIXTY_DAYS_MS
            }
        }

        fun isNotFoundError(errorMessage: String): Boolean {
            val m = errorMessage.lowercase()
            return m.contains("404") || m.contains("不存在") || m.contains("model_not_found") || m.contains("not found")
        }

        /**
         * Avoid blaming a specific model when the error is a user auth typo (e.g. 401 bad key).
         * 403 permission/region/tier restrictions DO vary per model and are eligible for cooldown.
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
