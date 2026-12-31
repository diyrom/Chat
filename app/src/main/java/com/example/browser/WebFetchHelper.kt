package com.example.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class BrowserProxyMode(val label: String, val description: String) {
    DIRECT("直连网络", "直接使用手机当前网络或系统 VPN"),
    HTTP_PROXY("HTTP / SOCKS 代理", "国际站点抓取失败时经你的香港服务器代理端口访问"),
    REMOTE_GATEWAY("香港服务器网页网关", "国际站点抓取失败时通过自建 HTTPS 转发接口代抓正文与搜索")
}

data class WebFetchConfig(
    val mode: BrowserProxyMode = BrowserProxyMode.DIRECT,
    val proxyHost: String = "",
    val proxyPort: Int = 8080,
    val proxyIsSocks: Boolean = false,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val gatewayUrl: String = "",
    val gatewayToken: String = "",
    val homeUrl: String = "https://www.bing.com"
)

data class WebFetchResult(
    val ok: Boolean,
    val finalUrl: String,
    val title: String,
    val readableText: String,
    val rawHtml: String = "",
    val viaLabel: String = "直连",
    val errorMessage: String? = null
)

/**
 * Safe URL validator + multi-mode web page fetcher supporting direct access (phone local network first),
 * HTTP/SOCKS proxy (e.g., user's Hong Kong server), or an HTTPS remote fetch gateway.
 * Strictly allows only http:// and https:// schemes.
 */
object WebFetchHelper {

