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
import java.io.ByteArrayOutputStream

enum class BrowserProxyMode(val label: String, val description: String) {
    DIRECT("直连网络", "直接使用手机当前网络或系统 VPN"),
    HTTP_PROXY("HTTP / SOCKS 代理", "让网页抓取经你的香港服务器代理端口访问外网"),
    REMOTE_GATEWAY("香港服务器网页网关", "通过自建 HTTPS 转发接口代抓外网网页并提取正文")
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

data class WebRawResource(
    val bytes: ByteArray,
    val mimeType: String,
    val charset: String?,
    val statusCode: Int,
    val finalUrl: String
)

/**
 * Safe URL validator + multi-mode web page fetcher supporting direct access,
 * HTTP/SOCKS proxy (e.g., user's Hong Kong server), or an HTTPS remote fetch gateway.
 * Strictly allows only http:// and https:// schemes.
 */
object WebFetchHelper {

    private const val MAX_BODY_CHARS = 250_000
    private const val MAX_READABLE_CHARS = 18_000
    private const val MAX_RESOURCE_BYTES = 8 * 1024 * 1024 // 8 MB safety cap per subresource
    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val HEAVY_SPA_HOSTS = listOf(
        "x.com", "twitter.com", "instagram.com", "threads.net", "youtube.com", "facebook.com"
    )

    /**
     * Detects heavy single-page apps (e.g. x.com) or JS-shell responses that cannot run properly
     * inside a GET-only remote HTML relay (missing POST GraphQL, HttpOnly cookies, strict CORS).
     */
    fun detectHeavySpaFallbackReason(url: String, rawHtml: String, readableText: String): String? {
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        val cleanHost = host.removePrefix("www.").removePrefix("mobile.")
        val matchedSpa = HEAVY_SPA_HOSTS.firstOrNull { cleanHost == it || cleanHost.endsWith(".$it") }
        val lowerHtml = rawHtml.lowercase()
        val jsShellHint = lowerHtml.contains("javascript is not available") ||
            lowerHtml.contains("please enable javascript") ||
            lowerHtml.contains("enable javascript to run") ||
            (rawHtml.contains("<script", ignoreCase = true) && readableText.trim().length < 80)
        return when {
            matchedSpa != null && (jsShellHint || readableText.trim().length < 400) ->
                "$cleanHost 依赖动态脚本、POST 接口与登录态 Cookie，当前的 GET 转发模式无法完整渲染交互页面。建议改用直连/VPN 或外部浏览器打开。"
            matchedSpa != null ->
                "$cleanHost 为复杂动态站点，通过香港 GET 转发可能出现加载卡顿或无法交互；如遇异常可一键切换直连/VPN 或外部浏览器。"
            jsShellHint ->
                "该网页需要完整浏览器环境与动态脚本才能显示内容，建议改用直连/VPN 或外部浏览器打开。"
            else -> null
        }
    }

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
                            errorMessage = "请先在「偏好设置 → 内置浏览器与香港代理」填写有效的代理主机和端口"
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

    fun parseContentType(header: String?, urlFallback: String = ""): Pair<String, String?> {
        val raw = header?.trim().orEmpty()
        var mime = raw.substringBefore(";").trim().lowercase()
        val charsetMatch = Regex("""charset\s*=\s*["']?([a-zA-Z0-9._-]+)""", RegexOption.IGNORE_CASE).find(raw)
        val charset = charsetMatch?.groupValues?.getOrNull(1)?.trim()
        if (mime.isBlank() || mime == "application/octet-stream") {
            inferMimeFromUrl(urlFallback)?.let { mime = it }
        }
        if (mime.isBlank()) mime = "application/octet-stream"
        return mime to charset
    }

    fun inferMimeFromUrl(url: String): String? {
        val clean = url.substringBefore("?").substringBefore("#").lowercase()
        return when {
            clean.endsWith(".html") || clean.endsWith(".htm") -> "text/html"
            clean.endsWith(".css") -> "text/css"
            clean.endsWith(".js") || clean.endsWith(".mjs") -> "application/javascript"
            clean.endsWith(".json") -> "application/json"
            clean.endsWith(".svg") -> "image/svg+xml"
            clean.endsWith(".png") -> "image/png"
            clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
            clean.endsWith(".gif") -> "image/gif"
            clean.endsWith(".webp") -> "image/webp"
            clean.endsWith(".ico") -> "image/x-icon"
            clean.endsWith(".woff2") -> "font/woff2"
            clean.endsWith(".woff") -> "font/woff"
            clean.endsWith(".ttf") -> "font/ttf"
            clean.endsWith(".xml") -> "application/xml"
            else -> null
        }
    }

    /**
     * Fetches raw bytes (HTML, CSS, images, JS, fonts) synchronously for WebView.shouldInterceptRequest.
     * Bearer token is sent ONLY to the user's configured Hong Kong gateway endpoint, never to target hosts.
     */
    fun fetchRawResource(
        targetUrl: String,
        config: WebFetchConfig,
        acceptHeader: String = "*/*"
    ): WebRawResource? {
        if (!isSafeHttpUrl(targetUrl)) return null
        val (requestUrl, client) = runCatching {
            when (config.mode) {
                BrowserProxyMode.DIRECT -> targetUrl to buildDirectClient()
                BrowserProxyMode.HTTP_PROXY -> {
                    if (config.proxyHost.trim().isEmpty() || config.proxyPort !in 1..65535) return null
                    targetUrl to buildProxyClient(config)
                }
                BrowserProxyMode.REMOTE_GATEWAY -> {
                    val gw = buildGatewayRequestUrl(config.gatewayUrl, targetUrl) ?: return null
                    gw to buildDirectClient()
                }
            }
        }.getOrNull() ?: return null

        return runCatching {
            val reqBuilder = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", MOBILE_CHROME_UA)
                .header("Accept", acceptHeader)
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            if (config.mode == BrowserProxyMode.REMOTE_GATEWAY && config.gatewayToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${config.gatewayToken.trim()}")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val input = body.byteStream()
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RESOURCE_BYTES) return@use null
                    out.write(buf, 0, read)
                }
                val (mime, charset) = parseContentType(resp.header("Content-Type"), targetUrl)
                WebRawResource(
                    bytes = out.toByteArray(),
                    mimeType = mime,
                    charset = charset ?: if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) "UTF-8" else null,
                    statusCode = resp.code,
                    finalUrl = if (config.mode == BrowserProxyMode.REMOTE_GATEWAY) targetUrl else resp.request.url.toString()
                )
            }
        }.getOrNull()
    }

    fun wrapPlainTextAsHtml(title: String, url: String, text: String): String {
        fun esc(s: String) = s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
        val bodyHtml = esc(text).replace("\n", "<br/>")
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1"/>
              <title>${esc(title)}</title>
              <style>
                body{font-family:system-ui,-apple-system,sans-serif;line-height:1.65;padding:16px;margin:0;color:#1f2937;background:#ffffff;word-break:break-word;}
                .tip{font-size:12px;color:#4b5563;background:#f3f4f6;border-radius:10px;padding:10px 12px;margin-bottom:14px;}
                .url{font-size:11px;color:#6b7280;margin-bottom:12px;}
              </style>
            </head>
            <body>
              <div class="tip">提示：你的香港服务器网关当前返回的是纯文本而非原始 HTML。如需完整网页排版与图片，请让 /fetch 接口原样透传目标网页 HTML 与 Content-Type（以及 CSS/图片资源）。</div>
              <div class="url">${esc(url)}</div>
              <div>$bodyHtml</div>
            </body>
            </html>
        """.trimIndent()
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
