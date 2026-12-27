package com.example

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderPresets
import com.example.data.remote.AiApiClient
import com.example.data.remote.UrlResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuggingFaceUrlAndValidationTest {

    @Test
    fun detectsHuggingFaceHostsStrictly() {
        assertTrue(UrlResolver.isHuggingFaceUrl("https://huggingface.co/"))
        assertTrue(UrlResolver.isHuggingFaceUrl("https://router.huggingface.co/v1"))
        assertTrue(UrlResolver.isHuggingFaceUrl("https://api-inference.huggingface.co"))
        assertFalse(UrlResolver.isHuggingFaceUrl("https://api.openai.com/v1"))
        assertFalse(UrlResolver.isHuggingFaceUrl("https://not-huggingface.co/v1"))
        assertFalse(UrlResolver.isHuggingFaceUrl("https://huggingface.co.evil.example/v1"))
    }

    @Test
    fun normalizesHuggingFaceWebAndLegacyUrlsToInferenceRouter() {
        assertEquals(
            "https://router.huggingface.co/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://huggingface.co/")
        )
        assertEquals(
            "https://router.huggingface.co/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://www.huggingface.co/settings/tokens")
        )
        assertEquals(
            "https://router.huggingface.co/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://huggingface.co/v1")
        )
        assertEquals(
            "https://router.huggingface.co/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://api-inference.huggingface.co")
        )
        assertEquals(
            "https://router.huggingface.co/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://router.huggingface.co")
        )
        assertEquals(
            "https://router.huggingface.co/v1/models",
            UrlResolver.openAiModelsUrl("https://huggingface.co/")
        )
        assertEquals(
            "https://router.huggingface.co/v1/chat/completions",
            UrlResolver.openAiChatUrl("https://huggingface.co/")
        )
        // Custom provider sub-paths on router stay untouched
        assertEquals(
            "https://router.huggingface.co/hf-inference/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://router.huggingface.co/hf-inference/v1")
        )
        // Other providers stay untouched
        assertEquals(
            "https://api.openai.com/v1",
            UrlResolver.normalizeOpenAiBaseUrl("https://api.openai.com/v1")
        )
    }

    @Test
    fun rejectsS3KeyIdForHuggingFaceAndIncludesPreset() {
        val hfPreset = ProviderPresets.ALL.firstOrNull { it.id == "huggingface" }
        assertNotNull(hfPreset)
        assertEquals(ApiProtocol.OPENAI_COMPATIBLE, hfPreset!!.protocol)
        assertEquals("https://router.huggingface.co/v1", hfPreset.baseUrl)

        val s3Err = AiApiClient.validateHuggingFaceToken("https://huggingface.co/", "HFAKexample123")
        assertNotNull(s3Err)
        assertTrue(s3Err!!.contains("S3"))
        assertTrue(s3Err.contains("hf_"))

        assertNull(AiApiClient.validateHuggingFaceToken("https://router.huggingface.co/v1", "hf_valid_token"))
        assertNull(AiApiClient.validateHuggingFaceToken("https://api.openai.com/v1", "HFAKother"))
    }
}
