package com.example.routing

import com.example.ui.theme.ThemeMode

sealed class AppCommand {
    data class DisableBelowVersion(val family: String, val maxVersionExclusive: Double) : AppCommand()
    data class DisableModelsByQuery(val query: String) : AppCommand()
    data class EnableModelsByQuery(val query: String) : AppCommand()
    data object EnableAllModels : AppCommand()
    data object ShowDisabledModels : AppCommand()
    data class SetAutoRoute(val enabled: Boolean) : AppCommand()
    data class SetStreaming(val enabled: Boolean) : AppCommand()
    data class SetShowReasoning(val enabled: Boolean) : AppCommand()
    data class SetTtsAutoRead(val enabled: Boolean) : AppCommand()
    data class SetTtsSkipCode(val skip: Boolean) : AppCommand()
    data class SetTheme(val mode: ThemeMode) : AppCommand()
    data class SetRecheckHours(val hours: Int) : AppCommand()
}

/**
 * Deterministic local command parser allowing the user to control OmniChat's own
 * permissions, model blocklist ("小黑屋 / 永久禁用"), and preferences directly from chat.
 */
object AppControlAgent {

    private val QUESTION_GUARDS = listOf(
        "有没有", "可不可以", "能不能", "是不是", "是否", "怎么", "如何",
        "为什么", "为何", "如果", "假如", "吗", "呢", "？", "?", "什么权限", "什么意思"
    )

    private val DISABLE_VERBS = listOf(
        "永久禁用", "禁用掉", "禁用", "屏蔽掉", "屏蔽", "拉黑", "封禁", "停用",
        "关小黑屋", "关进小黑屋", "放进小黑屋", "扔进小黑屋", "加入小黑屋",
        "关到小黑屋", "ban掉", "ban ", "以后不要用", "以后不用", "不要再用", "不再使用"
    )

    private val ENABLE_VERBS = listOf(
        "解除禁用", "取消禁用", "取消屏蔽", "解除屏蔽", "移出小黑屋", "放出小黑屋",
        "释放出小黑屋", "释放", "放出来", "解禁", "重新启用", "恢复启用", "恢复"
    )

    private val QUERY_STATUS_TERMS = listOf(
        "小黑屋", "禁用", "屏蔽", "拉黑", "冷冻", "停用"
    )

    private val QUERY_VERBS = listOf(
        "查看", "看看", "有哪些", "哪些模型", "列出", "列表", "清单"
    )

    private val TURN_ON_VERBS = listOf("打开", "开启", "启用", "设为开", "打开一下", "显示")
    private val TURN_OFF_VERBS = listOf("关闭", "关掉", "停用", "禁用", "隐藏", "设为关", "取消")

    private val VERSION_BELOW_REGEX = Regex(
        """([a-zA-Z]{2,20})\s*[-_ ]?\s*(\d+(?:\.\d+)?)\s*(?:版本)?\s*(?:以下|之前|更低|小于)"""
    )
    private val BELOW_VERSION_BEFORE_FAMILY_REGEX = Regex(
        """(?:(?:低于|小于)\s*(\d+(?:\.\d+)?)|(\d+(?:\.\d+)?)\s*(?:版本)?\s*(?:以下|之前))\s*(?:版本)?\s*的?\s*([a-zA-Z]{2,20})"""
    )
    private val LOWER_THAN_REGEX = Regex(
        """(?:低于|小于)\s*([a-zA-Z]{2,20})\s*[-_ ]?\s*(\d+(?:\.\d+)?)"""
    )

