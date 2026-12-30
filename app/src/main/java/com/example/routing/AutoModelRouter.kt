package com.example.routing

import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.model.ProviderConfig

enum class RouteTaskType(val label: String, val badge: String) {
    GENERAL_CHAT("日常对话", "对话"),
    CODING("编程与ZIP项目", "编程"),
    DOCUMENT("文档总结分析", "文档"),
    VISION("视觉与截图分析", "视觉"),
    DEEP_REASONING("深度逻辑推理", "推理"),
    IMAGE_GEN("图像生成", "生图"),
    VIDEO_GEN("视频生成", "视频")
}

data class RouteCandidate(
    val provider: ProviderConfig,
    val model: String,
    val score: Int,
    val taskType: RouteTaskType,
    val reason: String
)

object AutoModelRouter {

    private val nonChatKeywords = listOf(
        "embedding", "text-embedding", "embed-", "-embed", "rerank", "bge-",
        "whisper", "tts", "speech", "moderation", "transcribe", "realtime",
        "-live", "live-", ".live", "native-audio",
        "davinci-002", "babbage-002", "curie", "ada-001", "aqa",
        "deep-research", "text-bison", "chat-bison", "veo-", "sora",
        "imagen", "dall-e", "gpt-image", "flux", "sdxl", "stable-diffusion",
        "wan-ai", "cogvideo", "kling", "luma", "runway", "pika", "hailuo",
        "kolors", "recraft", "ideogram", "lyria", "chirp", "audio-preview"
    )

    private val imageGenKeywords = listOf(
        "imagen", "dall-e", "gpt-image", "flux", "sdxl", "stable-diffusion",
        "midjourney", "kolors", "recraft", "ideogram", "cogview"
    )

    private val videoKeywords = listOf(
        "veo", "sora", "wan-ai", "wan2", "cogvideo", "kling", "luma", "runway", "pika", "hailuo", "t2v", "i2v"
    )

