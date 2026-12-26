package com.example

import com.example.tts.SpeechTextCleaner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextCleanerTest {

    @Test
    fun stripsMarkdownCodeUrlsAndPunctuationFromSpeechSegments() {
        val raw = """
            ### **你好，欢迎使用 OmniChat！**
            这是一个 [开源链接](https://example.com/a?b=1)，非常流畅😊。
            - 第一点：`user_id` 很重要；
            - 第二点：不要念括号（test）！

            ```kotlin
            fun main() { println("hello, world!") }
            ```
        """.trimIndent()

        val segments = SpeechTextCleaner.toSpeechSegments(raw, skipCodeBlocks = true)
        assertTrue("Expected non-empty speech segments", segments.isNotEmpty())
        val joined = segments.joinToString(" ") { it.text }

        // Ensure raw markdown, code syntax, emojis, and URLs are removed
        assertFalse("Should not contain #", joined.contains("#"))
        assertFalse("Should not contain *", joined.contains("*"))
        assertFalse("Should not contain backtick", joined.contains("`"))
        assertFalse("Should not contain URL", joined.contains("https://"))
        assertFalse("Should not contain raw code", joined.contains("println"))
        assertFalse("Should not contain Chinese comma", joined.contains("，"))
        assertFalse("Should not contain Chinese period", joined.contains("。"))
        assertFalse("Should not contain parentheses", joined.contains("（") || joined.contains("）"))
        assertFalse("Should not contain semicolon", joined.contains("；"))
        assertTrue("Should keep link label", joined.contains("开源链接"))
        assertTrue("Should summarize Kotlin code block", joined.contains("Kotlin"))
        assertTrue("Should contain natural pause durations", segments.any { it.pauseAfterMs >= 200L })
    }
}
