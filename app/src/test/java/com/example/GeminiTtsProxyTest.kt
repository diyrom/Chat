package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.tts.GeminiTtsResolver
import com.example.tts.TtsAudioUtils
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiTtsProxyTest {

    @Test
    fun proxyRootAndEndpointsPreserveSubpathPrefixes() {
        val relayWithSubpath = "https://relay-one.example.test/r/token123/"
        assertEquals(
            "https://relay-one.example.test/r/token123",
            TtsAudioUtils.extractProxyRoot(relayWithSubpath)
        )
        assertEquals(
            "https://relay-one.example.test/r/token123/v1beta/models/gemini-2.5-flash-preview-tts:generateContent",
            TtsAudioUtils.buildGeminiTtsEndpoint(relayWithSubpath, "gemini-2.5-flash-preview-tts")
        )
        assertEquals(
            "https://relay-one.example.test/r/token123/v1/audio/speech",
            TtsAudioUtils.buildOpenAiSpeechEndpoint(relayWithSubpath)
        )

        val relayWithV1AndChat = "https://relay-two.example.test/gateway/v1/chat/completions"
        assertEquals(
            "https://relay-two.example.test/gateway",
            TtsAudioUtils.extractProxyRoot(relayWithV1AndChat)
        )
        assertEquals(
            "https://relay-two.example.test/gateway/v1/audio/speech",
            TtsAudioUtils.buildOpenAiSpeechEndpoint(relayWithV1AndChat)
        )

        val relayWithOpenAiSuffix = "https://relay-three.example.test/r/abc/v1beta/openai/"
        assertEquals(
            "https://relay-three.example.test/r/abc",
            TtsAudioUtils.extractProxyRoot(relayWithOpenAiSuffix)
        )
        assertEquals(
            "https://relay-three.example.test/r/abc/v1beta/models/gemini-2.5-flash-preview-tts:generateContent",
            TtsAudioUtils.buildGeminiTtsEndpoint(relayWithOpenAiSuffix, "gemini-2.5-flash-preview-tts")
        )
    }

    @Test
    fun extractsOpenAiAudioChatAndGeminiSnakeCaseInlineData() {
        val oaiJson = JSONObject(
            """
            {
              "choices": [{
                "message": {
                  "role": "assistant",
                  "audio": {
                    "data": "UklGRg==",
                    "format": "wav"
                  }
                }
              }]
            }
            """.trimIndent()
        )
        val oaiAudio = TtsAudioUtils.extractOpenAiChatAudio(oaiJson)
        assertNotNull(oaiAudio)
        assertEquals("UklGRg==", oaiAudio?.first)
        assertEquals("audio/wav", oaiAudio?.second)

        val snakeCandidates = JSONArray(
            """
            [{
              "content": {
                "parts": [{
                  "inline_data": {
                    "data": "AAAA",
                    "mime_type": "audio/L16;rate=24000"
                  }
                }]
              }
            }]
            """.trimIndent()
        )
        val geminiAudio = TtsAudioUtils.extractFirstAudioPart(snakeCandidates)
        assertNotNull(geminiAudio)
        assertEquals("AAAA", geminiAudio?.first)
        assertEquals("audio/L16;rate=24000", geminiAudio?.second)

        assertNull(TtsAudioUtils.extractOpenAiChatAudio(JSONObject("{}")))

        val googleArrayErr = """[{"error":{"code":400,"message":"Invalid value at 'audio.format' (wav)"}}]"""
        assertEquals(
            "(Invalid value at 'audio.format' (wav))",
            TtsAudioUtils.extractErrorMessage(googleArrayErr)
        )

        val pcmSample = ByteArray(64) { 3 }
        val (wrappedWav, wavExt) = TtsAudioUtils.normalizeAudioBytes(pcmSample, "audio/wav")
        assertEquals("wav", wavExt)
        assertEquals(64 + 44, wrappedWav.size)
        assertEquals("RIFF", String(wrappedWav, 0, 4, Charsets.US_ASCII))

        // Already RIFF-wrapped WAV must not get double-wrapped
        val (untouchedWav, untouchedExt) = TtsAudioUtils.normalizeAudioBytes(wrappedWav, "audio/wav")
        assertEquals("wav", untouchedExt)
        assertEquals(wrappedWav.size, untouchedWav.size)
    }

    @Test
    fun resolverFollowsOpenAiCompatibleProxyAndIgnoresUnconfiguredOfficialPresets() {
        val officialBlankGemini = ProviderConfig(
            id = "p_official_gemini",
            name = "Google Gemini",
            protocol = ApiProtocol.GEMINI_NATIVE,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            apiKey = "",
            defaultModel = "gemini-2.5-flash"
        )
        val officialBlankDeepSeek = ProviderConfig(
            id = "p_deepseek",
            name = "DeepSeek",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "",
            defaultModel = "deepseek-chat"
        )
        val customOpenAiProxyWithArbitraryKey = ProviderConfig(
            id = "p_proxy",
            name = "自定义兼容接口",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://dynamic-proxy-a.example.test/r/session1",
            apiKey = "123",
            defaultModel = "gemini-2.5-flash",
            availableModels = listOf("gemini-2.5-flash", "gemini-2.5-flash-preview-tts"),
            isActive = true
        )

        val initial = GeminiTtsResolver.rankGeminiTtsCandidates(
            providers = listOf(officialBlankGemini, officialBlankDeepSeek, customOpenAiProxyWithArbitraryKey),
            activeProviderId = customOpenAiProxyWithArbitraryKey.id
        )
        assertEquals(1, initial.size)
        assertEquals("p_proxy", initial.first().providerId)
        assertEquals("https://dynamic-proxy-a.example.test/r/session1", initial.first().baseUrl)

        // Updating proxy URL or leaving key blank (remote key on server) updates immediately
        val updatedProxyBlankKey = customOpenAiProxyWithArbitraryKey.copy(
            baseUrl = "https://dynamic-proxy-b.example.test/r/session2",
            apiKey = ""
        )
        val updated = GeminiTtsResolver.rankGeminiTtsCandidates(
            providers = listOf(officialBlankGemini, updatedProxyBlankKey),
            activeProviderId = updatedProxyBlankKey.id
        )
        assertEquals(1, updated.size)
        assertTrue(updated.first().baseUrl.contains("dynamic-proxy-b.example.test/r/session2"))
        assertEquals("dynamic-proxy-b.example.test", updated.first().hostSummary)
    }
}
