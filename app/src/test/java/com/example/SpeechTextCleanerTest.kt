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

    @Test
    fun naturalTextKeepsProsodyAndSentenceSegmentsAvoidCommaChoppiness() {
        val raw = "### 你好呀，今天感觉怎么样？\n这是一个测试，用来检查语气停顿！"
        val natural = SpeechTextCleaner.toNaturalText(raw)
        assertFalse(natural.contains("#"))
        assertTrue(natural.contains("，"))
        assertTrue(natural.contains("？"))
        assertTrue(natural.contains("！"))

        val sentences = SpeechTextCleaner.toSentenceSegments(raw)
        assertTrue("Should group by sentence rather than splitting every comma", sentences.size == 2)
    }

    @Test
    fun geminiTtsHelpersBuildValidWavAndEndpoint() {
        val endpoint = com.example.tts.TtsAudioUtils.buildGeminiTtsEndpoint(
            "https://generativelanguage.googleapis.com/v1beta",
            "gemini-2.5-flash-preview-tts"
        )
        assertTrue(endpoint == "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent")

        val customEndpoint = com.example.tts.TtsAudioUtils.buildGeminiTtsEndpoint(
            "https://my-relay.example.com/",
            "gemini-2.5-flash-preview-tts"
        )
        assertTrue(customEndpoint == "https://my-relay.example.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent")

        val rate = com.example.tts.TtsAudioUtils.parseSampleRateFromMime("audio/L16;codec=pcm;rate=24000")
        assertTrue(rate == 24000)

        val pcm = ByteArray(100) { 1 }
        val wav = com.example.tts.TtsAudioUtils.pcmToWavBytes(pcm, sampleRate = 24000)
        assertTrue(wav.size == 144)
        assertTrue(String(wav, 0, 4, Charsets.US_ASCII) == "RIFF")
        assertTrue(String(wav, 8, 4, Charsets.US_ASCII) == "WAVE")
        assertTrue(String(wav, 36, 4, Charsets.US_ASCII) == "data")
    }
}
