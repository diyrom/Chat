package com.example.speech

/**
 * Lightweight pure-Kotlin Inverse Text Normalization (ITN) for Chinese ASR transcripts.
 * Converts spoken Chinese numerals (e.g. "三十三" -> "33", "八九六零" -> "8960",
 * "八千九百六十" -> "8960", "九一八零" -> "9180", "百分之二十五" -> "25%", "三点一四" -> "3.14")
 * while guarding common Chinese idioms and non-numeric expressions.
 */
object ChineseNumberItn {

    private val DIGIT_MAP = mapOf(
        '零' to '0', '〇' to '0', '洞' to '0',
        '一' to '1', '幺' to '1',
        '二' to '2', '两' to '2',
        '三' to '3',
        '四' to '4',
        '五' to '5',
        '六' to '6',
        '七' to '7',
        '八' to '8',
        '九' to '9'
    )

    private val BASIC_DIGIT_VALUES = mapOf(
        '零' to 0L, '〇' to 0L,
        '一' to 1L, '幺' to 1L,
        '二' to 2L, '两' to 2L,
        '三' to 3L,
        '四' to 4L,
        '五' to 5L,
        '六' to 6L,
        '七' to 7L,
        '八' to 8L,
        '九' to 9L
    )

    private val UNIT_VALUES = mapOf(
        '十' to 10L,
        '百' to 100L,
        '千' to 1000L
    )

    private val BIG_UNIT_VALUES = mapOf(
        '万' to 10_000L,
        '亿' to 100_000_000L
    )

    private const val PURE_DIGITS = "零〇一二三四五六七八九幺"
    private const val NUM_CHARS = "零〇一二三四五六七八九幺两十百千万亿"

    // Protect common idioms and phrases that happen to contain Chinese number characters
    private val PROTECTED_PHRASES = listOf(
        "千万不要", "千万别", "千方百计", "千言万语", "千千万万",
        "十全十美", "十万火急", "十分", "十足", "十拿九稳",
        "一举两得", "一心一意", "一清二楚", "一干二净", "一模一样",
        "一五一十", "一言九鼎", "一石二鸟", "一帆风顺", "一无所有",
        "二话不说", "三心二意", "三番五次", "四面八方", "五颜六色",
        "五花八门", "六神无主", "七上八下", "七零八落", "八九不离十",
        "九牛一毛", "万无一失", "百发百中", "百依百顺", "百年好合",
        "两全其美", "两两配对", "一一对应", "一点一滴", "一二线", "万一", "万阳"
    )

    private val PERCENT_REGEX = Regex("""百分之([$NUM_CHARS]+(?:点[$PURE_DIGITS]+)?)""")

    private val DECIMAL_REGEX = Regex(
        """([$NUM_CHARS]+)点([$PURE_DIGITS]+)(?![半钟整多差])"""
    )

    // Place-value Chinese numerals such as 三十三, 八千九百六十, 九千一百八十, 三千五, 一万二, 十一, 两百五十
    private val COMPOUND_REGEX = Regex(
        """(?:[${PURE_DIGITS}两]+(?:[十百千万亿][$NUM_CHARS]*)+|十[$PURE_DIGITS]+)"""
    )

    // Spoken consecutive digit strings of length >= 2 (e.g. 八九六零, 九一八零, 三三, 幺三八零零一三八零零零)
    private val DIGIT_SEQ_REGEX = Regex("""[$PURE_DIGITS]{2,}""")

    // Partial ITN artifacts where ASCII digits are directly adjacent to Chinese digits (e.g. 896零, 91八0, 3三)
    private val MIXED_DIGIT_REGEX = Regex("""(?:[0-9]+[$PURE_DIGITS]+|[$PURE_DIGITS]+[0-9]+)(?:[0-9$PURE_DIGITS]*)""")

    // Single Chinese digits (excl. bare "一" which is usually an article/adverb) before clear measurement units
    private val SINGLE_UNIT_REGEX = Regex(
        """(?<![$NUM_CHARS])([零〇二三四五六七八九两])(岁|厘米|毫米|公里|千克|公斤|毫升|毫安|赫兹|瓦|度|楼|层|室|栋|页|秒|分钟|小时|元|块|米|斤|号)(?!码|称)"""
    )

    // Explicitly normalize "我是/叫/号/码/价格/金额 + single Chinese digit"? Keep conservative: only digits >= 2 or compound.
    private val PHONE_CONTEXT_REGEX = Regex(
        """(电话|手机|密码|验证码|编号|订单|快递|车牌|工号|房号|门牌)([是：:\s]*)([${PURE_DIGITS}洞]{2,})"""
    )

