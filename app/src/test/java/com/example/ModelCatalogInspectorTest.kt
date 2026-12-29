package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.data.model.VideoProtocol
import com.example.routing.AppCommand
import com.example.routing.AppControlAgent
import com.example.routing.ModelCatalogInspector
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthRecord
import com.example.routing.ModelRoleCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogInspectorTest {

    private fun sampleProviders(): List<ProviderConfig> = listOf(
        ProviderConfig(
            id = "p1",
            name = "测试中转站",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            apiKey = "sk-secret-must-never-leak-123456",
            defaultModel = "gemini-2.5-pro",
            availableModels = listOf(
                "gemini-2.5-pro",
                "gemini-3.8-live",
                "deepseek-ai/DeepSeek-R1",
                "Qwen/Qwen2.5-Coder-32B-Instruct",
                "black-forest-labs/FLUX.1-dev",
                "Wan-AI/Wan2.1-T2V-14B",
                "BAAI/bge-m3",
                "gpt-4o-mini"
            ),
            videoProtocol = VideoProtocol.OPENAI_VIDEO,
            videoModel = "Wan-AI/Wan2.1-T2V-14B"
        )
    )

    @Test
    fun detectsInspectAndVideoCommandsWithoutHijackingVideoCreation() {
        val fullDetect = AppControlAgent.detectCommand(
            "检测一下所有模型，看哪个模型能够制作视频，哪个模型是做什么的，全部解析一遍给我"
        )
        assertTrue(fullDetect is AppCommand.InspectAllModels)
        fullDetect as AppCommand.InspectAllModels
        assertFalse(fullDetect.focusVideoOnly)
        assertTrue(fullDetect.refreshOnline)

        val videoOnly = AppControlAgent.detectCommand("帮我看看哪个模型能做视频")
        assertTrue(videoOnly is AppCommand.InspectAllModels)
        assertTrue((videoOnly as AppCommand.InspectAllModels).focusVideoOnly)

        val videoExists = AppControlAgent.detectCommand("我有没有能做视频的模型")
        assertTrue(videoExists is AppCommand.InspectAllModels)

        val listMy = AppControlAgent.detectCommand("看看我有哪些模型")
        assertTrue(listMy is AppCommand.InspectAllModels)

        // Real video creation must NOT be intercepted
        assertNull(AppControlAgent.detectCommand("帮我制作一个海边日落的视频"))
        // Disabled models query must stay ShowDisabledModels
        assertTrue(AppControlAgent.detectCommand("看看哪些模型被禁用了") is AppCommand.ShowDisabledModels)
    }

    @Test
    fun classifiesAllModelsAndNeverLeaksApiKey() {
        val providers = sampleProviders()
        val disabledKey = ModelHealthManager.makeKey("p1", "gpt-4o-mini")
        val records = mapOf(
            disabledKey to ModelHealthRecord(
                key = disabledKey,
                providerId = "p1",
                model = "gpt-4o-mini",
                failureCount = 1,
                lastFailureAt = 1000L,
                cooldownUntil = Long.MAX_VALUE,
                lastCooldownDurationMs = Long.MAX_VALUE,
                lastError = "手动禁用",
                permanentlyDisabled = true
            )
        )

        val inspected = ModelCatalogInspector.inspectAll(providers, records)
        val byId = inspected.associateBy { it.modelId }

        assertEquals(ModelRoleCategory.VIDEO_GEN, byId["Wan-AI/Wan2.1-T2V-14B"]?.primaryCategory)
        assertEquals(true, byId["Wan-AI/Wan2.1-T2V-14B"]?.isConfiguredVideoSlot)
        assertEquals(ModelRoleCategory.IMAGE_GEN, byId["black-forest-labs/FLUX.1-dev"]?.primaryCategory)
        assertEquals(ModelRoleCategory.AUDIO_LIVE, byId["gemini-3.8-live"]?.primaryCategory)
        assertEquals(ModelRoleCategory.EMBED_UTILITY, byId["BAAI/bge-m3"]?.primaryCategory)
        assertEquals(ModelRoleCategory.REASONING, byId["deepseek-ai/DeepSeek-R1"]?.primaryCategory)
        assertEquals(ModelRoleCategory.CODING, byId["Qwen/Qwen2.5-Coder-32B-Instruct"]?.primaryCategory)

        val report = ModelCatalogInspector.buildFullCatalogReport(providers, records)
        assertTrue(report.contains("Wan-AI/Wan2.1-T2V-14B"))
        assertTrue(report.contains("能制作 / 生成视频的模型（1 个）"))
        assertTrue(report.contains("手动禁用"))
        assertFalse(report.contains("sk-secret-must-never-leak-123456"))

        val context = ModelCatalogInspector.buildCompactInventoryContext(providers, records)
        assertTrue(context.contains("Wan-AI/Wan2.1-T2V-14B"))
        assertTrue(context.contains("gemini-2.5-pro"))
        assertFalse(context.contains("sk-secret-must-never-leak-123456"))
    }
}
