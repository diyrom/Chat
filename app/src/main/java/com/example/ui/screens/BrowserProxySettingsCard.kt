package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.browser.BrowserProxyMode
import com.example.data.local.AppPreferences
import com.example.ui.theme.JetBrainsMono

@Composable
fun BrowserProxySettingsCard(
    preferences: AppPreferences,
    hasProxyPassword: Boolean,
    hasGatewayToken: Boolean,
    isTesting: Boolean,
    testMessage: String,
    onSave: (
        mode: BrowserProxyMode,
        proxyHost: String,
        proxyPortText: String,
        proxyIsSocks: Boolean,
        proxyUsername: String,
        newProxyPassword: String,
        gatewayUrl: String,
        newGatewayToken: String,
        homeUrl: String
    ) -> Unit,
    onTestConnection: () -> Unit,
    onAutoWebSearchChange: (Boolean) -> Unit = {}
) {
    var mode by remember(preferences.browserProxyMode) { mutableStateOf(preferences.browserProxyMode) }
    var proxyHost by remember(preferences.browserProxyHost) { mutableStateOf(preferences.browserProxyHost) }
    var proxyPort by remember(preferences.browserProxyPort) { mutableStateOf(preferences.browserProxyPort.toString()) }
    var proxyIsSocks by remember(preferences.browserProxyIsSocks) { mutableStateOf(preferences.browserProxyIsSocks) }
    var proxyUser by remember(preferences.browserProxyUsername) { mutableStateOf(preferences.browserProxyUsername) }
    var proxyPass by remember { mutableStateOf("") }
    var showProxyPass by remember { mutableStateOf(false) }
    var gatewayUrl by remember(preferences.browserGatewayUrl) { mutableStateOf(preferences.browserGatewayUrl) }
    var gatewayToken by remember { mutableStateOf("") }
    var showGatewayToken by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.testTag("browser_proxy_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    Icons.Rounded.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "联网检索与香港服务器代理",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "已移除内置浏览器以节省内存。智能路由抓取国内内容时优先走手机本地网络，访问国际站点失败时自动回退此处配置的香港网关或代理（密码与令牌均经 Keystore 加密存储）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("聊天自动联网搜索", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "遇到最新消息、电影评分、价格、查一下或网页链接时自动检索并抓取摘要",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = preferences.autoWebSearchEnabled,
                    onCheckedChange = onAutoWebSearchChange,
                    modifier = Modifier.testTag("auto_web_search_switch")
                )
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BrowserProxyMode.entries.forEach { item ->
                    FilterChip(
                        selected = mode == item,
                        onClick = { mode = item },
                        label = { Text(item.label) },
                        modifier = Modifier.testTag("browser_proxy_mode_${item.name.lowercase()}")
                    )
                }
            }

            AnimatedVisibility(visible = mode == BrowserProxyMode.HTTP_PROXY) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = proxyHost,
                            onValueChange = { proxyHost = it },
                            label = { Text("香港服务器 IP / 域名") },
                            placeholder = { Text("hk.example.com") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = proxyPort,
                            onValueChange = { proxyPort = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("端口") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                            modifier = Modifier.width(96.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("使用 SOCKS5 协议（关闭则为 HTTP 代理）", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(checked = proxyIsSocks, onCheckedChange = { proxyIsSocks = it })
                    }
                    if (!proxyIsSocks) {
                        OutlinedTextField(
                            value = proxyUser,
                            onValueChange = { proxyUser = it },
                            label = { Text("代理用户名（可选）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = proxyPass,
                            onValueChange = { proxyPass = it },
                            label = {
                                Text(if (hasProxyPassword) "代理密码（已加密保存，留空保持不变）" else "代理密码（可选）")
                            },
                            singleLine = true,
                            visualTransformation = if (showProxyPass) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showProxyPass = !showProxyPass }) {
                                    Icon(
                                        imageVector = if (showProxyPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = stringResource(R.string.desc_toggle_key_visibility)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            AnimatedVisibility(visible = mode == BrowserProxyMode.REMOTE_GATEWAY) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = gatewayUrl,
                        onValueChange = { gatewayUrl = it },
                        label = { Text("香港服务器网页网关 URL") },
                        placeholder = { Text("https://hk.example.com/fetch") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = gatewayToken,
                        onValueChange = { gatewayToken = it },
                        label = {
                            Text(if (hasGatewayToken) "访问令牌 Bearer Token（已加密保存）" else "访问令牌 Bearer Token（可选）")
                        },
                        singleLine = true,
                        visualTransformation = if (showGatewayToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showGatewayToken = !showGatewayToken }) {
                                Icon(
                                    imageVector = if (showGatewayToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(R.string.desc_toggle_key_visibility)
                                )
                            }
                        },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (testMessage.isNotBlank()) {
                Text(
                    text = testMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (testMessage.startsWith("连通成功")) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onSave(
                            mode,
                            proxyHost,
                            proxyPort,
                            proxyIsSocks,
                            proxyUser,
                            proxyPass,
                            gatewayUrl,
                            gatewayToken,
                            preferences.browserHomeUrl
                        )
                        proxyPass = ""
                        gatewayToken = ""
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("保存配置")
                }
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !isTesting,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.WifiFind, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(if (isTesting) "测试中…" else "测试连通性")
                }
            }

            TextButton(
                onClick = { showGuide = !showGuide },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(if (showGuide) "收起香港网关说明" else "查看香港服务器网页网关说明")
            }
            AnimatedVisibility(visible = showGuide) {
                Text(
                    text = "• 网关模式最稳定：在你香港服务器上部署一个接受 GET ?url=<目标网址> 的 HTTPS 接口（验证 Authorization: Bearer Token，仅允许公网 http/https 目标地址），返回 HTML 或纯文本即可。\n" +
                        "• 网络智能调度：国内站与海报图优先走手机本地直连；直连失败的国际站点会自动回退香港网关/代理抓取摘要。对话中的外链卡片会直接调用系统浏览器打开，不额外占用 App 内存。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