    fun normalize(input: String): String {
        if (input.isBlank()) return input
        var text = input

        // 1. Temporarily mask protected idioms so they are never mangled
        val placeholders = mutableMapOf<String, String>()
        var maskIdx = 0
        for (phrase in PROTECTED_PHRASES) {
            if (text.contains(phrase)) {
                val token = "\uE000${maskIdx++}\uE001"
                placeholders[token] = phrase
                text = text.replace(phrase, token)
            }
        }

        // 2. Phone/code context where "洞" also means 0
        text = PHONE_CONTEXT_REGEX.replace(text) { m ->
            val digits = m.groupValues[3].map { DIGIT_MAP[it] ?: it }.joinToString("")
            "${m.groupValues[1]}${m.groupValues[2]}$digits"
        }

        // 3. Percentages (e.g., 百分之二十五 -> 25%, 百分之百 -> 100%, 百分之三点五 -> 3.5%)
        text = PERCENT_REGEX.replace(text) { m ->
            val body = m.groupValues[1]
            val formatted = when {
                body == "百" -> "100"
                body.contains('点') -> {
                    val intPart = body.substringBefore('点')
                    val fracPart = body.substringAfter('点')
                    "${convertNumberToken(intPart)}.${convertDigitString(fracPart)}"
                }
                else -> convertNumberToken(body)
            }
            if (formatted != null) "$formatted%" else m.value
        }

        // 4. Decimals (e.g., 三点一四 -> 3.14, 零点五 -> 0.5, 三十八点六 -> 38.6)
        text = DECIMAL_REGEX.replace(text) { m ->
            val intRaw = m.groupValues[1]
            val fracRaw = m.groupValues[2]
            // Avoid converting colloquial expressions like "一点" followed by non-digit context
            val intConverted = convertNumberToken(intRaw) ?: return@replace m.value
            val fracConverted = convertDigitString(fracRaw) ?: return@replace m.value
            "$intConverted.$fracConverted"
        }

        // 5. Compound place-value numerals (e.g., 八千九百六十 -> 8960, 三十三 -> 33, 三千五 -> 3500)
        text = COMPOUND_REGEX.replace(text) { m ->
            val raw = m.value
            // Guard standalone "一十" vs non-numeric phrasing like "两百" works fine
            val parsed = parseChineseCompoundNumber(raw) ?: return@replace raw
            parsed.toString()
        }

        // 6. Mixed ASCII + Chinese digit artifacts left behind by partial SenseVoice ITN (e.g. 896零 -> 8960)
        // Guard trailing "一" before classifiers/time words (e.g. "100一次", "2026一月")
        val trailingOneGuard = "次天个套份件位名年月周种款台部辆张本条句遍步点半起直定样般下会边共切只棵颗座栋间"
        text = MIXED_DIGIT_REGEX.replace(text) { m ->
            val raw = m.value
            val nextChar = text.getOrNull(m.range.last + 1)
            val keepTrailingOne = raw.length >= 2 &&
                raw.endsWith('一') &&
                raw[raw.lastIndex - 1] in '0'..'9' &&
                nextChar != null &&
                trailingOneGuard.contains(nextChar)
            if (keepTrailingOne) {
                raw.dropLast(1).map { ch -> DIGIT_MAP[ch] ?: ch }.joinToString("") + "一"
            } else {
                raw.map { ch -> DIGIT_MAP[ch] ?: ch }.joinToString("")
            }
        }

        // 7. Pure spoken digit strings (e.g., 八九六零 -> 8960, 九一八零 -> 9180, 三三 -> 33)
        text = DIGIT_SEQ_REGEX.replace(text) { m ->
            convertDigitString(m.value) ?: m.value
        }

        // 8. Clear single-digit + unit pairs (e.g., 八岁 -> 8岁, 五公里 -> 5公里, 九楼 -> 9楼)
        text = SINGLE_UNIT_REGEX.replace(text) { m ->
            val ch = m.groupValues[1][0]
            val unit = m.groupValues[2]
            val digit = DIGIT_MAP[ch] ?: return@replace m.value
            "$digit$unit"
        }

        // 9. Restore masked protected idioms
        for ((token, phrase) in placeholders) {
            text = text.replace(token, phrase)
        }

        return text
    }

    private fun convertNumberToken(raw: String): String? {
        if (raw.isBlank()) return null
        if (raw.all { it in PURE_DIGITS || it == '两' }) {
            return if (raw.length == 1) {
                DIGIT_MAP[raw[0]]?.toString()
            } else {
                convertDigitString(raw)
            }
        }
        return parseChineseCompoundNumber(raw)?.toString()
    }

    private fun convertDigitString(raw: String): String? {
        if (raw.isEmpty()) return null
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val d = DIGIT_MAP[ch] ?: return null
            sb.append(d)
        }
        return sb.toString()
    }

    internal fun parseChineseCompoundNumber(raw: String): Long? {
        if (raw.isBlank()) return null
        if (raw == "十") return 10L
        if (raw == "百") return 100L
        if (raw == "千") return 1000L

        var total = 0L
        var section = 0L
        var currentNum = 0L
        var hasCurrentNum = false
        var lastUnit = 0L
        var sawZero = false

        for (ch in raw) {
            val digit = BASIC_DIGIT_VALUES[ch]
            if (digit != null) {
                if (digit == 0L) {
                    sawZero = true
                    hasCurrentNum = false
                    currentNum = 0L
                } else {
                    if (hasCurrentNum) {
                        // Unexpected consecutive non-zero digits inside a compound expression
                        return null
                    }
                    currentNum = digit
                    hasCurrentNum = true
                }
                continue
            }

            val smallUnit = UNIT_VALUES[ch]
            if (smallUnit != null) {
                val factor = if (hasCurrentNum) currentNum else 1L
                section += factor * smallUnit
                lastUnit = smallUnit
                hasCurrentNum = false
                currentNum = 0L
                sawZero = false
                continue
            }

            val bigUnit = BIG_UNIT_VALUES[ch]
            if (bigUnit != null) {
                val sectionVal = section + if (hasCurrentNum) currentNum else 0L
                val factor = if (sectionVal == 0L) 1L else sectionVal
                total += factor * bigUnit
                section = 0L
                lastUnit = bigUnit
                hasCurrentNum = false
                currentNum = 0L
                sawZero = false
                continue
            }

            return null
        }

        if (hasCurrentNum) {
            // Colloquial shorthand: 三千五 -> 3500, 两百五 -> 250, 一万二 -> 12000
            if (!sawZero && lastUnit >= 100L && currentNum in 1L..9L) {
                section += currentNum * (lastUnit / 10L)
            } else {
                section += currentNum
            }
        }

        val result = total + section
        return if (result >= 0L) result else null
    }
}
