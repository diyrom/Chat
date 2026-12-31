package com.example.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Resolves real poster / thumbnail image URLs from the internet for in-chat recommendation cards.
 *
 * Strategy (phone local network first, matching OmniChat policy):
 * 1. Movies/TV: iTunes Search API (official high-res artwork, fast JSON, no hotlink block)
 *    with Bing Images thumbnail fallback.
 * 2. Other topics (products, places, news, apps, web): Bing Images thumbnail (mm.bing.net CDN).
 * 3. Strictly allows only http:// or https:// URLs via [WebFetchHelper.isSafeHttpUrl].
 * 4. Caches results in memory (including misses) so LazyRow recompositions never spam the network.
 */
object WebImageSearchHelper {

    private const val MISS_SENTINEL = "__MISS__"
    private val imageCache = ConcurrentHashMap<String, String>()

    private val directImageClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun resolveImageUrl(
        title: String,
        type: String,
        imageQuery: String = "",
        config: WebFetchConfig = WebFetchConfig()
    ): String? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val normalizedType = type.trim().lowercase()
        val effectiveQuery = imageQuery.trim().ifBlank {
            when (normalizedType) {
                "movie", "film", "tv", "show" -> "$cleanTitle 电影海报"
                "product", "shop", "buy" -> cleanTitle
                "place", "food", "restaurant", "travel" -> cleanTitle
                else -> cleanTitle
            }
        }
        val cacheKey = "$normalizedType|$cleanTitle|$effectiveQuery"
        imageCache[cacheKey]?.let { cached ->
            return cached.takeIf { it != MISS_SENTINEL }
        }

        val resolved = withContext(Dispatchers.IO) {
            val isMovie = normalizedType in setOf("movie", "film", "tv", "show")
            // 1. For movies/TV, try official artwork from iTunes Search API first (fast, reliable HTTPS)
            val fromItunes = if (isMovie) {
                fetchItunesMovieArtwork(cleanTitle)
            } else null
            if (!fromItunes.isNullOrBlank()) return@withContext fromItunes

            // 2. Try Bing Images via phone local network FIRST
            val encodedQ = URLEncoder.encode(effectiveQuery, Charsets.UTF_8.name())
            val bingImgUrl = "https://www.bing.com/images/search?q=$encodedQ&form=HDRSC2&first=1"
            val directHtml = fetchHtmlDirect(bingImgUrl)
            val fromDirectBing = directHtml?.let { parseBingImageUrl(it) }
            if (!fromDirectBing.isNullOrBlank()) return@withContext fromDirectBing

            // 3. Fallback to configured Hong Kong server gateway / proxy if direct fails
            if (config.mode != BrowserProxyMode.DIRECT) {
                val viaProxy = WebFetchHelper.fetchPage(bingImgUrl, config)
                if (viaProxy.ok && viaProxy.rawHtml.isNotBlank()) {
                    parseBingImageUrl(viaProxy.rawHtml)?.let { return@withContext it }
                }
            }
            null
        }

        if (resolved != null && WebFetchHelper.isSafeHttpUrl(resolved)) {
            imageCache[cacheKey] = resolved
            return resolved
        } else {
            imageCache[cacheKey] = MISS_SENTINEL
            return null
        }
    }

    internal fun parseItunesArtworkUrl(jsonBody: String): String? {
        if (jsonBody.isBlank()) return null
        return runCatching {
            val root = JSONObject(jsonBody)
            val results = root.optJSONArray("results") ?: return@runCatching null
            for (i in 0 until results.length().coerceAtMost(3)) {
                val item = results.optJSONObject(i) ?: continue
                val art = item.optString("artworkUrl100")
                    .ifBlank { item.optString("artworkUrl60") }
                    .trim()
                if (art.isNotBlank()) {
                    val hiRes = art
                        .replace("100x100bb", "600x600bb")
                        .replace("60x60bb", "600x600bb")
                    if (WebFetchHelper.isSafeHttpUrl(hiRes)) return@runCatching hiRes
                }
            }
            null
        }.getOrNull()
    }

    /**
     * Parses a Bing Images HTML page for the first safe thumbnail (`turl` on mm.bing.net,
     * which loads reliably across regions without hotlink blocking) or original `murl`.
     */
    internal fun parseBingImageUrl(html: String): String? {
        if (html.isBlank()) return null
        // Bing embeds metadata JSON inside m="{...}" HTML-encoded attributes
        val turlRx = Regex("""&quot;turl&quot;:&quot;(https?:(?:\\/|/){2}[^"&]+)&quot;""", RegexOption.IGNORE_CASE)
        val murlRx = Regex("""&quot;murl&quot;:&quot;(https?:(?:\\/|/){2}[^"&]+)&quot;""", RegexOption.IGNORE_CASE)
        val rawTurl = turlRx.find(html)?.groupValues?.getOrNull(1)
        if (!rawTurl.isNullOrBlank()) {
            val clean = decodeJsonEscapedUrl(rawTurl)
            if (WebFetchHelper.isSafeHttpUrl(clean)) return clean
        }
        val rawMurl = murlRx.find(html)?.groupValues?.getOrNull(1)
        if (!rawMurl.isNullOrBlank()) {
            val clean = decodeJsonEscapedUrl(rawMurl)
            if (WebFetchHelper.isSafeHttpUrl(clean)) return clean
        }
        // Fallback: direct mm.bing.net thumbnail src
        val mmBingRx = Regex("""https?://tse\d*\.mm\.bing\.net/th\?id=[^"'\s&<>]+""", RegexOption.IGNORE_CASE)
        return mmBingRx.find(html)?.value?.takeIf { WebFetchHelper.isSafeHttpUrl(it) }
    }

    private fun decodeJsonEscapedUrl(raw: String): String =
        raw.replace("\\u002f", "/")
            .replace("\\u002F", "/")
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .trim()

    private fun fetchItunesMovieArtwork(title: String): String? {
        val encoded = URLEncoder.encode(title, Charsets.UTF_8.name())
        val urls = listOf(
            "https://itunes.apple.com/search?term=$encoded&media=movie&entity=movie&limit=3&country=hk&lang=zh_hk",
            "https://itunes.apple.com/search?term=$encoded&media=movie&entity=movie&limit=3&country=us"
        )
        for (url in urls) {
            val body = fetchHtmlDirect(url, accept = "application/json")
            val art = body?.let { parseItunesArtworkUrl(it) }
            if (!art.isNullOrBlank()) return art
        }
        return null
    }

    private fun fetchHtmlDirect(url: String, accept: String = "text/html,application/xhtml+xml,*/*;q=0.8"): String? =
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", WebFetchHelper.MOBILE_CHROME_UA)
                .header("Accept", accept)
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .build()
            directImageClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string()?.take(240_000) else null
            }
        }.getOrNull()
}
