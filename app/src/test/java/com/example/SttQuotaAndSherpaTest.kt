package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.speech.GeminiSttResolver
import com.example.speech.SherpaOnnxManager
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttQuotaTracker
import com.example.speech.SttTranscribeResult
import com.example.speech.VoiceLanguageMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SttQuotaAndSherpaTest {

    @Test
    fun quotaErrorDetection_handles429AndResourceExhausted() {
        assertTrue(SttQuotaTracker.isQuotaOrRateLimitError(429, ""))
        assertTrue(
            SttQuotaTracker.isQuotaOrRateLimitError(
                403,
                """{"error":{"code":403,"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded"}}"""
            )
        )
        assertFalse(SttQuotaTracker.isQuotaOrRateLimitError(404, "page not found"))
    }

    @Test
    fun quotaTrackerCooldown_demotesExhaustedProxyToNextCandidate() {
        var fakeClock = 1_000_000L
        val tracker = SttQuotaTracker(nowMs = { fakeClock }, defaultCooldownMs = 60_000L)

        val p1 = ProviderConfig(
            id = "p1",
            name = "Proxy One",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://proxy-one.example.test/r/a",
            defaultModel = "gemini-2.5-flash",
            isActive = true
        )
        val p2 = ProviderConfig(
            id = "p2",
            name = "Proxy Two",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://proxy-two.example.test/r/b",
            defaultModel = "gemini-2.5-flash",
            isActive = false
        )

        val initial = GeminiSttResolver.rankCandidates(listOf(p1, p2), activeProviderId = "p1", quotaTracker = tracker)
        assertEquals("p1", initial.first().providerId)

        tracker.markQuotaExhausted("p1", "Proxy One", "HTTP 429")
        val afterExhaust = GeminiSttResolver.rankCandidates(listOf(p1, p2), activeProviderId = "p1", quotaTracker = tracker)
        assertEquals("p2", afterExhaust.first().providerId)

        // Manual preference boosts non-cooling node; cooldown expiration restores p1
        fakeClock += 61_000L
        assertFalse(tracker.isCoolingDown("p1"))
        val restored = GeminiSttResolver.rankCandidates(
            listOf(p1, p2),
            activeProviderId = "p1",
            preferredProviderId = "p2",
            quotaTracker = tracker
        )
        assertEquals("p2", restored.first().providerId)
    }

    @Test
    fun sttAudioUtils_cleansSenseVoiceTagsAndBuildsValidWav() {
        val samples = ShortArray(1600) { idx -> if (idx % 2 == 0) 2000 else -2000 }
        val wav = SttAudioUtils.pcm16ToWav(samples, sampleRate = 16000)
        assertEquals('R'.code.toByte(), wav[0])
        assertEquals('I'.code.toByte(), wav[1])
        assertEquals('W'.code.toByte(), wav[8])
        assertEquals(44 + samples.size * 2, wav.size)

        val floats = SttAudioUtils.pcm16ToFloatArray(samples)
        assertEquals(samples.size, floats.size)
        assertTrue(SttAudioUtils.computeRmsDb(samples) > 0f)

        val cleaned = SttAudioUtils.cleanTranscript("<|zh|><|NEUTRAL|><|Speech|>你好，请问这是什么植物？")
        assertEquals("你好，请问这是什么植物？", cleaned)
    }

    @Test
    fun sttAudioUtils_parsesGeminiAndOpenAiTranscripts() {
        val geminiJson = """{"candidates":[{"content":{"parts":[{"text":"测试语音识别"}]}}]}"""
        assertEquals("测试语音识别", SttAudioUtils.parseGeminiTranscript(geminiJson))

        val openAiJson = """{"text":"hello world"}"""
        assertEquals("hello world", SttAudioUtils.parseOpenAiTranscript(openAiJson))
    }

    @Test
    fun coordinator_suggestsSherpaDownloadWhenNoProxyAndModelMissing() = runTest {
        val ctx = RuntimeEnvironment.getApplication()
        val sherpa = SherpaOnnxManager(ctx)
        sherpa.deleteModel()
        val coordinator = SttEngineCoordinator(ctx, sherpa)

        val speech = ShortArray(4800) { 1500 }
        val res = coordinator.transcribeAudio(
            pcmShorts = speech,
            mode = SttMode.AUTO_CASCADE,
            languageMode = VoiceLanguageMode.AUTO_ZH_EN,
            providers = emptyList(),
            activeProviderId = null,
            preferredSttProviderId = null
        )
        assertTrue(res is SttTranscribeResult.Failure)
        assertTrue((res as SttTranscribeResult.Failure).suggestDownloadSherpa)
    }

    @Test
    fun unavailableProxyIsSkippedAndStickyLocalBypassesCloudBounce() {
        var clock = 500_000L
        val tracker = SttQuotaTracker(nowMs = { clock }, defaultUnavailableCooldownMs = 3_600_000L)
        tracker.markUnavailable("deguo", "deguo", "HTTP 404")
        assertTrue(tracker.isCoolingDown("deguo"))
        assertEquals(1, tracker.allActiveCooldowns().size)

        val ctx = RuntimeEnvironment.getApplication()
        val sherpa = SherpaOnnxManager(ctx)
        sherpa.deleteModel()
        val coordinator = SttEngineCoordinator(ctx, sherpa)

        assertFalse(coordinator.shouldBypassCloudToSystem(SttMode.AUTO_CASCADE))
        coordinator.pinLocalSystemFallback("云端代理不可用，已锁定本机语音")
        assertTrue(coordinator.shouldBypassCloudToSystem(SttMode.AUTO_CASCADE))
        assertTrue(coordinator.status.value.isPinnedLocal)

        coordinator.resetQuotas()
        assertFalse(coordinator.shouldBypassCloudToSystem(SttMode.AUTO_CASCADE))
        assertFalse(coordinator.status.value.isPinnedLocal)
    }

    @Test
    fun pickSttModels_prefersNewestFlashAndFiltersNonSttModels() {
        val provider = ProviderConfig(
            id = "deguo",
            name = "deguo",
            protocol = ApiProtocol.OPENAI_COMPATIBLE,
            baseUrl = "https://proxy.example.test/r/tok",
            defaultModel = "gemini-2.0-flash",
            availableModels = listOf(
                "gemini-2.0-flash",
                "gemini-2.5-flash-preview-tts",
                "gemini-embedding-001",
                "veo-3.0-generate-preview",
                "gemini-3.8-flash",
                "gemini-3.5-flash-lite",
                "gemini-2.5-pro"
            ),
            isActive = true
        )
        val models = GeminiSttResolver.pickSttModels(provider)
        assertEquals("gemini-3.8-flash", models.first())
        assertTrue(models.none { it.contains("tts") || it.contains("embedding") || it.contains("veo") })
        assertTrue(models.indexOf("gemini-3.8-flash") < models.indexOf("gemini-2.0-flash"))
    }
}