    private const val MAX_BODY_CHARS = 250_000
    private const val MAX_READABLE_CHARS = 18_000
    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    @Volatile
    private var cachedProxyKey: String = ""
    @Volatile
    private var cachedProxyClient: OkHttpClient? = null
    private val sharedDirectClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun normalizeInputToUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "https://www.bing.com"
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return if (isSafeHttpUrl(trimmed)) trimmed else "https://www.bing.com"
        }
        // Block dangerous non-HTTP schemes explicitly
        if (lower.startsWith("javascript:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("data:") ||
            lower.startsWith("intent:")
        ) {
            return "https://www.bing.com"
        }
        val looksLikeHost = !trimmed.contains(' ') &&
            trimmed.contains('.') &&
            Regex("""^[a-zA-Z0-9.-]+(:\d+)?(/.*)?$""").matches(trimmed)
        return if (looksLikeHost) {
            "https://$trimmed"
        } else {
            val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
            "https://www.bing.com/search?q=$encoded"
        }
    }

    fun isSafeHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return@runCatching false
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun buildGatewayRequestUrl(gatewayBase: String, targetUrl: String): String? {
        val cleanBase = gatewayBase.trim()
        if (!isSafeHttpUrl(cleanBase) || !isSafeHttpUrl(targetUrl)) return null
        val encoded = URLEncoder.encode(targetUrl.trim(), Charsets.UTF_8.name())
        return when {
            cleanBase.contains("{url}") -> cleanBase.replace("{url}", encoded)
            cleanBase.contains("?") -> {
                val sep = if (cleanBase.endsWith("?") || cleanBase.endsWith("&")) "" else "&"
                "${cleanBase}${sep}url=$encoded"
            }
            else -> "$cleanBase?url=$encoded"
        }
    }

    /**
     * For chat web reading: always try the phone's own local direct network FIRST.
     * Only if direct access fails and the user configured an HTTP/SOCKS proxy or
     * Hong Kong remote gateway, automatically fall back to that server.
     */
    suspend fun fetchPagePreferLocal(
        targetUrl: String,
        config: WebFetchConfig
    ): WebFetchResult {
        val directRes = fetchPage(targetUrl, config.copy(mode = BrowserProxyMode.DIRECT))
        if (directRes.ok && directRes.readableText.isNotBlank()) return directRes
        if (config.mode == BrowserProxyMode.DIRECT) return directRes
        val fallbackRes = fetchPage(targetUrl, config)
        return if (fallbackRes.ok) fallbackRes else fallbackRes.copy(
            errorMessage = "手机直连失败（${directRes.errorMessage ?: "无响应"}），回退${fallbackRes.viaLabel}也失败（${fallbackRes.errorMessage ?: "无响应"}）"
        )
    }

    suspend fun fetchPage(
        targetUrl: String,
        config: WebFetchConfig
    ): WebFetchResult = withContext(Dispatchers.IO) {
        val safeTarget = normalizeInputToUrl(targetUrl)
        if (!isSafeHttpUrl(safeTarget)) {
            return@withContext WebFetchResult(
                ok = false,
                finalUrl = targetUrl,
                title = "",
                readableText = "",
                errorMessage = "仅支持访问 http:// 或 https:// 网址"
            )
        }

        val (requestUrl, client, viaLabel) = try {
            when (config.mode) {
                BrowserProxyMode.DIRECT -> {
                    Triple(safeTarget, buildDirectClient(), "直连网络")
                }
                BrowserProxyMode.HTTP_PROXY -> {
                    val host = config.proxyHost.trim()
                    if (host.isEmpty() || config.proxyPort !in 1..65535) {
                        return@withContext WebFetchResult(
                            ok = false,
                            finalUrl = safeTarget,
                            title = "",
                            readableText = "",
                            errorMessage = "请先在「偏好设置 → 联网检索与香港服务器代理」填写有效的代理主机和端口"
                        )
                    }
                    val typeLabel = if (config.proxyIsSocks) "SOCKS5" else "HTTP"
                    Triple(
                        safeTarget,
                        buildProxyClient(config),
                        "$typeLabel 代理 ($host:${config.proxyPort})"
                    )
                }
                BrowserProxyMode.REMOTE_GATEWAY -> {
                    val gwUrl = buildGatewayRequestUrl(config.gatewayUrl, safeTarget)
                        ?: return@withContext WebFetchResult(
                            ok = false,
                            finalUrl = safeTarget,
                            title = "",
                            readableText = "",
                            errorMessage = "请先填写有效的香港服务器网页网关地址（以 http:// 或 https:// 开头）"
                        )
                    Triple(gwUrl, buildDirectClient(), "香港服务器网关")
                }
            }
        } catch (e: Exception) {
            return@withContext WebFetchResult(
                ok = false,
                finalUrl = safeTarget,
                title = "",
                readableText = "",
                errorMessage = e.message ?: "代理配置无效"
            )
        }

        try {
            val reqBuilder = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", MOBILE_CHROME_UA)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            if (config.mode == BrowserProxyMode.REMOTE_GATEWAY && config.gatewayToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${config.gatewayToken.trim()}")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WebFetchResult(
                        ok = false,
                        finalUrl = safeTarget,
                        title = "",
                        readableText = "",
                        viaLabel = viaLabel,
                        errorMessage = "访问失败（HTTP ${resp.code}）· $viaLabel"
                    )
                }
                val body = resp.body?.string().orEmpty().take(MAX_BODY_CHARS)
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val title = extractTitle(body).ifBlank { safeTarget }
                val readable = if (contentType.contains("text/plain") || !body.contains("<")) {
                    body.trim().take(MAX_READABLE_CHARS)
                } else {
                    stripHtmlToReadableText(body).take(MAX_READABLE_CHARS)
                }
                val looksLikeHtml = contentType.contains("html") ||
                    body.contains("<html", ignoreCase = true) ||
                    body.contains("<!doctype", ignoreCase = true) ||
                    body.contains("<body", ignoreCase = true)
                WebFetchResult(
                    ok = true,
                    finalUrl = if (config.mode == BrowserProxyMode.REMOTE_GATEWAY) safeTarget else resp.request.url.toString(),
                    title = title,
                    readableText = readable.ifBlank { "（该页面未提取到可见正文，可能依赖动态脚本渲染）" },
                    rawHtml = if (looksLikeHtml) body else "",
                    viaLabel = viaLabel
                )
            }
        } catch (e: Exception) {
            WebFetchResult(
                ok = false,
                finalUrl = safeTarget,
                title = "",
                readableText = "",
                viaLabel = viaLabel,
                errorMessage = "连接失败（$viaLabel）：${e.message ?: "请检查网络或代理服务器是否在线"}"
            )
        }
    }

    fun extractTitle(html: String): String {
        val m = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html) ?: return ""
        return decodeHtmlEntities(m.groupValues[1])
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(120)
    }

    fun stripHtmlToReadableText(html: String): String {
        var text = html
            .replace(Regex("""<!--[\s\S]*?-->"""), " ")
            .replace(Regex("""<(script|style|noscript|svg|iframe)[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""</?(p|div|br|li|h[1-6]|tr|section|article|header|footer|blockquote)[^>]*>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), " ")
        text = decodeHtmlEntities(text)
        return text
            .lines()
            .map { it.replace(Regex("""[ \t\u00A0]+"""), " ").trim() }
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }

    private fun decodeHtmlEntities(raw: String): String =
        raw.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")

    private fun buildDirectClient(): OkHttpClient = sharedDirectClient

    private fun buildProxyClient(config: WebFetchConfig): OkHttpClient {
        val key = "${config.proxyHost.trim()}|${config.proxyPort}|${config.proxyIsSocks}|${config.proxyUsername.trim()}|${config.proxyPassword.hashCode()}"
        val existing = cachedProxyClient
        if (existing != null && cachedProxyKey == key) return existing
        val proxyType = if (config.proxyIsSocks) Proxy.Type.SOCKS else Proxy.Type.HTTP
        val proxy = Proxy(proxyType, InetSocketAddress(config.proxyHost.trim(), config.proxyPort))
        val builder = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
        if (!config.proxyIsSocks && config.proxyUsername.isNotBlank()) {
            val credential = Credentials.basic(config.proxyUsername.trim(), config.proxyPassword)
            builder.proxyAuthenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) return@proxyAuthenticator null
                response.request.newBuilder()
                    .header("Proxy-Authorization", credential)
                    .build()
            }
        }
        return builder.build().also {
            cachedProxyKey = key
            cachedProxyClient = it
        }
    }
}
