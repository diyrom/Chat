package com.example.tts

/**
 * Cleans Markdown, code blocks, URLs, emojis, and raw symbols so TTS never reads
 * awkward tokens like "星号", "井号", "逗号", "斜杠", or raw code syntax aloud.
 */
object SpeechTextCleaner {

    private val FENCED_CODE_REGEX = Regex("```([a-zA-Z0-9_+#.-]*)\\s*[\\s\\S]*?```")
    private val UNCLOSED_CODE_REGEX = Regex("```[a-zA-Z0-9_+#.-]*\\s*[\\s\\S]*$")
    private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
    private val MD_IMAGE_REGEX = Regex("!\\[([^\\]]*)\\]\\([^)]+\\)")
    private val MD_LINK_REGEX = Regex("\\[([^\\]]+)\\]\\([^)]+\\)")
    private val URL_REGEX = Regex("https?://[^\\s)\\]>]+")
    private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val TABLE_SEP_REGEX = Regex("(?m)^\\s*\\|?[\\s:|-]+\\|\\s*$")
    private val HEADING_REGEX = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
    private val QUOTE_REGEX = Regex("(?m)^\\s*>+\\s*")
    private val BULLET_REGEX = Regex("(?m)^\\s*[-*+•·]\\s+")
    private val NUMBERED_LIST_REGEX = Regex("(?m)^\\s*\\d+[.)、]\\s+")
    private val EMPHASIS_REGEX = Regex("(\\*\\*|__|\\*|_|~~)")
    private val EXTRA_SYMBOLS_REGEX = Regex("[\\|\\[\\]{}<>~^_=+*#@$%&\\\\/`\"'“”‘’「」『』【】《》（）()]+")
    private val EMOJI_AND_MISC_REGEX = Regex("[\\p{So}\\p{Sk}\\p{Cn}]+")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]+")
    private val SENTENCE_SPLIT_REGEX = Regex("[。！？!?；;\\n]+")
    private val CLAUSE_SPLIT_REGEX = Regex("[，,、：:]+")

    data class SpeechSegment(
        val text: String,
        val pauseAfterMs: Long
    )

    fun cleanForSpeech(
        raw: String,
        skipCodeBlocks: Boolean = true
    ): String {
        if (raw.isBlank()) return ""
        var text = raw

        // Remove reasoning blocks if any leaked in
        text = THINK_BLOCK_REGEX.replace(text, " ")

        // Replace fenced code blocks with a concise human phrase instead of reading syntax
        text = FENCED_CODE_REGEX.replace(text) { match ->
            if (skipCodeBlocks) {
                val lang = match.groupValues.getOrNull(1).orEmpty().trim()
                val label = friendlyLanguageName(lang)
                if (label.isNotEmpty()) "\n这里有一段${label}代码，请在屏幕上查看。\n"
                else "\n这里有一段代码，请在屏幕上查看。\n"
            } else {
                "\n代码内容略过。\n"
            }
        }
        text = UNCLOSED_CODE_REGEX.replace(text, "\n这里有一段代码，请在屏幕上查看。\n")

        // Remove markdown table separator lines and turn cell pipes into natural pauses
        text = TABLE_SEP_REGEX.replace(text, " ")
        text = text.replace("|", "，")

        // Markdown images and links -> keep human readable label only
        text = MD_IMAGE_REGEX.replace(text) { m -> m.groupValues[1].ifBlank { "" } }
        text = MD_LINK_REGEX.replace(text) { m -> m.groupValues[1] }
        text = URL_REGEX.replace(text, " 链接 ")
        text = HTML_TAG_REGEX.replace(text, " ")

        // Inline code: keep short natural identifier words without backticks
        text = INLINE_CODE_REGEX.replace(text) { m ->
            val inner = m.groupValues[1].trim()
            if (inner.length > 32 && inner.any { it in setOf('{', '}', ';', '(', ')', '=') }) {
                "代码片段"
            } else {
                " ${inner.replace('_', ' ')} "
            }
        }

        // Strip markdown structural prefixes & emphasis markers
        text = HEADING_REGEX.replace(text, "")
        text = QUOTE_REGEX.replace(text, "")
        text = BULLET_REGEX.replace(text, "")
        text = NUMBERED_LIST_REGEX.replace(text, "")
        text = EMPHASIS_REGEX.replace(text, "")

        // Normalize temperatures, percentages, ranges, and weather units BEFORE stripping symbols
        text = normalizeSpokenUnits(text)

        // Remove emojis and decorative / spoken-unfriendly symbols
        text = EMOJI_AND_MISC_REGEX.replace(text, " ")
        text = text.replace("—", "，").replace("–", "，").replace("...", "。").replace("……", "。")
        text = text.replace(" - ", "，").replace("--", "，")
        text = EXTRA_SYMBOLS_REGEX.replace(text, " ")

        // Normalize punctuation & spaces
        text = text.replace(Regex("[，,、：:]{2,}"), "，")
        text = text.replace(Regex("[。！？!?；;]{2,}"), "。")
        text = MULTI_SPACE_REGEX.replace(text, " ")
        text = text.replace(Regex(" *\\n+ *"), "\n")
        return text.trim()
    }

    /**
     * Converts scientific/weather symbols into natural spoken Chinese before punctuation stripping:
     * - "18°C ~ 26°C" -> "18到26度", "-5°C" -> "零下5度", "25℃" -> "25度"
     * - "80%" -> "百分之80", "30%~60%" -> "百分之30到60"
     * - "12 km/h" -> "每小时12公里", "5 mm" -> "5毫米"
     */
    fun normalizeSpokenUnits(input: String): String {
        var text = input
        // Temperature range: e.g. 18°C ~ 26°C, -3~5℃, 18°C-26°C
        text = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*[Cc]|℃)?\\s*(?:~|～|—|–|至|到|\\s-\\s)\\s*(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*[Cc]|℃)")
            .replace(text) { m ->
                "${spokenNumberWithSign(m.groupValues[1])}到${spokenNumberWithSign(m.groupValues[2])}度"
            }
        // Single temperature: -5°C / 25℃ / 25 °C
        text = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*[Cc]|℃)")
            .replace(text) { m -> "${spokenNumberWithSign(m.groupValues[1])}度" }
        // Fahrenheit
        text = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:°\\s*[Ff]|℉)")
            .replace(text) { m -> "${spokenNumberWithSign(m.groupValues[1])}华氏度" }
        // Generic degree symbol attached to number
        text = Regex("(-?\\d+(?:\\.\\d+)?)\\s*°")
            .replace(text) { m -> "${spokenNumberWithSign(m.groupValues[1])}度" }
        // Standalone degree units if any remain
        text = text.replace(Regex("°\\s*[Cc]|℃"), "摄氏度")
        text = text.replace(Regex("°\\s*[Ff]|℉"), "华氏度")

        // Percentage range: e.g. 30%~60%, 30% ~ 60%
        text = Regex("(\\d+(?:\\.\\d+)?)\\s*[%％]?\\s*(?:~|～|—|–|至|到)\\s*(\\d+(?:\\.\\d+)?)\\s*[%％]")
            .replace(text) { m -> "百分之${m.groupValues[1]}到${m.groupValues[2]}" }
        // Single percentage: e.g. 80%, 100%, 45％ -> 百分之80, 百分之100, 百分之45
        text = Regex("(\\d+(?:\\.\\d+)?)\\s*[%％]")
            .replace(text) { m -> "百分之${m.groupValues[1]}" }

        // Common weather units
        text = Regex("(\\d+(?:\\.\\d+)?)\\s*km/h", RegexOption.IGNORE_CASE)
            .replace(text) { m -> "每小时${m.groupValues[1]}公里" }
        text = Regex("(\\d+(?:\\.\\d+)?)\\s*m/s", RegexOption.IGNORE_CASE)
            .replace(text) { m -> "每秒${m.groupValues[1]}米" }
        text = Regex("(\\d+(?:\\.\\d+)?)\\s*mm\\b", RegexOption.IGNORE_CASE)
            .replace(text) { m -> "${m.groupValues[1]}毫米" }

        // Generic numeric tilde range: 10~20 -> 10到20
        text = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:~|～)\\s*(-?\\d+(?:\\.\\d+)?)")
            .replace(text) { m -> "${m.groupValues[1]}到${m.groupValues[2]}" }
        return text
    }

    private fun spokenNumberWithSign(raw: String): String {
        return if (raw.startsWith("-")) "零下${raw.removePrefix("-")}" else raw
    }

    /**
     * Splits cleaned text into punctuation-free spoken segments paired with natural pause
     * durations so TTS voices NEVER pronounce "逗号" or "句号" and sound naturally paced.
     */
    fun toSpeechSegments(
        raw: String,
        skipCodeBlocks: Boolean = true
    ): List<SpeechSegment> {
        val cleaned = cleanForSpeech(raw, skipCodeBlocks)
        if (cleaned.isBlank()) return emptyList()

        val result = mutableListOf<SpeechSegment>()
        val sentences = SENTENCE_SPLIT_REGEX.split(cleaned)
        for (sentence in sentences) {
            val s = sentence.trim()
            if (s.isEmpty()) continue
            val clauses = CLAUSE_SPLIT_REGEX.split(s).map { stripAllEdgePunctuation(it) }
                .filter { it.isNotBlank() && containsSpeakableChar(it) }
            if (clauses.isEmpty()) continue
            clauses.forEachIndexed { idx, clause ->
                val isLastClause = idx == clauses.lastIndex
                val pause = if (isLastClause) 240L else 120L
                // Further keep segments <= 160 chars for responsive synthesis & streaming feel
                if (clause.length <= 160) {
                    result.add(SpeechSegment(clause, pause))
                } else {
                    var start = 0
                    while (start < clause.length) {
                        val end = (start + 150).coerceAtMost(clause.length)
                        val chunk = clause.substring(start, end).trim()
                        if (chunk.isNotEmpty()) {
                            result.add(SpeechSegment(chunk, if (end == clause.length) pause else 90L))
                        }
                        start = end
                    }
                }
            }
        }
        return result
    }

    /**
     * Cleans Markdown/code/URLs/symbols while KEEPING natural prosody punctuation (，。！？)
     * so neural voices (Gemini TTS, CosyVoice2, Kokoro, Fish Speech, OpenAI) render authentic
     * human breathing, questioning rise, and warm sentence cadence.
     */
    fun toNaturalText(
        raw: String,
        skipCodeBlocks: Boolean = true
    ): String {
        val cleaned = cleanForSpeech(raw, skipCodeBlocks)
        if (cleaned.isBlank()) return ""
        return cleaned
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() && containsSpeakableChar(it) }
            .joinToString("\n") { line ->
                val last = line.last()
                if (last in setOf('。', '！', '？', '!', '?', '；', ';')) line else "$line。"
            }
            .replace(Regex("。+"), "。")
            .trim()
    }

    /**
     * Groups text by full sentences (not every comma) for Android TextToSpeech so modern
     * sentence-level engines produce much smoother, less choppy intonation.
     */
    fun toSentenceSegments(
        raw: String,
        skipCodeBlocks: Boolean = true
    ): List<SpeechSegment> {
        val cleaned = cleanForSpeech(raw, skipCodeBlocks)
        if (cleaned.isBlank()) return emptyList()
        val result = mutableListOf<SpeechSegment>()
        val sentences = SENTENCE_SPLIT_REGEX.split(cleaned)
        for (sentence in sentences) {
            val s = sentence.trim()
                .replace(Regex("[，,、：:]+"), "，")
                .trim('，', ',', '、', '：', ':', ' ')
            if (s.isEmpty() || !containsSpeakableChar(s)) continue
            if (s.length <= 220) {
                result.add(SpeechSegment(s, 180L))
            } else {
                var start = 0
                while (start < s.length) {
                    val maxEnd = (start + 200).coerceAtMost(s.length)
                    val cut = if (maxEnd < s.length) {
                        s.lastIndexOf('，', maxEnd).takeIf { it > start + 40 } ?: maxEnd
                    } else maxEnd
                    val chunk = s.substring(start, cut).trim('，', ' ')
                    if (chunk.isNotEmpty() && containsSpeakableChar(chunk)) {
                        result.add(SpeechSegment(chunk, if (cut == s.length) 180L else 60L))
                    }
                    start = if (cut < s.length && s[cut] == '，') cut + 1 else cut
                }
            }
        }
        return result
    }

    private fun stripAllEdgePunctuation(text: String): String {
        return text
            .replace(Regex("[，,、。！？!?;；:：\\.]+"), " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    private fun containsSpeakableChar(text: String): Boolean {
        return text.any { it.isLetterOrDigit() }
    }

    private fun friendlyLanguageName(lang: String): String = when (lang.lowercase()) {
        "kt", "kotlin" -> "Kotlin "
        "java" -> "Java "
        "py", "python" -> "Python "
        "js", "javascript" -> "JavaScript "
        "ts", "typescript" -> "TypeScript "
        "go" -> "Go "
        "rs", "rust" -> "Rust "
        "cpp", "c++" -> "C++ "
        "c" -> "C "
        "sql" -> "SQL "
        "json" -> "JSON "
        "xml" -> "XML "
        "html" -> "HTML "
        "css" -> "CSS "
        "sh", "bash", "shell" -> "Shell "
        "yaml", "yml" -> "YAML "
        else -> ""
    }
}
