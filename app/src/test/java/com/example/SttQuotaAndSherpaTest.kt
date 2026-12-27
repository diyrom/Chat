package com.example

import com.example.speech.SherpaOnnxManager
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttTranscribeResult
import com.example.speech.VoiceLanguageMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    fun sttModes_onlyContainLocalEngines() {
        assertEquals(listOf(SttMode.SHERPA_LOCAL, SttMode.SYSTEM_NATIVE), SttMode.entries)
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
    fun coordinator_suggestsSherpaDownloadAndSystemFallbackWhenModelMissing() = runTest {
        val ctx = RuntimeEnvironment.getApplication()
        val sherpa = SherpaOnnxManager(ctx)
        sherpa.deleteModel()
        val coordinator = SttEngineCoordinator(ctx, sherpa)

        val speech = ShortArray(4800) { 1500 }
        val res = coordinator.transcribeAudio(
            pcmShorts = speech,
            mode = SttMode.SHERPA_LOCAL,
            languageMode = VoiceLanguageMode.AUTO_ZH_EN
        )
        assertTrue(res is SttTranscribeResult.Failure)
        val failure = res as SttTranscribeResult.Failure
        assertTrue(failure.suggestDownloadSherpa)
        assertTrue(failure.suggestSystemFallback)
    }
}
