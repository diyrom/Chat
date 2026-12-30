package com.example

import com.example.browser.WebFetchHelper
import com.example.speech.VoiceInputController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFetchHelperTest {

    @Test
    fun blocksDangerousSchemesAndAllowsHttpHttps() {
        assertTrue(WebFetchHelper.isSafeHttpUrl("https://example.com/news"))
        assertTrue(WebFetchHelper.isSafeHttpUrl("http://hk.example.com:8080/fetch"))
        assertFalse(WebFetchHelper.isSafeHttpUrl("javascript:alert(1)"))
        assertFalse(WebFetchHelper.isSafeHttpUrl("file:///etc/passwd"))
        assertFalse(WebFetchHelper.isSafeHttpUrl("content://com.example/secret"))
        assertFalse(WebFetchHelper.isSafeHttpUrl("data:text/html,<h1>hi</h1>"))
        assertEquals("https://www.bing.com", WebFetchHelper.normalizeInputToUrl("javascript:alert(1)"))
    }

    @Test
    fun normalizesDomainsAndKeywords() {
        assertEquals("https://example.com", WebFetchHelper.normalizeInputToUrl("example.com"))
        val searchUrl = WebFetchHelper.normalizeInputToUrl("香港天气")
        assertTrue(searchUrl.startsWith("https://www.bing.com/search?q="))
    }

    @Test
    fun buildsGatewayUrlSafely() {
        val u1 = WebFetchHelper.buildGatewayRequestUrl("https://hk.example.com/fetch", "https://news.ycombinator.com")
        assertNotNull(u1)
        assertTrue(u1!!.contains("?url=https%3A%2F%2Fnews.ycombinator.com"))

        val u2 = WebFetchHelper.buildGatewayRequestUrl("https://hk.example.com/api?mode=text", "https://example.com")
        assertTrue(u2!!.contains("&url=https%3A%2F%2Fexample.com"))

        assertNull(WebFetchHelper.buildGatewayRequestUrl("javascript:bad", "https://example.com"))
    }

    @Test
    fun extractsTitleAndReadableTextFromHtml() {
        val html = """
            <html><head><title>OmniChat Test &amp; Guide</title><style>body{color:red}</style></head>
            <body><script>alert('x')</script><h1>Main Title</h1><p>First line &nbsp; here.</p><div>Second line</div></body></html>
        """.trimIndent()
        assertEquals("OmniChat Test & Guide", WebFetchHelper.extractTitle(html))
        val text = WebFetchHelper.stripHtmlToReadableText(html)
        assertTrue(text.contains("Main Title"))
        assertTrue(text.contains("First line here."))
        assertTrue(text.contains("Second line"))
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("color:red"))
    }

    @Test
    fun formatsVoiceDictationDuration() {
        assertEquals("00:00", VoiceInputController.formatDuration(0))
        assertEquals("01:05", VoiceInputController.formatDuration(65))
        assertEquals("02:00", VoiceInputController.formatDuration(120))
    }
}
