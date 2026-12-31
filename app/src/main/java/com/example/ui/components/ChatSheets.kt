package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.model.ChatAttachment
import com.example.data.model.ProviderConfig
import com.example.data.model.formatFileSize
import com.example.routing.AutoModelRouter
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthRecord
import com.example.routing.ModelHealthStatus
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPickerSheet(
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit = {},
    onRecordVideo: () -> Unit = {},
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onPickCodeFile: () -> Unit,
    onPasteCode: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = { BottomSheetDefaults.windowInsets }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "添加附件",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "支持直接拍照、录像或多选上传图片/文件/代码，无需全局存储权限",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachOptionCard(
                    icon = Icons.Rounded.PhotoCamera,
                    title = "直接拍照",
                    subtitle = "拍完直接发送识图",
                    onClick = { onDismiss(); onTakePhoto() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_camera_photo_button")
                )
                AttachOptionCard(
                    icon = Icons.Rounded.Videocam,
                    title = "直接录像",
                    subtitle = "录制视频直接上传",
                    onClick = { onDismiss(); onRecordVideo() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_camera_video_button")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachOptionCard(
                    icon = Icons.Rounded.Image,
                    title = "相册图片",
                    subtitle = "支持多选 · 识图 / 图生视频",
                    onClick = { onDismiss(); onPickImage() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_image_button")
                )
                AttachOptionCard(
                    icon = Icons.Rounded.Description,
                    title = "文件 / ZIP",
                    subtitle = "支持多选 · ZIP / PDF / TXT",
                    onClick = { onDismiss(); onPickDocument() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_doc_button")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AttachOptionCard(
                    icon = Icons.Rounded.Code,
                    title = "代码文件",
                    subtitle = "支持多选 · .kt .php .py .js",
                    onClick = { onDismiss(); onPickCodeFile() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_code_button")
                )
                AttachOptionCard(
                    icon = Icons.Rounded.Terminal,
                    title = "粘贴代码",
                    subtitle = "直接输入代码片段",
                    onClick = { onDismiss(); onPasteCode() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("paste_code_button")
                )
            }
        }
    }
}

@Composable
private fun AttachOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PasteCodeDialog(
    onDismiss: () -> Unit,
    onConfirm: (fileName: String, language: String, code: String) -> Unit
) {
    val languages = listOf("kotlin", "python", "javascript", "typescript", "java", "cpp", "go", "sql", "json", "html", "bash")
    var selectedLang by remember { mutableStateOf("kotlin") }
    var fileName by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "粘贴代码片段",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    languages.forEach { lang ->
                        FilterChip(
                            selected = selectedLang == lang,
                            onClick = { selectedLang = lang },
                            label = {
                                Text(
                                    text = lang,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 12.sp
                                )
                            }
                        )
                    }
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("文件名（可选）") },
                    placeholder = { Text("例如 Main.kt") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("代码内容") },
                    placeholder = { Text("在这里粘贴需要分析、优化或解释的代码...") },
                    minLines = 5,
                    maxLines = 9,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(fileName, selectedLang, code); onDismiss() },
                        enabled = code.isNotBlank()
                    ) {
                        Text("添加到对话")
                    }
                }
            }
        }
    }
}

