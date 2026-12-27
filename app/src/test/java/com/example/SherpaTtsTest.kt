package com.example

import com.example.tts.SherpaTtsAudioUtils
import com.example.tts.SherpaTtsDownloadSource
import com.example.tts.SherpaTtsModelCatalog
import com.example.tts.TtsEngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SherpaTtsTest {

    @Test
    fun catalog_hasVerifiedChineseSpeakersAndDefault() {
        val zhSpeakers = SherpaTtsModelCatalog.SPEAKERS.filter { it.isChinese }
        assertEquals(8, zhSpeakers.size)
        assertEquals("zf_xiaobei", SherpaTtsModelCatalog.speakerById(45).code)
        assertEquals("zm_yunjian", SherpaTtsModelCatalog.speakerById(49).code)
        assertEquals("zm_yunyang", SherpaTtsModelCatalog.speakerById(52).code)
        assertEquals(45, SherpaTtsModelCatalog.DEFAULT_SPEAKER_ID)
    }

    @Test
    fun downloadUrls_coverAutoRaceAndCustomUrlValidation() {
        val raceUrls = SherpaTtsModelCatalog.buildDownloadUrls(SherpaTtsDownloadSource.AUTO_RACE, "")
        assertEquals(3, raceUrls.size)
        assertTrue(raceUrls.all { it.second.endsWith("kokoro-int8-multi-lang-v1_0.tar.bz2") })

        val badCustom = SherpaTtsModelCatalog.buildDownloadUrls(SherpaTtsDownloadSource.CUSTOM_URL, "not-a-url")
        assertTrue(badCustom.isEmpty())

        val okCustom = SherpaTtsModelCatalog.buildDownloadUrls(
            SherpaTtsDownloadSource.CUSTOM_URL,
            "https://example.com/kokoro-int8-multi-lang-v1_0.tar.bz2"
        )
        assertEquals(1, okCustom.size)
    }

    @Test
    fun floatSamplesToWavBytes_producesValidRiffHeaderAndClampsSamples() {
        val samples = floatArrayOf(-1.5f, -0.5f, 0.0f, 0.5f, 1.5f)
        val wav = SherpaTtsAudioUtils.floatSamplesToWavBytes(samples, sampleRate = 24000)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        // First sample (-1.5 clamped to -1.0 -> -32767 little-endian)
        val firstLow = wav[44].toInt() and 0xFF
        val firstHigh = wav[45].toInt() shl 8
        val firstPcm = (firstLow or firstHigh).toShort()
        assertEquals((-32767).toShort(), firstPcm)
        // Last sample (+1.5 clamped to +1.0 -> +32767 little-endian)
        val lastLow = wav[52].toInt() and 0xFF
        val lastHigh = wav[53].toInt() shl 8
        val lastPcm = (lastLow or lastHigh).toShort()
        assertEquals(32767.toShort(), lastPcm)
    }

    @Test
    fun engineTypes_includeSherpaLocalTts() {
        assertTrue(TtsEngineType.entries.contains(TtsEngineType.SHERPA_LOCAL_TTS))
    }
}
