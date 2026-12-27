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
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.material3.TextButton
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
import com.example.speech.GeminiSttCandidate
import com.example.speech.SherpaDownloadSource
import com.example.speech.SherpaModelCatalog
import com.example.speech.SherpaModelUiState
import com.example.speech.SttMode
import com.example.speech.SttQuotaTracker
import com.example.speech.SttRuntimeStatus
import com.example.speech.VoiceLanguageMode
import com.example.ui.theme.JetBrainsMono

@Composable
fun SttSettingsCard(
    preferences: AppPreferences,
    sherpaState: SherpaModelUiState,
    sttRuntimeStatus: SttRuntimeStatus,
    sttCandidates: List<GeminiSttCandidate>,
    quotaTracker: SttQuotaTracker,
    onSttModeChange: (SttMode) -> Unit,
    onSttLanguageChange: (VoiceLanguageMode) -> Unit,
    onPreferredSttProviderChange: (String) -> Unit,
    onResetSttQuotas: () -> Unit,
    onSherpaDownloadConfigChange: (SherpaDownloadSource, String) -> Unit,
    onDownloadOrUpdateSherpa: () -> Unit,
    onCheckSherpaUpdate: () -> Unit,
    onCancelSherpaDownload: () -> Unit,
    onDeleteSherpaModel: () -> Unit
) {
    var customUrlInput by remember(preferences.sherpaCustomUrl) {
        mutableStateOf(preferences.sherpaCustomUrl)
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
                    text = "语音识别与开源离线包 (STT)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "支持 Gemini 代理多节点免费额度自动轮转，所有云端代理耗尽后自动切换本机开源 Sherpa-ONNX (SenseVoice)，也可随时手动指定引擎。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Manual STT Mode Selector
            Text(
                text = "识别模式（支持随时手动切换）",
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

            // Gemini Proxy Quota Cascade Status & Manual Preferred Proxy
            AnimatedVisibility(
                visible = preferences.sttMode == SttMode.AUTO_CASCADE ||
                    preferences.sttMode == SttMode.GEMINI_PROXY_ONLY
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Gemini 代理节点轮转链 (${sttCandidates.size} 个)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (sttRuntimeStatus.isPinnedLocal ||
                            sttRuntimeStatus.coolingProvidersCount > 0 ||
                            sttQuotaHasCooldown(sttCandidates, quotaTracker)
                        ) {
                            TextButton(onClick = onResetSttQuotas) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (sttRuntimeStatus.isPinnedLocal) "恢复云端检测" else "重置冷却")
                            }
                        }
                    }

                    if (sttRuntimeStatus.isPinnedLocal && sttRuntimeStatus.pinnedReason.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = sttRuntimeStatus.pinnedReason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (sttCandidates.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "暂未检测到 Gemini 代理节点；在「智能接力」模式下将直接调用本地可用语音。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = preferences.preferredSttProviderId.isBlank(),
                                onClick = { onPreferredSttProviderChange("") },
                                label = { Text("自动优选顺序") }
                            )
                            sttCandidates.forEach { c ->
                                val slot = quotaTracker.getSlotStatus(c.providerId)
                                val isCooling = quotaTracker.isCoolingDown(c.providerId)
                                val tag = when {
                                    !isCooling -> c.providerName
                                    slot?.state == com.example.speech.SttProxyHealthState.UNAVAILABLE -> "${c.providerName} (不可用已跳过)"
                                    else -> "${c.providerName} (额度冷却)"
                                }
                                FilterChip(
                                    selected = preferences.preferredSttProviderId == c.providerId,
                                    onClick = { onPreferredSttProviderChange(c.providerId) },
                                    label = { Text(tag) }
                                )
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
                                        text = "最近识别命中：${sttRuntimeStatus.lastResultSource}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (sttRuntimeStatus.lastDiagnostic.isNotBlank()) {
                                    Text(
                                        text = "节点回退记录：${sttRuntimeStatus.lastDiagnostic}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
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

private fun sttQuotaHasCooldown(
    candidates: List<GeminiSttCandidate>,
    tracker: SttQuotaTracker
): Boolean = candidates.any { tracker.isCoolingDown(it.providerId) }
