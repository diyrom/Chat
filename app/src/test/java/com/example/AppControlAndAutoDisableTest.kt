package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.routing.AppCommand
import com.example.routing.AppControlAgent
import com.example.routing.AutoModelRouter
import com.example.routing.HealthPersistence
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthStatus
import com.example.routing.RouteTaskType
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

    @Test
    fun autoDisablesAfterTenFailuresAndSkipsAutoRecheckAndRouter() {
        var now = 1_000_000_000L
        val store = MemoryPersistence()
        val mgr = ModelHealthManager(store, clock = { now })

        repeat(9) {
            now += 60_000L
            val rec = mgr.recordFailure("p1", "gemini-2.0-flash", "模型不存在 (404)")!!
            assertFalse("Should not auto-disable on attempt ${it + 1}", rec.permanentlyDisabled)
        }
        now += 60_000L
        val tenth = mgr.recordFailure("p1", "gemini-2.0-flash", "模型不存在 (404)")!!
        assertTrue(tenth.permanentlyDisabled)
        assertEquals(ModelHealthStatus.DISABLED, tenth.status(now))

        // Survives reload from persistence
        val reloaded = ModelHealthManager(store, clock = { now + 365 * ModelHealthManager.DAY_MS })
        val loadedRec = reloaded.getRecord("p1", "gemini-2.0-flash")!!
        assertEquals(ModelHealthStatus.DISABLED, loadedRec.status(now + 365 * ModelHealthManager.DAY_MS))
        assertTrue(reloaded.getModelsDueForRecheck(ModelHealthManager.DAY_MS).isEmpty())

        // Excluded from AutoModelRouter permanently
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
    }

    @Test
    fun autoDisablesAfterFiveFailuresSpanningThreeDays() {
        var now = 1_000_000_000L
        val mgr = ModelHealthManager(MemoryPersistence(), clock = { now })

        repeat(4) {
            mgr.recordFailure("p1", "old-model", "服务商服务器异常 (503)")
            now += ModelHealthManager.HOUR_MS
        }
        // Jump past 3 days since first failure
        now += 3 * ModelHealthManager.DAY_MS
        val fifth = mgr.recordFailure("p1", "old-model", "服务商服务器异常 (503)")!!
        assertTrue(fifth.permanentlyDisabled)
        assertEquals(ModelHealthStatus.DISABLED, fifth.status(now))

        // Releasing restores it cleanly
        mgr.releaseModel(fifth.key)
        assertNull(mgr.getRecord("p1", "old-model"))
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
}
