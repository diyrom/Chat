package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.local.StorageSummary
import com.example.data.local.WorkspaceItem
import com.example.data.local.WorkspaceItemKind
import com.example.data.model.formatFileSize
import com.example.ui.components.shareLocalFile
import com.example.ui.theme.JetBrainsMono
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class WorkspaceTab(val label: String) {
    EXPORTS("修复打包"),
    PROJECTS("解压项目"),
    ATTACHMENTS("对话附件"),
    VIDEOS("生成视频")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    summary: StorageSummary,
    conversationCount: Int,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onDeleteItem: (WorkspaceItem) -> Unit,
    onClearCategory: (WorkspaceItemKind) -> Unit,
    onPruneKeepLatest: (Int) -> Unit,
    onKeepLatestConversations: (Int) -> Unit,
    onClearTtsCache: () -> Unit
) {
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { onRefresh() }

    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(WorkspaceTab.EXPORTS) }
    var inspectItem by remember { mutableStateOf<WorkspaceItem?>(null) }
    var confirmAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    val currentList = when (activeTab) {
        WorkspaceTab.EXPORTS -> summary.exports
        WorkspaceTab.PROJECTS -> summary.projects
        WorkspaceTab.ATTACHMENTS -> summary.attachments
        WorkspaceTab.VIDEOS -> summary.videos
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("workspace_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.desc_back)
                        )
                    }
                },
                title = { Text("文件与空间管理") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新空间统计")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            overscrollEffect = null,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Storage Summary Overview Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "本地总占用空间",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = formatFileSize(summary.totalBytes),
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = "$conversationCount 条对话",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatPill("打包 ZIP", formatFileSize(summary.exportZipBytes))
                            StatPill("解压副本", formatFileSize(summary.workspaceBytes))
                            StatPill("附件", formatFileSize(summary.attachmentBytes))
                            StatPill("视频", formatFileSize(summary.videoBytes))
                            StatPill("语音缓存", formatFileSize(summary.cacheBytes))
                        }
                    }
                }
            }

            // One-Tap Smart Pruning Bar
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CleaningServices,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "一键智能瘦身",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    confirmAction = "仅保留最新 1 个版本与打包文件，其余旧文件将被删除？" to {
                                        onPruneKeepLatest(1)
                                    }
                                },
                                modifier = Modifier.testTag("prune_keep_1_button")
                            ) { Text("文件仅留最新 1 版") }

                            OutlinedButton(
                                onClick = {
                                    confirmAction = "仅保留最新 2 个版本与打包文件，其余旧文件将被删除？" to {
                                        onPruneKeepLatest(2)
                                    }
                                }
                            ) { Text("文件仅留最新 2 版") }

                            OutlinedButton(
                                onClick = {
                                    confirmAction = "仅保留最近 2 条历史对话，更早的对话将被删除？" to {
                                        onKeepLatestConversations(2)
                                    }
                                }
                            ) { Text("对话仅留最近 2 条") }

                            OutlinedButton(onClick = onClearTtsCache) {
                                Text("清语音缓存")
                            }
                        }
                    }
                }
            }

            // Category Tabs
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WorkspaceTab.entries.forEach { tab ->
                        val count = when (tab) {
                            WorkspaceTab.EXPORTS -> summary.exports.size
                            WorkspaceTab.PROJECTS -> summary.projects.size
                            WorkspaceTab.ATTACHMENTS -> summary.attachments.size
                            WorkspaceTab.VIDEOS -> summary.videos.size
                        }
                        FilterChip(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            label = { Text("${tab.label} ($count)") }
                        )
                    }
                }
            }

            if (currentList.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                val kind = currentList.first().kind
                                confirmAction = "确定清空全部「${kind.label}」（共 ${currentList.size} 项）吗？" to {
                                    onClearCategory(kind)
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("清空当前分类", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            if (currentList.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 42.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "当前分类暂无文件，空间很清爽",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(currentList, key = { it.path }) { item ->
                    WorkspaceItemCard(
                        item = item,
                        onOpen = { inspectItem = item },
                        onShare = {
                            val mime = when (item.kind) {
                                WorkspaceItemKind.EXPORT_ZIP -> "application/zip"
                                WorkspaceItemKind.VIDEO -> "video/mp4"
                                else -> "*/*"
                            }
                            shareLocalFile(context, item.path, mime, "分享 ${item.name}")
                        },
                        onDelete = {
                            confirmAction = "确定删除「${item.name}」（${formatFileSize(item.sizeBytes)}）吗？" to {
                                onDeleteItem(item)
                            }
                        }
                    )
                }
            }
        }
    }

    inspectItem?.let { item ->
        WorkspaceInspectDialog(item = item, onDismiss = { inspectItem = null })
    }

    confirmAction?.let { (message, action) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text("确认清理") },
            text = { Text(message) },
            confirmButton = {
                Button(
                    onClick = { action(); confirmAction = null },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("确认删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun StatPill(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun WorkspaceItemCard(
    item: WorkspaceItem,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val dateStr = remember(item.modifiedAt) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.modifiedAt))
    }
    val icon = when (item.kind) {
        WorkspaceItemKind.EXPORT_ZIP -> Icons.Rounded.FolderZip
        WorkspaceItemKind.PROJECT -> Icons.Rounded.Folder
        WorkspaceItemKind.VIDEO -> Icons.Rounded.MovieCreation
        else -> Icons.Rounded.Description
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(formatFileSize(item.sizeBytes))
                        if (item.versionTag.isNotBlank()) append(" · ${item.versionTag}")
                        if (item.kind == WorkspaceItemKind.PROJECT) append(" · ${item.fileCount} 文件")
                        append(" · $dateStr")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.kind != WorkspaceItemKind.PROJECT) {
                IconButton(onClick = onShare) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = "分享导出",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "删除文件",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun WorkspaceInspectDialog(
    item: WorkspaceItem,
    onDismiss: () -> Unit
) {
    val fileList = remember(item.path) {
        val f = File(item.path)
        when {
            f.isDirectory -> f.walkTopDown()
                .filter { it.isFile && it.name != ".omnichat_meta.json" }
                .map { it.relativeTo(f).path }
                .sorted()
                .take(80)
                .toList()
            item.changedFiles.isNotEmpty() -> item.changedFiles
            else -> emptyList()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.kind.label} · ${formatFileSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (fileList.isNotEmpty()) {
                    LazyColumn(
                        overscrollEffect = null,
                        modifier = Modifier.heightIn(max = 280.dp)
                    ) {
                        items(fileList) { rel ->
                            Text(
                                text = "• $rel",
                                fontFamily = JetBrainsMono,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                } else {
                    Text(
                        text = "存放位置：${item.path}",
                        fontFamily = JetBrainsMono,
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
