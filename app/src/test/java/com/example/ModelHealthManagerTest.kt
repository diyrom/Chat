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

    @Test
    fun escalatingCooldownLadderEntersQuarantineAndExtendsToSixtyDays() {
        var now = 1_000_000L
        val store = InMemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        // 1st 429 -> 5 min COOLDOWN
        val r1 = mgr.recordFailure("p1", "gpt-4o-mini", "请求过于频繁或余额不足 (429)")!!
        assertEquals(ModelHealthStatus.COOLDOWN, r1.status(now))
        assertEquals(5 * ModelHealthManager.MINUTE_MS, r1.lastCooldownDurationMs)

        // 2nd -> 30 min
        val r2 = mgr.recordFailure("p1", "gpt-4o-mini", "429 rate limit")!!
        assertEquals(30 * ModelHealthManager.MINUTE_MS, r2.lastCooldownDurationMs)

        // 3rd -> 2 h
        val r3 = mgr.recordFailure("p1", "gpt-4o-mini", "503 unavailable")!!
        assertEquals(2 * ModelHealthManager.HOUR_MS, r3.lastCooldownDurationMs)

        // 4th -> 1 day
        val r4 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(ModelHealthManager.DAY_MS, r4.lastCooldownDurationMs)
        assertEquals(ModelHealthStatus.COOLDOWN, r4.status(now))

        // 5th -> 7 days (小黑屋!)
        val r5 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(ModelHealthManager.SEVEN_DAYS_MS, r5.lastCooldownDurationMs)
        assertEquals(ModelHealthStatus.QUARANTINED, r5.status(now))

        // 6th -> 7 days, 7th -> 30 days, 10th -> permanently DISABLED
        mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")
        val r7 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertEquals(ModelHealthManager.THIRTY_DAYS_MS, r7.lastCooldownDurationMs)
        mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")
        mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")
        val r10 = mgr.recordFailure("p1", "gpt-4o-mini", "429 quota")!!
        assertTrue(r10.permanentlyDisabled)
        assertEquals(ModelHealthStatus.DISABLED, r10.status(now))

        // Verify persistence reloads exact record
        val reloaded = ModelHealthManager(store, clock = { now })
        assertEquals(10, reloaded.getRecord("p1", "gpt-4o-mini")?.failureCount)

        // Even after a year, DISABLED stays disabled and is skipped by auto-recheck
        now += 365 * ModelHealthManager.DAY_MS
        assertEquals(ModelHealthStatus.DISABLED, reloaded.getRecord("p1", "gpt-4o-mini")?.status(now))
        assertTrue(reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS, now).isEmpty())

        // Success or manual release restores immediately
        assertTrue(reloaded.recordSuccess("p1", "gpt-4o-mini"))
        assertNull(reloaded.getRecord("p1", "gpt-4o-mini"))
    }

    @Test
    fun notFound404FastTracksModelIntoQuarantineAndIgnoresBadApiKey() {
        val now = 5_000_000L
        val mgr = ModelHealthManager(InMemoryPersistence(), clock = { now })

        // 401 bad API key should NOT freeze the model
        assertNull(mgr.recordFailure("p1", "gemini-2.5-flash", "API Key 无效或未授权 (401)"))

        // 403 model/region forbidden SHOULD freeze the model so auto-route skips it
        val forbidden = mgr.recordFailure("p1", "restricted-model", "无权限访问 (403)")
        assertNotNull(forbidden)
        assertEquals(ModelHealthStatus.COOLDOWN, forbidden!!.status(now))

        // 404 ladder: 30m -> 6h -> 7d (小黑屋)
        assertEquals(30 * ModelHealthManager.MINUTE_MS, mgr.recordFailure("p1", "bad-model", "模型不存在 (404)")!!.lastCooldownDurationMs)
        assertEquals(6 * ModelHealthManager.HOUR_MS, mgr.recordFailure("p1", "bad-model", "404")!!.lastCooldownDurationMs)
        val q = mgr.recordFailure("p1", "bad-model", "404")!!
        assertEquals(ModelHealthStatus.QUARANTINED, q.status(now))
        assertEquals(ModelHealthManager.SEVEN_DAYS_MS, q.lastCooldownDurationMs)
    }

    @Test
    fun autoRouterSkipsModelsInCooldownAndQuarantine() {
        val now = 10_000_000L
        val mgr = ModelHealthManager(InMemoryPersistence(), clock = { now })
        val provider = ProviderConfig(
            id = "p1",
            name = "Relay",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            apiKey = "sk-test",
            defaultModel = "gemini-2.5-flash",
            availableModels = listOf("gemini-2.5-flash", "deepseek-chat")
        )

        // Freeze gemini-2.5-flash
        mgr.recordFailure("p1", "gemini-2.5-flash", "429")
        assertNotNull(mgr.getRecord("p1", "gemini-2.5-flash"))

        val ranked = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = listOf(provider),
            healthRecords = mgr.records.value,
            nowMs = now
        )
        assertEquals(1, ranked.size)
        assertEquals("deepseek-chat", ranked.first().model)
        assertFalse(ranked.any { it.model == "gemini-2.5-flash" })
    }
}
