package com.example

import com.example.browser.WebFetchHelper
import com.example.ui.components.MdBlock
import com.example.ui.components.parseMarkdownBlocks
import com.example.ui.components.parseRichCardGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RichCardParserTest {

    @Test
    fun parsesMovieCardsWithMaoyanFallbackAndBlocksUnsafeUrls() {
        val json = """
            {
              "type": "movie",
              "items": [
                {
                  "title": "哪吒之魔童闹海",
                  "tag": "动画 · 奇幻",
                  "rating": "9.7",
                  "desc": "视效与情感全面升级的国漫续作",
                  "url": "https://www.maoyan.com/films/123456",
                  "action": "去猫眼看评分"
                },
                {
                  "title": "流浪地球2",
                  "rating": "8.3",
                  "url": "javascript:alert(1)"
                },
                {
                  "title": "沙丘2"
                }
              ]
            }
        """.trimIndent()

        val group = parseRichCardGroup(json)
        assertNotNull(group)
        assertEquals("movie", group!!.type)
        assertEquals(3, group.items.size)
        assertEquals("https://www.maoyan.com/films/123456", group.items[0].url)
        assertEquals("去猫眼看评分", group.items[0].action)

        // Unsafe scheme rejected and replaced with safe Maoyan search URL
        assertTrue(group.items[1].url.startsWith("https://www.maoyan.com/query?kw="))
        assertTrue(group.items[2].url.startsWith("https://www.maoyan.com/query?kw="))
        assertEquals("去猫眼看评分", group.items[2].action)
    }

    @Test
    fun handlesStreamingOrMalformedCardBlocksGracefully() {
        assertNull(parseRichCardGroup("{broken json"))
        assertNull(parseRichCardGroup("{\"type\":\"movie\",\"items\":[]}"))

        val streamingMd = """
            先为你推荐几部高分电影：

            ```omnicard
            {"type":"movie","items":[{"title":"沙丘
        """.trimIndent()
        val streamingBlocks = parseMarkdownBlocks(streamingMd)
        assertTrue(streamingBlocks.any { it is MdBlock.CardLoading })

        val finishedMd = """
            推荐如下：

            ```omnicard
            {"type":"product","items":[{"title":"降噪耳机","rating":"4.9","url":"https://example.com/item"}]}
            ```
        """.trimIndent()
        val finishedBlocks = parseMarkdownBlocks(finishedMd)
        assertTrue(finishedBlocks.any { it is MdBlock.CardGroup })
    }

    @Test
    fun detectsHeavySpaFallbackForXAndJsShell() {
        val xReason = WebFetchHelper.detectHeavySpaFallbackReason(
            url = "https://x.com/home",
            rawHtml = "<html><body><script src='app.js'></script>JavaScript is not available.</body></html>",
            readableText = "JavaScript is not available."
        )
        assertNotNull(xReason)
        assertTrue(xReason!!.contains("x.com"))

        val normalReason = WebFetchHelper.detectHeavySpaFallbackReason(
            url = "https://news.ycombinator.com",
            rawHtml = "<html><body><p>Lots of readable stories here...</p></body></html>",
            readableText = "Lots of readable stories here. ".repeat(10)
        )
        assertNull(normalReason)
    }
}
