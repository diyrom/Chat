package com.example.routing

import com.example.speech.SttMode
import com.example.tts.TtsEngineType
import com.example.ui.theme.ThemeMode

sealed class AppCommand {
    data class DisableBelowVersion(val family: String, val maxVersionExclusive: Double) : AppCommand()
    data class DisableModelsByQuery(val query: String) : AppCommand()
    data class EnableModelsByQuery(val query: String) : AppCommand()
    data object EnableAllModels : AppCommand()
    data object ShowDisabledModels : AppCommand()
    data class InspectAllModels(
        val focusVideoOnly: Boolean = false,
        val refreshOnline: Boolean = false
    ) : AppCommand()
    data object ShowSupportedCommands : AppCommand()
    data class SetAutoRoute(val enabled: Boolean) : AppCommand()
    data class SetStreaming(val enabled: Boolean) : AppCommand()
    data class SetShowReasoning(val enabled: Boolean) : AppCommand()
    data class SetTtsAutoRead(val enabled: Boolean) : AppCommand()
    data class SetTtsSkipCode(val skip: Boolean) : AppCommand()
    data class SetTtsSpeechRate(val rate: Float) : AppCommand()
    data class SetTtsPitch(val pitch: Float) : AppCommand()
    data class SetTtsEngine(val engine: TtsEngineType) : AppCommand()
    data class SetSttMode(val mode: SttMode) : AppCommand()
    data class SetSystemPrompt(val prompt: String) : AppCommand()
    data class SetTheme(val mode: ThemeMode) : AppCommand()
    data class SetRecheckHours(val hours: Int) : AppCommand()
    data class OpenBrowser(val url: String? = null) : AppCommand()
    data class SetAutoWebSearch(val enabled: Boolean) : AppCommand()
    data object QueryWebCapabilityStatus : AppCommand()
}

/**
 * Deterministic local command parser allowing the user to control OmniChat's own
 * permissions, model blocklist ("小黑屋 / 手动禁用"), and preferences directly from chat or voice call.
 */
object AppControlAgent {

    private val PURE_QUESTION_GUARDS = listOf(
        "有没有", "是不是", "是否", "怎么", "如何", "为什么", "为何",
        "如果", "假如", "什么权限", "什么意思", "介绍一下", "什么是"
    )

