package com.example.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String
)

data class WebSearchResponse(
    val ok: Boolean,
    val query: String,
    val hits: List<WebSearchHit>,
    val viaLabel: String,
    val errorMessage: String? = null
)

/**
 * Automatic chat web search powered by the user's Hong Kong server gateway/proxy
 * when configured, with Bing/DuckDuckGo HTML fallback.
 *
 * If the user only deployed a single `/fetch?url=...` endpoint on their Hong Kong
 * server, this helper automatically searches DuckDuckGo HTML through that gateway,
 * so one minimal endpoint powers both the built-in browser and live chat search!
 */
object WebSearchHelper {

    private val EXPLICIT_SEARCH_CUES = listOf(
        "联网搜索", "联网查", "上网查", "搜一下", "搜索一下", "查一下", "帮我查", "帮我搜",
        "查查", "搜搜", "百度一下", "谷歌一下", "web search", "search online", "look up"
    )

    private val FRESH_INFO_CUES = listOf(
        "最新", "今天", "昨天", "前天", "最近", "本周", "这周", "本月", "今年",
        "2025", "2026", "2027", "新闻", "热点", "动态", "消息",
        "价格", "多少钱", "售价", "汇率", "股价", "行情",
        "发布", "更新日志", "最新版本", "官网", "官方地址", "下载地址",
        "什么时候出", "出了吗", "停服", "封号", "实时",
        "电影", "新片", "热映", "上映", "票房", "豆瓣", "猫眼", "评分", "口碑", "值得去看", "值得看"
    )

    private val GREETINGS = setOf("你好", "您好", "嗨", "哈喽", "在吗", "谢谢", "好的", "可以", "嗯", "哦", "hi", "hello", "ok")
    private val HTTP_URL_REGEX = Regex("""https?://[^\s<>"'，。！？；、）)]+""", RegexOption.IGNORE_CASE)

    fun extractFirstSafeHttpUrl(text: String): String? {
        val candidate = HTTP_URL_REGEX.find(text)?.value?.trimEnd('.', ',', ';', ':', ')', ']', '}') ?: return null
        return candidate.takeIf { WebFetchHelper.isSafeHttpUrl(it) }
    }

    fun formatWebChannelSummary(config: WebFetchConfig): String = when (config.mode) {
        BrowserProxyMode.DIRECT -> "优先手机本地直连网络（未配置云端备用网关）"
        BrowserProxyMode.HTTP_PROXY -> {
            val host = config.proxyHost.trim()
            val proto = if (config.proxyIsSocks) "SOCKS5" else "HTTP"
            if (host.isNotBlank()) "优先手机本地直连，失败自动回退 $proto 代理（$host:${config.proxyPort}）"
            else "优先手机本地直连（$proto 代理尚未填写服务器地址）"
        }
        BrowserProxyMode.REMOTE_GATEWAY -> {
            val gw = config.gatewayUrl.trim()
            if (WebFetchHelper.isSafeHttpUrl(gw)) "优先手机本地直连，失败自动回退香港服务器网页网关"
            else "优先手机本地直连（香港网关尚未填写有效 HTTPS 地址）"
        }
    }

