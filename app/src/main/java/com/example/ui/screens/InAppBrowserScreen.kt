package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.browser.BrowserProxyMode
import com.example.browser.WebFetchConfig
import com.example.browser.WebFetchHelper
import com.example.browser.WebFetchResult
import kotlinx.coroutines.launch
import org.json.JSONTokener

/**
 * Hardened in-app browser with two browsing modes:
 * 1. Built-in WebView (uses phone network / active system VPN; blocks file/content/javascript schemes).
 * 2. Hong Kong Server Proxy / Remote Gateway Reader Mode (fetches external pages via user's configured
 *    HTTP/SOCKS proxy or HTTPS gateway on their HK server and extracts readable text).
 *
 * Includes a one-tap "让 AI 总结此页" action that sends the page text straight into chat.
 */
private enum class InAppBrowserMode {
    DIRECT_WEB,
    HK_VISUAL_WEB,
    READER_TEXT
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppBrowserScreen(
    fetchConfig: WebFetchConfig,
    initialUrl: String? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onSummarizePageInChat: (title: String, url: String, extractedText: String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val startUrl = remember(initialUrl, fetchConfig.homeUrl) {
        WebFetchHelper.normalizeInputToUrl(initialUrl ?: fetchConfig.homeUrl)
    }

    var activeMode by remember(fetchConfig.mode) {
        mutableStateOf(
            if (fetchConfig.mode != BrowserProxyMode.DIRECT) InAppBrowserMode.HK_VISUAL_WEB
            else InAppBrowserMode.DIRECT_WEB
        )
    }
    var addressText by remember { mutableStateOf(startUrl) }
    var currentUrl by remember { mutableStateOf(startUrl) }
    var currentTitle by remember { mutableStateOf("内置浏览器") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var proxyLoading by remember { mutableStateOf(false) }
    var proxyResult by remember { mutableStateOf<WebFetchResult?>(null) }
    var spaFallbackReason by remember { mutableStateOf<String?>(null) }

    // Dedicated history stack for HK Visual Web mode (so Back/Forward work across clicked links)
    var hkHistory by remember { mutableStateOf(listOf<String>()) }
    var hkHistoryIndex by remember { mutableIntStateOf(-1) }

    val latestMode by rememberUpdatedState(activeMode)
    val latestConfig by rememberUpdatedState(fetchConfig)
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun loadReaderViaProxy(rawInput: String) {
        val target = WebFetchHelper.normalizeInputToUrl(rawInput)
        addressText = target
        currentUrl = target
        proxyLoading = true
        proxyResult = null
        focusManager.clearFocus()
        scope.launch {
            val res = WebFetchHelper.fetchPage(target, latestConfig)
            proxyLoading = false
            proxyResult = res
            if (res.ok) {
                currentTitle = res.title
                currentUrl = res.finalUrl
            } else {
                onShowToast(res.errorMessage ?: "代理抓取失败")
            }
        }
    }

    fun loadVisualViaHk(rawInput: String, pushHistory: Boolean = true) {
        val target = WebFetchHelper.normalizeInputToUrl(rawInput)
        addressText = target
        currentUrl = target
        isLoading = true
        loadProgress = 18
        proxyLoading = true
        proxyResult = null
        spaFallbackReason = null
        focusManager.clearFocus()
        scope.launch {
            val res = WebFetchHelper.fetchPage(target, latestConfig)
            proxyLoading = false
            proxyResult = res
            if (res.ok) {
                currentTitle = res.title.ifBlank { res.finalUrl }
                currentUrl = res.finalUrl
                addressText = res.finalUrl
                if (pushHistory) {
                    val trimmed = if (hkHistoryIndex in hkHistory.indices) {
                        hkHistory.take(hkHistoryIndex + 1)
                    } else hkHistory
                    if (trimmed.lastOrNull() != res.finalUrl) {
                        hkHistory = (trimmed + res.finalUrl).takeLast(30)
                        hkHistoryIndex = hkHistory.lastIndex
                    }
                }
                spaFallbackReason = WebFetchHelper.detectHeavySpaFallbackReason(
                    url = res.finalUrl,
                    rawHtml = res.rawHtml,
                    readableText = res.readableText
                )
                val htmlToRender = if (res.rawHtml.isNotBlank()) {
                    res.rawHtml
                } else {
                    WebFetchHelper.wrapPlainTextAsHtml(
                        title = currentTitle,
                        url = res.finalUrl,
                        text = res.readableText
                    )
                }
                loadProgress = 65
                webViewRef.value?.loadDataWithBaseURL(
                    res.finalUrl,
                    htmlToRender,
                    "text/html",
                    "UTF-8",
                    res.finalUrl
                )
            } else {
                isLoading = false
                loadProgress = 0
                onShowToast(res.errorMessage ?: "香港节点加载失败")
            }
        }
    }

    fun navigateToInput(rawInput: String) {
        val target = WebFetchHelper.normalizeInputToUrl(rawInput)
        addressText = target
        currentUrl = target
        focusManager.clearFocus()
        when (activeMode) {
            InAppBrowserMode.READER_TEXT -> {
                spaFallbackReason = null
                loadReaderViaProxy(target)
            }
            InAppBrowserMode.HK_VISUAL_WEB -> loadVisualViaHk(target, pushHistory = true)
            InAppBrowserMode.DIRECT_WEB -> {
                spaFallbackReason = null
                webViewRef.value?.loadUrl(target)
            }
        }
    }

    fun goBackInBrowser(): Boolean {
        return when (activeMode) {
            InAppBrowserMode.HK_VISUAL_WEB -> {
                if (hkHistoryIndex > 0) {
                    hkHistoryIndex -= 1
                    loadVisualViaHk(hkHistory[hkHistoryIndex], pushHistory = false)
                    true
                } else false
            }
            InAppBrowserMode.DIRECT_WEB -> {
                val wv = webViewRef.value
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                    true
                } else false
            }
            InAppBrowserMode.READER_TEXT -> false
        }
    }

    fun goForwardInBrowser() {
        when (activeMode) {
            InAppBrowserMode.HK_VISUAL_WEB -> {
                if (hkHistoryIndex >= 0 && hkHistoryIndex < hkHistory.lastIndex) {
                    hkHistoryIndex += 1
                    loadVisualViaHk(hkHistory[hkHistoryIndex], pushHistory = false)
                }
            }
            InAppBrowserMode.DIRECT_WEB -> webViewRef.value?.goForward()
            InAppBrowserMode.READER_TEXT -> Unit
        }
    }

    val effectiveCanGoBack = when (activeMode) {
        InAppBrowserMode.HK_VISUAL_WEB -> hkHistoryIndex > 0
        InAppBrowserMode.DIRECT_WEB -> canGoBack
        InAppBrowserMode.READER_TEXT -> false
    }
    val effectiveCanGoForward = when (activeMode) {
        InAppBrowserMode.HK_VISUAL_WEB -> hkHistoryIndex >= 0 && hkHistoryIndex < hkHistory.lastIndex
        InAppBrowserMode.DIRECT_WEB -> canGoForward
        InAppBrowserMode.READER_TEXT -> false
    }

    BackHandler {
        if (!goBackInBrowser()) onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef.value = null
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (activeMode == InAppBrowserMode.READER_TEXT) {
                        val res = proxyResult
                        if (res != null && res.ok && res.readableText.isNotBlank()) {
                            onSummarizePageInChat(res.title, res.finalUrl, res.readableText)
                        } else {
                            scope.launch {
                                proxyLoading = true
                                val fetched = WebFetchHelper.fetchPage(currentUrl, latestConfig)
                                proxyLoading = false
                                proxyResult = fetched
                                if (fetched.ok) {
                                    onSummarizePageInChat(fetched.title, fetched.finalUrl, fetched.readableText)
                                } else {
                                    onShowToast(fetched.errorMessage ?: "未能提取网页正文")
                                }
                            }
                        }
                    } else if (activeMode == InAppBrowserMode.HK_VISUAL_WEB && proxyResult?.ok == true && proxyResult?.readableText?.isNotBlank() == true) {
                        val res = proxyResult!!
                        onSummarizePageInChat(res.title, res.finalUrl, res.readableText)
                    } else {
                        val wv = webViewRef.value
                        if (wv == null) {
                            onShowToast("页面尚未加载完成")
                            return@ExtendedFloatingActionButton
                        }
                        wv.evaluateJavascript(
                            "(function(){return (document.body && document.body.innerText) ? document.body.innerText.slice(0,16000) : '';})()"
                        ) { raw ->
                            val decoded = runCatching {
                                if (raw.isNullOrBlank() || raw == "null") ""
                                else JSONTokener(raw).nextValue()?.toString().orEmpty()
                            }.getOrDefault("")
                            if (decoded.trim().length < 20) {
                                onShowToast("当前页面正文较少，可切换「香港节点读取」或等加载完成再总结")
                            } else {
                                onSummarizePageInChat(currentTitle, currentUrl, decoded.trim())
                            }
                        }
                    }
                },
                icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                text = { Text("让 AI 总结此页") },
                modifier = Modifier
                    .navigationBarsPadding()
                    .testTag("browser_summarize_fab")
            )
        }
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Address Bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("browser_close_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭浏览器")
                        }
                        OutlinedTextField(
                            value = addressText,
                            onValueChange = { addressText = it },
                            placeholder = { Text("输入网址或搜索关键词...", fontSize = 13.sp) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { navigateToInput(addressText) }
                            ),
                            trailingIcon = {
                                IconButton(
                                    onClick = { navigateToInput(addressText) },
                                    modifier = Modifier.testTag("browser_go_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "打开或刷新",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_address_input")
                        )
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("browser_settings_button")
                        ) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "香港代理设置",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = activeMode == InAppBrowserMode.DIRECT_WEB,
                            onClick = {
                                activeMode = InAppBrowserMode.DIRECT_WEB
                                spaFallbackReason = null
                                webViewRef.value?.loadUrl(WebFetchHelper.normalizeInputToUrl(currentUrl))
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text("直连浏览", fontSize = 12.sp) },
                            modifier = Modifier.testTag("browser_mode_direct_chip")
                        )
                        if (fetchConfig.mode != BrowserProxyMode.DIRECT) {
                            FilterChip(
                                selected = activeMode == InAppBrowserMode.HK_VISUAL_WEB,
                                onClick = {
                                    activeMode = InAppBrowserMode.HK_VISUAL_WEB
                                    loadVisualViaHk(currentUrl, pushHistory = true)
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text("香港网页浏览", fontSize = 12.sp) },
                                modifier = Modifier.testTag("browser_mode_hk_visual_chip")
                            )
                        }
                        FilterChip(
                            selected = activeMode == InAppBrowserMode.READER_TEXT,
                            onClick = {
                                activeMode = InAppBrowserMode.READER_TEXT
                                spaFallbackReason = null
                                loadReaderViaProxy(currentUrl)
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text("纯文本阅读", fontSize = 12.sp) },
                            modifier = Modifier.testTag("browser_mode_proxy_chip")
                        )
                        IconButton(
                            onClick = { goBackInBrowser() },
                            enabled = effectiveCanGoBack
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "后退", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { goForwardInBrowser() },
                            enabled = effectiveCanGoForward
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "前进", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { navigateToInput(fetchConfig.homeUrl) }
                        ) {
                            Icon(Icons.Rounded.Home, contentDescription = "首页", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                if (WebFetchHelper.isSafeHttpUrl(currentUrl)) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                                    }.onFailure { onShowToast("未找到系统浏览器") }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = "用外部浏览器打开", modifier = Modifier.size(18.dp))
                        }
                    }

                    AnimatedVisibility(visible = (isLoading || proxyLoading) && activeMode != InAppBrowserMode.READER_TEXT) {
                        LinearProgressIndicator(
                            progress = { if (proxyLoading) 0.45f else (loadProgress / 100f).coerceIn(0.05f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                        )
                    }
                }
            }

            // Main Content Area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (activeMode == InAppBrowserMode.READER_TEXT) {
                    ProxyReaderContent(
                        config = fetchConfig,
                        isLoading = proxyLoading,
                        result = proxyResult,
                        onOpenSettings = onOpenSettings,
                        onRetry = { loadReaderViaProxy(currentUrl) }
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        AnimatedVisibility(
                            visible = activeMode == InAppBrowserMode.HK_VISUAL_WEB && !spaFallbackReason.isNullOrBlank()
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("spa_fallback_banner")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "动态站点兼容提示",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    Text(
                                        text = spaFallbackReason.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                activeMode = InAppBrowserMode.DIRECT_WEB
                                                spaFallbackReason = null
                                                webViewRef.value?.loadUrl(WebFetchHelper.normalizeInputToUrl(currentUrl))
                                            },
                                            modifier = Modifier.testTag("spa_switch_direct_btn")
                                        ) {
                                            Text("直连/VPN打开", fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                if (WebFetchHelper.isSafeHttpUrl(currentUrl)) {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                                                    }.onFailure { onShowToast("未找到系统浏览器") }
                                                }
                                            },
                                            modifier = Modifier.testTag("spa_open_external_btn")
                                        ) {
                                            Text("外部浏览器", fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                activeMode = InAppBrowserMode.READER_TEXT
                                                spaFallbackReason = null
                                                loadReaderViaProxy(currentUrl)
                                            },
                                            modifier = Modifier.testTag("spa_switch_reader_btn")
                                        ) {
                                            Text("纯文本抓取", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }

                        AndroidView(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        userAgentString = WebFetchHelper.MOBILE_CHROME_UA
                                        loadWithOverviewMode = true
                                        useWideViewPort = true
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        val scheme = uri.scheme?.lowercase().orEmpty()
                                        if (scheme != "http" && scheme != "https") {
                                            return true // strictly block non-HTTP schemes
                                        }
                                        if (latestMode == InAppBrowserMode.HK_VISUAL_WEB) {
                                            loadVisualViaHk(uri.toString(), pushHistory = true)
                                            return true
                                        }
                                        return false // keep inside hardened direct WebView
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        if (latestMode != InAppBrowserMode.HK_VISUAL_WEB) return null
                                        if (latestConfig.mode == BrowserProxyMode.DIRECT) return null
                                        val req = request ?: return null
                                        if (req.method.uppercase() != "GET") return null
                                        val urlStr = req.url?.toString().orEmpty()
                                        if (!WebFetchHelper.isSafeHttpUrl(urlStr)) return null
                                        val accept = req.requestHeaders?.get("Accept") ?: "*/*"
                                        val raw = WebFetchHelper.fetchRawResource(
                                            targetUrl = urlStr,
                                            config = latestConfig,
                                            acceptHeader = accept
                                        ) ?: return null
                                        return WebResourceResponse(
                                            raw.mimeType,
                                            raw.charset,
                                            raw.statusCode,
                                            if (raw.statusCode in 200..299) "OK" else "Error",
                                            mapOf("Access-Control-Allow-Origin" to "*"),
                                            ByteArrayInputStream(raw.bytes)
                                        )
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        isLoading = true
                                        if (!url.isNullOrBlank() && url != "about:blank" && !url.startsWith("data:")) {
                                            currentUrl = url
                                            addressText = url
                                        }
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoading = false
                                        loadProgress = 100
                                        if (!url.isNullOrBlank() && url != "about:blank" && !url.startsWith("data:")) {
                                            currentUrl = url
                                            addressText = url
                                        }
                                        currentTitle = view?.title?.takeIf { it.isNotBlank() } ?: currentUrl
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        if (latestMode != InAppBrowserMode.HK_VISUAL_WEB || !proxyLoading) {
                                            loadProgress = newProgress
                                        }
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        if (!title.isNullOrBlank()) currentTitle = title
                                    }
                                }
                                webViewRef.value = this
                                    if (latestMode == InAppBrowserMode.HK_VISUAL_WEB && latestConfig.mode != BrowserProxyMode.DIRECT) {
                                        loadVisualViaHk(startUrl, pushHistory = true)
                                    } else {
                                        loadUrl(startUrl)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyReaderContent(
    config: WebFetchConfig,
    isLoading: Boolean,
    result: WebFetchResult?,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .padding(bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "当前通道：${config.mode.label}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = when (config.mode) {
                        BrowserProxyMode.DIRECT ->
                            "如需通过你的香港服务器访问外网，请点右上角设置选择「HTTP/SOCKS 代理」或「香港服务器网页网关」。"
                        BrowserProxyMode.HTTP_PROXY ->
                            "正通过 ${config.proxyHost}:${config.proxyPort} 抓取网页正文（完整交互浏览请配合系统 VPN 使用）。"
                        BrowserProxyMode.REMOTE_GATEWAY ->
                            "正通过香港服务器网关代抓外网网页并提取正文，免手机端挂 VPN。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "正在通过 ${config.mode.label} 获取网页…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            result == null -> {
                Text(
                    text = "点击顶部刷新按钮即可通过当前通道抓取网页内容。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            !result.ok -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "网页抓取失败",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = result.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRetry) { Text("重试") }
                            Button(onClick = onOpenSettings) { Text("检查代理配置") }
                        }
                    }
                }
            }
            else -> {
                Text(
                    text = result.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${result.viaLabel} · ${result.finalUrl}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = result.readableText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
        }
    }
}