    private val DISABLE_VERBS = listOf(
        "永久禁用", "手动禁用", "禁用掉", "禁用", "屏蔽掉", "屏蔽", "拉黑", "封禁", "停用",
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

    private val TURN_ON_VERBS = listOf("打开", "开启", "启用", "设为开", "打开一下", "显示", "开一下", "打开吧")
    private val TURN_OFF_VERBS = listOf("关闭", "关掉", "停用", "禁用", "隐藏", "设为关", "取消", "关一下", "关掉吧")

    private val VERSION_BELOW_REGEX = Regex(
        """([a-zA-Z]{2,20})\s*[-_ ]?\s*(\d+(?:\.\d+)?)\s*(?:版本)?\s*(?:以下|之前|更低|小于)"""
    )
    private val BELOW_VERSION_BEFORE_FAMILY_REGEX = Regex(
        """(?:(?:低于|小于)\s*(\d+(?:\.\d+)?)|(\d+(?:\.\d+)?)\s*(?:版本)?\s*(?:以下|之前))\s*(?:版本)?\s*的?\s*([a-zA-Z]{2,20})"""
    )
    private val LOWER_THAN_REGEX = Regex(
        """(?:低于|小于)\s*([a-zA-Z]{2,20})\s*[-_ ]?\s*(\d+(?:\.\d+)?)"""
    )
    private val NUMBER_REGEX = Regex("""(\d+(?:\.\d+)?)""")
    private val SYSTEM_PROMPT_REGEX = Regex(
        """^(?:请)?(?:帮我)?(?:把|将)?(?:全局)?(?:系统)?提示词(?:改成|改为|设为|设置为|换成)[：:\s]*(.+)$"""
    )

    private val URL_IN_TEXT_REGEX = Regex("""https?://[^\s<>"'，。！？；、）)]+""", RegexOption.IGNORE_CASE)
    private val DOMAIN_IN_TEXT_REGEX = Regex(
        """(?<![a-zA-Z0-9@/._-])((?:[a-zA-Z0-9-]+\.)+(?:com|cn|net|org|io|ai|dev|app|hk|tw|jp|uk|me|co|cc|tv|xyz|top|vip|gov|edu)(?::\d{2,5})?(?:/[^\s<>"'，。！？；、）)]*)?)""",
        RegexOption.IGNORE_CASE
    )

    fun detectCommand(rawPrompt: String): AppCommand? {
        val text = rawPrompt.trim()
        if (text.isEmpty() || text.length > 220) return null
        val lower = text.lowercase()

        // Help command listing what OmniChat can self-control
        if ((lower.contains("能控制") || lower.contains("可以控制") || lower.contains("支持哪些") || lower.contains("能改哪些") || lower.contains("控制指令")) &&
            (lower.contains("参数") || lower.contains("设置") || lower.contains("app") || lower.contains("软件") || lower.contains("指令"))
        ) {
            return AppCommand.ShowSupportedCommands
        }

        // System prompt direct override (allow longer text)
        SYSTEM_PROMPT_REGEX.find(text)?.let { match ->
            val nextPrompt = match.groupValues[1].trim()
            if (nextPrompt.length >= 2) {
                return AppCommand.SetSystemPrompt(nextPrompt)
            }
        }

        if (text.length > 120) return null

        // Allow status queries even when phrased with "哪些" (e.g. "看看哪些模型被禁用了")
        if (QUERY_VERBS.any { lower.contains(it) } &&
            QUERY_STATUS_TERMS.any { lower.contains(it) } &&
            !lower.contains("怎么") && !lower.contains("为什么") && !lower.contains("有没有")
        ) {
            return AppCommand.ShowDisabledModels
        }

        // Full model inventory inspection / video-model detection (e.g. "检测一下所有模型，看哪个能做视频，全部解析一遍给我")
        detectInspectModelsCommand(lower)?.let { return it }

        // Real-time capability queries about built-in browser / external web / auto search
        if (isWebCapabilityQuestion(lower)) {
            return AppCommand.QueryWebCapabilityStatus
        }

        // Pure capability/how-to questions should never execute mutations
        if (PURE_QUESTION_GUARDS.any { lower.contains(it) }) return null

        // Strip polite conversational wrappers ("能不能帮我...", "可不可以...", "...好吗？")
        val isPoliteRequest = lower.startsWith("能不能帮我") || lower.startsWith("可不可以帮我") ||
            lower.startsWith("能不能把") || lower.startsWith("可不可以把") ||
            lower.startsWith("帮我") || lower.startsWith("麻烦帮我") || lower.startsWith("请帮我")
        if (!isPoliteRequest && (lower.contains("能不能") || lower.contains("可不可以"))) {
            return null
        }

        val commandText = stripPoliteWrappers(text)
        val cmdLower = commandText.lowercase()

        // 1. Model version-range disable (e.g. "把 gemini 3.0 以下的模型全部禁用")
        if (DISABLE_VERBS.any { cmdLower.contains(it) } || cmdLower.contains("小黑屋")) {
            parseVersionBelow(cmdLower)?.let { (family, version) ->
                return AppCommand.DisableBelowVersion(family = family, maxVersionExclusive = version)
            }
        }

        // 2. Enable / release models
        if (ENABLE_VERBS.any { cmdLower.contains(it) } &&
            !containsPreferenceTarget(cmdLower)
        ) {
            if (cmdLower.contains("全部") || cmdLower.contains("所有") || cmdLower.contains("所有小黑屋")) {
                return AppCommand.EnableAllModels
            }
            val target = extractTargetToken(commandText, ENABLE_VERBS)
            if (target.isNotBlank()) {
                return AppCommand.EnableModelsByQuery(target)
            }
        }

        // 3. Explicit model disable by name/prefix (e.g. "把 gemini-2.0-flash 禁用", "以后不要用 xxx")
        if (DISABLE_VERBS.any { cmdLower.contains(it) } &&
            !containsPreferenceTarget(cmdLower)
        ) {
            val target = extractTargetToken(commandText, DISABLE_VERBS)
            if (target.isNotBlank()) {
                return AppCommand.DisableModelsByQuery(target)
            }
        }

        // 4. Open built-in browser (with optional safe http/https URL or domain)
        detectOpenBrowserCommand(text, cmdLower)?.let { return it }

        // 5. App preference toggles & settings
        return parsePreferenceCommand(cmdLower)
    }

    private fun stripPoliteWrappers(input: String): String {
        var s = input.trim().trimEnd('？', '?', '。', '！', '!', '，', ',')
        listOf("能不能帮我", "可不可以帮我", "麻烦帮我", "请帮我", "帮我", "能不能", "可不可以", "给我", "请")
            .forEach { prefix ->
                if (s.startsWith(prefix)) {
                    s = s.removePrefix(prefix).trim()
                }
            }
        listOf("好吗", "可以吗", "行吗", "好不好", "一下吧", "吧", "呀", "啊", "呢", "吗", "啦")
            .forEach { suffix ->
                if (s.endsWith(suffix) && s.length > suffix.length + 2) {
                    s = s.removeSuffix(suffix).trim()
                }
            }
        return s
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
            "跟随系统", "自动复检", "复检周期", "放风周期", "语速", "音调", "语音引擎",
            "语音播报", "语音识别", "系统提示词", "全局提示词",
            "自动联网搜索", "聊天自动联网", "自动联网", "联网搜索", "联网功能"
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
        if (lower.contains("自动联网搜索") || lower.contains("聊天自动联网") || lower.contains("自动联网") || lower.contains("联网功能") ||
            (lower.contains("联网搜索") && (turnOn || turnOff))
        ) {
            if (turnOn && !turnOff) return AppCommand.SetAutoWebSearch(true)
            if (turnOff && !turnOn) return AppCommand.SetAutoWebSearch(false)
        }
        if (lower.contains("流式输出") || lower.contains("流式响应") || lower.contains("流式")) {
            if (turnOn && !turnOff) return AppCommand.SetStreaming(true)
            if (turnOff && !turnOn) return AppCommand.SetStreaming(false)
        }
        if (lower.contains("思考过程") || lower.contains("推理过程")) {
            if (turnOn && !turnOff) return AppCommand.SetShowReasoning(true)
            if (turnOff && !turnOn) return AppCommand.SetShowReasoning(false)
        }
        if (lower.contains("自动朗读") || lower.contains("自动播报") || lower.contains("自动读")) {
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
        if (lower.contains("语速")) {
            NUMBER_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let { n ->
                if (n in 0.5f..2.0f) return AppCommand.SetTtsSpeechRate(n.coerceIn(0.6f, 1.6f))
            }
            return when {
                lower.contains("慢") || lower.contains("低") -> AppCommand.SetTtsSpeechRate(0.85f)
                lower.contains("快") || lower.contains("高") -> AppCommand.SetTtsSpeechRate(1.25f)
                lower.contains("正常") || lower.contains("默认") || lower.contains("恢复") -> AppCommand.SetTtsSpeechRate(1.0f)
                else -> null
            }
        }
        if (lower.contains("音调")) {
            NUMBER_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let { n ->
                if (n in 0.7f..1.3f) return AppCommand.SetTtsPitch(n.coerceIn(0.75f, 1.25f))
            }
            return when {
                lower.contains("低") || lower.contains("沉") -> AppCommand.SetTtsPitch(0.9f)
                lower.contains("高") || lower.contains("尖") -> AppCommand.SetTtsPitch(1.12f)
                lower.contains("正常") || lower.contains("默认") || lower.contains("恢复") -> AppCommand.SetTtsPitch(1.0f)
                else -> null
            }
        }
        if (lower.contains("语音播报") || lower.contains("语音引擎") || lower.contains("朗读引擎") || lower.contains("用系统语音") || lower.contains("用本机语音") || lower.contains("切换本机语音")) {
            return when {
                lower.contains("本机") || lower.contains("本地") || lower.contains("系统") -> AppCommand.SetTtsEngine(TtsEngineType.ANDROID_ENHANCED)
                lower.contains("gemini") -> AppCommand.SetTtsEngine(TtsEngineType.GEMINI_TTS)
                lower.contains("开源") || lower.contains("openai") -> AppCommand.SetTtsEngine(TtsEngineType.OPENAI_COMPATIBLE)
                else -> null
            }
        }
        if (lower.contains("语音识别")) {
            return when {
                lower.contains("本地") || lower.contains("离线") || lower.contains("sherpa") -> AppCommand.SetSttMode(SttMode.SHERPA_LOCAL)
                lower.contains("系统") || lower.contains("本机") -> AppCommand.SetSttMode(SttMode.SYSTEM_NATIVE)
                else -> null
            }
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
        val prefixes = listOf("把", "将", "让")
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

    fun extractModelVersion(modelId: String, family: String): Double? {
        val m = modelId.lowercase().trim()
        val f = Regex.escape(family.lowercase().trim())
        val regex = Regex("""(?:^|[/\-_\s])$f[-_ ]?(\d+(?:\.\d+)?)""")
        return regex.find(m)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    private fun detectInspectModelsCommand(lower: String): AppCommand.InspectAllModels? {
        if (!lower.contains("模型")) return null
        // Never hijack actual video creation or how-to/external knowledge questions
        val rejectTerms = listOf(
            "为什么", "如何", "怎么部署", "怎么申请", "怎么注册", "怎么用", "训练",
            "什么是", "介绍一下", "价格", "多少钱", "费用", "收费", "开源下载", "教程",
            "不要用", "禁用", "屏蔽", "拉黑", "解禁", "释放", "恢复", "放出来", "小黑屋"
        )
        if (rejectTerms.any { lower.contains(it) }) return null

        val probeVerbs = listOf("检测", "测试", "体检", "探测", "扫描", "刷新", "测一下", "验一下")
        val inspectVerbs = listOf("解析", "分析", "查看", "看看", "列出", "清单", "列表", "检查", "盘点", "汇总", "总结", "说明", "干嘛", "做什么", "用途", "都有哪些", "有哪些", "有什么")
        val allScopeTerms = listOf("所有模型", "全部模型", "全模型", "模型列表", "模型清单", "每个模型", "全部解析", "全部列出", "所有接口")
        val videoAskTerms = listOf("哪个模型能", "哪些模型能", "哪个模型可以", "哪些模型可以", "哪个模型支持", "哪些模型支持", "有没有能做视频", "有没有视频模型", "哪个能做视频", "哪个可以做视频", "能做视频的模型", "制作视频的模型", "生成视频的模型", "支持视频的模型")

        val wantsRefresh = probeVerbs.any { lower.contains(it) }
        val asksVideo = lower.contains("视频") && videoAskTerms.any { lower.contains(it) }
        val asksAll = allScopeTerms.any { lower.contains(it) } ||
            ((wantsRefresh || inspectVerbs.any { lower.contains(it) }) &&
                (lower.contains("所有") || lower.contains("全部") || lower.contains("每个") || lower.contains("都有") || lower.contains("列表")))
        val asksPurpose = (lower.contains("做什么") || lower.contains("干嘛") || lower.contains("用途") || lower.contains("解析")) &&
            (lower.contains("哪个") || lower.contains("哪些") || lower.contains("全部") || lower.contains("所有") || lower.contains("模型"))
        val asksMyModels = (lower.contains("我") || lower.contains("app") || lower.contains("软件") || lower.contains("当前") || lower.contains("现在")) &&
            (lower.contains("有哪些模型") || lower.contains("有什么模型") || lower.contains("有哪些可用模型"))

        if (!asksAll && !asksVideo && !asksPurpose && !asksMyModels) return null
        val focusVideoOnly = asksVideo && !asksAll && !asksPurpose && !lower.contains("全部") && !lower.contains("所有")
        return AppCommand.InspectAllModels(
            focusVideoOnly = focusVideoOnly,
            refreshOnline = wantsRefresh
        )
    }

    private fun isWebCapabilityQuestion(lower: String): Boolean {
        val mentionsWebOrBrowser = listOf(
            "外网", "联网", "上网", "实时访问", "实时搜索", "实时联网", "内置浏览器", "自带浏览器"
        ).any { lower.contains(it) }
        if (!mentionsWebOrBrowser) return false
        // Exclude actual search tasks like "联网搜索今天的金价" or "帮我上网查一下"
        val isSearchAction = listOf("查一下", "搜一下", "搜索一下", "帮我查", "帮我搜", "查查", "搜搜").any {
            lower.contains(it)
        }
        if (isSearchAction && !lower.contains("权限") && !lower.contains("吗")) return false
        // Exclude explicit toggle commands like "打开自动联网搜索"
        val isToggleAction = (lower.contains("开启") || lower.contains("打开") || lower.contains("关闭") || lower.contains("关掉") || lower.contains("停用")) &&
            !lower.contains("吗") && !lower.contains("有没有") && !lower.contains("能不能") && !lower.contains("可不可以")
        if (isToggleAction) return false
        val asksCapability = listOf(
            "权限", "有没有", "有吗", "能吗", "可以吗", "能不能", "可不可以", "支持吗",
            "是否", "具备", "没有这个功能", "无法实现", "怎么联网", "联网了吗", "访问外网了"
        ).any { lower.contains(it) } ||
            ((lower.contains("外网") || lower.contains("内置浏览器")) && (lower.contains("吗") || lower.contains("没") || lower.contains("了")))
        return asksCapability
    }

    private fun detectOpenBrowserCommand(original: String, lower: String): AppCommand.OpenBrowser? {
        // Guard against complaints/questions or closing commands
        if (listOf("关闭", "关掉", "退出", "设置", "配置", "刚才", "为什么", "怎么", "说没", "没权限").any { lower.contains(it) }) {
            return null
        }
        val explicitUrl = extractSafeUrlOrDomain(original)
        val mentionsBrowser = lower.contains("浏览器")
        val openVerbs = listOf("打开", "开启", "进入", "启动", "跳到", "跳转", "去", "用")
        val visitVerbs = listOf("访问", "浏览", "打开", "进入", "去")

        if (mentionsBrowser && openVerbs.any { lower.contains(it) }) {
            return AppCommand.OpenBrowser(url = explicitUrl)
        }
        if (explicitUrl != null && visitVerbs.any { lower.contains(it) } &&
            !lower.contains("总结") && !lower.contains("分析") && !lower.contains("翻译") && !lower.contains("读取")
        ) {
            return AppCommand.OpenBrowser(url = explicitUrl)
        }
        return null
    }

    fun extractSafeUrlOrDomain(raw: String): String? {
        URL_IN_TEXT_REGEX.find(raw)?.value?.trimEnd('.', ',', ';', ':', ')', ']', '}')?.let { return it }
        DOMAIN_IN_TEXT_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { dom ->
            val lower = dom.lowercase()
            // Avoid mistaking file names like "app.kt" or "model.onnx" for websites
            if (!lower.endsWith(".kt") && !lower.endsWith(".onnx") && !lower.endsWith(".apk")) {
                return "https://$dom"
            }
        }
        return null
    }

    const val SUPPORTED_COMMANDS_SUMMARY: String = """我已具备本地自控权限，你可以直接在**对话框或语音通话**里对我说：

• **内置浏览器与联网**：「打开内置浏览器」「用内置浏览器访问 github.com」「开启/关闭聊天自动联网搜索」「你现在有没有外网权限」
• **全量模型检测与解析**：「检测所有模型」「帮我看看哪个模型能做视频」「解析所有模型的用途」「看看我有哪些可用模型」
• **模型屏蔽/恢复**：「把 gemini 3.0 以下的模型全部禁用」「以后不要用 gemini-2.0-flash」「恢复 gemini」「把小黑屋所有模型放出来」「看看哪些模型被禁用了」
• **路由与输出**：「打开/关闭万阳路由」「打开/关闭流式输出」「显示/隐藏思考过程」
• **语音与识别**：「打开/关闭自动播报」「语速调慢/调快/设为1.2」「音调低一点/正常」「切换本机语音播报」「语音识别切换到本地/系统」
• **界面与提示词**：「切换浅色/深色/跟随系统模式」「把自动复检周期设为3天」「把系统提示词改成……（内容）」"""

    private val STOP_WORDS = setOf("ai", "app", "ban", "ok", "api", "key", "tts", "stt", "ver", "version")
}