    fun isNonChatModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        if (m.contains("image-generation") || m.endsWith("-image") || m.contains("image-preview")) {
            return true
        }
        return nonChatKeywords.any { m.contains(it) }
    }

    fun isImageGenModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return imageGenKeywords.any { m.contains(it) } ||
            m.contains("image-generation") ||
            m.contains("gemini") && m.contains("image")
    }

    fun isVisionCapable(modelId: String): Boolean {
        val m = modelId.lowercase()
        if (isNonChatModel(m)) return false
        return m.contains("gemini") ||
            m.contains("gpt-4o") ||
            m.contains("gpt-4.1") ||
            m.contains("gpt-5") ||
            m.contains("gpt-4-turbo") ||
            m.contains("gpt-4-vision") ||
            m.contains("claude-3") ||
            m.contains("claude-4") ||
            m.contains("claude-sonnet-4") ||
            m.contains("claude-opus-4") ||
            m.contains("vl") ||
            m.contains("vision") ||
            m.contains("pixtral") ||
            m.contains("llava") ||
            m.contains("internvl") ||
            m.contains("qwen2.5-vl") ||
            m.contains("qwen-vl") ||
            m.contains("glm-4v") ||
            m.contains("gemma-3")
    }

    fun isReasoningModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return m.contains("r1") ||
            m.contains("reasoner") ||
            m.contains("thinking") ||
            m.contains("qwq") ||
            m.startsWith("o1") || m.contains("/o1") ||
            m.startsWith("o3") || m.contains("/o3") ||
            m.startsWith("o4") || m.contains("/o4")
    }

    fun isCodingStrongModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        if (isNonChatModel(m)) return false
        return m.contains("coder") ||
            m.contains("codex") ||
            m.contains("claude-3-7") || m.contains("claude-3.7") ||
            m.contains("claude-3-5-sonnet") || m.contains("claude-3.5-sonnet") ||
            m.contains("claude-4") || m.contains("claude-sonnet-4") ||
            m.contains("deepseek-chat") || m.contains("deepseek-v3") || m.contains("deepseek-coder") ||
            m.contains("gpt-4.1") || m.contains("gpt-4o") || m.contains("gpt-5") ||
            m.contains("gemini-2.5-pro") || m.contains("gemini-2.5-flash") ||
            m.contains("qwen3")
    }

    fun isVideoModel(modelId: String): Boolean {
        val m = modelId.lowercase()
        return videoKeywords.any { m.contains(it) }
    }

    /** Short capability labels shown next to each model in the picker. */
    fun capabilityTags(modelId: String): List<String> {
        val m = modelId.lowercase()
        val tags = mutableListOf<String>()
        if (isVideoModel(m)) {
            tags.add("视频")
            return tags
        }
        if (isImageGenModel(m)) {
            tags.add("生图")
            return tags
        }
        if (isNonChatModel(m)) {
            tags.add("专用")
            return tags
        }
        if (isReasoningModel(m)) tags.add("推理")
        if (isVisionCapable(m) && (m.contains("vl") || m.contains("vision") || m.contains("4o") || m.contains("gemini") || m.contains("claude"))) {
            tags.add("视觉")
        }
        if (m.contains("coder") || m.contains("codex") || m.contains("sonnet") || m.contains("deepseek-v3")) {
            tags.add("编程")
        }
        if (m.contains("flash") || m.contains("mini") || m.contains("haiku") || m.contains("turbo") || m.contains("lite")) {
            tags.add("快速")
        }
        return tags.take(2)
    }

    private val QUESTION_ABOUT_MODEL_TERMS = listOf(
        "免费", "收费", "价格", "多少钱", "费用", "付费", "限额", "额度", "次数", "每天用",
        "api", "key", "接口", "申请", "注册", "调用", "接入", "中转", "代理",
        "推荐", "对比", "比较", "区别", "评测", "排行", "哪个好", "好用", "最好",
        "流行", "热门", "主流", "开源", "本地部署", "下载", "安装", "教程", "攻略",
        "专门用来", "专门生成", "用于", "用来", "支持哪些", "支持什么",
        "ai模型", "视频模型", "生图模型", "大模型", "哪些模型", "什么模型", "哪个模型",
        "工具", "软件", "平台", "网站", "官网", "地址",
        "free ", "pricing", "quota", "rate limit", "which model", "recommend", "tutorial"
    )

    private val VIDEO_CREATE_REGEX = Regex("""(?:生成|制作|做)(?:一段|一个|个)?[^。！？\n]{0,16}的视频""")

    fun isMetaQuestionOrInquiry(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        if (lower.isEmpty()) return false
        // Respect explicit creation command with colon (e.g. "生成视频：夕阳下的海边") unless the body itself is clearly a question about models/APIs.
        val explicitCreatePrefix = Regex("""^(?:请|麻烦|帮我|给我)?\s*(?:生成|制作|做)(?:一段|一个)?视频\s*[:：]""")
        if (explicitCreatePrefix.containsMatchIn(lower)) {
            val afterColon = lower.substringAfter('：', lower.substringAfter(':', "")).trim()
            if (afterColon.isNotEmpty() && !QUESTION_ABOUT_MODEL_TERMS.any { afterColon.contains(it) }) {
                return false
            }
            return QUESTION_ABOUT_MODEL_TERMS.any { afterColon.contains(it) }
        }
        if (QUESTION_ABOUT_MODEL_TERMS.any { lower.contains(it) }) return true
        val interrogativeTerms = listOf(
            "有没有", "有吗", "有哪些", "哪款", "哪个", "哪些", "哪种", "什么",
            "怎么", "如何", "为什么", "为何", "是否", "是不是", "能不能", "可不可以",
            "可以吗", "行吗", "好吗", "吗？", "吗?", "呢？", "呢?", "请问",
            "is there", "are there", "how to", "what is", "which ai"
        )
        if (interrogativeTerms.any { lower.contains(it) }) return true
        if (lower.endsWith("?") || lower.endsWith("？") || lower.endsWith("吗")) return true
        return false
    }

    fun classifyIntent(
        prompt: String,
        attachments: List<ChatAttachment>,
        isVideoMode: Boolean = false
    ): RouteTaskType {
        val lower = prompt.lowercase()
        val isInquiry = isMetaQuestionOrInquiry(prompt)

        // Only enter video generation when user is actually requesting a video to be created,
        // never when asking questions about video AI models, APIs, free quotas, or pricing.
        if (isVideoMode && !isInquiry) return RouteTaskType.VIDEO_GEN

        // Explicit video generation request
        val videoReq = listOf(
            "生成视频", "生成一段视频", "制作视频", "做个视频", "做一个视频", "文生视频", "图生视频",
            "帮我生成一段视频", "generate video", "create a video", "make a video"
        )
        if (!isInquiry && (videoReq.any { lower.contains(it) } || VIDEO_CREATE_REGEX.containsMatchIn(lower))) {
            return RouteTaskType.VIDEO_GEN
        }

        // Attachment-driven priority
        if (attachments.any { it.type == AttachmentType.IMAGE }) return RouteTaskType.VISION
        if (attachments.any { it.type == AttachmentType.ARCHIVE || it.type == AttachmentType.CODE }) {
            return RouteTaskType.CODING
        }
        if (attachments.any { it.type == AttachmentType.DOCUMENT }) return RouteTaskType.DOCUMENT

        // Image generation request
        val imageReq = listOf(
            "生成图片", "生成一张", "画一张", "画一幅", "画个", "帮我画", "文生图", "出图",
            "做一张海报", "生成海报", "generate image", "draw a ", "create an image"
        )
        if (!isInquiry && imageReq.any { lower.contains(it) }) return RouteTaskType.IMAGE_GEN

        // Deep reasoning / multi-condition diagnostic & troubleshooting request
        val reasoningReq = listOf(
            "证明", "推导", "奥数", "数学题", "逻辑推理", "深入分析", "深度思考",
            "算法复杂度", "系统架构设计", "架构权衡", "分步推理", "rigorous proof",
            "step by step proof", "prove that"
        )
        if (reasoningReq.any { lower.contains(it) }) return RouteTaskType.DEEP_REASONING

        val diagnosticTerms = listOf(
            "分析", "排查", "诊断", "故障", "不确定", "旧", "新方案", "旧方案",
            "测试", "结果", "但是", "还是", "对比", "区别", "权衡", "原因",
            "主板", "电源", "显卡", "内存", "硬盘", "cpu", "掉电", "重启", "风扇"
        )
        val trimmedLen = prompt.trim().length
        val diagnosticHits = diagnosticTerms.count { lower.contains(it) }
        if ((trimmedLen >= 75 && diagnosticHits >= 2) ||
            (trimmedLen >= 140 && (lower.contains("分析") || lower.contains("排查") || lower.contains("怎么办") || lower.contains("怎么解决") || lower.contains("为什么") || lower.contains("不确定") || lower.contains("？") || lower.contains("?")))
        ) {
            return RouteTaskType.DEEP_REASONING
        }

        // Coding request
        val codingReq = listOf(
            "代码", "报错", "异常", "崩溃", "编译", "重构", "修复", "写个脚本", "写一个函数",
            "bug", "crash", "exception", "stacktrace", "gradle", "kotlin", "java",
            "python", "javascript", "typescript", "golang", "rust", "html", "css", "sql",
            "zip", "源码", "正则", "api接口", "dockerfile", "shell脚本", "安卓开发"
        )
        if (codingReq.any { lower.contains(it) }) return RouteTaskType.CODING

        // Document / writing / translation request
        val docReq = listOf(
            "总结", "文档", "报告", "合同", "论文", "翻译", "摘要", "润色",
            "扩写", "周报", "日报", "邮件", "纪要", "pdf", "表格整理"
        )
        if (docReq.any { lower.contains(it) }) return RouteTaskType.DOCUMENT

        return RouteTaskType.GENERAL_CHAT
    }

    fun extractModelId(modelUsed: String): String {
        val raw = modelUsed.trim()
        if (raw.isEmpty()) return ""
        return if (raw.contains("→")) raw.substringAfterLast("→").trim() else raw
    }

    fun rankCandidates(
        taskType: RouteTaskType,
        providers: List<ProviderConfig>,
        activeProviderId: String? = null,
        healthRecords: Map<String, ModelHealthRecord> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        excludedKeys: Set<String> = emptySet(),
        excludedProviderIds: Set<String> = emptySet(),
        maxCount: Int = 16,
        preferredProviderId: String? = null,
        preferredModel: String? = null,
        stickinessBonus: Int = 0
    ): List<RouteCandidate> {
        val readyProviders = providers.filter {
            it.hasKeyOrLocal && it.id !in excludedProviderIds
        }
        if (readyProviders.isEmpty()) return emptyList()

        if (taskType == RouteTaskType.VIDEO_GEN) {
            return readyProviders
                .filter { it.supportsVideo }
                .filterNot { provider ->
                    val key = ModelHealthManager.makeKey(provider.id, provider.videoModel)
                    key in excludedKeys || healthRecords[key]?.status(nowMs) == ModelHealthStatus.DISABLED
                }
                .map { provider ->
                    val score = 100 + (if (provider.id == activeProviderId) 10 else 0)
                    RouteCandidate(
                        provider = provider,
                        model = provider.videoModel,
                        score = score,
                        taskType = taskType,
                        reason = "检测到视频生成需求，已匹配 ${provider.name} 视频模型"
                    )
                }
                .sortedByDescending { it.score }
        }

        if (taskType == RouteTaskType.IMAGE_GEN) {
            val found = mutableListOf<RouteCandidate>()
            readyProviders.forEach { provider ->
                val allModels = (listOf(provider.defaultModel) + provider.availableModels)
                    .filter { it.isNotBlank() }
                    .distinct()
                allModels.filter { isImageGenModel(it) }.forEach { model ->
                    val key = ModelHealthManager.makeKey(provider.id, model)
                    if (key in excludedKeys || healthRecords[key]?.status(nowMs) == ModelHealthStatus.DISABLED) return@forEach
                    val score = scoreImageModel(model) + (if (provider.id == activeProviderId) 5 else 0)
                    found.add(
                        RouteCandidate(
                            provider = provider,
                            model = model,
                            score = score,
                            taskType = taskType,
                            reason = "检测到图像生成需求，已匹配 ${provider.name}"
                        )
                    )
                }
            }
            return found.sortedByDescending { it.score }
        }

        val healthyCandidates = mutableListOf<RouteCandidate>()
        val recheckCandidates = mutableListOf<RouteCandidate>()

        readyProviders.forEach { provider ->
            val allModels = (listOf(provider.defaultModel) + provider.availableModels)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()

            val chatModels = allModels.filterNot { isNonChatModel(it) }
            val pool = if (chatModels.isNotEmpty()) chatModels else allModels

            pool.forEach { model ->
                val key = ModelHealthManager.makeKey(provider.id, model)
                if (key in excludedKeys) return@forEach
                val health = healthRecords[key]
                val status = health?.status(nowMs) ?: ModelHealthStatus.HEALTHY
                // Skip models currently frozen in cooldown, daily pause, 小黑屋, or manually disabled
                if (status == ModelHealthStatus.COOLDOWN ||
                    status == ModelHealthStatus.DAILY_PAUSED ||
                    status == ModelHealthStatus.QUARANTINED ||
                    status == ModelHealthStatus.DISABLED
                ) {
                    return@forEach
                }

                var score = scoreChatModel(taskType, model)
                if (model == provider.defaultModel && !isNonChatModel(model)) score += 2
                if (provider.id == activeProviderId) score += 2
                val isStickyMatch = stickinessBonus > 0 &&
                    provider.id == preferredProviderId &&
                    model == preferredModel
                if (isStickyMatch) {
                    score += stickinessBonus
                }
                val candidate = RouteCandidate(
                    provider = provider,
                    model = model,
                    score = score,
                    taskType = taskType,
                    reason = if (isStickyMatch) "延续会话上下文 · ${provider.name}"
                    else buildReason(taskType, provider.name, model)
                )
                if (status == ModelHealthStatus.DUE_RECHECK) {
                    recheckCandidates.add(candidate.copy(score = score - 15))
                } else {
                    healthyCandidates.add(candidate)
                }
            }
        }

        val combined = if (healthyCandidates.isNotEmpty()) {
            healthyCandidates.sortedByDescending { it.score } + recheckCandidates.sortedByDescending { it.score }
        } else {
            recheckCandidates.sortedByDescending { it.score }
        }
        return diversifyTopCandidates(combined, maxCount = maxCount)
    }

    /**
     * Picks up to [maxCount] candidates preferring distinct models and providers
     * so fallback retries don't keep hitting the same broken relay or model.
     */
    private fun diversifyTopCandidates(sorted: List<RouteCandidate>, maxCount: Int): List<RouteCandidate> {
        if (sorted.size <= 1) return sorted
        val result = mutableListOf<RouteCandidate>()
        val usedProviders = mutableSetOf<String>()
        val usedKeys = mutableSetOf<String>()

        // First pass: best model from each distinct provider
        for (c in sorted) {
            if (result.size >= maxCount) break
            val key = "${c.provider.id}::${c.model}"
            if (c.provider.id !in usedProviders && key !in usedKeys) {
                result.add(c)
                usedProviders.add(c.provider.id)
                usedKeys.add(key)
            }
        }
        // Second pass: fill remaining slots with next highest distinct models
        for (c in sorted) {
            if (result.size >= maxCount) break
            val key = "${c.provider.id}::${c.model}"
            if (key !in usedKeys) {
                result.add(c)
                usedKeys.add(key)
            }
        }
        return result
    }

    private fun scoreImageModel(modelId: String): Int {
        val m = modelId.lowercase()
        var s = 50
        if (m.contains("imagen-3") || m.contains("imagen-4")) s += 40
        else if (m.contains("gpt-image")) s += 38
        else if (m.contains("flux")) s += 35
        else if (m.contains("dall-e-3")) s += 32
        else if (m.contains("gemini") && m.contains("image")) s += 30
        if (m.contains("preview") || m.contains("exp")) s -= 8
        return s
    }

    private fun scoreChatModel(taskType: RouteTaskType, modelId: String): Int {
        val m = modelId.lowercase()
        var score = 20

        // Penalize unstable preview / experimental / legacy / tiny models unless nothing else exists
        if (m.contains("deep-research")) score -= 80
        if (m.contains("preview") || m.contains("-exp") || m.contains("experimental")) score -= 12
        if (m.contains("deprecated") || m.contains("legacy")) score -= 30
        if (m.contains("lite") && taskType != RouteTaskType.GENERAL_CHAT) score -= 8
        if (m.contains("001") || m.contains("1.0")) score -= 10

        when (taskType) {
            RouteTaskType.VISION -> {
                if (isVisionCapable(m)) score += 60 else score -= 45
                when {
                    m.contains("gemini-2.5-flash") -> score += 35
                    m.contains("gemini-2.5-pro") -> score += 33
                    m.contains("gpt-4o") && !m.contains("mini") -> score += 34
                    m.contains("gpt-4.1") && !m.contains("mini") -> score += 34
                    m.contains("claude-3-7") || m.contains("claude-3.7") || m.contains("claude-sonnet-4") -> score += 32
                    m.contains("claude-3-5-sonnet") || m.contains("claude-3.5-sonnet") -> score += 30
                    m.contains("qwen-vl-max") || m.contains("qwen2.5-vl") -> score += 28
                    m.contains("gemini-2.0-flash") -> score += 28
                    m.contains("gpt-4o-mini") -> score += 24
                    m.contains("glm-4v") -> score += 22
                    m.contains("gemini-1.5") -> score += 20
                }
            }
            RouteTaskType.CODING -> {
                when {
                    m.contains("claude-sonnet-4") || m.contains("claude-4") -> score += 90
                    m.contains("claude-3-7") || m.contains("claude-3.7") -> score += 88
                    m.contains("claude-3-5-sonnet") || m.contains("claude-3.5-sonnet") -> score += 84
                    m.contains("gpt-5") -> score += 82
                    m.contains("gpt-4.1") && !m.contains("mini") -> score += 80
                    m.contains("gemini-2.5-pro") -> score += 80
                    m.contains("deepseek-coder") || m.contains("qwen3-coder") || m.contains("qwen2.5-coder") -> score += 78
                    m.contains("codex") -> score += 82
                    m.contains("deepseek-v3") || m.contains("deepseek-chat") -> score += 75
                    m.contains("o3") || m.contains("o4-mini") -> score += 74
                    m.contains("gpt-4o") && !m.contains("mini") -> score += 72
                    m.contains("gemini-2.5-flash") -> score += 68
                    m.contains("qwen-max") || m.contains("qwen3") -> score += 62
                    m.contains("deepseek-r1") || m.contains("deepseek-reasoner") -> score += 60
                    m.contains("gpt-4o-mini") || m.contains("gpt-4.1-mini") -> score += 52
                    m.contains("gemini-2.0-flash") -> score += 50
                }
            }
            RouteTaskType.DEEP_REASONING -> {
                when {
                    m.contains("o3") && !m.contains("mini") -> score += 92
                    m.contains("deepseek-r1") || m.contains("deepseek-reasoner") -> score += 90
                    m.contains("gemini-2.5-pro") -> score += 86
                    m.contains("o4-mini") || m.contains("o3-mini") -> score += 82
                    m.contains("o1") && !m.contains("mini") -> score += 80
                    m.contains("claude-3-7") || m.contains("claude-4") || m.contains("thinking") -> score += 78
                    m.contains("qwq") -> score += 76
                    m.contains("gpt-5") || m.contains("gpt-4.1") -> score += 68
                    m.contains("gemini-2.5-flash") -> score += 60
                    m.contains("deepseek-chat") || m.contains("deepseek-v3") -> score += 56
                }
            }
            RouteTaskType.DOCUMENT -> {
                when {
                    m.contains("gemini-2.5-pro") -> score += 85
                    m.contains("gemini-2.5-flash") -> score += 82
                    m.contains("claude-sonnet-4") || m.contains("claude-3-7") || m.contains("claude-3-5-sonnet") -> score += 80
                    m.contains("gpt-4.1") && !m.contains("mini") -> score += 78
                    m.contains("qwen-long") -> score += 82
                    m.contains("gemini-1.5-pro") -> score += 74
                    m.contains("gpt-4o") && !m.contains("mini") -> score += 72
                    m.contains("qwen-plus") || m.contains("qwen-max") -> score += 68
                    m.contains("moonshot") || m.contains("kimi") -> score += 70
                    m.contains("deepseek-chat") || m.contains("deepseek-v3") -> score += 64
                    m.contains("gemini-2.0-flash") -> score += 60
                    m.contains("gpt-4o-mini") -> score += 54
                }
            }
            RouteTaskType.GENERAL_CHAT -> {
                // Favor fast, stable, widely-supported chat models
                when {
                    m.contains("gemini-2.5-flash") && !m.contains("lite") -> score += 80
                    m.contains("gpt-4o-mini") -> score += 76
                    m.contains("gpt-4.1-mini") -> score += 76
                    m.contains("deepseek-chat") || m.contains("deepseek-v3") -> score += 75
                    m.contains("gemini-2.0-flash") && !m.contains("lite") -> score += 74
                    m.contains("claude-3-5-haiku") || m.contains("claude-3.5-haiku") -> score += 72
                    m.contains("qwen-plus") || m.contains("qwen-turbo") -> score += 70
                    m.contains("glm-4-flash") || m.contains("glm-4-plus") -> score += 68
                    m.contains("llama-3.3-70b") -> score += 66
                    m.contains("gpt-4o") -> score += 64
                    m.contains("gpt-4.1") -> score += 64
                    m.contains("claude-3-5-sonnet") || m.contains("claude-3-7") -> score += 62
                    m.contains("gemini-2.5-pro") -> score += 58
                    m.contains("gemini-1.5-flash") -> score += 55
                    m.contains("chat") -> score += 45
                    m.contains("instruct") -> score += 40
                    m.contains("flash") || m.contains("mini") -> score += 42
                }
                // Slight penalty for expensive/slow reasoning models on casual "你好"
                if (isReasoningModel(m)) score -= 22
            }
            else -> Unit
        }
        return score
    }

    private fun buildReason(taskType: RouteTaskType, providerName: String, model: String): String {
        return when (taskType) {
            RouteTaskType.VISION -> "视觉识图 · $providerName"
            RouteTaskType.CODING -> "编程/ZIP · $providerName"
            RouteTaskType.DOCUMENT -> "文档分析 · $providerName"
            RouteTaskType.DEEP_REASONING -> "深度推理 · $providerName"
            RouteTaskType.IMAGE_GEN -> "图像生成 · $providerName"
            RouteTaskType.VIDEO_GEN -> "视频生成 · $providerName"
            RouteTaskType.GENERAL_CHAT -> "自动优选 · $providerName"
        }
    }

    private val HTTP_402_REGEX = Regex("""\b402\b""")

    fun isAuthError(errorMessage: String): Boolean {
        val m = errorMessage.lowercase()
        return m.contains("401") ||
            m.contains("未授权") ||
            m.contains("unauthorized") ||
            m.contains("invalid_api_key") ||
            m.contains("api key 无效") ||
            m.contains("authentication")
    }

    fun isBillingError(errorMessage: String): Boolean {
        val m = errorMessage.lowercase()
        // Per-model rate limits / quotas (429) must NEVER blacklist an entire multi-model API key.
        if (m.contains("429") || m.contains("rate limit") || m.contains("请求过于频繁") || m.contains("配额已满")) {
            return false
        }
        return HTTP_402_REGEX.containsMatchIn(m) ||
            m.contains("payment required") ||
            m.contains("insufficient credits") ||
            m.contains("monthly included credits") ||
            m.contains("账户余额") ||
            m.contains("欠费") ||
            m.contains("免费推理额度不足")
    }

    fun isProviderWideError(errorMessage: String): Boolean =
        isAuthError(errorMessage) || isBillingError(errorMessage)

    fun isFallbackableError(errorMessage: String): Boolean {
        val m = errorMessage.lowercase()
        return m.contains("401") ||
            HTTP_402_REGEX.containsMatchIn(m) ||
            m.contains("403") ||
            m.contains("404") ||
            m.contains("400") ||
            m.contains("408") ||
            m.contains("429") ||
            m.contains("500") ||
            m.contains("502") ||
            m.contains("503") ||
            m.contains("504") ||
            m.contains("payment required") ||
            m.contains("insufficient_quota") ||
            m.contains("credits") ||
            m.contains("未授权") ||
            m.contains("无效") ||
            m.contains("权限") ||
            m.contains("受限") ||
            m.contains("地区") ||
            m.contains("不支持") ||
            m.contains("不存在") ||
            m.contains("频繁") ||
            m.contains("余额") ||
            m.contains("额度") ||
            m.contains("配额") ||
            m.contains("超时") ||
            m.contains("无法解析") ||
            m.contains("证书") ||
            m.contains("连接") ||
            m.contains("空响应") ||
            m.contains("空内容") ||
            m.contains("未收到内容") ||
            m.contains("请求异常") ||
            m.contains("中断") ||
            m.contains("unauthorized") ||
            m.contains("forbidden") ||
            m.contains("permission") ||
            m.contains("invalid_api_key") ||
            m.contains("authentication") ||
            m.contains("unsupported") ||
            m.contains("does not support") ||
            m.contains("quota") ||
            m.contains("rate limit") ||
            m.contains("not found") ||
            m.contains("model_not_found") ||
            m.contains("overloaded") ||
            m.contains("unavailable") ||
            m.contains("timeout") ||
            m.contains("timed out") ||
            m.contains("socket") ||
            m.contains("ssl") ||
            m.contains("reset") ||
            m.contains("eof") ||
            m.contains("broken pipe") ||
            m.contains("failed to connect") ||
            m.contains("unreachable") ||
            m.contains("network")
    }
}
