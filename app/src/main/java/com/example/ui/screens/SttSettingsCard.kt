package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AppPreferences
import com.example.data.model.formatFileSize
import com.example.speech.SherpaDownloadSource
import com.example.speech.SherpaModelCatalog
import com.example.speech.SherpaModelUiState
import com.example.speech.SttMode
import com.example.speech.SttRuntimeStatus
import com.example.speech.VoiceLanguageMode
import com.example.ui.theme.JetBrainsMono

@Composable
fun SttSettingsCard(
    preferences: AppPreferences,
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
    onSaveCustomHotwords: (String) -> Unit = {}
) {
    var customUrlInput by remember(preferences.sherpaCustomUrl) {
        mutableStateOf(preferences.sherpaCustomUrl)
    }
    var customHotwordsInput by remember(preferences.customSttHotwords) {
        mutableStateOf(preferences.customSttHotwords)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.testTag("stt_settings_card")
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
                    Icons.Rounded.Mic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "本地语音识别与离线包 (STT)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "已移除不稳定的云端代理语音转写，仅保留响应最快、零限额的「本地开源 Sherpa-ONNX (SenseVoice)」与「本机系统语音」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Local Dual-Engine Mode Selector
            Text(
                text = "识别引擎",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SttMode.entries.forEach { mode ->
                    FilterChip(
                        selected = preferences.sttMode == mode,
                        onClick = { onSttModeChange(mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier.testTag("stt_mode_${mode.name.lowercase()}")
                    )
                }
            }
            Text(
                text = preferences.sttMode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )

            // Recognition Language
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "语种：",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                VoiceLanguageMode.entries.forEach { lang ->
                    FilterChip(
                        selected = preferences.sttLanguageMode == lang,
                        onClick = { onSttLanguageChange(lang) },
                        label = { Text(lang.label) }
                    )
                }
            }

            // Max Single Dictation Duration Selector
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "单次最长录音：",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    listOf(60 to "1 分钟 (60秒)", 120 to "2 分钟 (120秒)").forEach { (sec, label) ->
                        FilterChip(
                            selected = preferences.sttMaxDurationSeconds == sec,
                            onClick = { onSttMaxDurationChange(sec) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("stt_max_duration_$sec")
                        )
                    }
                }
                Text(
                    text = "接近上限的最后 10 秒会自动发出「滴、滴、滴」倒计时提醒，说完停顿约 5 秒或点停止即可转写。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Custom Voice Hotwords Dictionary
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "自定义语音热词表（纠偏英文与专有名词）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = customHotwordsInput,
                    onValueChange = { customHotwordsInput = it },
                    label = { Text("每行一个词或「标准词=常见误听词」") },
                    placeholder = { Text("Gemini=杰米,杰米奶\nICE=艾丝,爱丝\nTailscale") },
                    minLines = 2,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_hotwords_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "实时生效，支持中英文别名（逗号分隔），最多 120 条。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { onSaveCustomHotwords(customHotwordsInput) },
                        modifier = Modifier.testTag("save_custom_hotwords_button")
                    ) {
                        Text("保存热词")
                    }
                }
            }

            if (sttRuntimeStatus.lastResultSource.isNotBlank() || sttRuntimeStatus.lastDiagnostic.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (sttRuntimeStatus.lastResultSource.isNotBlank()) {
                            Text(
                                text = "最近识别引擎：${sttRuntimeStatus.lastResultSource}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (sttRuntimeStatus.lastDiagnostic.isNotBlank()) {
                            Text(
                                text = "最近提示：${sttRuntimeStatus.lastDiagnostic}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Local Sherpa-ONNX Offline Model Pack Manager
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (sherpaState.isInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.CloudDone,
                    contentDescription = null,
                    tint = if (sherpaState.isInstalled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "本地开源 Sherpa-ONNX (${SherpaModelCatalog.DISPLAY_NAME})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (sherpaState.isInstalled) {
                            "已安装 v${sherpaState.installedVersion} · ${formatFileSize(sherpaState.modelSizeBytes)}"
                        } else {
                            SherpaModelCatalog.SIZE_HINT
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sherpaState.statusText.isNotBlank()) {
                Text(
                    text = sherpaState.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (sherpaState.errorMessage != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }

            if (sherpaState.isDownloading) {
                LinearProgressIndicator(
                    progress = { sherpaState.progress.coerceIn(0.02f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Text(
                text = "离线包下载/更新通道（支持国内直连与自定义地址）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SherpaDownloadSource.entries.forEach { src ->
                    FilterChip(
                        selected = preferences.sherpaDownloadSource == src,
                        onClick = { onSherpaDownloadConfigChange(src, customUrlInput) },
                        label = { Text(src.label) }
                    )
                }
            }
            Text(
                text = preferences.sherpaDownloadSource.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = preferences.sherpaDownloadSource == SherpaDownloadSource.CUSTOM_URL) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = customUrlInput,
                        onValueChange = {
                            customUrlInput = it
                            onSherpaDownloadConfigChange(SherpaDownloadSource.CUSTOM_URL, it)
                        },
                        label = { Text("自定义离线包直连地址 (.tar.bz2 或含 model.int8.onnx 的目录)") },
                        placeholder = { Text(SherpaDownloadSource.CUSTOM_URL.urlHint) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (sherpaState.isDownloading) {
                    OutlinedButton(
                        onClick = onCancelSherpaDownload,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("取消下载")
                    }
                } else {
                    Button(
                        onClick = onDownloadOrUpdateSherpa,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_sherpa_button")
                    ) {
                        Icon(
                            imageVector = if (sherpaState.isInstalled) Icons.Rounded.Update else Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            when {
                                !sherpaState.isInstalled -> "下载离线模型包"
                                sherpaState.hasUpdate -> "更新到新版"
                                else -> "重下 / 修复包"
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = onCheckSherpaUpdate,
                        enabled = !sherpaState.isCheckingUpdate,
                        modifier = Modifier.testTag("check_sherpa_update_button")
                    ) {
                        Text(if (sherpaState.isCheckingUpdate) "检测中..." else "检查更新")
                    }
                    if (sherpaState.isInstalled) {
                        OutlinedButton(
                            onClick = onDeleteSherpaModel,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.testTag("delete_sherpa_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除离线包",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