    fun detectCommand(rawPrompt: String): AppCommand? {
        val text = rawPrompt.trim()
        if (text.isEmpty() || text.length > 100) return null
        val lower = text.lowercase()

        // Allow status queries even when phrased with "哪些" (e.g. "看看哪些模型被禁用了")
        if (QUERY_VERBS.any { lower.contains(it) } &&
            QUERY_STATUS_TERMS.any { lower.contains(it) } &&
            !lower.contains("怎么") && !lower.contains("为什么") && !lower.contains("有没有")
        ) {
            return AppCommand.ShowDisabledModels
        }

        // Do not hijack general questions / explanations about capabilities
        if (QUESTION_GUARDS.any { lower.contains(it) }) return null

        // 1. Model version-range disable (e.g. "把 gemini 3.0 以下的模型全部禁用")
        if (DISABLE_VERBS.any { lower.contains(it) } || lower.contains("小黑屋")) {
            parseVersionBelow(lower)?.let { (family, version) ->
                return AppCommand.DisableBelowVersion(family = family, maxVersionExclusive = version)
            }
        }

        // 2. Enable / release models
        if (ENABLE_VERBS.any { lower.contains(it) } &&
            !containsPreferenceTarget(lower)
        ) {
            if (lower.contains("全部") || lower.contains("所有") || lower.contains("所有小黑屋")) {
                return AppCommand.EnableAllModels
            }
            val target = extractTargetToken(text, ENABLE_VERBS)
            if (target.isNotBlank()) {
                return AppCommand.EnableModelsByQuery(target)
            }
        }

        // 3. Explicit model disable by name/prefix (e.g. "把 gemini-2.0-flash 禁用", "以后不要用 xxx")
        if (DISABLE_VERBS.any { lower.contains(it) } &&
            !containsPreferenceTarget(lower)
        ) {
            val target = extractTargetToken(text, DISABLE_VERBS)
            if (target.isNotBlank()) {
                return AppCommand.DisableModelsByQuery(target)
            }
        }

        // 4. App preference toggles & settings
        return parsePreferenceCommand(lower)
    }

    private fun parseVersionBelow(lower: String): Pair<String, Double>? {
        VERSION_BELOW_REGEX.find(lower)?.let { m ->
            val family = m.groupValues[1].lowercase()
            val ver = m.groupValues[2].toDoubleOrNull()
            if (ver != null && ver > 0.0 && ver < 100.0 && family !in STOP_WORDS) {
                return family to ver
            }
        }
        BELOW_VERSION_BEFORE_FAMILY_REGEX.find(lower)?.let { m ->
            val verStr = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val ver = verStr.toDoubleOrNull()
            val family = m.groupValues[3].lowercase()
            if (ver != null && ver > 0.0 && ver < 100.0 && family !in STOP_WORDS) {
                return family to ver
            }
        }
        LOWER_THAN_REGEX.find(lower)?.let { m ->
            val family = m.groupValues[1].lowercase()
            val ver = m.groupValues[2].toDoubleOrNull()
            if (ver != null && ver > 0.0 && ver < 100.0 && family !in STOP_WORDS) {
                return family to ver
            }
        }
        return null
    }

    private fun containsPreferenceTarget(lower: String): Boolean {
        val targets = listOf(
            "万阳路由", "智能路由", "自动路由", "流式输出", "流式", "思考过程", "推理过程",
            "自动朗读", "自动播报", "跳过代码", "深色模式", "暗黑模式", "浅色模式", "明亮模式",
            "跟随系统", "自动复检", "复检周期", "放风周期"
        )
        return targets.any { lower.contains(it) }
    }

