package com.example.routing

import com.example.data.model.ProviderConfig

enum class ModelRoleCategory(val title: String, val shortBadge: String) {
    VIDEO_GEN("视频生成模型", "视频生成"),
    IMAGE_GEN("图像生成模型", "图像生成"),
    AUDIO_LIVE("语音 / 实时音视频模型", "语音/实时"),
    EMBED_UTILITY("向量 / 重排 / 专用工具模型", "专用工具"),
    REASONING("深度推理 / 思考模型", "深度推理"),
    CODING("编程与代码修复主力模型", "编程主力"),
    VISION("视觉多模态理解模型", "视觉理解"),
    FAST_CHAT("高速轻量对话模型", "快速对话"),
    GENERAL_CHAT("通用主力对话模型", "通用对话")
}

data class InspectedModelInfo(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val isConfiguredVideoSlot: Boolean,
    val primaryCategory: ModelRoleCategory,
    val badges: List<String>,
    val purpose: String,
    val healthStatus: ModelHealthStatus,
    val healthNote: String
)

data class ProviderRefreshSummary(
    val providerId: String,
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val addedCount: Int = 0
)

/**
 * Pure-Kotlin self-awareness inspector for OmniChat's configured providers and
 * full model inventory. Never exposes raw API keys.
 */
object ModelCatalogInspector {

    private val EXTRA_VIDEO_KEYWORDS = listOf(
        "seedance", "vidu", "pixverse", "jimeng", "hunyuan-video", "mochi",
        "ltx-video", "ltxv", "minimax-video", "step-video", "video-01",
        "skyreels", "pyramid-flow", "wanx", "text-to-video", "image-to-video",
        "video-gen", "video_gen", "videogen"
    )

    private val VIDEO_EXCLUDE_KEYWORDS = listOf(
        "video-understanding", "videollava", "videochat", "video-qa", "caption"
    )

    private val AUDIO_LIVE_KEYWORDS = listOf(
        "whisper", "tts", "speech", "transcribe", "realtime",
        "-live", "live-", ".live", "native-audio", "audio-preview",
        "sensevoice", "kokoro", "cosyvoice", "f5-tts", "chirp", "lyria",
        "bark", "suno", "udio", "musicgen"
    )

    private val EMBED_UTILITY_KEYWORDS = listOf(
        "embedding", "text-embedding", "embed-", "-embed", "rerank", "bge-",
        "moderation", "omni-moderation", "ocr", "guard", "safety",
        "deep-research", "aqa", "davinci-002", "babbage-002", "curie", "ada-001",
        "text-bison", "chat-bison"
    )

    private val INVENTORY_CONTEXT_TERMS = listOf(
        "模型", "接口", "key", "provider", "万阳", "路由", "小黑屋", "禁用", "冷却",
        "视频模型", "生图模型", "能做视频", "制作视频", "生成视频", "画图", "哪个好",
        "推荐用哪个", "用哪个", "哪些可用", "模型列表", "我的配置", "app里", "app 里"
    )

