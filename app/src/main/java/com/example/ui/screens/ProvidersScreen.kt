package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.data.model.ProviderPreset
import com.example.data.model.ProviderPresets
import com.example.data.model.VideoProtocol
import com.example.data.remote.ConnectionTestResult
import com.example.ui.components.rememberConsumeVerticalOverscrollConnection
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusAmber
import com.example.ui.theme.StatusGreen
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(
    providers: List<ProviderConfig>,
    onBack: () -> Unit,
    onSaveProvider: (ProviderConfig, (() -> Unit)?) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onSetActiveProvider: (String) -> Unit,
    onTestConnection: suspend (ProviderConfig) -> ConnectionTestResult,
    onFetchModels: suspend (ProviderConfig) -> Result<List<String>>
) {
    BackHandler(onBack = onBack)

    val scope = rememberCoroutineScope()
    var editingConfig by remember { mutableStateOf<ProviderConfig?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var testResults by remember { mutableStateOf<Map<String, ConnectionTestResult>>(emptyMap()) }
    var testingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteConfirm by remember { mutableStateOf<ProviderConfig?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("providers_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.desc_back)
                        )
                    }
                },
                title = { Text("API 接口与 Key 管理") }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingConfig = null
                    showEditor = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .navigationBarsPadding()
                    .testTag("add_provider_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "添加 API 接口")
            }
        }
    ) { padding ->
        LazyColumn(
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "所有 API Key 均通过 Android Keystore AES-256-GCM 加密保存在本机，不上传任何第三方服务器。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (providers.isEmpty()) {
                item {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "快速选择主流 AI 服务商一键添加",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                items(ProviderPresets.ALL.take(6), key = { it.id }) { preset ->
                    PresetQuickRow(
                        preset = preset,
                        onClick = {
                            editingConfig = presetToDraft(preset)
                            showEditor = true
                        }
                    )
                }
            } else {
                items(providers, key = { it.id }) { provider ->
                    val isTesting = provider.id in testingIds
                    val result = testResults[provider.id]
                    ProviderCard(
                        provider = provider,
                        isTesting = isTesting,
                        testResult = result,
                        onSetActive = { onSetActiveProvider(provider.id) },
                        onEdit = {
                            editingConfig = provider
                            showEditor = true
                        },
                        onTest = {
                            scope.launch {
                                testingIds = testingIds + provider.id
                                val res = onTestConnection(provider)
                                testResults = testResults + (provider.id to res)
                                testingIds = testingIds - provider.id
                            }
                        },
                        onDelete = { deleteConfirm = provider }
                    )
                }
            }
        }
    }

    if (showEditor) {
        ProviderEditorSheet(
            initial = editingConfig,
            onDismiss = { showEditor = false },
            onSave = { config ->
                onSaveProvider(config) { showEditor = false }
            },
            onTestConnection = onTestConnection,
            onFetchModels = onFetchModels
        )
    }

    deleteConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text("删除接口配置") },
            text = { Text("确定删除「${target.name}」及其加密保存的 API Key 吗？") },
            confirmButton = {
                Button(onClick = {
                    onDeleteProvider(target.id)
                    deleteConfirm = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun PresetQuickRow(
    preset: ProviderPreset,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Key,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = preset.protocol.shortTag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = preset.hint.ifBlank { preset.baseUrl },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Rounded.Add,
                contentDescription = "添加",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderConfig,
    isTesting: Boolean,
    testResult: ConnectionTestResult?,
    onSetActive: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (provider.isActive) Modifier.border(
                    1.5.dp,
                    MaterialTheme.colorScheme.primary,
                    RoundedCornerShape(18.dp)
                ) else Modifier
            ),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = if (provider.isActive) 3.dp else 1.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (provider.hasKeyOrLocal) StatusGreen else StatusAmber)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = provider.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = provider.protocol.shortTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                if (provider.supportsVideo) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                Icons.Rounded.MovieCreation,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "视频",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            Text(
                text = provider.baseUrl,
                fontFamily = JetBrainsMono,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "模型: ${provider.defaultModel.ifBlank { "未填" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Key: ${provider.keyHint.ifBlank { "未填写" }}",
                    fontFamily = JetBrainsMono,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (testResult != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (testResult.ok) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        text = "${if (testResult.ok) "✓" else "✕"} ${testResult.message} (${testResult.latencyMs} ms)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (testResult.ok) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (provider.isActive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "当前使用中",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    TextButton(onClick = onSetActive, modifier = Modifier.weight(1f)) {
                        Text("设为当前")
                    }
                }

                IconButton(onClick = onTest, enabled = !isTesting) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Speed, contentDescription = "测试连接")
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = "编辑")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderEditorSheet(
    initial: ProviderConfig?,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig) -> Unit,
    onTestConnection: suspend (ProviderConfig) -> ConnectionTestResult,
    onFetchModels: suspend (ProviderConfig) -> Result<List<String>>
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "OpenAI") }
    var protocol by remember { mutableStateOf(initial?.protocol ?: ApiProtocol.OPENAI_COMPATIBLE) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: "https://api.openai.com/v1") }
    var apiKey by remember { mutableStateOf(initial?.apiKey.orEmpty()) }
    var showKey by remember { mutableStateOf(false) }
    var defaultModel by remember { mutableStateOf(initial?.defaultModel ?: "gpt-4o-mini") }
    var availableModels by remember { mutableStateOf(initial?.availableModels ?: emptyList()) }
    var videoProtocol by remember { mutableStateOf(initial?.videoProtocol ?: VideoProtocol.NONE) }
    var videoModel by remember { mutableStateOf(initial?.videoModel.orEmpty()) }
    var videoEndpoint by remember { mutableStateOf(initial?.videoEndpoint.orEmpty()) }
    var temperature by remember { mutableFloatStateOf(initial?.temperature ?: 0.7f) }
    var maxTokens by remember { mutableStateOf((initial?.maxTokens ?: 4096).toString()) }
    var systemPrompt by remember { mutableStateOf(initial?.systemPrompt.orEmpty()) }
    var showAdvanced by remember { mutableStateOf(initial?.supportsVideo == true) }
    var isFetchingModels by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var modelSearch by remember { mutableStateOf("") }
    var showAllModelsList by remember { mutableStateOf(false) }

    fun buildDraft(): ProviderConfig = ProviderConfig(
        id = initial?.id.orEmpty(),
        name = name.ifBlank { "自定义接口" },
        protocol = protocol,
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        keyHint = initial?.keyHint.orEmpty(),
        defaultModel = defaultModel.trim(),
        availableModels = (listOf(defaultModel.trim()) + availableModels).filter { it.isNotBlank() }.distinct(),
        videoProtocol = videoProtocol,
        videoModel = videoModel.trim(),
        videoEndpoint = videoEndpoint.trim(),
        temperature = temperature,
        maxTokens = maxTokens.toIntOrNull() ?: 4096,
        systemPrompt = systemPrompt.trim(),
        isActive = initial?.isActive ?: false,
        createdAt = initial?.createdAt ?: System.currentTimeMillis()
    )

    val filteredModels = remember(availableModels, modelSearch) {
        val q = modelSearch.trim().lowercase()
        val unique = availableModels.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (q.isEmpty()) unique else unique.filter { it.lowercase().contains(q) }
    }
    val consumeBottomOverscroll = rememberConsumeVerticalOverscrollConnection(consumeUpwardOnly = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentWindowInsets = { BottomSheetDefaults.windowInsets }
    ) {
        LazyColumn(
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(consumeBottomOverscroll),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "header") {
                Text(
                    text = if (initial?.id.isNullOrBlank()) "添加 AI 接口" else "编辑 AI 接口",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            item(key = "presets") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "主流服务商模板",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProviderPresets.ALL.forEach { preset ->
                            FilterChip(
                                selected = name == preset.name,
                                onClick = {
                                    name = preset.name
                                    protocol = preset.protocol
                                    baseUrl = preset.baseUrl
                                    defaultModel = preset.defaultModel
                                    availableModels = preset.suggestedModels
                                    videoProtocol = preset.videoProtocol
                                    videoModel = preset.videoModel
                                    videoEndpoint = preset.videoEndpoint
                                    if (preset.supportsVideoPreset()) showAdvanced = true
                                    statusBanner = null
                                },
                                label = { Text(preset.name) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ApiProtocol.entries.forEach { proto ->
                            FilterChip(
                                selected = protocol == proto,
                                onClick = { protocol = proto },
                                label = { Text(proto.shortTag) }
                            )
                        }
                    }
                }
            }

            item(key = "core_fields") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("配置名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("editor_name_input")
                    )
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("API Base URL 地址") },
                        placeholder = { Text("https://api.openai.com/v1") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.fillMaxWidth().testTag("editor_baseurl_input")
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key 密钥") },
                        placeholder = { Text("sk-... / AIzaSy... / sk-ant-...") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(R.string.desc_toggle_key_visibility)
                                )
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.fillMaxWidth().testTag("editor_apikey_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = defaultModel,
                            onValueChange = { defaultModel = it },
                            label = { Text("默认对话模型 ID") },
                            placeholder = { Text("gpt-4o / gemini-2.5-flash") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                            modifier = Modifier.weight(1f).testTag("editor_model_input")
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isFetchingModels = true
                                    statusBanner = null
                                    val res = onFetchModels(buildDraft())
                                    res.fold(
                                        onSuccess = { list ->
                                            availableModels = list
                                            if (defaultModel.isBlank() && list.isNotEmpty()) {
                                                defaultModel = list.first()
                                            }
                                            statusBanner = true to "成功拉取 ${list.size} 个模型，点击下方标签快速切换"
                                        },
                                        onFailure = { err ->
                                            statusBanner = false to (err.message ?: "获取模型列表失败")
                                        }
                                    )
                                    isFetchingModels = false
                                }
                            },
                            enabled = !isFetchingModels
                        ) {
                            if (isFetchingModels) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("拉取")
                        }
                    }
                }
            }

            if (availableModels.isNotEmpty()) {
                item(key = "models_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "已拉取 ${availableModels.size} 个模型",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { showAllModelsList = !showAllModelsList }) {
                                Text(if (showAllModelsList) "收起列表" else "展开全部 ${availableModels.size} 个")
                            }
                        }
                        if (showAllModelsList) {
                            OutlinedTextField(
                                value = modelSearch,
                                onValueChange = { modelSearch = it },
                                placeholder = { Text("输入关键词筛选模型...", style = MaterialTheme.typography.bodySmall) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                availableModels.forEach { model ->
                                    FilterChip(
                                        selected = defaultModel == model,
                                        onClick = { defaultModel = model },
                                        label = { Text(model, fontFamily = JetBrainsMono, fontSize = 11.5.sp) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (showAllModelsList) {
                    if (filteredModels.isEmpty()) {
                        item(key = "models_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "没有匹配的模型",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        items(filteredModels.size, key = { idx -> "mdl_${filteredModels[idx]}" }) { idx ->
                            val model = filteredModels[idx]
                            val selected = defaultModel == model
                            val shape = when {
                                filteredModels.size == 1 -> RoundedCornerShape(12.dp)
                                idx == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                                idx == filteredModels.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                                else -> RoundedCornerShape(0.dp)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            defaultModel = model
                                            showAllModelsList = false
                                        }
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = model,
                                        fontFamily = JetBrainsMono,
                                        fontSize = 12.sp,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selected) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = "已选中",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                if (idx < filteredModels.lastIndex) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "advanced") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "视频生成接口与高级参数",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null
                        )
                    }

                    AnimatedVisibility(visible = showAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "视频生成协议",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                VideoProtocol.entries.forEach { vp ->
                                    FilterChip(
                                        selected = videoProtocol == vp,
                                        onClick = { videoProtocol = vp },
                                        label = { Text(vp.displayName.substringBefore(" ")) }
                                    )
                                }
                            }
                            if (videoProtocol != VideoProtocol.NONE) {
                                OutlinedTextField(
                                    value = videoModel,
                                    onValueChange = { videoModel = it },
                                    label = { Text("视频模型 ID") },
                                    placeholder = { Text("veo-2.0-generate-001 / sora") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (videoProtocol != VideoProtocol.GEMINI_VEO) {
                                    OutlinedTextField(
                                        value = videoEndpoint,
                                        onValueChange = { videoEndpoint = it },
                                        label = { Text("视频接口路径（可选）") },
                                        placeholder = { Text("/videos/generations") },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMono),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            Text(
                                text = "Temperature 温度：${String.format("%.2f", temperature)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = temperature,
                                onValueChange = { temperature = it },
                                valueRange = 0f..2f
                            )
                            OutlinedTextField(
                                value = maxTokens,
                                onValueChange = { maxTokens = it.filter(Char::isDigit) },
                                label = { Text("Max Tokens") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = systemPrompt,
                                onValueChange = { systemPrompt = it },
                                label = { Text("该接口专属 System Prompt（可选）") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            statusBanner?.let { (ok, msg) ->
                item(key = "status") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (ok) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            item(key = "actions") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isTesting = true
                                val res = onTestConnection(buildDraft())
                                statusBanner = res.ok to "${res.message} (${res.latencyMs} ms)"
                                if (res.discoveredModels.isNotEmpty()) {
                                    availableModels = (availableModels + res.discoveredModels).distinct()
                                }
                                isTesting = false
                            }
                        },
                        enabled = !isTesting,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isTesting) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text("测试连接")
                    }
                    Button(
                        onClick = { onSave(buildDraft()) },
                        enabled = baseUrl.isNotBlank() && defaultModel.isNotBlank(),
                        modifier = Modifier.weight(1f).testTag("editor_save_button")
                    ) {
                        Text("保存配置")
                    }
                }
            }
        }
    }
}

private fun presetToDraft(preset: ProviderPreset): ProviderConfig = ProviderConfig(
    id = "",
    name = preset.name,
    protocol = preset.protocol,
    baseUrl = preset.baseUrl,
    defaultModel = preset.defaultModel,
    availableModels = preset.suggestedModels,
    videoProtocol = preset.videoProtocol,
    videoModel = preset.videoModel,
    videoEndpoint = preset.videoEndpoint
)

private fun ProviderPreset.supportsVideoPreset(): Boolean =
    videoProtocol != VideoProtocol.NONE && videoModel.isNotBlank()
