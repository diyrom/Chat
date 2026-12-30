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
    fun followsExactThreeHourOneDaySevenDayFifteenDayCycleAndResetsOnDaySixteen() {
        var now = localTimeMs(2026, Calendar.DECEMBER, 1, 9, 0)
        val store = InMemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        // Stage 1: first failure/timeout -> locked for 3 hours
        val r1 = mgr.recordFailure("p1", "gpt-4o-mini", "响应超时 (15s)")!!
        assertEquals(1, r1.quarantineStage)
        assertEquals(ModelHealthStatus.COOLDOWN, r1.status(now))
        assertEquals("禁闭3小时", r1.stageLabel(now))
        assertEquals(ModelHealthManager.THREE_HOURS_MS, r1.lastCooldownDurationMs)
        assertTrue(mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now).isEmpty())

        // Failure inside the active 3h window must NOT escalate early
        now += 30 * ModelHealthManager.MINUTE_MS
        val still1 = mgr.recordFailure("p1", "gpt-4o-mini", "429 rate limit")!!
        assertEquals(1, still1.quarantineStage)
        assertEquals(ModelHealthStatus.COOLDOWN, still1.status(now))

        // Stage 2: 4th hour onward -> still fails -> locked for 1 day (24h)
        now += 3 * ModelHealthManager.HOUR_MS
        val r2 = mgr.recordFailure("p1", "gpt-4o-mini", "429 rate limit")!!
        assertEquals(2, r2.quarantineStage)
        assertEquals(ModelHealthStatus.DAILY_PAUSED, r2.status(now))
        assertEquals("禁闭1天", r2.stageLabel(now))
        assertEquals(ModelHealthManager.DAY_MS, r2.lastCooldownDurationMs)
        assertTrue(mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now + 12 * ModelHealthManager.HOUR_MS).isEmpty())

        // Stage 3: next day retry -> still fails -> locked for 3 hours
        now += ModelHealthManager.DAY_MS + ModelHealthManager.MINUTE_MS
        val r3 = mgr.recordFailure("p1", "gpt-4o-mini", "503 unavailable")!!
        assertEquals(3, r3.quarantineStage)
        assertEquals(ModelHealthStatus.COOLDOWN, r3.status(now))
        assertEquals("禁闭3小时", r3.stageLabel(now))
        assertEquals(ModelHealthManager.THREE_HOURS_MS, r3.lastCooldownDurationMs)

        // Stage 4: Day 2, 4th hour onward -> still fails -> locked for 7 full days
        now += ModelHealthManager.THREE_HOURS_MS + ModelHealthManager.MINUTE_MS
        val r4 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(4, r4.quarantineStage)
        assertEquals(ModelHealthStatus.QUARANTINED, r4.status(now))
        assertEquals("禁闭7天", r4.stageLabel(now))
        assertEquals(ModelHealthManager.SEVEN_DAYS_MS, r4.lastCooldownDurationMs)
        assertTrue(mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now + 6 * ModelHealthManager.DAY_MS).isEmpty())

        // Stage 5: after 7 full days -> still fails -> locked for 15 full days
        now += ModelHealthManager.SEVEN_DAYS_MS + ModelHealthManager.MINUTE_MS
        val r5 = mgr.recordFailure("p1", "gpt-4o-mini", "404 model not found")!!
        assertEquals(5, r5.quarantineStage)
        assertEquals(ModelHealthStatus.QUARANTINED, r5.status(now))
        assertEquals("禁闭15天", r5.stageLabel(now))
        assertEquals(ModelHealthManager.FIFTEEN_DAYS_MS, r5.lastCooldownDurationMs)
        assertTrue(mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now + 14 * ModelHealthManager.DAY_MS).isEmpty())

        // Day 16+ after 15-day lock expires: persistence reload still remembers, failure restarts at Stage 1 (3h)
        now += ModelHealthManager.FIFTEEN_DAYS_MS + ModelHealthManager.MINUTE_MS
        val reloaded = ModelHealthManager(store, clock = { now })
        assertEquals(ModelHealthStatus.DUE_RECHECK, reloaded.getRecord("p1", "gpt-4o-mini")?.status(now))
        val restart = reloaded.recordFailure("p1", "gpt-4o-mini", "timeout")!!
        assertEquals(1, restart.quarantineStage)
        assertEquals("禁闭3小时", restart.stageLabel(now))
        assertEquals(ModelHealthManager.THREE_HOURS_MS, restart.lastCooldownDurationMs)

        // Any success clears the record completely
        assertTrue(reloaded.recordSuccess("p1", "gpt-4o-mini"))
        assertNull(reloaded.getRecord("p1", "gpt-4o-mini"))
    }

    @Test
    fun notFound404UsesUnifiedCycleAndIgnoresBadApiKey() {
        val now = localTimeMs(2026, Calendar.DECEMBER, 28, 10, 0)
        val mgr = ModelHealthManager(InMemoryPersistence(), clock = { now })

        // 401 bad API key should NOT freeze the model
        assertNull(mgr.recordFailure("p1", "gemini-2.5-flash", "API Key 无效或未授权 (401)"))

        // 403 model/region forbidden SHOULD freeze the model for 3 hours
        val forbidden = mgr.recordFailure("p1", "restricted-model", "无权限访问 (403)")
        assertNotNull(forbidden)
        assertEquals(ModelHealthStatus.COOLDOWN, forbidden!!.status(now))
        assertEquals(ModelHealthManager.THREE_HOURS_MS, forbidden.lastCooldownDurationMs)

        // 404 follows the exact same 3-hour first-stage lock
        val notFound = mgr.recordFailure("p1", "bad-model", "模型不存在 (404)")!!
        assertFalse(notFound.permanentlyDisabled)
        assertEquals(ModelHealthStatus.COOLDOWN, notFound.status(now))
        assertEquals(ModelHealthManager.THREE_HOURS_MS, notFound.lastCooldownDurationMs)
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
