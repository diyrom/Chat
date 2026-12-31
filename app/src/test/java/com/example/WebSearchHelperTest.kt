package com.example

import com.example.browser.WebSearchHelper
import com.example.browser.WebSearchHit
import com.example.browser.WebSearchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WebSearchHelperTest {

    @Test
    fun detectsWhenAutoSearchShouldTrigger() {
        assertTrue(WebSearchHelper.shouldAutoSearch("帮我查一下今天黄金价格", hasAttachments = false))
        assertTrue(WebSearchHelper.shouldAutoSearch("Gemini 2.5 最新版本更新了什么", hasAttachments = false))
        assertTrue(WebSearchHelper.shouldAutoSearch("search online kotlin compose", hasAttachments = false))

        assertFalse(WebSearchHelper.shouldAutoSearch("你好", hasAttachments = false))
        assertFalse(WebSearchHelper.shouldAutoSearch("谢谢", hasAttachments = false))
        assertFalse(WebSearchHelper.shouldAutoSearch("最新价格是多少", hasAttachments = true))
        assertFalse(WebSearchHelper.shouldAutoSearch("```kotlin\nfun main() {}\n```", hasAttachments = false))
    }

    @Test
    fun cleansSearchQueryAndDerivesGatewaySearchUrl() {
        assertEquals("今天金价", WebSearchHelper.buildCleanQuery("帮我联网搜索：今天金价"))
        assertEquals("Gemini 官网", WebSearchHelper.buildCleanQuery("查一下 Gemini 官网"))

        assertEquals(
            "https://hk.example.com/search?q=kotlin+test",
            WebSearchHelper.deriveGatewaySearchUrl("https://hk.example.com/fetch", "kotlin test")
        )
        assertEquals(
            "https://hk.example.com/gw/search?q=hello",
            WebSearchHelper.deriveGatewaySearchUrl("https://hk.example.com/gw", "hello")
        )
        assertNull(WebSearchHelper.deriveGatewaySearchUrl("file:///etc/passwd", "x"))
    }

    @Test
    fun derivesSearchUrlPreservingExistingQueryParams() {
        assertEquals(
            "https://hk.example.com/api/search?token=1&q=ai",
            WebSearchHelper.deriveGatewaySearchUrl("https://hk.example.com/api/fetch?token=1", "ai")
        )
    }

    @Test
    fun parsesGatewayJsonAndDuckDuckGoAndBingHtml() {
        val json = """{"results":[{"title":"OmniChat","url":"https://example.com","snippet":"智能路由助手"}]}"""
        val jsonHits = WebSearchHelper.parseGatewayJson(json)
        assertEquals(1, jsonHits.size)
        assertEquals("OmniChat", jsonHits[0].title)
        assertEquals("https://example.com", jsonHits[0].url)

        val ddgHtml = """
            <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fnews&rut=abc">Example <b>News</b></a>
            <a class="result__snippet">Fresh &amp; verified update</a>
        """.trimIndent()
        val ddgHits = WebSearchHelper.parseDuckDuckGoHtml(ddgHtml)
        assertEquals(1, ddgHits.size)
        assertEquals("Example News", ddgHits[0].title)
        assertEquals("https://example.org/news", ddgHits[0].url)
        assertEquals("Fresh & verified update", ddgHits[0].snippet)

        val bingHtml = """
            <li class="b_algo">
                <h2><a href="https://bing.example.com/doc">Bing <strong>Doc</strong></a></h2>
                <p>Latest reference guide</p>
            </li>
        """.trimIndent()
        val bingHits = WebSearchHelper.parseBingHtml(bingHtml)
        assertEquals(1, bingHits.size)
        assertEquals("Bing Doc", bingHits[0].title)
        assertEquals("https://bing.example.com/doc", bingHits[0].url)
        assertEquals("Latest reference guide", bingHits[0].snippet)
    }

    @Test
    fun formatsHitsForSystemPrompt() {
        val resp = WebSearchResponse(
            ok = true,
            query = "香港天气",
            hits = listOf(WebSearchHit("香港天文台", "https://www.hko.gov.hk", "今日多云")),
            viaLabel = "香港服务器网关"
        )
        val formatted = WebSearchHelper.formatForSystemPrompt(resp)
        assertTrue(formatted.contains("香港天气"))
        assertTrue(formatted.contains("香港服务器网关"))
        assertTrue(formatted.contains("香港天文台"))
        assertTrue(formatted.contains("https://www.hko.gov.hk"))
    }

    @Test
    fun extractsUrlsAndBuildsCapabilitySummary() {
        assertEquals(
            "https://example.com/a?b=1",
            WebSearchHelper.extractFirstSafeHttpUrl("帮我看看这个链接 https://example.com/a?b=1 讲了什么")
        )
        assertNull(WebSearchHelper.extractFirstSafeHttpUrl("打开 javascript:alert(1)"))
        assertFalse(WebSearchHelper.shouldAutoSearch("你现在有没有外网权限了，可以实时访问外网？", hasAttachments = false))

        val gwCfg = com.example.browser.WebFetchConfig(
            mode = com.example.browser.BrowserProxyMode.REMOTE_GATEWAY,
            gatewayUrl = "https://hk.example.com/fetch"
        )
        val report = WebSearchHelper.buildCapabilityStatusReport(autoWebSearchEnabled = true, config = gwCfg)
        assertTrue(report.contains("已精简移除内置浏览器"))
        assertTrue(report.contains("系统浏览器"))
        assertTrue(report.contains("已开启"))
        assertTrue(report.contains("优先手机本地直连"))
        assertTrue(report.contains("香港服务器网页网关"))

        val sysCtx = WebSearchHelper.buildRuntimeCapabilitySystemContext(autoWebSearchEnabled = true, config = gwCfg)
        assertTrue(sysCtx.contains("OmniChat 运行时能力状态"))
        assertTrue(sysCtx.contains("优先手机本地直连"))
        assertTrue(sysCtx.contains("绝对禁止"))
    }

    @Test
    fun detectsFakeSearchStubAndResolvesFollowUpQueries() {
        assertTrue(WebSearchHelper.isFakeSearchStubResponse("正在为你搜索 广州 2025 跨年烟花 & 活动地点，稍等一下..."))
        assertTrue(WebSearchHelper.isFakeSearchStubResponse("已联网检索「2027年元旦档电影上映 好看推荐 评分」，正在为你整理..."))
        assertTrue(WebSearchHelper.isFakeSearchStubResponse("抱歉，刚才的联网检索结果我还没拿到具体内容，让我直接为你重新检索一下元旦档电影：\n已联网检索「2027年1月1日 元旦档 电影上映 好看 推荐」正在获取最新数据..."))
        assertFalse(WebSearchHelper.isFakeSearchStubResponse("推荐以下三部电影：\n1. 片A\n2. 片B\n3. 片C\n```omnicard\n{\"type\":\"movie\",\"items\":[]}\n```"))

        assertEquals(
            "2027年元旦档电影上映 好看推荐 评分",
            WebSearchHelper.extractQuotedSearchQuery("已联网检索「2027年元旦档电影上映 好看推荐 评分」，正在为你整理...")
        )

        assertTrue(WebSearchHelper.isContinuationPrompt("继续"))
        assertTrue(WebSearchHelper.isContinuationPrompt("那我可以准确的告诉你我在广州那你现在告诉我上一个问你的答案接着继续"))
        val followUpQ = WebSearchHelper.resolveFollowUpSearchQuery(
            latestPrompt = "我在广州，上一个问题接着继续",
            priorUserPrompts = listOf("今晚去哪里跨年比较好，附近哪里可以看到烟花")
        )
        assertNotNull(followUpQ)
        assertTrue(followUpQ!!.contains("广州"))
        assertTrue(followUpQ.contains("跨年"))
    }
}
