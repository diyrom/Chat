package com.example

import com.example.speech.SpeechTechNormalizer
import com.example.speech.SttAudioUtils
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTechNormalizerTest {

    @Test
    fun normalizesChinesePhoneticAiNames() {
        assertEquals(
            "帮我查一下ChatGPT和GitHub上的Gemini项目",
            SpeechTechNormalizer.normalize("帮我查一下查特gpt和给塔布上的杰米奈项目")
        )
        assertEquals(
            "对比DeepSeek、Claude和OpenAI",
            SpeechTechNormalizer.normalize("对比迪普西克、克劳德和欧鹏ai")
        )
        assertEquals(
            "用Ollama跑Grok和Kotlin代码",
            SpeechTechNormalizer.normalize("用欧拉玛跑格洛克和考特林代码")
        )
    }

    @Test
    fun normalizesSpacedLettersAndCasing() {
        assertEquals(
            "把 ChatGPT 的 API Key 填进去",
            SpeechTechNormalizer.normalize("把 chat gpt 的 api key 填进去")
        )
        assertEquals(
            "打包成 ZIP 并生成 APK",
            SpeechTechNormalizer.normalize("打包成 z i p 并生成 a p k")
        )
        assertEquals(
            "连接 Wi-Fi 和 VPN 访问 GitHub",
            SpeechTechNormalizer.normalize("连接 wi fi 和 v p n 访问 g i t h u b")
        )
        assertEquals(
            "打开这个 App 检查 PHP 和 Python 接口",
            SpeechTechNormalizer.normalize("打开这个 a p p 检查 p h p 和 python 接口")
        )
    }

    @Test
    fun preservesNaturalChineseAndNormalEnglishWords() {
        assertEquals("安卓手机用千问和豆包", SpeechTechNormalizer.normalize("安卓手机用千问和豆包"))
        assertEquals("rain and apple look good", SpeechTechNormalizer.normalize("rain and apple look good"))
        assertEquals("GitHub和Gemini很OK", SttAudioUtils.cleanTranscript("github和gemini很ok"))
    }

    @Test
    fun recoversStandaloneEnglishWordsAndNearMisses() {
        assertEquals("Gemini", SpeechTechNormalizer.normalize("杰米。"))
        assertEquals("GitHub", SpeechTechNormalizer.normalize("给特"))
        assertEquals("ICE", SpeechTechNormalizer.normalize("爱丝"))
        assertEquals("ICE", SpeechTechNormalizer.normalize("艾斯！"))
        assertEquals("eSIM", SpeechTechNormalizer.normalize("伊西姆"))
        assertEquals("iOS", SpeechTechNormalizer.normalize("爱欧艾斯"))
        assertEquals("Gemini", SpeechTechNormalizer.normalize("geminy"))
        assertEquals("GitHub", SpeechTechNormalizer.normalize("get hub"))
        assertEquals("ChatGPT", SpeechTechNormalizer.normalize("chat gbt"))
        assertEquals("DeepSeek", SpeechTechNormalizer.normalize("deep sick"))
        assertEquals("ICE", SpeechTechNormalizer.normalize("i c e"))
        // Real English words that look similar must stay untouched
        assertEquals("germany", SpeechTechNormalizer.normalize("germany"))
    }

    @Test
    fun supportsCustomHotwordsAndAliases() {
        try {
            SpeechTechNormalizer.setCustomHotwords(
                """
                # comment line
                Tailscale=泰尔斯克,太尔斯克
                MyBrand=my brand
                OmniChat
                """.trimIndent()
            )
            assertEquals("Tailscale", SpeechTechNormalizer.normalize("泰尔斯克"))
            assertEquals("连接Tailscale失败", SpeechTechNormalizer.normalize("连接泰尔斯克失败"))
            assertEquals("MyBrand is fast", SpeechTechNormalizer.normalize("my brand is fast"))
            assertEquals("使用 OmniChat 聊天", SpeechTechNormalizer.normalize("使用 omnichat 聊天"))
        } finally {
            SpeechTechNormalizer.setCustomHotwords("")
        }
    }
}