    fun buildCapabilityStatusReport(autoWebSearchEnabled: Boolean, config: WebFetchConfig): String {
        val channel = formatWebChannelSummary(config)
        val searchState = if (autoWebSearchEnabled) "**已开启**" else "**已关闭**"
        val setupTip = when {
            config.mode == BrowserProxyMode.DIRECT ->
                "\n• 当前联网抓取优先使用手机终端本地网络；如需抓取国际网站，可前往「偏好设置 → 联网检索与香港服务器代理」配置香港网关或代理作为自动回退。"
            config.mode == BrowserProxyMode.REMOTE_GATEWAY && !WebFetchHelper.isSafeHttpUrl(config.gatewayUrl) ->
                "\n• 当前选择了「香港服务器网页网关」作为国际站备用，但还没填有效地址，请前往「偏好设置 → 联网检索与香港服务器代理」补全。"
            config.mode == BrowserProxyMode.HTTP_PROXY && config.proxyHost.isBlank() ->
                "\n• 当前选择了「HTTP / SOCKS 代理」作为国际站备用，但还没填服务器地址，请前往「偏好设置 → 联网检索与香港服务器代理」补全。"
            else -> ""
        }
        return buildString {
            appendLine("有的，当前 **OmniChat** 已精简移除内置浏览器以降低内存占用，保留了完整的智能联网能力：")
            appendLine()
            appendLine("• **聊天自动联网搜索**：$searchState（遇到最新消息、电影评分、价格、查一下或网页链接时自动触发；也可直接说「开启/关闭聊天自动联网搜索」）。")
            appendLine("• **智能网络策略**：$channel（国内内容优先手机本地直连，国际站点直连失败自动回退香港服务器抓取）。")
            appendLine("• **外链打开方式**：对话中推荐卡片的详情链接会直接调用系统浏览器打开，不额外占用 App 内存。")
            if (setupTip.isNotBlank()) appendLine(setupTip.trimStart('\n'))
        }.trim()
    }

    fun buildRuntimeCapabilitySystemContext(autoWebSearchEnabled: Boolean, config: WebFetchConfig): String {
        val channel = formatWebChannelSummary(config)
        val searchState = if (autoWebSearchEnabled) "已开启" else "已关闭"
        return buildString {
            appendLine("[OmniChat 运行时能力状态]")
            appendLine("- App 已移除内置 WebView 浏览器以节省内存；如需打开网页链接，推荐卡片会直接调用系统浏览器打开。")
            appendLine("- 聊天自动联网搜索与网页正文抓取：当前${searchState}；智能网络策略：${channel}（优先手机本地网络抓取国内/直连内容，失败自动回退香港服务器抓取国际站）。")
            appendLine("- 【严禁假装搜索或中途暂停】所有真实检索结果只由 App 提前抓取并直接附在下方 `[联网检索结果]` 或 `[网页正文读取]` 中。**绝对禁止**输出“正在为你搜索…”“已联网检索…正在整理”“正在获取最新数据…”“马上帮你查！”“稍等一下…”等占位词并停止回复；请直接给出完整最终答案。若本轮未附带 `[联网检索结果]`，请如实说明未拿到实时结果，并给出最有价值的已知信息或建议。")
            appendLine("- 若用户要求在 App 内浏览网页，请如实说明已移除内置浏览器以优化内存，建议直接粘贴链接让 AI 抓取总结，或在系统浏览器中打开。")
            appendLine("- 当用户询问电影/剧集/商品/餐厅/地点/新闻/软件/网站推荐时：**不要**在卡片上方再重复列举一份冗长的 `1. 2. 3. 4.` 编号清单！只需先用 1~2 句简洁开场（结合用户偏好说明推荐逻辑），然后直接输出 ```omnicard JSON 代码块，App 会在正方形框内自动联网抓取海报/相关图片、显示评分与推荐指数，并在下方用简洁无图标签展示更多推荐。")
            appendLine("- 若用户问「最近哪个电影更值得去看」等推荐题，请优先依据联网检索到的真实评分与口碑排序，并结合用户长期记忆中的兴趣偏好加权推荐（不要突兀提起与当前话题无关的记忆，如健康提醒）。")
            appendLine("- ```omnicard 格式（items 放 3~4 条主推，电影的 rating 请填真实数字评分如 \"8.7\" 或 \"待映\"，不要填虚词如\"爆棚\"；recommendIndex 填百分比推荐指数如 \"94%\"；imageQuery 填最易搜到海报/图片的关键词；可选 more 放 2~4 条无图补充推荐）：")
            appendLine("```omnicard")
            appendLine("{\"type\":\"movie\",\"items\":[{\"title\":\"片名\",\"tag\":\"类型 · 年份\",\"rating\":\"8.7\",\"recommendIndex\":\"94%\",\"desc\":\"结合用户偏好的一句看点\",\"imageQuery\":\"片名 电影海报\",\"url\":\"https://www.maoyan.com/query?kw=片名\",\"action\":\"去猫眼看评分\"}],\"more\":[{\"title\":\"其他推荐片名\",\"tag\":\"评分/类型\",\"rating\":\"8.1\",\"url\":\"https://www.maoyan.com/query?kw=其他推荐片名\"}]}")
            append("```（type 可选：movie / product / place / news / app / web；若检索结果里有真实 https 链接请优先填入 url，有真实海报图也可填入 image）")
        }.trim()
    }

