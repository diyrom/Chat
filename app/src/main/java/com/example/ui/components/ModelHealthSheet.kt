package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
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

private data class CatalogModelEntry(
    val key: String,
    val providerId: String,
    val providerName: String,
    val model: String
)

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
    onToggleManualDisable: (providerId: String, model: String, disabled: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val now = System.currentTimeMillis()
    val providerNames = remember(providers) { providers.associate { it.id to it.name } }
    var showManualPicker by remember { mutableStateOf(false) }
    var pickerSearch by remember { mutableStateOf("") }
    var selectedProviderId by remember { mutableStateOf<String?>(null) }

    val sortedRecords = remember(healthRecords, now) {
        healthRecords.values.sortedWith(
            compareBy<ModelHealthRecord> {
                when (it.status(now)) {
                    ModelHealthStatus.DUE_RECHECK -> 0
                    ModelHealthStatus.COOLDOWN -> 1
                    ModelHealthStatus.DAILY_PAUSED -> 2
                    ModelHealthStatus.QUARANTINED -> 3
                    ModelHealthStatus.DISABLED -> 4
                    ModelHealthStatus.HEALTHY -> 5
                }
            }.thenByDescending { it.failureCount }
        )
    }

    val cooldownCount = remember(sortedRecords, now) {
        sortedRecords.count {
            val s = it.status(now)
            s == ModelHealthStatus.COOLDOWN || s == ModelHealthStatus.DAILY_PAUSED
        }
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

    val allCatalogEntries = remember(providers) {
        buildList {
            providers.filter { it.hasKeyOrLocal }.forEach { provider ->
                val models = (listOf(provider.defaultModel) + provider.availableModels)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()
                models.forEach { model ->
                    add(
                        CatalogModelEntry(
                            key = ModelHealthManager.makeKey(provider.id, model),
                            providerId = provider.id,
                            providerName = provider.name,
                            model = model
                        )
                    )
                }
            }
        }
    }

    val filteredCatalog = remember(allCatalogEntries, pickerSearch, selectedProviderId, healthRecords) {
        val q = pickerSearch.trim().lowercase()
        allCatalogEntries
            .filter { entry ->
                (selectedProviderId == null || entry.providerId == selectedProviderId) &&
                    (q.isEmpty() || entry.model.lowercase().contains(q) || entry.providerName.lowercase().contains(q))
            }
            .sortedWith(
                compareByDescending<CatalogModelEntry> { healthRecords[it.key]?.permanentlyDisabled == true }
                    .thenBy { it.providerName }
                    .thenBy { it.model }
            )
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
                        text = "连续7天不可用直接禁用7天，第8天起再按间隔复测，仍失败再禁7天；手动禁用永不复测",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Tab switcher between Health Monitor and Manual Disable Picker
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !showManualPicker,
                    onClick = { showManualPicker = false },
                    label = { Text("状态监控 (${sortedRecords.size})", fontSize = 12.sp) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("health_tab_status")
                )
                FilterChip(
                    selected = showManualPicker,
                    onClick = { showManualPicker = true },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.Block,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("手动禁用管理 ($disabledCount)", fontSize = 12.sp) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("health_tab_manual_disable")
                )
            }

            if (!showManualPicker) {
                // Summary counters
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HealthStatPill("冷却/今停", cooldownCount, StatusAmber, Modifier.weight(1f))
                    HealthStatPill("长周期禁闭", quarantinedCount, MaterialTheme.colorScheme.error, Modifier.weight(1f))
                    HealthStatPill("手动禁用", disabledCount, MaterialTheme.colorScheme.outline, Modifier.weight(1f))
                    HealthStatPill("待复测", dueCount, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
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
                            Text(if (isProbing) probeProgressText.ifBlank { "复检中..." } else "立即复检待测")
                        }
                        OutlinedButton(
                            onClick = onReleaseAll,
                            enabled = !isProbing,
                            modifier = Modifier.testTag("health_release_all_button")
                        ) {
                            Text("释放冷却")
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
                                text = "目前所有模型状态健康，没有冷却、今日停用或手动禁用的模型。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val healthOverscroll = rememberConsumeVerticalOverscrollConnection()
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .nestedScroll(healthOverscroll),
                        overscrollEffect = null,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sortedRecords, key = { it.key }) { record ->
                            val status = record.status(now)
                            val badgeColor = when (status) {
                                ModelHealthStatus.DISABLED -> MaterialTheme.colorScheme.outline
                                ModelHealthStatus.DAILY_PAUSED, ModelHealthStatus.QUARANTINED -> MaterialTheme.colorScheme.error
                                ModelHealthStatus.COOLDOWN -> StatusAmber
                                ModelHealthStatus.DUE_RECHECK -> MaterialTheme.colorScheme.primary
                                ModelHealthStatus.HEALTHY -> StatusGreen
                            }
                            val remaining = ModelHealthManager.formatDurationCompact(record.remainingMs(now))
                            val dailySlots = record.effectiveDailySlots(now)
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
                                                        ModelHealthStatus.DUE_RECHECK -> "待复测"
                                                        ModelHealthStatus.DISABLED -> "手动禁用"
                                                        else -> "${record.stageLabel(now)} · $remaining"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    color = badgeColor,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = when (status) {
                                                ModelHealthStatus.DISABLED ->
                                                    if (record.failureCount == 0) {
                                                        "${providerNames[record.providerId] ?: "未知接口"} · 手动禁用"
                                                    } else {
                                                        "${providerNames[record.providerId] ?: "未知接口"} · 手动禁用（历史失败 ${record.failureCount} 次）"
                                                    }
                                                ModelHealthStatus.QUARANTINED -> {
                                                    val cycleTip = if (record.quarantineStage == 5) "第16天重新循环" else "到期仍失败将禁闭15天"
                                                    "${providerNames[record.providerId] ?: "未知接口"} · ${record.stageLabel(now)}中（剩余 $remaining，$cycleTip）"
                                                }
                                                ModelHealthStatus.DAILY_PAUSED ->
                                                    "${providerNames[record.providerId] ?: "未知接口"} · 禁闭1天中（剩余 $remaining，次日重试）"
                                                else ->
                                                    "${providerNames[record.providerId] ?: "未知接口"} · ${record.stageLabel(now)}（累计 ${record.failureCount} 次）"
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
                                    if (status != ModelHealthStatus.DISABLED) {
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
                                    }
                                    IconButton(
                                        onClick = { onReleaseSingle(record.key) },
                                        enabled = !isProbing
                                    ) {
                                        Icon(
                                            Icons.Rounded.LockOpen,
                                            contentDescription = if (status == ModelHealthStatus.DISABLED) "取消手动禁用" else "手动释放冷却",
                                            tint = StatusGreen
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Manual Disable Picker across ALL configured API keys
                OutlinedTextField(
                    value = pickerSearch,
                    onValueChange = { pickerSearch = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_disable_search_input"),
                    placeholder = { Text("搜索模型名称或接口…", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (pickerSearch.isNotEmpty()) {
                            IconButton(onClick = { pickerSearch = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )

                val readyProviders = remember(providers) { providers.filter { it.hasKeyOrLocal } }
                if (readyProviders.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedProviderId == null,
                            onClick = { selectedProviderId = null },
                            label = { Text("全部接口 (${allCatalogEntries.size})", fontSize = 12.sp) }
                        )
                        readyProviders.forEach { p ->
                            val count = allCatalogEntries.count { it.providerId == p.id }
                            FilterChip(
                                selected = selectedProviderId == p.id,
                                onClick = { selectedProviderId = if (selectedProviderId == p.id) null else p.id },
                                label = { Text("${p.name} ($count)", fontSize = 12.sp) }
                            )
                        }
                    }
                }

                if (filteredCatalog.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (allCatalogEntries.isEmpty()) {
                                "尚未加载任何接口的模型列表，请先在「接口管理」配置并拉取模型。"
                            } else {
                                "没有找到匹配「$pickerSearch」的模型。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(18.dp)
                        )
                    }
                } else {
                    Text(
                        text = "开启开关即代表禁用该模型（智能路由与实时通话将永不调用）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val catalogOverscroll = rememberConsumeVerticalOverscrollConnection()
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .nestedScroll(catalogOverscroll),
                        overscrollEffect = null,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredCatalog, key = { it.key }) { entry ->
                            val record = healthRecords[entry.key]
                            val isDisabled = record?.permanentlyDisabled == true
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isDisabled) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onToggleManualDisable(entry.providerId, entry.model, !isDisabled)
                                    }
                                    .testTag("manual_disable_row_${entry.model}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.model,
                                            fontFamily = JetBrainsMono,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isDisabled) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (isDisabled) {
                                                "${entry.providerName} · 已手动禁用"
                                            } else {
                                                entry.providerName
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = isDisabled,
                                        onCheckedChange = { checked ->
                                            onToggleManualDisable(entry.providerId, entry.model, checked)
                                        },
                                        modifier = Modifier.testTag("manual_disable_switch_${entry.model}")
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
    accent: Color,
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
