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
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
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
import com.example.tts.SherpaTtsDownloadSource
import com.example.tts.SherpaTtsModelCatalog
import com.example.tts.SherpaTtsUiState
import com.example.ui.theme.JetBrainsMono

@Composable
fun SherpaTtsSettingsCard(
    preferences: AppPreferences,
    sherpaTtsState: SherpaTtsUiState,
    onSpeakerChange: (Int) -> Unit,
    onDownloadConfigChange: (SherpaTtsDownloadSource, String) -> Unit,
    onDownloadOrUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit
) {
    var customUrlInput by remember(preferences.sherpaTtsCustomUrl) {
        mutableStateOf(preferences.sherpaTtsCustomUrl)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sherpa_tts_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (sherpaTtsState.isInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.CloudDone,
                    contentDescription = null,
                    tint = if (sherpaTtsState.isInstalled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sherpa-ONNX 离线神经语音 (${SherpaTtsModelCatalog.DISPLAY_NAME})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (sherpaTtsState.isInstalled) {
                            "已安装 ${sherpaTtsState.installedVersion} · ${formatFileSize(sherpaTtsState.modelSizeBytes)} · 支持云端 429 自动秒切"
                        } else {
                            SherpaTtsModelCatalog.SIZE_HINT
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sherpaTtsState.statusText.isNotBlank()) {
                Text(
                    text = sherpaTtsState.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (sherpaTtsState.errorMessage != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }

            if (sherpaTtsState.isDownloading) {
                LinearProgressIndicator(
                    progress = { sherpaTtsState.progress.coerceIn(0.02f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Speaker voice selector
            Text(
                text = "选择离线自然音色（中英双语通用）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SherpaTtsModelCatalog.SPEAKERS.forEach { speaker ->
                    FilterChip(
                        selected = preferences.sherpaTtsSpeakerId == speaker.id,
                        onClick = { onSpeakerChange(speaker.id) },
                        label = { Text(speaker.label) },
                        modifier = Modifier.testTag("sherpa_tts_voice_${speaker.code}")
                    )
                }
            }

            Text(
                text = "离线包下载通道（可加速下载或填写自定义地址）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SherpaTtsDownloadSource.entries.forEach { src ->
                    FilterChip(
                        selected = preferences.sherpaTtsDownloadSource == src,
                        onClick = { onDownloadConfigChange(src, customUrlInput) },
                        label = { Text(src.label) }
                    )
                }
            }
            Text(
                text = preferences.sherpaTtsDownloadSource.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = preferences.sherpaTtsDownloadSource == SherpaTtsDownloadSource.CUSTOM_URL) {
                OutlinedTextField(
                    value = customUrlInput,
                    onValueChange = {
                        customUrlInput = it
                        onDownloadConfigChange(SherpaTtsDownloadSource.CUSTOM_URL, it)
                    },
                    label = { Text("自定义压缩包地址 (.tar.bz2)") },
                    placeholder = { Text(SherpaTtsDownloadSource.CUSTOM_URL.urlHint) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (sherpaTtsState.isDownloading) {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("取消下载")
                    }
                } else {
                    Button(
                        onClick = onDownloadOrUpdate,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_sherpa_tts_button")
                    ) {
                        Icon(
                            imageVector = if (sherpaTtsState.isInstalled) Icons.Rounded.Update else Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (sherpaTtsState.isInstalled) "重下 / 修复语音包" else "下载 Kokoro 语音包")
                    }
                    if (sherpaTtsState.isInstalled) {
                        OutlinedButton(
                            onClick = onDeleteModel,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier.testTag("delete_sherpa_tts_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除 Kokoro 离线语音包",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
