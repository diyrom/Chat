package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.routing.AutoModelRouter
import com.example.routing.RouteTaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoModelRouterLongPromptTest {

    @Test
    fun routesLongDiagnosticTroubleshootingPromptToDeepReasoningAndStrongerModel() {
        val prompt = "我之前旧电脑的主板和电源不知道是哪个坏了，旧分析说90%是主板坏了，小概率是电源坏了。" +
            "于是我先买了新电源回来测试，发现主板可以点亮并运行一到两分钟，但CPU和电源风扇慢慢停下来又立马转起来。" +
            "现在还是不确定是什么问题，帮我重新分析一下可能的原因。"

        val task = AutoModelRouter.classifyIntent(prompt = prompt, attachments = emptyList())
        assertEquals(RouteTaskType.DEEP_REASONING, task)

        val provider = ProviderConfig(
            id = "p1",
            name = "主力接口",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://example.com/v1",
            apiKey = "sk-test",
            defaultModel = "gpt-4o-mini",
            availableModels = listOf("gpt-4o-mini", "gemini-2.0-flash", "gemini-2.5-pro", "deepseek-r1")
        )
        val ranked = AutoModelRouter.rankCandidates(
            taskType = task,
            providers = listOf(provider),
            preferredProviderId = "p1",
            preferredModel = "gpt-4o-mini",
            stickinessBonus = 0
        )
        assertTrue(ranked.first().model == "deepseek-r1" || ranked.first().model == "gemini-2.5-pro")
    }

    @Test
    fun keepsShortGreetingAsGeneralChat() {
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent(prompt = "你好", attachments = emptyList())
        )
    }

    @Test
    fun keepsLongCodePromptAsDeepReasoningOrCoding() {
        val task = AutoModelRouter.classifyIntent(
            prompt = "帮我写一个 Kotlin 正则表达式提取邮箱地址",
            attachments = emptyList()
        )
        assertEquals(RouteTaskType.CODING, task)
    }
}
