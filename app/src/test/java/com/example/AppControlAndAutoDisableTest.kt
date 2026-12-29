package com.example

import com.example.call.LiveCallController
import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.routing.AppCommand
import com.example.routing.AppControlAgent
import com.example.routing.AutoModelRouter
import com.example.routing.HealthPersistence
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthStatus
import com.example.routing.RouteTaskType
import com.example.speech.SttMode
import com.example.tts.TtsEngineType
import com.example.ui.theme.ThemeMode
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
class AppControlAndAutoDisableTest {

    private class MemoryPersistence : HealthPersistence {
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
    fun automaticFailuresNeverPermanentlyDisableAndAlwaysRetestNextDay() {
        var now = localTimeMs(2026, Calendar.DECEMBER, 28, 8, 0)
        val store = MemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        // Even 12 failures across multiple days NEVER set permanentlyDisabled = true
        repeat(4) { dayOffset ->
            listOf(9, 12, 15).forEach { hour ->
                now = localTimeMs(2026, Calendar.DECEMBER, 28 + dayOffset, hour, 0)
                val rec = mgr.recordFailure("p1", "gemini-2.0-flash", "模型不存在 (404)")!!
                assertFalse("Automatic failure must never permanently disable", rec.permanentlyDisabled)
            }
            assertEquals(ModelHealthStatus.DAILY_PAUSED, mgr.getRecord("p1", "gemini-2.0-flash")?.status(now))
        }

        assertEquals(12, mgr.getRecord("p1", "gemini-2.0-flash")?.failureCount)

        // Next day re-enables for spaced retest automatically
        val nextDay = localTimeMs(2026, Calendar.DECEMBER, 32, 9, 0)
        val reloaded = ModelHealthManager(store, clock = { nextDay })
        assertEquals(ModelHealthStatus.DUE_RECHECK, reloaded.getRecord("p1", "gemini-2.0-flash")?.status(nextDay))
        assertEquals(1, reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS, nextDay).size)
    }

    @Test
    fun sevenDayQuarantineLocksWithoutDailyProbingAndRelocksAfterDayEightFailure() {
        var now = localTimeMs(2026, Calendar.DECEMBER, 1, 8, 0)
        val store = MemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        // Fail 3 spaced times per day across 6 distinct days: pauses daily, NOT 7-day locked yet
        repeat(6) { dayOffset ->
            listOf(9, 12, 15).forEach { hour ->
                now = localTimeMs(2026, Calendar.DECEMBER, 1 + dayOffset, hour, 0)
                mgr.recordFailure("p1", "legacy-model", "模型不存在 (404)")
            }
            assertEquals(ModelHealthStatus.DAILY_PAUSED, mgr.getRecord("p1", "legacy-model")?.status(now))
            assertFalse(mgr.getRecord("p1", "legacy-model")!!.inSevenDayCycle)
        }

        // Day 7: 3rd spaced failure locks model straight into 7-day quarantine
        listOf(9, 12, 15).forEach { hour ->
            now = localTimeMs(2026, Calendar.DECEMBER, 7, hour, 0)
            mgr.recordFailure("p1", "legacy-model", "模型不存在 (404)")
        }
        val locked = mgr.getRecord("p1", "legacy-model")!!
        assertTrue(locked.inSevenDayCycle)
        assertFalse(locked.permanentlyDisabled)
        assertEquals(7, locked.failedDays)
        assertEquals(ModelHealthStatus.QUARANTINED, locked.status(now))
        assertEquals(ModelHealthManager.SEVEN_DAYS_MS, locked.remainingMs(now))

        // During Days 1..6 of the quarantine, it MUST stay asleep and NEVER be returned for daily recheck
        listOf(1L, 2L, 4L, 6L).forEach { day ->
            val during = now + day * ModelHealthManager.DAY_MS
            val reloaded = ModelHealthManager(store, clock = { during })
            assertEquals(ModelHealthStatus.QUARANTINED, reloaded.getRecord("p1", "legacy-model")?.status(during))
            assertTrue(reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS, during).isEmpty())
        }

