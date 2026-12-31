package com.example

import com.example.browser.WebFetchHelper
import com.example.browser.WebImageSearchHelper
import com.example.browser.WebSearchHelper
import com.example.ui.components.MdBlock
import com.example.ui.components.deriveRecommendIndexLabel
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
                  "recommendIndex": "98%",
                  "desc": "视效与情感全面升级的国漫续作",
                  "image": "https://img.example.com/nezha.jpg",
                  "imageQuery": "哪吒之魔童闹海 海报",
                  "url": "https://www.maoyan.com/films/123456",
                  "action": "去猫眼看评分"
                },
                {
                  "title": "流浪地球2",
                  "rating": "8.3",
                  "image": "javascript:alert(1)",
                  "url": "javascript:alert(1)"
                },
                {
                  "title": "沙丘2"
                }
              ],
              "more": [
                {
                  "title": "星际穿越",
                  "rating": "9.4",
                  "tag": "科幻经典"
                }
              ]
            }
        """.trimIndent()

        val group = parseRichCardGroup(json)
        assertNotNull(group)
        assertEquals("movie", group!!.type)
        assertEquals(3, group.items.size)
        assertEquals("https://www.maoyan.com/films/123456", group.items[0].url)
        assertEquals("https://img.example.com/nezha.jpg", group.items[0].imageUrl)
        assertEquals("98%", group.items[0].recommendIndex)
        assertEquals("去猫眼看评分", group.items[0].action)

        // Unsafe URL and image rejected cleanly
        assertEquals("", group.items[1].imageUrl)
        assertEquals("83%", group.items[1].recommendIndex)
        assertTrue(group.items[1].url.startsWith("https://www.maoyan.com/query?kw="))
        assertTrue(group.items[2].url.startsWith("https://www.maoyan.com/query?kw="))
        assertEquals("去猫眼看评分", group.items[2].action)

        // Image-free more recommendations parsed properly
        assertEquals(1, group.more.size)
        assertEquals("星际穿越", group.more[0].title)
        assertEquals("9.4", group.more[0].rating)
        assertTrue(group.more[0].url.startsWith("https://www.maoyan.com/query?kw="))
    }

    @Test
    fun derivesRecommendIndexAndSplitsOverflowToMoreChips() {
        assertEquals("87%", deriveRecommendIndexLabel("", "8.7"))
        assertEquals("90%", deriveRecommendIndexLabel("", "4.5/5"))
        assertEquals("94%", deriveRecommendIndexLabel("94%", "8.1"))
        assertEquals("", deriveRecommendIndexLabel("", "待映"))

        val overflowJson = """
            {
              "type": "movie",
              "items": [
                {"title": "电影1", "rating": "8.9"},
                {"title": "电影2", "rating": "8.6"},
                {"title": "电影3", "rating": "8.4"},
                {"title": "电影4", "rating": "8.2"},
                {"title": "电影5", "rating": "8.0"}
              ]
            }
        """.trimIndent()
        val group = parseRichCardGroup(overflowJson)!!
        assertEquals(4, group.items.size)
        assertEquals(1, group.more.size)
        assertEquals("电影5", group.more[0].title)
    }

    @Test
    fun parsesWebImagesAndTriggersMovieRatingSearch() {
        val itunesJson = """
            {"resultCount":1,"results":[{"artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg"}]}
        """.trimIndent()
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg",
            WebImageSearchHelper.parseItunesArtworkUrl(itunesJson)
        )

        val bingHtml = """
            <a class="iusc" m="{&quot;turl&quot;:&quot;https:\/\/tse1.mm.bing.net\/th?id=OIP.abc\u0026pid=Api&quot;,&quot;murl&quot;:&quot;https:\/\/example.com\/poster.jpg&quot;}"></a>
        """.trimIndent()
        val parsedBing = WebImageSearchHelper.parseBingImageUrl(bingHtml)
        assertEquals("https://tse1.mm.bing.net/th?id=OIP.abc&pid=Api", parsedBing)

        assertTrue(WebSearchHelper.shouldAutoSearch("最近哪个电影更值得去看", hasAttachments = false))
        val enriched = WebSearchHelper.buildCleanQuery("最近哪个电影更值得去看")
        assertTrue(enriched.contains("评分"))
        assertTrue(enriched.contains("口碑"))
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