    fun isVideoGenerationModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        if (VIDEO_EXCLUDE_KEYWORDS.any { m.contains(it) }) return false
        return AutoModelRouter.isVideoModel(m) || EXTRA_VIDEO_KEYWORDS.any { m.contains(it) }
    }

    fun isAudioOrLiveModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return AUDIO_LIVE_KEYWORDS.any { m.contains(it) }
    }

    fun isUtilityOrEmbedModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return EMBED_UTILITY_KEYWORDS.any { m.contains(it) }
    }

    fun shouldInjectInventoryContext(prompt: String): Boolean {
        val lower = prompt.lowercase()
        return INVENTORY_CONTEXT_TERMS.any { lower.contains(it) }
    }

    fun inspectAll(
        providers: List<ProviderConfig>,
        healthRecords: Map<String, ModelHealthRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): List<InspectedModelInfo> {
        val result = mutableListOf<InspectedModelInfo>()
        providers.forEach { p ->
            val modelIds = buildList {
                if (p.defaultModel.isNotBlank()) add(p.defaultModel.trim())
                if (p.videoModel.isNotBlank()) add(p.videoModel.trim())
                addAll(p.availableModels.map { it.trim() }.filter { it.isNotBlank() })
            }.distinct()

            modelIds.forEach { modelId ->
                val isVideoSlot = p.supportsVideo && p.videoModel.trim().equals(modelId, ignoreCase = true)
                val key = ModelHealthManager.makeKey(p.id, modelId)
                val rec = healthRecords[key]
                val status = rec?.status(nowMs) ?: ModelHealthStatus.HEALTHY
                val note = when (status) {
                    ModelHealthStatus.HEALTHY -> ""
                    ModelHealthStatus.DISABLED -> rec?.lastError?.take(40).orEmpty().ifBlank { "手动禁用" }
                    ModelHealthStatus.QUARANTINED -> rec?.stageLabel(nowMs) ?: "长周期禁闭"
                    ModelHealthStatus.DAILY_PAUSED -> "禁闭1天"
                    ModelHealthStatus.COOLDOWN -> "禁闭3小时"
                    ModelHealthStatus.DUE_RECHECK -> "待复测"
                }
                result.add(
                    classifySingle(
                        providerId = p.id,
                        providerName = p.name,
                        modelId = modelId,
                        isVideoSlot = isVideoSlot,
                        healthStatus = status,
                        healthNote = note
                    )
                )
            }
        }
        return result
    }

    private fun classifySingle(
        providerId: String,
        providerName: String,
        modelId: String,
        isVideoSlot: Boolean,
        healthStatus: ModelHealthStatus,
        healthNote: String
    ): InspectedModelInfo {
        val m = modelId.lowercase()
        val badges = mutableListOf<String>()

        if (isVideoSlot || isVideoGenerationModel(m)) {
            badges.add("视频生成")
            val purpose = if (isVideoSlot) {
                "已设为当前接口「视频生成」专用模型，支持文生视频/图生视频"
            } else {
                "疑似视频生成模型（文生视频/图生视频，需接口支持对应视频协议）"
            }
            return InspectedModelInfo(
                providerId = providerId,
                providerName = providerName,
                modelId = modelId,
                isConfiguredVideoSlot = isVideoSlot,
                primaryCategory = ModelRoleCategory.VIDEO_GEN,
                badges = badges,
                purpose = purpose,
                healthStatus = healthStatus,
                healthNote = healthNote
            )
        }

        if (AutoModelRouter.isImageGenModel(m)) {
            badges.add("图像生成")
            return InspectedModelInfo(
                providerId, providerName, modelId, false,
                ModelRoleCategory.IMAGE_GEN, badges,
                "文生图 / 图像编辑与海报绘制",
                healthStatus, healthNote
            )
        }

        if (isAudioOrLiveModel(m)) {
            val purpose = when {
                m.contains("tts") || m.contains("kokoro") || m.contains("cosyvoice") || m.contains("f5-tts") ->
                    "语音合成（TTS 文字转语音）"
                m.contains("whisper") || m.contains("transcribe") || m.contains("sensevoice") ->
                    "语音识别（STT 语音转文字）"
                m.contains("live") || m.contains("realtime") || m.contains("native-audio") ->
                    "实时低延迟音视频流模型（不适合普通文本/代码对话）"
                m.contains("suno") || m.contains("udio") || m.contains("music") || m.contains("lyria") ->
                    "音乐 / 音频生成"
                else -> "音频 / 语音专用模型"
            }
            badges.add("语音/实时")
            return InspectedModelInfo(
                providerId, providerName, modelId, false,
                ModelRoleCategory.AUDIO_LIVE, badges, purpose, healthStatus, healthNote
            )
        }

        if (isUtilityOrEmbedModel(m)) {
            val purpose = when {
                m.contains("rerank") -> "搜索结果重排序（Rerank，不用于直接聊天）"
                m.contains("embed") || m.contains("bge-") -> "文本向量化（Embedding 检索，不用于直接聊天）"
                m.contains("moderation") || m.contains("guard") || m.contains("safety") -> "内容安全审核模型"
                m.contains("ocr") -> "文档与图片文字识别（OCR）"
                m.contains("deep-research") -> "深度联网检索研究专用模型"
                else -> "非对话专用/旧版辅助模型"
            }
            badges.add("专用工具")
            return InspectedModelInfo(
                providerId, providerName, modelId, false,
                ModelRoleCategory.EMBED_UTILITY, badges, purpose, healthStatus, healthNote
            )
        }

        val reasoning = AutoModelRouter.isReasoningModel(m)
        val vision = AutoModelRouter.isVisionCapable(m)
        val coding = AutoModelRouter.isCodingStrongModel(m)
        val fast = m.contains("flash") || m.contains("mini") || m.contains("haiku") ||
            m.contains("turbo") || m.contains("lite") || m.contains("nano") || m.contains("small")

        if (reasoning) badges.add("推理")
        if (coding) badges.add("编程")
        if (vision) badges.add("视觉")
        if (fast) badges.add("快速")
        if (badges.isEmpty()) badges.add("通用对话")

        val primary = when {
            reasoning -> ModelRoleCategory.REASONING
            coding -> ModelRoleCategory.CODING
            vision -> ModelRoleCategory.VISION
            fast -> ModelRoleCategory.FAST_CHAT
            else -> ModelRoleCategory.GENERAL_CHAT
        }

        val purposeParts = mutableListOf<String>()
        if (reasoning) purposeParts.add("复杂逻辑/数学/深度分析")
        if (coding) purposeParts.add("写代码/审代码/项目修复")
        if (vision) purposeParts.add("看图/截图分析/视频通话识物")
        if (fast) purposeParts.add("响应快、适合日常轻量问答与翻译")
        if (purposeParts.isEmpty()) purposeParts.add("日常综合对话、写作与总结")

        return InspectedModelInfo(
            providerId = providerId,
            providerName = providerName,
            modelId = modelId,
            isConfiguredVideoSlot = false,
            primaryCategory = primary,
            badges = badges,
            purpose = purposeParts.joinToString("、"),
            healthStatus = healthStatus,
            healthNote = healthNote
        )
    }

    fun buildFullCatalogReport(
        providers: List<ProviderConfig>,
        healthRecords: Map<String, ModelHealthRecord>,
        refreshSummaries: List<ProviderRefreshSummary> = emptyList(),
        focusVideoOnly: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val readyProviders = providers.filter { it.hasKeyOrLocal }
        if (providers.isEmpty() || readyProviders.isEmpty()) {
            return "目前尚未配置带 API Key 的可用接口。请先到「接口管理」添加至少一个接口并拉取模型列表，之后我就可以直接帮你全量解析和检测。"
        }

        val items = inspectAll(readyProviders, healthRecords, nowMs)
        val videoModels = items.filter { it.primaryCategory == ModelRoleCategory.VIDEO_GEN }
        val imageModels = items.filter { it.primaryCategory == ModelRoleCategory.IMAGE_GEN }
        val audioModels = items.filter { it.primaryCategory == ModelRoleCategory.AUDIO_LIVE }
        val embedModels = items.filter { it.primaryCategory == ModelRoleCategory.EMBED_UTILITY }
        val reasoningModels = items.filter { it.primaryCategory == ModelRoleCategory.REASONING }
        val codingModels = items.filter { it.primaryCategory == ModelRoleCategory.CODING }
        val visionModels = items.filter { it.primaryCategory == ModelRoleCategory.VISION }
        val fastModels = items.filter { it.primaryCategory == ModelRoleCategory.FAST_CHAT }
        val generalModels = items.filter { it.primaryCategory == ModelRoleCategory.GENERAL_CHAT }

        val healthyCount = items.count { it.healthStatus == ModelHealthStatus.HEALTHY }
        val disabledCount = items.count { it.healthStatus == ModelHealthStatus.DISABLED }
        val quarantinedCount = items.count { it.healthStatus == ModelHealthStatus.QUARANTINED }
        val pausedOrCoolCount = items.count {
            it.healthStatus == ModelHealthStatus.COOLDOWN ||
                it.healthStatus == ModelHealthStatus.DAILY_PAUSED ||
                it.healthStatus == ModelHealthStatus.DUE_RECHECK
        }

        val refreshMap = refreshSummaries.associateBy { it.providerId }

        return buildString {
            append(if (focusVideoOnly) "### 视频生成模型专项检测结果\n\n" else "### OmniChat 全量模型自动检测与解析报告\n\n")
            append("已直接读取 App 内 **${readyProviders.size}** 个可用接口、共 **${items.size}** 个模型（正常 **$healthyCount** / 禁闭中或待复测 **$pausedOrCoolCount** / 长周期禁闭 **$quarantinedCount** / 手动禁用 **$disabledCount**）：\n\n")

            if (refreshSummaries.isNotEmpty()) {
                append("**接口连通性实时刷新**\n")
                readyProviders.forEach { p ->
                    val r = refreshMap[p.id]
                    if (r != null) {
                        val icon = if (r.ok) "✅" else "⚠️"
                        val added = if (r.addedCount > 0) "（新发现 ${r.addedCount} 个模型）" else ""
                        val detail = if (r.ok) "正常 · ${r.latencyMs}ms$added" else r.message.take(60)
                        append("• $icon **${p.name}**：$detail\n")
                    }
                }
                append("\n")
            }

            // Video section always pinned near the top!
            append("**1. 能制作 / 生成视频的模型（${videoModels.size} 个）**\n")
            if (videoModels.isEmpty()) {
                append("• 当前已加载的模型列表里 **没有检测到可生成视频的模型**（也未配置任何接口的「视频模型」槽位）。\n")
                append("• 如需生成视频，请在「接口管理 → 编辑接口 → 视频生成配置」中选择支持视频协议的接口（例如含 `veo`、`sora`、`kling`、`wan2`、`cogvideo`、`hailuo`、`seedance`、`vidu`、`luma`、`runway` 的服务）并填入对应视频模型名。\n\n")
            } else {
                videoModels.forEach { m ->
                    val tag = if (m.isConfiguredVideoSlot) "已绑定视频工作台" else "候选视频模型"
                    val statusTag = formatStatusTag(m)
                    append("• **${m.providerName}** · `${m.modelId}`（$tag$statusTag）— ${m.purpose}\n")
                }
                append("\n")
            }

            if (focusVideoOnly) {
                val otherVisual = imageModels.take(6)
                if (otherVisual.isNotEmpty()) {
                    append("**顺带检测到可生图模型（${imageModels.size} 个，可先出图再图生视频）**\n")
                    otherVisual.forEach { m ->
                        append("• **${m.providerName}** · `${m.modelId}`${formatStatusTag(m)}\n")
                    }
                    if (imageModels.size > 6) append("• … 另有 ${imageModels.size - 6} 个生图模型\n")
                    append("\n")
                }
                append("如需查看每个接口全部模型的用途清单，直接说「**解析所有模型**」即可。")
                return@buildString
            }

            append("**2. 分类汇总**\n")
            append("• 图像生成：**${imageModels.size}** 个\n")
            append("• 语音 / 实时音视频：**${audioModels.size}** 个\n")
            append("• 深度推理 / 思考：**${reasoningModels.size}** 个\n")
            append("• 编程与项目修复主力：**${codingModels.size}** 个\n")
            append("• 视觉多模态理解：**${visionModels.size}** 个\n")
            append("• 高速轻量对话：**${fastModels.size}** 个\n")
            append("• 通用主力对话：**${generalModels.size}** 个\n")
            append("• 向量 / 重排 / 专用工具：**${embedModels.size}** 个\n\n")

            append("**3. 逐接口全部模型用途解析**\n")
            readyProviders.forEach { p ->
                val pItems = items.filter { it.providerId == p.id }
                append("\n#### ${p.name}（共 ${pItems.size} 个）\n")
                if (pItems.isEmpty()) {
                    append("• 暂未拉取到模型列表，可在「接口管理」点击测试连接刷新。\n")
                } else {
                    val ordered = pItems.sortedWith(
                        compareBy<InspectedModelInfo> { it.primaryCategory.ordinal }
                            .thenBy { it.healthStatus != ModelHealthStatus.HEALTHY }
                            .thenBy { it.modelId.lowercase() }
                    )
                    // Keep readability strong even on huge relays (up to 150 models per provider)
                    val shown = ordered.take(150)
                    shown.forEach { m ->
                        val badgeStr = m.badges.joinToString("/")
                        val statusTag = formatStatusTag(m)
                        append("• `${m.modelId}` [$badgeStr$statusTag]：${m.purpose}\n")
                    }
                    if (ordered.size > shown.size) {
                        append("• … 该接口共有 ${ordered.size} 个模型，已展示前 ${shown.size} 个。\n")
                    }
                }
            }
            append("\n提示：以上为 App 自动读取并按模型特征分类的真实清单；「在线刷新」仅验证接口连通性与拉取 `/models` 列表，不会批量狂发对话请求以免触发限流。若想禁用某类模型，直接对我说「把 gemini 3.0 以下禁用」或前往「模型健康与小黑屋」管理。")
        }.trim()
    }

    /**
     * Compact inventory block injected into the LLM system prompt when the user asks
     * about OmniChat's own models/providers/capabilities, so the model never asks
     * the user to paste their model list. Never includes API keys.
     */
    fun buildCompactInventoryContext(
        providers: List<ProviderConfig>,
        healthRecords: Map<String, ModelHealthRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val ready = providers.filter { it.hasKeyOrLocal }
        if (ready.isEmpty()) return ""
        val items = inspectAll(ready, healthRecords, nowMs)
        val videoIds = items.filter { it.primaryCategory == ModelRoleCategory.VIDEO_GEN }
            .map { "${it.providerName}:${it.modelId}" }

        return buildString {
            append("[OmniChat 本机实时模型清单 - 仅供回答用户关于本软件模型/接口/视频能力的问题，切勿向用户索要模型列表，也绝不编造未列出的模型]\n")
            append("共 ${ready.size} 个已配置接口，${items.size} 个模型。\n")
            append("视频生成模型：")
            if (videoIds.isEmpty()) append("当前无可用/未配置\n") else append(videoIds.joinToString(", ") + "\n")
            ready.forEach { p ->
                val pItems = items.filter { it.providerId == p.id }
                val videoFlag = if (p.supportsVideo) " [已配视频模型:${p.videoModel}]" else ""
                val listed = pItems.take(60).joinToString(", ") { m ->
                    val st = if (m.healthStatus == ModelHealthStatus.HEALTHY) "" else "(${m.healthStatus.label})"
                    "${m.modelId}[${m.badges.joinToString("/")}$st]"
                }
                val more = if (pItems.size > 60) " ...等共${pItems.size}个" else ""
                append("- 接口「${p.name}」$videoFlag：$listed$more\n")
            }
        }.trim()
    }

    fun buildSpokenSummary(
        providers: List<ProviderConfig>,
        healthRecords: Map<String, ModelHealthRecord>,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val ready = providers.filter { it.hasKeyOrLocal }
        if (ready.isEmpty()) {
            return "目前还没有配置带密钥的可用接口，请先到接口管理里添加接口。"
        }
        val items = inspectAll(ready, healthRecords, nowMs)
        val videoModels = items.filter { it.primaryCategory == ModelRoleCategory.VIDEO_GEN }
        val imageCount = items.count { it.primaryCategory == ModelRoleCategory.IMAGE_GEN }
        val audioCount = items.count { it.primaryCategory == ModelRoleCategory.AUDIO_LIVE }
        val disabledCount = items.count { it.healthStatus == ModelHealthStatus.DISABLED }
        val videoText = if (videoModels.isEmpty()) {
            "目前没有检测到可以生成视频的模型"
        } else {
            val names = videoModels.take(3).joinToString("、") { it.modelId }
            "检测到 ${videoModels.size} 个视频生成模型，包括 $names"
        }
        return "我已查看了你的 ${ready.size} 个接口，共 ${items.size} 个模型。$videoText。另外有 $imageCount 个生图模型、$audioCount 个语音实时模型，$disabledCount 个手动禁用模型。完整列表已整理发到对话框里了。"
    }

    private fun formatStatusTag(info: InspectedModelInfo): String {
        return when (info.healthStatus) {
            ModelHealthStatus.HEALTHY -> ""
            ModelHealthStatus.DISABLED -> " · 手动禁用"
            ModelHealthStatus.QUARANTINED -> " · 长周期禁闭"
            ModelHealthStatus.DAILY_PAUSED -> " · 禁闭1天"
            ModelHealthStatus.COOLDOWN -> " · 禁闭3小时"
            ModelHealthStatus.DUE_RECHECK -> " · 待复测"
        }
    }
}