    private val CONTINUATION_CUES = listOf(
        "继续", "接着", "没答出来", "上一个", "上一条", "刚才那个", "重新查", "再查", "再搜", "整理出来", "回答我"
    )

    private val FAKE_STUB_CUES = listOf(
        "正在为你搜索", "正在搜索", "正在为您搜索", "正在为你检索", "正在检索",
        "正在为你整理", "正在整理", "正在获取最新数据", "正在获取数据",
        "马上帮你联网查", "马上为你联网查", "让我直接为你重新检索", "让我重新检索",
        "稍等一下", "稍等片刻", "请稍候", "请稍后", "已联网检索", "还没拿到具体内容"
    )

    fun isContinuationPrompt(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) return false
        return CONTINUATION_CUES.any { trimmed.contains(it) }
    }

    /**
     * Detects when a model (e.g. MiniMax-M1) mimics tool-call progress text like
     * "正在为你搜索…稍等一下" or "已联网检索…正在为你整理" and terminates before answering.
     */
    fun isFakeSearchStubResponse(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        // If it already contains an omnicard or rich multi-bullet structured answer, it's real output
        if (clean.contains("```omnicard", ignoreCase = true) || clean.length >= 650) return false
        val tail = clean.takeLast(140)
        val hasStubCueInTail = FAKE_STUB_CUES.any { tail.contains(it) }
        val looksUnfinished = tail.endsWith("...") || tail.endsWith("…") || tail.endsWith("：") || tail.endsWith(":") ||
            tail.contains("稍等") || tail.contains("稍候") || tail.contains("稍后") ||
            tail.contains("正在获取") || tail.contains("正在整理") || tail.contains("正在为你搜索")
        val bulletCount = clean.lines().count { line ->
            val t = line.trimStart()
            t.startsWith("- ") || t.startsWith("* ") || t.startsWith("• ") || Regex("""^\d+\.\s+""").containsMatchIn(t)
        }
        return (hasStubCueInTail && looksUnfinished && bulletCount < 3) ||
            (clean.length <= 220 && hasStubCueInTail)
    }

    fun extractQuotedSearchQuery(text: String): String? {
        val rxList = listOf(
            Regex("""[「『"“]([^」』"”]{3,60})[」』"”]"""),
            Regex("""(?:正在为你搜索|正在搜索|正在检索|已联网检索)\s*([^\n，。！？…]{3,50})""")
        )
        for (rx in rxList) {
            val hit = rx.find(text)?.groupValues?.getOrNull(1)
                ?.trim(' ', '：', ':', '…', '.')
            if (!hit.isNullOrBlank() && hit.length >= 3 && !hit.contains("具体内容")) {
                return hit.take(96)
            }
        }
        return null
    }

    /**
     * Resolves a meaningful search query when the user sends a follow-up like "继续"
     * or "我在广州，接着回答上一个问题".
     */
    fun resolveFollowUpSearchQuery(
        latestPrompt: String,
        priorUserPrompts: List<String>
    ): String? {
        val latest = latestPrompt.trim()
        if (!isContinuationPrompt(latest)) return null
        val prevQuestion = priorUserPrompts.asReversed().firstOrNull { prev ->
            val p = prev.trim()
            p.length >= 6 && !isContinuationPrompt(p)
        } ?: return null
        val cityMatch = Regex("""(?:我在|在|去)([\u4e00-\u9fa5]{2,5}(?:市|区)?)""").find(latest)?.groupValues?.getOrNull(1)
        val combined = if (!cityMatch.isNullOrBlank() && !prevQuestion.contains(cityMatch)) {
            "$cityMatch $prevQuestion"
        } else {
            prevQuestion
        }
        return buildCleanQuery(combined)
    }

    fun shouldAutoSearch(prompt: String, hasAttachments: Boolean): Boolean {
        if (hasAttachments) return false
        val trimmed = prompt.trim()
        if (trimmed.length < 4 || trimmed.length > 260) return false
        val lower = trimmed.lowercase()
        val bare = lower.replace(Regex("""[\s\p{P}]+"""), "")
        if (bare in GREETINGS) return false
        // Skip code-pasting prompts
        if (trimmed.contains("```") || trimmed.contains("<?php") || trimmed.contains("fun ") || trimmed.contains("def ")) {
            return false
        }
        // Skip meta-questions about OmniChat's own permissions/capabilities
        if (lower.contains("权限") && (lower.contains("外网") || lower.contains("联网") || lower.contains("浏览器"))) {
            return false
        }
        if (EXPLICIT_SEARCH_CUES.any { lower.contains(it) }) return true
        return FRESH_INFO_CUES.any { lower.contains(it) }
    }

    fun buildCleanQuery(rawPrompt: String): String {
        var q = rawPrompt.trim()
        for (prefix in listOf("请帮我联网搜索", "帮我联网搜索", "联网搜索", "联网查一下", "上网查一下", "帮我搜一下", "帮我查一下", "请搜一下", "搜一下", "查一下")) {
            if (q.startsWith(prefix)) {
                q = q.removePrefix(prefix).trim('：', ':', '，', ',', ' ')
                break
            }
        }
        val base = q.ifBlank { rawPrompt.trim() }
        val isMovieRec = (base.contains("电影") || base.contains("新片")) &&
            (base.contains("推荐") || base.contains("好看") || base.contains("值得")) &&
            !base.contains("评分") && !base.contains("豆瓣") && !base.contains("猫眼")
        val enriched = if (isMovieRec) "$base 评分 口碑 豆瓣 猫眼" else base
        return enriched.take(96)
    }

    fun deriveGatewaySearchUrl(gatewayUrl: String, query: String): String? {
        val base = gatewayUrl.trim()
        if (!WebFetchHelper.isSafeHttpUrl(base)) return null
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val searchBase = when {
            base.contains("/fetch") -> base.replace(Regex("""/fetch(?=[/?#]|$)"""), "/search")
            base.contains("/search") -> base
            else -> base.trimEnd('/') + "/search"
        }
        return when {
            searchBase.contains("{q}") -> searchBase.replace("{q}", encoded)
            searchBase.contains("?") -> {
                val sep = if (searchBase.endsWith("?") || searchBase.endsWith("&")) "" else "&"
                "${searchBase}${sep}q=$encoded"
            }
            else -> "$searchBase?q=$encoded"
        }
    }

    suspend fun search(rawPrompt: String, config: WebFetchConfig): WebSearchResponse = withContext(Dispatchers.IO) {
        val query = buildCleanQuery(rawPrompt)
        val encodedQ = URLEncoder.encode(query, Charsets.UTF_8.name())
        val ddgUrl = "https://html.duckduckgo.com/html/?q=$encodedQ"
        val bingUrl = "https://www.bing.com/search?q=$encodedQ"

        // Always prioritize the phone's own local network FIRST.
        val bingDirect = fetchHtmlDirect(bingUrl)
        if (bingDirect != null) {
            val hits = parseBingHtml(bingDirect)
            if (hits.isNotEmpty()) {
                return@withContext WebSearchResponse(true, query, hits, "手机本地直连 Bing")
            }
        }
        val ddgDirect = fetchHtmlDirect(ddgUrl)
        if (ddgDirect != null) {
            val hits = parseDuckDuckGoHtml(ddgDirect)
            if (hits.isNotEmpty()) {
                return@withContext WebSearchResponse(true, query, hits, "手机本地直连 DuckDuckGo")
            }
        }

        // Seamless fallback to user's Hong Kong server gateway or HTTP/SOCKS proxy if configured.
        when (config.mode) {
            BrowserProxyMode.REMOTE_GATEWAY -> {
                val gwSearch = deriveGatewaySearchUrl(config.gatewayUrl, query)
                if (gwSearch != null) {
                    val directGwRes = tryGatewaySearchJsonOrText(gwSearch, query, config.gatewayToken)
                    if (directGwRes != null && directGwRes.hits.isNotEmpty()) {
                        return@withContext directGwRes
                    }
                }
                val fetched = WebFetchHelper.fetchPage(ddgUrl, config)
                if (fetched.ok) {
                    val parsed = parseDuckDuckGoHtml(fetched.rawHtml.ifBlank { fetched.readableText })
                    if (parsed.isNotEmpty()) {
                        return@withContext WebSearchResponse(true, query, parsed, "香港服务器网关（回退）")
                    }
                    val fallbackText = fetched.readableText.trim().take(1200)
                    if (fallbackText.length >= 20) {
                        return@withContext WebSearchResponse(
                            true,
                            query,
                            listOf(WebSearchHit("香港网关检索摘要", ddgUrl, fallbackText)),
                            "香港服务器网关（回退）"
                        )
                    }
                }
                WebSearchResponse(false, query, emptyList(), "手机本地直连 + 香港网关", fetched.errorMessage ?: "手机直连与香港网关均未返回结果")
            }

            BrowserProxyMode.HTTP_PROXY -> {
                val res = WebFetchHelper.fetchPage(ddgUrl, config)
                if (res.ok) {
                    val hits = parseDuckDuckGoHtml(res.rawHtml)
                    if (hits.isNotEmpty()) {
                        return@withContext WebSearchResponse(true, query, hits, "${res.viaLabel}（回退）")
                    }
                }
                val bingRes = WebFetchHelper.fetchPage(bingUrl, config)
                if (bingRes.ok) {
                    val hits = parseBingHtml(bingRes.rawHtml)
                    if (hits.isNotEmpty()) {
                        return@withContext WebSearchResponse(true, query, hits, "${bingRes.viaLabel}（回退）")
                    }
                }
                WebSearchResponse(false, query, emptyList(), "手机本地直连 + ${res.viaLabel}", res.errorMessage ?: bingRes.errorMessage ?: "手机直连与代理均无结果")
            }

            BrowserProxyMode.DIRECT -> {
                WebSearchResponse(false, query, emptyList(), "手机本地直连", "手机本地直连暂未获取搜索结果，可检查网络或配置香港服务器网关作备用")
            }
        }
    }

    fun formatForSystemPrompt(response: WebSearchResponse): String {
        if (!response.ok || response.hits.isEmpty()) return ""
        return buildString {
            appendLine("[联网检索结果 - 关键词：「${response.query}」· 通道：${response.viaLabel}]")
            appendLine("请结合以下最新检索摘要作答；若引用具体数据或消息，请在句末简短标注来源站点名称或链接。切勿编造检索结果中没有的事实。")
            response.hits.take(5).forEachIndexed { idx, hit ->
                appendLine("${idx + 1}. ${hit.title}")
                if (hit.snippet.isNotBlank()) appendLine("   摘要：${hit.snippet.take(220)}")
                if (hit.url.isNotBlank()) appendLine("   链接：${hit.url}")
            }
        }.trim()
    }

    private fun tryGatewaySearchJsonOrText(
        url: String,
        query: String,
        token: String
    ): WebSearchResponse? {
        return runCatching {
            val client = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(18, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json,text/html,text/plain")
                .apply {
                    if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty().trim()
                if (body.isEmpty()) return@use null
                val jsonHits = parseGatewayJson(body)
                if (jsonHits.isNotEmpty()) {
                    return@use WebSearchResponse(true, query, jsonHits, "香港服务器搜索接口")
                }
                val ddgHits = parseDuckDuckGoHtml(body)
                if (ddgHits.isNotEmpty()) {
                    return@use WebSearchResponse(true, query, ddgHits, "香港服务器搜索接口")
                }
                null
            }
        }.getOrNull()
    }

    fun parseGatewayJson(body: String): List<WebSearchHit> = runCatching {
        val arr = when {
            body.startsWith("[") -> JSONArray(body)
            body.startsWith("{") -> {
                val obj = JSONObject(body)
                obj.optJSONArray("results") ?: obj.optJSONArray("hits") ?: obj.optJSONArray("data") ?: JSONArray()
            }
            else -> return@runCatching emptyList()
        }
        buildList {
            for (i in 0 until arr.length().coerceAtMost(6)) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                val url = item.optString("url").ifBlank { item.optString("link") }.trim()
                val snippet = item.optString("snippet").ifBlank { item.optString("content") }.trim()
                if (title.isNotBlank() && (snippet.isNotBlank() || url.isNotBlank())) {
                    add(WebSearchHit(title, url, snippet))
                }
            }
        }
    }.getOrDefault(emptyList())

    fun parseDuckDuckGoHtml(html: String): List<WebSearchHit> {
        if (html.isBlank()) return emptyList()
        val results = mutableListOf<WebSearchHit>()
        val titleRx = Regex("""class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val snippetRx = Regex("""class="result__snippet"[^>]*>(.*?)</(?:a|div)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val titles = titleRx.findAll(html).toList()
        val snippets = snippetRx.findAll(html).toList()
        for (i in titles.indices) {
            if (results.size >= 5) break
            val rawHref = cleanEntities(titles[i].groupValues[1])
            val cleanUrl = if (rawHref.contains("uddg=")) {
                runCatching {
                    java.net.URLDecoder.decode(rawHref.substringAfter("uddg=").substringBefore("&"), "UTF-8")
                }.getOrDefault(rawHref)
            } else rawHref
            val title = stripTags(titles[i].groupValues[2])
            val snippet = snippets.getOrNull(i)?.let { stripTags(it.groupValues[1]) }.orEmpty()
            if (title.isNotBlank()) {
                results.add(WebSearchHit(title, cleanUrl, snippet))
            }
        }
        return results
    }

    fun parseBingHtml(html: String): List<WebSearchHit> {
        if (html.isBlank()) return emptyList()
        val results = mutableListOf<WebSearchHit>()
        val blockRx = Regex("""<li class="b_algo"[^>]*>([\s\S]*?)</li>""", RegexOption.IGNORE_CASE)
        val linkRx = Regex("""<h2[^>]*>\s*<a[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val pRx = Regex("""<p[^>]*>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (block in blockRx.findAll(html)) {
            if (results.size >= 5) break
            val chunk = block.groupValues[1]
            val lm = linkRx.find(chunk) ?: continue
            val url = cleanEntities(lm.groupValues[1])
            val title = stripTags(lm.groupValues[2])
            val snippet = pRx.find(chunk)?.let { stripTags(it.groupValues[1]) }.orEmpty()
            if (title.isNotBlank() && WebFetchHelper.isSafeHttpUrl(url)) {
                results.add(WebSearchHit(title, url, snippet))
            }
        }
        return results
    }

    private fun fetchHtmlDirect(url: String): String? = runCatching {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) OmniChat/1.2")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string()?.take(180_000) else null
        }
    }.getOrNull()

    private fun stripTags(raw: String): String =
        cleanEntities(raw.replace(Regex("""<[^>]+>"""), " "))
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun cleanEntities(raw: String): String =
        raw.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
}