@Composable
fun AttachmentPreviewDialog(
    attachment: ChatAttachment,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(formatFileSize(attachment.sizeBytes))
                        if (attachment.lineCount > 0) append(" · ${attachment.lineCount} 行")
                        if (attachment.language.isNotBlank()) append(" · ${attachment.language}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (attachment.textContent.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        LazyColumn(overscrollEffect = null) {
                            item {
                                CodeBlockCard(
                                    language = attachment.language.ifBlank { "text" },
                                    code = attachment.textContent.take(12_000)
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "二进制附件（${attachment.mimeType}），将在发送时传递给支持该格式的模型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}

private sealed class PickerRow {
    data class ProviderHeader(val provider: ProviderConfig, val count: Int) : PickerRow()
    data class ModelEntry(val provider: ProviderConfig, val model: String, val tags: List<String>) : PickerRow()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSwitcherSheet(
    providers: List<ProviderConfig>,
    activeProviderId: String?,
    activeModel: String,
    autoRouteEnabled: Boolean,
    healthRecords: Map<String, ModelHealthRecord> = emptyMap(),
    onOpenHealthManager: () -> Unit = {},
    onToggleAutoRoute: (Boolean) -> Unit,
    onSelect: (providerId: String, model: String) -> Unit,
    onManageProviders: () -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("全部") }
    var hideFrozen by remember { mutableStateOf(false) }
    val filters = listOf("全部", "对话", "视觉", "编程", "推理", "视频")
    val nowMs = System.currentTimeMillis()
    val frozenCount = remember(healthRecords, nowMs) {
        healthRecords.values.count {
            val st = it.status(nowMs)
            st == ModelHealthStatus.COOLDOWN || st == ModelHealthStatus.QUARANTINED
        }
    }

    val totalModelCount = remember(providers) {
        providers.sumOf { p ->
            (listOf(p.defaultModel) + p.availableModels).map { it.trim() }.filter { it.isNotBlank() }.distinct().size
        }
    }

    val pickerRows = remember(providers, searchQuery, selectedFilter, hideFrozen, healthRecords, nowMs) {
        val q = searchQuery.trim().lowercase()
        val rows = mutableListOf<PickerRow>()
        providers.forEach { provider ->
            val allModels = (listOf(provider.defaultModel) + provider.availableModels)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()

            val filtered = allModels.filter { model ->
                val matchesSearch = q.isEmpty() ||
                    model.lowercase().contains(q) ||
                    provider.name.lowercase().contains(q)
                if (!matchesSearch) return@filter false
                if (hideFrozen) {
                    val rec = healthRecords[ModelHealthManager.makeKey(provider.id, model)]
                    val st = rec?.status(nowMs) ?: ModelHealthStatus.HEALTHY
                    if (st == ModelHealthStatus.COOLDOWN || st == ModelHealthStatus.QUARANTINED) {
                        return@filter false
                    }
                }
                when (selectedFilter) {
                    "对话" -> !AutoModelRouter.isNonChatModel(model)
                    "视觉" -> AutoModelRouter.isVisionCapable(model)
                    "编程" -> AutoModelRouter.isCodingStrongModel(model)
                    "推理" -> AutoModelRouter.isReasoningModel(model)
                    "视频" -> AutoModelRouter.isVideoModel(model)
                    else -> true
                }
            }
            if (filtered.isNotEmpty()) {
                rows.add(PickerRow.ProviderHeader(provider, filtered.size))
                filtered.forEach { model ->
                    rows.add(PickerRow.ModelEntry(provider, model, AutoModelRouter.capabilityTags(model)))
                }
            }
        }
        rows
    }

    val visibleModelCount = remember(pickerRows) {
        pickerRows.count { it is PickerRow.ModelEntry }
    }

    val consumeBottomOverscroll = rememberConsumeVerticalOverscrollConnection(consumeUpwardOnly = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = { BottomSheetDefaults.windowInsets }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "切换接口与模型",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (totalModelCount > 0) {
                        Text(
                            text = if (visibleModelCount == totalModelCount) {
                                "已加载全部 $totalModelCount 个模型（可上下滑动）"
                            } else {
                                "匹配 $visibleModelCount / 共 $totalModelCount 个模型"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = { onDismiss(); onOpenHealthManager() }) {
                    Icon(
                        Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = if (frozenCount > 0) StatusAmber else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(if (healthRecords.isNotEmpty()) "小黑屋(${healthRecords.size})" else "健康")
                }
                TextButton(onClick = { onDismiss(); onManageProviders() }) {
                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("API")
                }
            }

            // Full Automatic Smart Router Card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (autoRouteEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (autoRouteEnabled) {
                            Modifier.border(
                                1.5.dp,
                                MaterialTheme.colorScheme.primary,
                                RoundedCornerShape(16.dp)
                            )
                        } else Modifier
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        val next = !autoRouteEnabled
                        onToggleAutoRoute(next)
                        if (next) onDismiss()
                    }
                    .testTag("auto_route_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (autoRouteEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "全自动路由",
                            tint = if (autoRouteEnabled) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "万阳 · 全自动智能路由",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "按聊天/截图/代码/ZIP/文档/视频自动挑模型，遇 404/429 自动切换备选",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    }
                    Switch(
                        checked = autoRouteEnabled,
                        onCheckedChange = { checked ->
                            onToggleAutoRoute(checked)
                            if (checked) onDismiss()
                        },
                        modifier = Modifier.testTag("auto_route_switch")
                    )
                }
            }

            if (providers.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "尚未配置任何 AI 接口",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "添加 OpenAI、Google Gemini、Claude、DeepSeek 或任意兼容接口即可立即开始聊天。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = { onDismiss(); onManageProviders() }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("立即添加 API")
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索模型名称或接口...", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除搜索", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_search_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (frozenCount > 0) {
                        FilterChip(
                            selected = hideFrozen,
                            onClick = { hideFrozen = !hideFrozen },
                            label = { Text(if (hideFrozen) "已隐藏冷冻($frozenCount)" else "隐藏冷冻($frozenCount)", fontSize = 12.sp) }
                        )
                    }
                    filters.forEach { label ->
                        FilterChip(
                            selected = selectedFilter == label,
                            onClick = { selectedFilter = label },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                if (pickerRows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "没有匹配的模型，试试切换筛选或清空搜索词",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        overscrollEffect = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .nestedScroll(consumeBottomOverscroll)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        items(
                            items = pickerRows,
                            key = { row ->
                                when (row) {
                                    is PickerRow.ProviderHeader -> "hdr_${row.provider.id}"
                                    is PickerRow.ModelEntry -> "mdl_${row.provider.id}_${row.model}"
                                }
                            }
                        ) { row ->
                            when (row) {
                                is PickerRow.ProviderHeader -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (row.provider.hasKeyOrLocal) StatusGreen
                                                        else MaterialTheme.colorScheme.tertiary
                                                    )
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = row.provider.name,
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "${row.provider.protocol.shortTag} · ${row.count} 个",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    }
                                }
                                is PickerRow.ModelEntry -> {
                                    val selected = !autoRouteEnabled &&
                                        row.provider.id == activeProviderId &&
                                        row.model == activeModel
                                    val healthRec = healthRecords[ModelHealthManager.makeKey(row.provider.id, row.model)]
                                    val healthStatus = healthRec?.status(nowMs) ?: ModelHealthStatus.HEALTHY
                                    val isDimmed = healthStatus == ModelHealthStatus.COOLDOWN ||
                                        healthStatus == ModelHealthStatus.QUARANTINED
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable {
                                                onSelect(row.provider.id, row.model)
                                                onDismiss()
                                            }
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                                else MaterialTheme.colorScheme.surfaceContainerHigh
                                            )
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = row.model,
                                            fontFamily = JetBrainsMono,
                                            fontSize = 12.5.sp,
                                            color = when {
                                                selected -> MaterialTheme.colorScheme.primary
                                                isDimmed -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                                else -> MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (healthRec != null && healthStatus != ModelHealthStatus.HEALTHY) {
                                            val pillColor = when (healthStatus) {
                                                ModelHealthStatus.QUARANTINED -> MaterialTheme.colorScheme.error
                                                ModelHealthStatus.COOLDOWN -> StatusAmber
                                                else -> MaterialTheme.colorScheme.primary
                                            }
                                            val pillText = when (healthStatus) {
                                                ModelHealthStatus.DISABLED -> "手动禁用"
                                                ModelHealthStatus.DUE_RECHECK -> "待复测"
                                                ModelHealthStatus.DAILY_PAUSED -> "禁闭1天"
                                                else -> "${healthStatus.label}${ModelHealthManager.formatDurationCompact(healthRec.remainingMs(nowMs))}"
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = pillColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = pillText,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    color = pillColor,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        row.tags.forEach { tag ->
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                            ) {
                                                Text(
                                                    text = tag,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "当前选中",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = { onDismiss(); onManageProviders() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("新增或编辑 API 接口")
                }
            }
        }
    }
}