    private fun parsePreferenceCommand(lower: String): AppCommand? {
        val turnOn = TURN_ON_VERBS.any { lower.contains(it) }
        val turnOff = TURN_OFF_VERBS.any { lower.contains(it) }

        if (lower.contains("万阳路由") || lower.contains("智能路由") || lower.contains("自动路由")) {
            if (turnOn && !turnOff) return AppCommand.SetAutoRoute(true)
            if (turnOff && !turnOn) return AppCommand.SetAutoRoute(false)
        }
        if (lower.contains("流式输出") || lower.contains("流式响应") || lower.contains("流式")) {
            if (turnOn && !turnOff) return AppCommand.SetStreaming(true)
            if (turnOff && !turnOn) return AppCommand.SetStreaming(false)
        }
        if (lower.contains("思考过程") || lower.contains("推理过程")) {
            if (turnOn && !turnOff) return AppCommand.SetShowReasoning(true)
            if (turnOff && !turnOn) return AppCommand.SetShowReasoning(false)
        }
        if (lower.contains("自动朗读") || lower.contains("自动播报")) {
            if (turnOn && !turnOff) return AppCommand.SetTtsAutoRead(true)
            if (turnOff && !turnOn) return AppCommand.SetTtsAutoRead(false)
        }
        if (lower.contains("跳过代码") && (lower.contains("朗读") || lower.contains("播报") || turnOn || turnOff)) {
            if (turnOn && !turnOff) return AppCommand.SetTtsSkipCode(true)
            if (turnOff && !turnOn) return AppCommand.SetTtsSkipCode(false)
        }
        if (lower.contains("朗读包含代码") || lower.contains("播报包含代码")) {
            return AppCommand.SetTtsSkipCode(false)
        }
        if (lower.contains("深色模式") || lower.contains("暗色模式") || lower.contains("暗黑模式") || lower.contains("深色主题")) {
            return AppCommand.SetTheme(ThemeMode.DARK)
        }
        if (lower.contains("浅色模式") || lower.contains("亮色模式") || lower.contains("明亮模式") || lower.contains("浅色主题")) {
            return AppCommand.SetTheme(ThemeMode.LIGHT)
        }
        if (lower.contains("跟随系统") && (lower.contains("主题") || lower.contains("模式") || lower.contains("切换") || lower.contains("改成") || lower.contains("设为"))) {
            return AppCommand.SetTheme(ThemeMode.SYSTEM)
        }
        if (lower.contains("自动复检") || lower.contains("复检周期") || lower.contains("放风周期")) {
            return when {
                lower.contains("仅手动") || lower.contains("关闭") || lower.contains("关掉") -> AppCommand.SetRecheckHours(0)
                lower.contains("6小时") || lower.contains("6 小时") -> AppCommand.SetRecheckHours(6)
                lower.contains("7天") || lower.contains("7 天") || lower.contains("一周") -> AppCommand.SetRecheckHours(168)
                lower.contains("3天") || lower.contains("3 天") -> AppCommand.SetRecheckHours(72)
                lower.contains("1天") || lower.contains("1 天") || lower.contains("每天") || lower.contains("24小时") -> AppCommand.SetRecheckHours(24)
                else -> null
            }
        }
        return null
    }

    private fun extractTargetToken(original: String, verbs: List<String>): String {
        var cleaned = original.trim()
        val prefixes = listOf("请帮我", "麻烦帮我", "帮我", "给我", "请", "把", "将", "让")
        prefixes.forEach { p ->
            if (cleaned.startsWith(p)) cleaned = cleaned.removePrefix(p).trim()
        }
        // Prefer an explicit model-like ASCII token if present (e.g. "gemini-2.0-flash", "deepseek-ai/DeepSeek-V3")
        val asciiModelRegex = Regex("""[a-zA-Z0-9][a-zA-Z0-9._:/\-]{1,}""")
        asciiModelRegex.findAll(cleaned)
            .map { it.value.trim(' ', '，', '。', ',', '.', '、') }
            .firstOrNull { it.lowercase() !in STOP_WORDS && it.length >= 2 }
            ?.let { return it }

        // Fallback: strip verbs and Chinese filler words
        var fallback = cleaned.lowercase()
        verbs.sortedByDescending { it.length }.forEach { fallback = fallback.replace(it.lowercase(), " ") }
        listOf("全部", "所有", "这个", "那个", "该", "模型", "以后", "永远", "直接", "都", "给", "掉", "了", "一下", "的", "里", "中").forEach {
            fallback = fallback.replace(it, " ")
        }
        return fallback.trim().take(48)
    }

    /**
     * Extracts the numeric version for a given model family from a model ID, e.g.:
     *   extractModelVersion("gemini-2.5-flash", "gemini") == 2.5
     *   extractModelVersion("models/gemini-3-flash-preview", "gemini") == 3.0
     *   extractModelVersion("google/gemini-3.1-pro-preview", "gemini") == 3.1
     */
    fun extractModelVersion(modelId: String, family: String): Double? {
        val m = modelId.lowercase().trim()
        val f = Regex.escape(family.lowercase().trim())
        val regex = Regex("""(?:^|[/\-_\s])$f[-_ ]?(\d+(?:\.\d+)?)""")
        return regex.find(m)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    private val STOP_WORDS = setOf("ai", "app", "ban", "ok", "api", "key", "tts", "stt", "ver", "version")
}
