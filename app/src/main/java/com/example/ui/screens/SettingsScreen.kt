package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.AppPreferences
import com.example.speech.SherpaDownloadSource
import com.example.speech.SherpaModelUiState
import com.example.speech.SttMode
import com.example.speech.SttRuntimeStatus
import com.example.speech.VoiceLanguageMode
import com.example.tts.GeminiTtsVoices
import com.example.tts.TtsEngineType
import com.example.tts.TtsPresets
import com.example.tts.TtsToneStyle
import com.example.tts.TtsUiState
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.ThemeMode
import com.example.browser.BrowserProxyMode
import com.example.memory.MemoryCategory
import com.example.memory.MemoryEntry
import com.example.ui.components.MemoryVaultSheet
import com.example.update.AppUpdateUiState
import com.example.update.AppUpdater

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    ttsState: TtsUiState,
    hasActiveProviderKey: Boolean,
    geminiProxySummary: String?,
    conversationCount: Int,
    videoCount: Int,
    onBack: () -> Unit,
    onThemeChange: (ThemeMode) -> Unit,
    onStreamingChange: (Boolean) -> Unit,
    onShowReasoningChange: (Boolean) -> Unit,
    onSaveSystemPrompt: (String) -> Unit,
    onTtsEngineChange: (TtsEngineType) -> Unit,
    onTtsAutoReadChange: (Boolean) -> Unit,
    onTtsSkipCodeChange: (Boolean) -> Unit,
    onTtsRateChange: (Float) -> Unit,
    onTtsPitchChange: (Float) -> Unit,
    onTtsSystemVoiceChange: (String) -> Unit,
    onTtsGeminiVoiceChange: (String) -> Unit,
    onTtsToneStyleChange: (String) -> Unit,
    onSaveTtsApiConfig: (baseUrl: String, model: String, voice: String, newKey: String) -> Unit,
    onReuseActiveKeyForTts: () -> Unit,
    onPreviewVoice: () -> Unit,
    onRetryVoiceAfterResetCooldown: () -> Unit,
    onStopVoice: () -> Unit,
    sherpaState: SherpaModelUiState,
    sttRuntimeStatus: SttRuntimeStatus,
    onSttModeChange: (SttMode) -> Unit,
    onSttLanguageChange: (VoiceLanguageMode) -> Unit,
    onSttMaxDurationChange: (Int) -> Unit = {},
    onSherpaDownloadConfigChange: (SherpaDownloadSource, String) -> Unit,
    onDownloadOrUpdateSherpa: () -> Unit,
    onCheckSherpaUpdate: () -> Unit,
    onCancelSherpaDownload: () -> Unit,
    onDeleteSherpaModel: () -> Unit,
    appUpdateState: AppUpdateUiState,
    onSaveAppUpdateConfig: (url: String, autoCheck: Boolean) -> Unit,
    onCheckAppUpdate: (url: String) -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    browserHasProxyPassword: Boolean = false,
    browserHasGatewayToken: Boolean = false,
    browserTesting: Boolean = false,
    browserTestMessage: String = "",
    onSaveBrowserProxyConfig: (
        mode: BrowserProxyMode,
        proxyHost: String,
        proxyPortText: String,
        proxyIsSocks: Boolean,
        proxyUsername: String,
        newProxyPassword: String,
        gatewayUrl: String,
        newGatewayToken: String,
        homeUrl: String
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onTestBrowserProxy: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onAutoWebSearchChange: (Boolean) -> Unit = {},
    onSaveCustomHotwords: (String) -> Unit = {},
    longTermMemories: List<MemoryEntry> = emptyList(),
    onMemoryAutoLearnChange: (Boolean) -> Unit = {},
    onAddManualMemory: (content: String, category: MemoryCategory) -> Unit = { _, _ -> },
    onToggleMemoryLock: (id: String, locked: Boolean) -> Unit = { _, _ -> },
    onDeleteUnlockedMemory: (id: String) -> Unit = {},
    onClearAllMemoriesConfirmed: () -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onClearAllHistory: () -> Unit
) {
    BackHandler(onBack = onBack)

    var systemPrompt by remember(preferences.globalSystemPrompt) {
        mutableStateOf(preferences.globalSystemPrompt)
    }
    var ttsBaseUrl by remember(preferences.ttsApiBaseUrl) { mutableStateOf(preferences.ttsApiBaseUrl) }
    var ttsModel by remember(preferences.ttsApiModel) { mutableStateOf(preferences.ttsApiModel) }
    var ttsVoice by remember(preferences.ttsApiVoice) { mutableStateOf(preferences.ttsApiVoice) }
    var ttsApiKey by remember { mutableStateOf("") }
    var showTtsKey by remember { mutableStateOf(false) }
    var updateUrlInput by remember(preferences.appUpdateUrl) { mutableStateOf(preferences.appUpdateUrl) }
    var showUpdateGuide by remember { mutableStateOf(false) }
    var showMemorySheet by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.desc_back)
                        )
                    }
                },
                title = { Text("偏好设置") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            overscrollEffect = null,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "外观主题",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = preferences.themeMode == mode,
                                    onClick = { onThemeChange(mode) },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                    }
                }
            }

            // Natural Voice Readout (TTS) Card
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.testTag("tts_settings_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "自然语音播报 (TTS)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    if (ttsState.isSpeaking || ttsState.isSynthesizing) onStopVoice()
                                    else onPreviewVoice()
                                },
                                modifier = Modifier.testTag("tts_preview_button")
                            ) {
                                Icon(
                                    imageVector = if (ttsState.isSpeaking || ttsState.isSynthesizing)
                                        Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (ttsState.isSpeaking) "停止" else "试听")
                            }
                        }

                        Text(
                            text = "本机离线语音容易僵硬。想获得最接近真人的呼吸感与情感语气，推荐选择「Gemini 真人语音」（直接复用你已配置的 Gemini Key），或「开源神经语音」（如自建 Kokoro、Fish Speech、ChatTTS 或 OpenAI TTS）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TtsEngineType.entries.forEach { engine ->
                                FilterChip(
                                    selected = preferences.ttsEngine == engine,
                                    onClick = { onTtsEngineChange(engine) },
                                    label = { Text(engine.displayName) }
                                )
                            }
                        }

                        if (ttsState.currentStatusText.isNotBlank()) {
                            Text(
                                text = ttsState.currentStatusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (preferences.ttsEngine == TtsEngineType.OPENAI_COMPATIBLE) {
                            Text(
                                text = "语气风格（仅 gpt-4o-mini-tts 独立指令字段生效）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TtsToneStyle.entries.forEach { style ->
                                    FilterChip(
                                        selected = preferences.ttsToneStyle == style.id,
                                        onClick = { onTtsToneStyleChange(style.id) },
                                        label = { Text(style.label) }
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(visible = preferences.ttsEngine == TtsEngineType.GEMINI_TTS) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (geminiProxySummary != null) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = if (geminiProxySummary != null) {
                                                "已自动跟随「接口管理」：$geminiProxySummary · 代理地址变更时自动同步；若当前代理不支持语音将自动回退本机自然语音。"
                                            } else {
                                                "暂未在「接口管理」发现含 Gemini 模型或自定义中转代理：请先添加接口并拉取模型；当前试听/朗读将自动回退本机自然语音。"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (geminiProxySummary != null) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            },
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }
                                }
                                if (ttsState.lastDiagnostic.isNotBlank()) {
                                    val clipboard = LocalClipboardManager.current
                                    var diagCopied by remember(ttsState.lastDiagnostic) { mutableStateOf(false) }
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SelectionContainer {
                                                Text(
                                                    text = "最近一次代理诊断：${ttsState.lastDiagnostic}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                            val isQuotaError = ttsState.lastDiagnostic.contains("429") ||
                                                ttsState.lastDiagnostic.contains("quota", ignoreCase = true)
                                            SelectionContainer {
                                                Text(
                                                    text = if (isQuotaError) {
                                                        "原因说明：这不是网络或代理故障！Google 对 preview-tts 语音模型的免费调用额度（RPM/RPD）与普通对话模型分开计算，额度用完后会报 HTTP 429，但对话仍可正常使用。App 已缩短冷却时间（约 45 秒自动恢复）并在失败时秒切本机语音；如需稳定不限流，可改用「开源神经语音」或「本机系统语音」。"
                                                    } else {
                                                        "原因说明：若中转服务仅按 OpenAI 文字协议转发 /v1/chat/completions（未透传原生 /v1beta/...:generateContent 或未放行 tts 模型），云端语音会返回失败。可开启代理原生 /v1beta 透传，或切到「开源神经语音」/「本机系统语音」。"
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = {
                                                        clipboard.setText(AnnotatedString(ttsState.lastDiagnostic))
                                                        diagCopied = true
                                                    },
                                                    modifier = Modifier.testTag("copy_tts_diagnostic_button")
                                                ) {
                                                    Icon(
                                                        imageVector = if (diagCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(if (diagCopied) "已复制" else "复制报错", maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = onRetryVoiceAfterResetCooldown,
                                                    modifier = Modifier.testTag("retry_tts_button")
                                                ) {
                                                    Text("立即重试", maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = { onTtsEngineChange(TtsEngineType.OPENAI_COMPATIBLE) }
                                                ) {
                                                    Text("改用开源语音", maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = "选择真人音色",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    GeminiTtsVoices.ALL.forEach { v ->
                                        FilterChip(
                                            selected = preferences.ttsGeminiVoice == v.id,
                                            onClick = { onTtsGeminiVoiceChange(v.id) },
                                            label = { Text(v.label) }
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("自动朗读 AI 新回复", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "回复完成后自动净化文本并流畅播报",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.ttsAutoRead,
                                onCheckedChange = onTtsAutoReadChange
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("跳过代码块内容", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "遇到代码仅提示“请在屏幕查看”，不念括号和符号",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.ttsSkipCode,
                                onCheckedChange = onTtsSkipCodeChange
                            )
                        }

                        Text(
                            text = "语速：${String.format("%.2f", preferences.ttsSpeechRate)}x",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = preferences.ttsSpeechRate,
                            onValueChange = onTtsRateChange,
                            valueRange = 0.7f..1.5f
                        )

                        AnimatedVisibility(visible = preferences.ttsEngine == TtsEngineType.ANDROID_ENHANCED) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "音调：${String.format("%.2f", preferences.ttsPitch)}x",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Slider(
                                    value = preferences.ttsPitch,
                                    onValueChange = onTtsPitchChange,
                                    valueRange = 0.8f..1.2f
                                )
                                if (ttsState.availableVoices.isNotEmpty()) {
                                    Text(
                                        text = "选择本机人声音色（已优先排布自然音色）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        FilterChip(
                                            selected = preferences.ttsSystemVoiceName.isBlank(),
                                            onClick = { onTtsSystemVoiceChange("") },
                                            label = { Text("自动优选") }
                                        )
                                        ttsState.availableVoices.forEach { voice ->
                                            FilterChip(
                                                selected = preferences.ttsSystemVoiceName == voice.name,
                                                onClick = { onTtsSystemVoiceChange(voice.name) },
                                                label = { Text(voice.label) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = preferences.ttsEngine == TtsEngineType.OPENAI_COMPATIBLE) {
                            val matchedPreset = remember(ttsBaseUrl, ttsModel) {
                                TtsPresets.findMatchingPreset(ttsBaseUrl, ttsModel)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text(
                                    text = "开源神经语音预设（兼容 /v1/audio/speech）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TtsPresets.ALL.forEach { preset ->
                                        FilterChip(
                                            selected = ttsModel == preset.model && ttsBaseUrl == preset.baseUrl,
                                            onClick = {
                                                ttsBaseUrl = preset.baseUrl
                                                ttsModel = preset.model
                                                ttsVoice = preset.voice
                                            },
                                            label = { Text(preset.name) }
                                        )
                                    }
                                }
                                if (matchedPreset != null) {
                                    Text(
                                        text = matchedPreset.hint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (matchedPreset.voiceOptions.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            matchedPreset.voiceOptions.forEach { vo ->
                                                FilterChip(
                                                    selected = ttsVoice == vo.id,
                                                    onClick = { ttsVoice = vo.id },
                                                    label = { Text(vo.label) }
                                                )
                                            }
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = ttsBaseUrl,
                                    onValueChange = { ttsBaseUrl = it },
                                    label = { Text("语音接口地址 (Base URL)") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = ttsModel,
                                    onValueChange = { ttsModel = it },
                                    label = { Text("语音模型 ID") },
                                    placeholder = { Text("FunAudioLLM/CosyVoice2-0.5B / kokoro / gpt-4o-mini-tts") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = ttsVoice,
                                    onValueChange = { ttsVoice = it },
                                    label = { Text("音色名称 (Voice)") },
                                    placeholder = { Text("zf_xiaobei / anna / coral") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = ttsApiKey,
                                    onValueChange = { ttsApiKey = it },
                                    label = {
                                        Text(
                                            if (preferences.ttsApiKeyHint.isNotBlank())
                                                "语音 API Key（已保存：${preferences.ttsApiKeyHint}）"
                                            else "语音 API Key（局域网自建开源可留空）"
                                        )
                                    },
                                    singleLine = true,
                                    visualTransformation = if (showTtsKey) VisualTransformation.None
                                    else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showTtsKey = !showTtsKey }) {
                                            Icon(
                                                imageVector = if (showTtsKey) Icons.Rounded.VisibilityOff
                                                else Icons.Rounded.Visibility,
                                                contentDescription = stringResource(R.string.desc_toggle_key_visibility)
                                            )
                                        }
                                    },
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (hasActiveProviderKey) {
                                        OutlinedButton(
                                            onClick = onReuseActiveKeyForTts,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("复用当前 Key")
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            onSaveTtsApiConfig(ttsBaseUrl, ttsModel, ttsVoice, ttsApiKey)
                                            ttsApiKey = ""
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("保存语音接口")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Speech-to-Text (STT) & Local Sherpa-ONNX Card
            item {
                SttSettingsCard(
                    preferences = preferences,
                    sherpaState = sherpaState,
                    sttRuntimeStatus = sttRuntimeStatus,
                    onSttModeChange = onSttModeChange,
                    onSttLanguageChange = onSttLanguageChange,
                    onSttMaxDurationChange = onSttMaxDurationChange,
                    onSherpaDownloadConfigChange = onSherpaDownloadConfigChange,
                    onDownloadOrUpdateSherpa = onDownloadOrUpdateSherpa,
                    onCheckSherpaUpdate = onCheckSherpaUpdate,
                    onCancelSherpaDownload = onCancelSherpaDownload,
                    onDeleteSherpaModel = onDeleteSherpaModel,
                    onSaveCustomHotwords = onSaveCustomHotwords
                )
            }

            // Built-in Browser & Hong Kong Server Proxy Card
            item {
                BrowserProxySettingsCard(
                    preferences = preferences,
                    hasProxyPassword = browserHasProxyPassword,
                    hasGatewayToken = browserHasGatewayToken,
                    isTesting = browserTesting,
                    testMessage = browserTestMessage,
                    onSave = onSaveBrowserProxyConfig,
                    onTestConnection = onTestBrowserProxy,
                    onOpenBrowser = onOpenBrowser,
                    onAutoWebSearchChange = onAutoWebSearchChange
                )
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "对话与渲染",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("流式输出 (SSE)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "逐字实时显示 AI 回复，关闭后等待完整结果",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.streamingEnabled,
                                onCheckedChange = onStreamingChange
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("显示思考过程折叠块", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "适配 DeepSeek R1、Gemini Thinking 等推理模型",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.showReasoning,
                                onCheckedChange = onShowReasoningChange
                            )
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "全局系统提示词 (System Prompt)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedTextField(
                            value = systemPrompt,
                            onValueChange = { systemPrompt = it },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onSaveSystemPrompt(systemPrompt) },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("保存")
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("软件更新", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(
                                text = "当前 v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("启动时自动检测更新", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "每 12 小时静默检测一次，有新版本会提醒你一键更新",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferences.autoCheckAppUpdate,
                                onCheckedChange = { checked ->
                                    onSaveAppUpdateConfig(updateUrlInput, checked)
                                },
                                modifier = Modifier.testTag("auto_update_switch")
                            )
                        }

                        OutlinedTextField(
                            value = updateUrlInput,
                            onValueChange = { updateUrlInput = it },
                            label = { Text("更新源地址（支持 GitHub 仓库或自定义 URL）") },
                            placeholder = { Text(AppUpdater.DEFAULT_UPDATE_URL) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_url_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onSaveAppUpdateConfig(updateUrlInput, preferences.autoCheckAppUpdate) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("保存地址")
                            }
                            Button(
                                onClick = { onCheckAppUpdate(updateUrlInput) },
                                enabled = !appUpdateState.isChecking && !appUpdateState.isDownloading,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("check_update_button")
                            ) {
                                if (appUpdateState.isChecking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(if (appUpdateState.isChecking) "检测中…" else "检查更新")
                            }
                        }

                        if (appUpdateState.isDownloading) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (appUpdateState.totalBytes > 0L) {
                                    LinearProgressIndicator(
                                        progress = { appUpdateState.downloadProgress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                                val mbDone = appUpdateState.downloadedBytes / (1024f * 1024f)
                                val mbTotal = appUpdateState.totalBytes / (1024f * 1024f)
                                Text(
                                    text = if (appUpdateState.totalBytes > 0L) {
                                        String.format("正在下载更新包：%.1f / %.1f MB (%d%%)", mbDone, mbTotal, (appUpdateState.downloadProgress * 100).toInt())
                                    } else {
                                        String.format("正在下载更新包：%.1f MB", mbDone)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        appUpdateState.availableUpdate?.let { rel ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "发现新版本 v${rel.versionName}（${rel.sourceKind.label}）",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    if (rel.changelog.isNotBlank()) {
                                        Text(
                                            text = rel.changelog.take(260),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                        )
                                    }
                                    Button(
                                        onClick = onDownloadAndInstallUpdate,
                                        enabled = !appUpdateState.isDownloading,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("install_update_button")
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            when {
                                                appUpdateState.isDownloading -> "下载中…"
                                                appUpdateState.downloadedApkPath != null -> "立即安装 v${rel.versionName}"
                                                else -> "一键下载并安装 v${rel.versionName}"
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (appUpdateState.statusMessage.isNotBlank() && appUpdateState.availableUpdate == null) {
                            Text(
                                text = appUpdateState.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        appUpdateState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        TextButton(
                            onClick = { showUpdateGuide = !showUpdateGuide },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text(if (showUpdateGuide) "收起配置说明" else "查看 GitHub / 自建服务器配置说明")
                        }
                        AnimatedVisibility(visible = showUpdateGuide) {
                            Text(
                                text = "• 推荐（零额外上传）：填 GitHub 仓库地址（如 用户名/仓库名 或 https://github.com/用户名/仓库名），推送到 GitHub 后发布 Release 并上传 APK 即可自动检测。\n" +
                                    "• 自建服务器兜底：默认检测 ${AppUpdater.DEFAULT_UPDATE_URL}version.json，包含字段 versionCode、versionName、apkUrl、changelog。\n" +
                                    "• 注意：新旧安装包需使用同一签名才能直接覆盖安装，保留全部数据。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Protected Permanent Memory Vault Card
            item {
                val lockedCount = remember(longTermMemories) { longTermMemories.count { it.locked } }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.testTag("memory_vault_settings_card")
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
                                Icons.Rounded.Psychology,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "长期记忆库（防误删）",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "${longTermMemories.size} 条已保护",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        Text(
                            text = "独立双备份存储，与聊天记录完全隔离。无论删除单个还是清空全部对话框，AI 依然记得你的称呼、习惯喜好、设备项目和近期聊过的事（当前 $lockedCount 条已锁定保护）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "自动学习并跨对话记住",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = preferences.memoryAutoLearnEnabled,
                                onCheckedChange = onMemoryAutoLearnChange,
                                modifier = Modifier.testTag("settings_memory_auto_learn_switch")
                            )
                        }
                        Button(
                            onClick = { showMemorySheet = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_memory_vault_button")
                        ) {
                            Icon(Icons.Rounded.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("查看与管理永久记忆")
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("本地数据与隐私", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "当前已保存 $conversationCount 个对话、$videoCount 条视频记录。所有聊天记录仅存储在您的设备本地 SQLite 中，API Key 经 Android Keystore 加密存储，直连您配置的接口地址。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        OutlinedButton(
                            onClick = { showClearDialog = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("清空全部对话与视频记录")
                        }
                    }
                }
            }
        }
    }

    if (showMemorySheet) {
        MemoryVaultSheet(
            memories = longTermMemories,
            autoLearnEnabled = preferences.memoryAutoLearnEnabled,
            onToggleAutoLearn = onMemoryAutoLearnChange,
            onAddMemory = onAddManualMemory,
            onToggleLock = onToggleMemoryLock,
            onDeleteUnlocked = onDeleteUnlockedMemory,
            onClearAllConfirmed = onClearAllMemoriesConfirmed,
            onShowHint = onShowToast,
            onDismiss = { showMemorySheet = false }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空本地记录") },
            text = { Text("此操作会删除所有历史对话与视频任务记录，但保留您的 API 接口与密钥配置，以及受保护的「长期记忆库」（AI 仍会记得您的习惯与聊过的事）。") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllHistory()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            }
        )
    }
}