        // Day 8 (after full 7 days expire): wakes up for spaced retest
        val day8Start = now + ModelHealthManager.SEVEN_DAYS_MS + ModelHealthManager.MINUTE_MS
        val day8Mgr = ModelHealthManager(store, clock = { day8Start })
        assertEquals(ModelHealthStatus.DUE_RECHECK, day8Mgr.getRecord("p1", "legacy-model")?.status(day8Start))
        assertEquals(1, day8Mgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, day8Start).size)

        // Failing 3 spaced slots on Day 8 re-locks it for another 7 full days
        var retestTime = day8Start
        val cycleMgr = ModelHealthManager(store, clock = { retestTime })
        repeat(3) { idx ->
            retestTime = day8Start + idx * (3L * ModelHealthManager.HOUR_MS)
            cycleMgr.recordFailure("p1", "legacy-model", "模型不存在 (404)")
        }
        val relocked = cycleMgr.getRecord("p1", "legacy-model")!!
        assertTrue(relocked.inSevenDayCycle)
        assertEquals(ModelHealthStatus.QUARANTINED, relocked.status(retestTime))
        assertEquals(ModelHealthManager.SEVEN_DAYS_MS, relocked.remainingMs(retestTime))
        assertTrue(cycleMgr.getModelsDueForRecheck(ModelHealthManager.DAY_MS, retestTime + ModelHealthManager.DAY_MS).isEmpty())

        // A later real success clears the entire quarantine record
        assertTrue(cycleMgr.recordSuccess("p1", "legacy-model"))
        assertNull(cycleMgr.getRecord("p1", "legacy-model"))
    }

    @Test
    fun manualDisablePermanentlyExcludesModelFromRouterAndAutoRecheck() {
        val now = localTimeMs(2026, Calendar.DECEMBER, 28, 10, 0)
        val store = MemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        mgr.disableModel("p1", "gemini-2.0-flash", "用户手动禁用")
        val reloaded = ModelHealthManager(store, clock = { now + 365 * ModelHealthManager.DAY_MS })
        val loadedRec = reloaded.getRecord("p1", "gemini-2.0-flash")!!
        assertTrue(loadedRec.permanentlyDisabled)
        assertEquals(ModelHealthStatus.DISABLED, loadedRec.status(now + 365 * ModelHealthManager.DAY_MS))
        assertTrue(reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS).isEmpty())

        val provider = ProviderConfig(
            id = "p1",
            name = "Gemini",
            protocol = ApiProtocol.GEMINI_NATIVE,
            baseUrl = "https://generativelanguage.googleapis.com",
            apiKey = "test-key",
            defaultModel = "gemini-2.0-flash",
            availableModels = listOf("gemini-2.0-flash", "gemini-3.1-pro-preview")
        )
        val ranked = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = listOf(provider),
            healthRecords = reloaded.records.value,
            nowMs = now + 365 * ModelHealthManager.DAY_MS
        )
        assertFalse(ranked.any { it.model == "gemini-2.0-flash" })
        assertTrue(ranked.any { it.model == "gemini-3.1-pro-preview" })

        reloaded.releaseModel(loadedRec.key)
        assertNull(reloaded.getRecord("p1", "gemini-2.0-flash"))
    }

    @Test
    fun liveCallFiltersQuietRoomSingleCharHallucinations() {
        assertTrue(LiveCallController.isLikelyNoiseHallucination("啊", 400L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("是。", 500L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("嘘！", 1200L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("嗯", 350L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("shh", 600L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("  ", 1000L))

        assertFalse(LiveCallController.isLikelyNoiseHallucination("你好", 500L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("今天天气怎么样", 1400L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("我桌子上摆了些什么东西啊", 1800L))
    }

    @Test
    fun parsesModelVersionDisableRestoreAndPreferenceCommands() {
        assertEquals(
            AppCommand.DisableBelowVersion("gemini", 3.0),
            AppControlAgent.detectCommand("把 gemini 3.0 以下的模型全部禁用")
        )
        assertEquals(
            AppCommand.DisableBelowVersion("gemini", 3.0),
            AppControlAgent.detectCommand("将gemini-3以下模型关小黑屋")
        )
        assertEquals(
            AppCommand.DisableBelowVersion("gemini", 2.5),
            AppControlAgent.detectCommand("屏蔽低于2.5的gemini模型")
        )

        // Version extraction accuracy
        assertEquals(1.5, AppControlAgent.extractModelVersion("gemini-1.5-pro", "gemini")!!, 0.001)
        assertEquals(2.0, AppControlAgent.extractModelVersion("gemini-2.0-flash", "gemini")!!, 0.001)
        assertEquals(2.5, AppControlAgent.extractModelVersion("models/gemini-2.5-flash", "gemini")!!, 0.001)
        assertEquals(3.0, AppControlAgent.extractModelVersion("gemini-3-flash-preview", "gemini")!!, 0.001)
        assertEquals(3.1, AppControlAgent.extractModelVersion("gemini-3.1-pro-preview", "gemini")!!, 0.001)
        assertNull(AppControlAgent.extractModelVersion("deepseek-chat", "gemini"))

        assertEquals(
            AppCommand.DisableModelsByQuery("gemini-2.0-flash"),
            AppControlAgent.detectCommand("以后不要用 gemini-2.0-flash")
        )
        assertEquals(
            AppCommand.EnableAllModels,
            AppControlAgent.detectCommand("把小黑屋所有模型放出来")
        )
        assertEquals(
            AppCommand.EnableModelsByQuery("gemini"),
            AppControlAgent.detectCommand("恢复 gemini")
        )
        assertEquals(
            AppCommand.ShowDisabledModels,
            AppControlAgent.detectCommand("看看哪些模型被禁用了")
        )
        assertEquals(
            AppCommand.SetAutoRoute(true),
            AppControlAgent.detectCommand("打开万阳路由")
        )
        assertEquals(
            AppCommand.SetTtsAutoRead(false),
            AppControlAgent.detectCommand("关闭自动播报")
        )
        assertEquals(
            AppCommand.SetTheme(ThemeMode.LIGHT),
            AppControlAgent.detectCommand("切换浅色模式")
        )
        assertEquals(
            AppCommand.SetRecheckHours(72),
            AppControlAgent.detectCommand("把自动复检周期设为3天")
        )

        // Questions must never trigger settings commands
        assertNull(AppControlAgent.detectCommand("我这个Gemini App有没有可以自己控制自己的权限？"))
        assertNull(AppControlAgent.detectCommand("怎么把模型关小黑屋？"))
        assertNull(AppControlAgent.detectCommand("能不能帮我介绍一下 gemini 2.5"))
        assertNotNull(AppControlAgent.detectCommand("把万阳路由关掉"))
    }

    @Test
    fun parsesPoliteSpeechEngineAndPromptCommands() {
        assertEquals(
            AppCommand.SetTheme(ThemeMode.LIGHT),
            AppControlAgent.detectCommand("能不能帮我把浅色模式打开？")
        )
        assertEquals(
            AppCommand.SetTtsAutoRead(false),
            AppControlAgent.detectCommand("帮我关闭自动播报好吗")
        )
        assertEquals(
            AppCommand.SetTtsSpeechRate(0.85f),
            AppControlAgent.detectCommand("语速调慢一点")
        )
        assertEquals(
            AppCommand.SetTtsSpeechRate(1.2f),
            AppControlAgent.detectCommand("把语速设为1.2")
        )
        assertEquals(
            AppCommand.SetTtsPitch(0.9f),
            AppControlAgent.detectCommand("音调低一点")
        )
        assertEquals(
            AppCommand.SetTtsEngine(TtsEngineType.ANDROID_ENHANCED),
            AppControlAgent.detectCommand("切换本机语音播报")
        )
        assertEquals(
            AppCommand.SetSttMode(SttMode.SHERPA_LOCAL),
            AppControlAgent.detectCommand("语音识别切换到本地离线")
        )
        assertEquals(
            AppCommand.SetSttMode(SttMode.SYSTEM_NATIVE),
            AppControlAgent.detectCommand("语音识别切换到系统语音")
        )
        assertEquals(
            AppCommand.ShowSupportedCommands,
            AppControlAgent.detectCommand("你能控制哪些参数")
        )
        assertEquals(
            AppCommand.SetSystemPrompt("请用简洁中文回答"),
            AppControlAgent.detectCommand("把系统提示词改成：请用简洁中文回答")
        )
    }

    @Test
    fun rateLimit429NeverTriggersProviderWideBillingLockout() {
        assertFalse(AutoModelRouter.isBillingError("请求过于频繁或配额已满 (429)：You exceeded your current quota"))
        assertFalse(AutoModelRouter.isProviderWideError("请求过于频繁或配额已满 (429)：You exceeded your current quota"))
        assertFalse(AutoModelRouter.isBillingError("请求过于频繁或余额不足 (429)：You exceeded your current quota"))
        assertFalse(AutoModelRouter.isProviderWideError("请求过于频繁或余额不足 (429)：You exceeded your current quota"))
        assertTrue(AutoModelRouter.isBillingError("账户余额或免费推理额度不足 (402)"))
        assertTrue(AutoModelRouter.isProviderWideError("账户余额或免费推理额度不足 (402)"))
        assertTrue(AutoModelRouter.isProviderWideError("API Key 无效或未授权 (401)"))
        assertEquals("长期", ModelHealthManager.formatDurationCompact(Long.MAX_VALUE))
    }
}
