package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.routing.AutoModelRouter
import com.example.routing.HealthPersistence
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthStatus
import com.example.routing.RouteTaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelHealthManagerTest {

    private class InMemoryPersistence : HealthPersistence {
        var data: String? = null
        override fun loadJson(): String? = data
        override fun saveJson(json: String) {
            data = json
        }
    }

    private fun localTimeMs(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun rapidFailuresDoNotConsumeDailySlotsAndThreeSpacedFailuresPauseUntilTomorrow() {
        var now = localTimeMs(2026, Calendar.DECEMBER, 28, 9, 0)
        val store = InMemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        // Burst within 2 hours only consumes 1 daily slot while failureCount escalates
        val r1 = mgr.recordFailure("p1", "gpt-4o-mini", "请求过于频繁 (429)")!!
        assertEquals(ModelHealthStatus.COOLDOWN, r1.status(now))
        assertEquals(1, r1.effectiveDailySlots(now))
        assertEquals(1, r1.failureCount)
        assertFalse(r1.permanentlyDisabled)

        now += 15 * ModelHealthManager.MINUTE_MS // 09:15 (< 2h)
        val r2 = mgr.recordFailure("p1", "gpt-4o-mini", "429 rate limit")!!
        assertEquals(1, r2.effectiveDailySlots(now))
        assertEquals(2, r2.failureCount)
        assertEquals(30 * ModelHealthManager.MINUTE_MS, r2.lastCooldownDurationMs)

        now += 40 * ModelHealthManager.MINUTE_MS // 09:55 (< 2h)
        val r3 = mgr.recordFailure("p1", "gpt-4o-mini", "503 unavailable")!!
        assertEquals(1, r3.effectiveDailySlots(now))
        assertEquals(3, r3.failureCount)
        assertEquals(2 * ModelHealthManager.HOUR_MS, r3.lastCooldownDurationMs)

        // Slot 2 after >= 2h gap
        now = localTimeMs(2026, Calendar.DECEMBER, 28, 11, 30)
        val r4 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(2, r4.effectiveDailySlots(now))
        assertEquals(4, r4.failureCount)
        assertEquals(ModelHealthStatus.COOLDOWN, r4.status(now))

        // Slot 3 after >= 2h gap -> DAILY_PAUSED until tomorrow midnight (never permanently disabled)
        now = localTimeMs(2026, Calendar.DECEMBER, 28, 16, 0)
        val r5 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(3, r5.effectiveDailySlots(now))
        assertEquals(5, r5.failureCount)
        assertFalse(r5.permanentlyDisabled)
        assertEquals(ModelHealthStatus.DAILY_PAUSED, r5.status(now))
        assertTrue(mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now).isEmpty())

        // Next calendar day: daily slots reset to 0, cumulative failureCount preserved, model re-enters DUE_RECHECK
        val day2 = localTimeMs(2026, Calendar.DECEMBER, 29, 8, 0)
        val reloaded = ModelHealthManager(store, clock = { day2 })
        val recDay2 = reloaded.getRecord("p1", "gpt-4o-mini")!!
        assertEquals(5, recDay2.failureCount)
        assertEquals(0, recDay2.effectiveDailySlots(day2))
        assertEquals(ModelHealthStatus.DUE_RECHECK, recDay2.status(day2))
        assertEquals(1, reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS, day2).size)

        // Success clears all failure history
        assertTrue(reloaded.recordSuccess("p1", "gpt-4o-mini"))
        assertNull(reloaded.getRecord("p1", "gpt-4o-mini"))
    }

    @Test
    fun notFound404DoesNotPermanentlyDisableAndIgnoresBadApiKey() {
        val now = localTimeMs(2026, Calendar.DECEMBER, 28, 10, 0)
        val mgr = ModelHealthManager(InMemoryPersistence(), clock = { now })

        // 401 bad API key should NOT freeze the model
        assertNull(mgr.recordFailure("p1", "gemini-2.5-flash", "API Key 无效或未授权 (401)"))

        // 403 model/region forbidden SHOULD freeze the model so auto-route skips it
        val forbidden = mgr.recordFailure("p1", "restricted-model", "无权限访问 (403)")
        assertNotNull(forbidden)
        assertEquals(ModelHealthStatus.COOLDOWN, forbidden!!.status(now))

        // 404 ladder escalates cooldown durations but stays recoverable
        assertEquals(30 * ModelHealthManager.MINUTE_MS, mgr.recordFailure("p1", "bad-model", "模型不存在 (404)")!!.lastCooldownDurationMs)
        assertEquals(2 * ModelHealthManager.HOUR_MS, mgr.recordFailure("p1", "bad-model", "404")!!.lastCooldownDurationMs)
        val third = mgr.recordFailure("p1", "bad-model", "404")!!
        assertFalse(third.permanentlyDisabled)
        assertEquals(ModelHealthStatus.COOLDOWN, third.status(now))
        assertEquals(ModelHealthManager.SIX_HOURS_MS, third.lastCooldownDurationMs)
    }

    @Test
    fun autoRouterSkipsCooldownDailyPausedAndManuallyDisabledModels() {
        val now = localTimeMs(2026, Calendar.DECEMBER, 28, 12, 0)
        val mgr = ModelHealthManager(InMemoryPersistence(), clock = { now })
        val provider = ProviderConfig(
            id = "p1",
            name = "Relay",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            apiKey = "sk-test",
            defaultModel = "gemini-2.5-flash",
            availableModels = listOf("gemini-2.5-flash", "old-disabled-model", "deepseek-chat")
        )

        mgr.recordFailure("p1", "gemini-2.5-flash", "429")
        mgr.disableModel("p1", "old-disabled-model", "用户手动禁用")

        val ranked = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = listOf(provider),
            healthRecords = mgr.records.value,
            nowMs = now
        )
        assertEquals(1, ranked.size)
        assertEquals("deepseek-chat", ranked.first().model)
        assertFalse(ranked.any { it.model == "gemini-2.5-flash" })
        assertFalse(ranked.any { it.model == "old-disabled-model" })

        // releaseAllCooldowns preserves manual disables
        mgr.releaseAllCooldowns(keepManualDisabled = true)
        assertNull(mgr.getRecord("p1", "gemini-2.5-flash"))
        assertTrue(mgr.getRecord("p1", "old-disabled-model")?.permanentlyDisabled == true)
    }
}
