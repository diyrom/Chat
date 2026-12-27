package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.model.ProviderConfig
import com.example.data.model.VideoProtocol
import com.example.routing.AutoModelRouter
import com.example.routing.RouteTaskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoModelRouterTest {

    private val providers = listOf(
        ProviderConfig(
            id = "p_gemini",
            name = "Gemini Relay",
            protocol = ApiProtocol.GEMINI_NATIVE,
            baseUrl = "https://generativelanguage.googleapis.com",
            apiKey = "AIzaSy-test",
            defaultModel = "deep-research-max-preview-04-2026",
            availableModels = listOf(
                "deep-research-max-preview-04-2026",
                "gemini-2.5-flash",
                "gemini-2.5-pro",
                "text-embedding-004",
                "imagen-3.0-generate-002"
            ),
            videoProtocol = VideoProtocol.GEMINI_VEO,
            videoModel = "veo-2.0-generate-001"
        ),
        ProviderConfig(
            id = "p_deepseek",
            name = "DeepSeek",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.deepseek.com",
            apiKey = "sk-ds-test",
            defaultModel = "deepseek-chat",
            availableModels = listOf("deepseek-chat", "deepseek-reasoner")
        ),
        ProviderConfig(
            id = "p_claude",
            name = "Claude Proxy",
            protocol = ApiProtocol.ANTHROPIC_NATIVE,
            baseUrl = "https://api.anthropic.com",
            apiKey = "sk-ant-test",
            defaultModel = "claude-3-7-sonnet-20250219",
            availableModels = listOf("claude-3-7-sonnet-20250219", "claude-3-5-haiku-20241022")
        ),
        ProviderConfig(
            id = "p_no_key",
            name = "Unconfigured",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            apiKey = "",
            defaultModel = "gpt-4o"
        )
    )

    @Test
    fun classifyIntentDetectsAllMajorScenarios() {
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent("你好，今天天气怎么样", emptyList())
        )
        assertEquals(
            RouteTaskType.VISION,
            AutoModelRouter.classifyIntent(
                "看一下这张截图报什么错",
                listOf(
                    ChatAttachment("1", "screen.jpg", "image/jpeg", AttachmentType.IMAGE, 1024, "/tmp/a.jpg")
                )
            )
        )
        assertEquals(
            RouteTaskType.CODING,
            AutoModelRouter.classifyIntent(
                "修复这个项目里的崩溃",
                listOf(
                    ChatAttachment("2", "app.zip", "application/zip", AttachmentType.ARCHIVE, 2048, "/tmp/a.zip")
                )
            )
        )
        assertEquals(
            RouteTaskType.DOCUMENT,
            AutoModelRouter.classifyIntent(
                "总结这份合同重点",
                listOf(
                    ChatAttachment("3", "contract.pdf", "application/pdf", AttachmentType.DOCUMENT, 4096, "/tmp/c.pdf")
                )
            )
        )
        assertEquals(
            RouteTaskType.DEEP_REASONING,
            AutoModelRouter.classifyIntent("请用数学归纳法严谨证明这个不等式", emptyList())
        )
        assertEquals(
            RouteTaskType.VIDEO_GEN,
            AutoModelRouter.classifyIntent("帮我生成一段视频：夕阳下的海边", emptyList())
        )
        assertEquals(
            RouteTaskType.VIDEO_GEN,
            AutoModelRouter.classifyIntent("生成视频：一只橘猫在草地上奔跑", emptyList())
        )
        assertEquals(
            RouteTaskType.VIDEO_GEN,
            AutoModelRouter.classifyIntent("帮我制作一个介绍咖啡的视频", emptyList())
        )
        // Questions about free/API video or image models must stay in chat even if video mode was left selected
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent(
                "有没有免费的AI模型生成专门用来生成视频的",
                emptyList(),
                isVideoMode = true
            )
        )
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent(
                "现在这些流行的AI有没有免费的，只要申请API KEY每天用八次十次，可以生成视频",
                emptyList(),
                isVideoMode = false
            )
        )
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent(
                "推荐几个开源的文生视频模型",
                emptyList(),
                isVideoMode = true
            )
        )
        assertEquals(
            RouteTaskType.GENERAL_CHAT,
            AutoModelRouter.classifyIntent(
                "有没有免费生成图片的模型？",
                emptyList(),
                isVideoMode = false
            )
        )
    }

    @Test
    fun rankCandidatesAvoidsNonChatAndDeepResearchModels() {
        val ranked = AutoModelRouter.rankCandidates(RouteTaskType.GENERAL_CHAT, providers)
        assertTrue(ranked.isNotEmpty())
        assertFalse(ranked.any { it.model.contains("deep-research") })
        assertFalse(ranked.any { it.model.contains("embedding") })
        assertFalse(ranked.any { it.model.contains("imagen") })
        assertFalse(ranked.any { it.provider.id == "p_no_key" })
        // Top pick for casual chat should be fast & stable (gemini-2.5-flash or deepseek-chat)
        assertEquals("gemini-2.5-flash", ranked.first().model)
        // Diversity: fallback candidates should cover multiple providers
        assertTrue(ranked.map { it.provider.id }.distinct().size >= 3)
    }

    @Test
    fun rankCandidatesSelectsSpecializedModelsPerTask() {
        val visionTop = AutoModelRouter.rankCandidates(RouteTaskType.VISION, providers).first()
        assertEquals("p_gemini", visionTop.provider.id)
        assertTrue(AutoModelRouter.isVisionCapable(visionTop.model))

        val codingTop = AutoModelRouter.rankCandidates(RouteTaskType.CODING, providers).first()
        assertEquals("claude-3-7-sonnet-20250219", codingTop.model)

        val reasonTop = AutoModelRouter.rankCandidates(RouteTaskType.DEEP_REASONING, providers).first()
        assertEquals("deepseek-reasoner", reasonTop.model)

        val videoTop = AutoModelRouter.rankCandidates(RouteTaskType.VIDEO_GEN, providers).first()
        assertEquals("veo-2.0-generate-001", videoTop.model)
    }

    @Test
    fun fallbackErrorDetectorMatchesAuthPermissionAndTransientErrors() {
        assertTrue(AutoModelRouter.isFallbackableError("接口地址或模型不存在 (404)"))
        assertTrue(AutoModelRouter.isFallbackableError("请求过于频繁或余额不足 (429)"))
        assertTrue(AutoModelRouter.isFallbackableError("服务商服务器异常 (503)"))
        assertTrue(AutoModelRouter.isFallbackableError("API Key 无效或未授权 (401)"))
        assertTrue(AutoModelRouter.isFallbackableError("无权限访问此模型 (403)"))
        assertTrue(AutoModelRouter.isFallbackableError("响应超时（超过 15s 未返回内容）"))
        assertTrue(AutoModelRouter.isFallbackableError("模型返回空内容"))
        assertTrue(AutoModelRouter.isFallbackableError("无法解析域名，请检查 API 地址与网络连接"))
        assertTrue(AutoModelRouter.isFallbackableError("SocketTimeoutException: timed out"))
        assertTrue(AutoModelRouter.isFallbackableError("请求失败 (402)"))
        assertTrue(AutoModelRouter.isFallbackableError("账户余额或免费推理额度不足 (402)"))
        assertTrue(AutoModelRouter.isBillingError("账户余额或免费推理额度不足 (402)"))
        assertTrue(AutoModelRouter.isBillingError("HTTP 402 Payment Required"))
        assertFalse(AutoModelRouter.isBillingError("响应超时（4021ms）"))
        assertTrue(AutoModelRouter.isProviderWideError("请求失败 (402)"))
        assertTrue(AutoModelRouter.isProviderWideError("API Key 无效或未授权 (401)"))
        assertTrue(AutoModelRouter.isAuthError("API Key 无效或未授权 (401)"))
        assertFalse(AutoModelRouter.isAuthError("无权限访问此模型 (403)"))
        assertFalse(AutoModelRouter.isProviderWideError("无权限访问此模型 (403)"))
    }

    @Test
    fun rankCandidatesRespectsExcludedKeysAndProvidersAndExtractsModelId() {
        assertEquals("gemini-2.5-flash", AutoModelRouter.extractModelId("自动·对话 → gemini-2.5-flash"))
        assertEquals("deepseek-chat", AutoModelRouter.extractModelId("回退·编程 → deepseek-chat"))
        assertEquals("gpt-4o-mini", AutoModelRouter.extractModelId("gpt-4o-mini"))

        // Excluding the top provider (401 auth failure) immediately jumps to another provider
        val afterAuthSkip = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = providers,
            excludedProviderIds = setOf("p_gemini")
        )
        assertTrue(afterAuthSkip.isNotEmpty())
        assertFalse(afterAuthSkip.any { it.provider.id == "p_gemini" })
        assertEquals("p_deepseek", afterAuthSkip.first().provider.id)

        // Excluding exact key skips only that model on retry
        val afterModelSkip = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = providers,
            excludedKeys = setOf("p_gemini::gemini-2.5-flash")
        )
        assertFalse(afterModelSkip.any { it.provider.id == "p_gemini" && it.model == "gemini-2.5-flash" })
        assertTrue(afterModelSkip.first().model != "gemini-2.5-flash")

        // Video retry skips failed video provider
        val noVideoLeft = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.VIDEO_GEN,
            providers = providers,
            excludedProviderIds = setOf("p_gemini")
        )
        assertTrue(noVideoLeft.isEmpty())
    }

    @Test
    fun rankCandidatesHonorsStickyConversationModel() {
        // Without stickiness, GENERAL_CHAT picks gemini-2.5-flash over deepseek-chat
        val defaultPick = AutoModelRouter.rankCandidates(RouteTaskType.GENERAL_CHAT, providers).first()
        assertEquals("gemini-2.5-flash", defaultPick.model)

        // With stickiness on the conversation's previous working model (deepseek-chat), follow-up stays on it
        val stickyPick = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = providers,
            preferredProviderId = "p_deepseek",
            preferredModel = "deepseek-chat",
            stickinessBonus = 45
        ).first()
        assertEquals("p_deepseek", stickyPick.provider.id)
        assertEquals("deepseek-chat", stickyPick.model)
        assertTrue(stickyPick.reason.contains("上下文"))

        // If the sticky model is excluded (e.g. failed), it cleanly rotates to the next healthy model
        val fallbackPick = AutoModelRouter.rankCandidates(
            taskType = RouteTaskType.GENERAL_CHAT,
            providers = providers,
            excludedKeys = setOf("p_deepseek::deepseek-chat"),
            preferredProviderId = "p_deepseek",
            preferredModel = "deepseek-chat",
            stickinessBonus = 45
        ).first()
        assertEquals("gemini-2.5-flash", fallbackPick.model)
    }
}
