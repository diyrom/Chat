package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ProviderConfig
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthRecord
import com.example.routing.ModelHealthStatus
import com.example.routing.RecheckInterval
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelHealthSheet(
    providers: List<ProviderConfig>,
    healthRecords: Map<String, ModelHealthRecord>,
    recheckHours: Int,
    isProbing: Boolean,
    probeProgressText: String,
    onRecheckHoursChange: (Int) -> Unit,
    onRecheckAllDue: () -> Unit,
    onRecheckSingle: (ModelHealthRecord) -> Unit,
    onReleaseSingle: (String) -> Unit,
    onReleaseAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val now = System.currentTimeMillis()
    val providerNames = remember(providers) { providers.associate { it.id to it.name } }
    val sortedRecords = remember(healthRecords, now) {
        healthRecords.values.sortedWith(
            compareBy<ModelHealthRecord> {
                when (it.status(now)) {
                    ModelHealthStatus.DUE_RECHECK -> 0
                    ModelHealthStatus.COOLDOWN -> 1
                    ModelHealthStatus.QUARANTINED -> 2
                    ModelHealthStatus.DISABLED -> 3
                    ModelHealthStatus.HEALTHY -> 4
                }
            }.thenByDescending { it.failureCount }
        )
    }

    val cooldownCount = remember(sortedRecords, now) {
        sortedRecords.count { it.status(now) == ModelHealthStatus.COOLDOWN }
    }
    val quarantinedCount = remember(sortedRecords, now) {
        sortedRecords.count { it.status(now) == ModelHealthStatus.QUARANTINED }
    }
    val disabledCount = remember(sortedRecords, now) {
        sortedRecords.count { it.status(now) == ModelHealthStatus.DISABLED }
    }
    val dueCount = remember(sortedRecords, now) {
        sortedRecords.count { it.status(now) == ModelHealthStatus.DUE_RECHECK }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "模型健康与小黑屋",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "失败自动升级冷冻；累计 10 次或连挂 3 天自动永久禁用（也可在对话直接指令禁用/恢复）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Summary counters
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HealthStatPill("冷冻中", cooldownCount, StatusAmber, Modifier.weight(1f))
                HealthStatPill("小黑屋", quarantinedCount, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                HealthStatPill("已禁用", disabledCount, MaterialTheme.colorScheme.outline, Modifier.weight(1f))
                HealthStatPill("待复检", dueCount, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }

            // Auto re-verification interval
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "自动放风复检周期（启动时检查，单次轻量 1-token 验证）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RecheckInterval.entries.forEach { option ->
                        FilterChip(
                            selected = recheckHours == option.hours,
                            onClick = { onRecheckHoursChange(option.hours) },
                            label = { Text(option.label, fontSize = 12.sp) }
                        )
                    }
                }
            }

            // Actions row
            if (sortedRecords.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onRecheckAllDue,
                        enabled = !isProbing,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("health_recheck_all_button")
                    ) {
                        if (isProbing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (isProbing) probeProgressText.ifBlank { "复检中..." } else "立即复检小黑屋")
                    }
                    OutlinedButton(
                        onClick = onReleaseAll,
                        enabled = !isProbing,
                        modifier = Modifier.testTag("health_release_all_button")
                    ) {
                        Text("全部释放")
                    }
                }
            }

            if (sortedRecords.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = StatusGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "目前所有模型状态健康，没有被冷冻或关入小黑屋的模型。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sortedRecords, key = { it.key }) { record ->
                        val status = record.status(now)
                        val badgeColor = when (status) {
                            ModelHealthStatus.DISABLED -> MaterialTheme.colorScheme.outline
                            ModelHealthStatus.QUARANTINED -> MaterialTheme.colorScheme.error
                            ModelHealthStatus.COOLDOWN -> StatusAmber
                            ModelHealthStatus.DUE_RECHECK -> MaterialTheme.colorScheme.primary
                            ModelHealthStatus.HEALTHY -> StatusGreen
                        }
                        val remaining = ModelHealthManager.formatDurationCompact(record.remainingMs(now))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    0.8.dp,
                                    badgeColor.copy(alpha = 0.35f),
                                    RoundedCornerShape(14.dp)
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = record.model,
                                            fontFamily = JetBrainsMono,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = badgeColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = when (status) {
                                                    ModelHealthStatus.DUE_RECHECK -> "待复检"
                                                    ModelHealthStatus.DISABLED -> "永久禁用"
                                                    else -> "${status.label} · $remaining"
                                                },
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = badgeColor,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (status == ModelHealthStatus.DISABLED && record.failureCount == 0) {
                                            "${providerNames[record.providerId] ?: "未知接口"} · 手动禁用"
                                        } else {
                                            "${providerNames[record.providerId] ?: "未知接口"} · 累计失败 ${record.failureCount} 次"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (record.lastError.isNotBlank()) {
                                        Text(
                                            text = record.lastError,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onRecheckSingle(record) },
                                    enabled = !isProbing
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "立即复检该模型",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = { onReleaseSingle(record.key) },
                                    enabled = !isProbing
                                ) {
                                    Icon(
                                        Icons.Rounded.LockOpen,
                                        contentDescription = "手动释放出小黑屋",
                                        tint = StatusGreen
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthStatPill(
    label: String,
    count: Int,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = if (count > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
