package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.ConversationEntity
import com.example.data.local.MessageEntity
import com.example.data.local.VideoTaskEntity
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.model.formatFileSize
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.CircularProgressIndicator
import com.example.tts.TtsUiState
import com.example.ui.AppScreen
import com.example.ui.ComposerMode
import com.example.ui.MainUiState
import com.example.ui.components.AttachmentPickerSheet
import com.example.ui.components.AttachmentPreviewDialog
import com.example.browser.WebFetchConfig
import com.example.ui.components.MarkdownMessageBody
import com.example.ui.components.ModelSwitcherSheet
import com.example.ui.components.PasteCodeDialog
import com.example.ui.components.ReasoningAccordion
import com.example.ui.components.VideoPlayerDialog
import com.example.ui.components.VideoTaskCard
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import com.example.data.local.RepackResult
import com.example.ui.components.CleanupConfirmCard
import com.example.ui.components.ZipExportCard
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusAmber
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Videocam
import com.example.data.local.AttachmentHelper
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.call.LiveCallMode
import com.example.routing.ModelHealthRecord
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.VoiceInputController
import com.example.speech.VoiceInputState
import com.example.speech.VoiceLanguageMode
import com.example.ui.components.ModelHealthSheet
import com.example.ui.theme.StatusGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: MainUiState,
    ttsState: TtsUiState,
    onNavigate: (AppScreen) -> Unit,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onTogglePinConversation: (String, Boolean) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onSelectProviderModel: (String, String) -> Unit,
    onToggleAutoRoute: (Boolean) -> Unit,
    onRecheckHoursChange: (Int) -> Unit,
    onRecheckAllHealth: () -> Unit,
    onRecheckSingleHealth: (ModelHealthRecord) -> Unit,
    onReleaseSingleHealth: (String) -> Unit,
    onReleaseAllHealth: () -> Unit,
    onToggleManualDisable: (providerId: String, model: String, disabled: Boolean) -> Unit = { _, _, _ -> },
    onComposerModeChange: (ComposerMode) -> Unit,
    onImportAttachment: (Uri, AttachmentType?) -> Unit,
    onAddPastedCode: (String, String, String) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onRegenerateMessage: (MessageEntity) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onDeleteVideoTask: (String) -> Unit,
    onSpeakMessage: (String, String) -> Unit,
    onStopSpeaking: () -> Unit,
    onConfirmCleanup: () -> Unit,
    onConfirmCleanupDeleteAll: () -> Unit = {},
    onDismissCleanup: () -> Unit,
    onResolvePendingWeather: () -> Unit = {},
    sttCoordinator: SttEngineCoordinator,
    onSttModeChange: (SttMode) -> Unit,
    onSttLanguageChange: (VoiceLanguageMode) -> Unit,
    onStartLiveCall: (LiveCallMode) -> Unit,
    onShowToast: (String) -> Unit,
    onOpenUrl: (String) -> Unit = {},
    imageFetchConfig: WebFetchConfig = WebFetchConfig()
) {
    val context = LocalContext.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showPasteCodeDialog by remember { mutableStateOf(false) }
    var showModelSwitcher by remember { mutableStateOf(false) }
    var showHealthSheet by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var activeVideoPlayer by remember { mutableStateOf<VideoTaskEntity?>(null) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    fun appendRecognizedText(recognized: String) {
        val clean = recognized.trim()
        if (clean.isEmpty()) return
        inputText = when {
            inputText.isBlank() -> clean
            inputText.last().isLetterOrDigit() && inputText.last().code < 128 && clean.first().code < 128 ->
                "$inputText $clean"
            else -> "$inputText$clean"
        }
    }

    val latestSttMode by rememberUpdatedState(state.preferences.sttMode)
    val latestMaxSttDuration by rememberUpdatedState(state.preferences.sttMaxDurationSeconds)

    val voiceController = remember(context, sttCoordinator) {
        VoiceInputController(
            context = context,
            sttCoordinator = sttCoordinator,
            sttModeProvider = { latestSttMode },
            maxDurationSecondsProvider = { latestMaxSttDuration },
            onNotice = onShowToast,
            onFinalResult = { spoken -> appendRecognizedText(spoken) }
        )
    }
    var voiceState by remember { mutableStateOf(VoiceInputState()) }
    LaunchedEffect(voiceController) {
        voiceController.state.collect { voiceState = it }
    }
    LaunchedEffect(state.preferences.sttLanguageMode) {
        if (voiceState.languageMode != state.preferences.sttLanguageMode && !voiceState.isListening) {
            voiceController.setLanguageMode(state.preferences.sttLanguageMode)
        }
    }
    DisposableEffect(voiceController) {
        onDispose { voiceController.release() }
    }

    val systemSpeechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val best = SttAudioUtils.cleanTranscript(matches?.firstOrNull().orEmpty())
            if (best.isNotBlank()) {
                sttCoordinator.recordSystemSpeechSuccess()
                appendRecognizedText(best)
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Whether granted (GPS/Network) or denied (auto IP fallback), resolve weather right away
        onResolvePendingWeather()
    }

    LaunchedEffect(state.pendingWeatherRequestId) {
        if (state.pendingWeatherRequestId != null) {
            runCatching {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    )
                )
            }.onFailure {
                onResolvePendingWeather()
            }
        }
    }

    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun startVoiceRecognition() {
        val useSystemIntentFallback =
            (state.preferences.sttMode == SttMode.SYSTEM_NATIVE || !sttCoordinator.sherpaManager.isModelReady()) &&
                !voiceController.isSystemSpeechAvailable()
        if (!useSystemIntentFallback) {
            voiceController.start(state.preferences.sttLanguageMode)
        } else {
            runCatching {
                systemSpeechLauncher.launch(VoiceInputController.buildRecognizerIntent(state.preferences.sttLanguageMode))
            }.onFailure {
                onShowToast("当前设备未安装系统语音组件，请前往「偏好设置」下载「本地 Sherpa-ONNX」离线包")
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingMicAction
        pendingMicAction = null
        if (granted) {
            action?.invoke() ?: startVoiceRecognition()
        } else {
            onShowToast("需要麦克风权限才能使用语音输入与通话")
        }
    }

    fun runWithMicPermission(action: () -> Unit) {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            action()
        } else {
            pendingMicAction = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun onMicClick() {
        if (voiceState.isListening) {
            voiceController.stop()
            return
        }
        if (voiceState.isProcessing) {
            voiceController.cancel()
            return
        }
        runWithMicPermission { startVoiceRecognition() }
    }

    fun onLaunchLiveCall(mode: LiveCallMode) {
        if (voiceState.isListening || voiceState.isProcessing) {
            voiceController.cancel()
        }
        runWithMicPermission { onStartLiveCall(mode) }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { onImportAttachment(it, AttachmentType.IMAGE) } }

    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingVideoUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { saved ->
        val uri = pendingPhotoUri
        pendingPhotoUri = null
        if (saved && uri != null) {
            onImportAttachment(uri, AttachmentType.IMAGE)
        }
    }

    val recordVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { saved ->
        val uri = pendingVideoUri
        pendingVideoUri = null
        if (saved && uri != null) {
            onImportAttachment(uri, AttachmentType.DOCUMENT)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingCameraAction
        pendingCameraAction = null
        if (granted) {
            action?.invoke()
        } else {
            onShowToast("需要相机权限才能直接拍照或录像")
        }
    }

    fun launchWithCameraPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) action()
        else {
            pendingCameraAction = action
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun launchDirectPhotoCapture() = launchWithCameraPermission {
        runCatching {
            val file = AttachmentHelper.createTempCaptureFile(context, isVideo = false)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingPhotoUri = uri
            takePhotoLauncher.launch(uri)
        }.onFailure {
            onShowToast("无法启动相机拍照：${it.message ?: "请检查设备相机"}")
        }
    }

    fun launchDirectVideoCapture() = launchWithCameraPermission {
        runCatching {
            val file = AttachmentHelper.createTempCaptureFile(context, isVideo = true)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            pendingVideoUri = uri
            recordVideoLauncher.launch(uri)
        }.onFailure {
            onShowToast("无法启动相机录像：${it.message ?: "请检查设备相机"}")
        }
    }

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { onImportAttachment(it, AttachmentType.DOCUMENT) } }

    val codePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { onImportAttachment(it, AttachmentType.CODE) } }

    val filteredConversations = remember(state.conversations, searchQuery) {
        if (searchQuery.isBlank()) state.conversations
        else state.conversations.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.widthIn(max = 310.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.secondary
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "OmniChat",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = state.activeProvider?.name ?: "尚未配置接口",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            onNewChat()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("drawer_new_chat_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("新建对话")
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索历史对话", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        overscrollEffect = null,
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (filteredConversations.isEmpty()) {
                            item {
                                Text(
                                    text = if (searchQuery.isBlank()) "暂无历史记录" else "未找到匹配对话",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            items(filteredConversations, key = { it.id }) { conv ->
                                val isSelected = conv.id == state.currentConversationId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                            else MaterialTheme.colorScheme.surface
                                        )
                                        .clickable {
                                            onSelectConversation(conv.id)
                                            scope.launch { drawerState.close() }
                                        }
                                        .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (conv.pinned) Icons.Rounded.PushPin
                                        else Icons.Rounded.ChatBubbleOutline,
                                        contentDescription = null,
                                        tint = if (conv.pinned) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = conv.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { renameTarget = conv }) {
                                        Icon(
                                            Icons.Rounded.Edit,
                                            contentDescription = "重命名对话",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(onClick = { onDeleteConversation(conv.id) }) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除对话",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(6.dp))
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                        label = { Text("API 接口与 Key 管理") },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onNavigate(AppScreen.PROVIDERS)
                        },
                        modifier = Modifier.testTag("drawer_providers_item")
                    )
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Rounded.MovieCreation, contentDescription = null) },
                        label = { Text("视频生成工坊") },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onNavigate(AppScreen.VIDEO_STUDIO)
                        },
                        modifier = Modifier.testTag("drawer_video_studio_item")
                    )
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                        label = {
                            Text("文件与空间 · ${formatFileSize(state.storageSummary.totalBytes)}")
                        },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onNavigate(AppScreen.WORKSPACE)
                        },
                        modifier = Modifier.testTag("drawer_workspace_item")
                    )
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
                        label = { Text("内置浏览器 · 香港代理") },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onNavigate(AppScreen.BROWSER)
                        },
                        modifier = Modifier.testTag("drawer_browser_item")
                    )
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = { Text("偏好设置") },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onNavigate(AppScreen.SETTINGS)
                        },
                        modifier = Modifier.testTag("drawer_settings_item")
                    )
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = MaterialTheme.colorScheme.background
        ) { _ ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .imePadding()
            ) {
                // Compact Top Bar
                ChatTopBar(
                    providerName = state.activeProvider?.name,
                    modelName = state.activeModel.ifBlank { state.activeProvider?.defaultModel.orEmpty() },
                    autoRouteEnabled = state.preferences.autoRouteEnabled,
                    isKeyReady = state.providers.any { it.hasKeyOrLocal },
                    onMenuClick = { scope.launch { drawerState.open() } },
                    onModelPillClick = { showModelSwitcher = true },
                    onVoiceCallClick = { onLaunchLiveCall(LiveCallMode.VOICE_CALL) },
                    onNewChatClick = onNewChat,
                    onProvidersClick = { onNavigate(AppScreen.PROVIDERS) }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // Messages Feed / Empty State
                val listState = rememberLazyListState()
                val shouldAutoScroll by remember {
                    derivedStateOf {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        lastVisible >= (listState.layoutInfo.totalItemsCount - 3).coerceAtLeast(0)
                    }
                }
                val showScrollToBottom by remember {
                    derivedStateOf {
                        val total = listState.layoutInfo.totalItemsCount
                        if (total <= 1) false
                        else {
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            lastVisible < total - 1 && listState.canScrollForward
                        }
                    }
                }
                LaunchedEffect(state.messages.size) {
                    if (state.messages.isNotEmpty() && shouldAutoScroll && !listState.isScrollInProgress) {
                        listState.scrollToItem(state.messages.lastIndex)
                    }
                }
                LaunchedEffect(state.streamingText.length / 80) {
                    if (state.isStreaming && state.messages.isNotEmpty() && shouldAutoScroll && !listState.isScrollInProgress) {
                        listState.scrollToItem(state.messages.lastIndex)
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (state.messages.isEmpty()) {
                        EmptyChatWelcome(
                            hasActiveProvider = state.activeProvider?.hasKeyOrLocal == true,
                            onSetupApiClick = { onNavigate(AppScreen.PROVIDERS) },
                            onOpenVideoStudio = { onNavigate(AppScreen.VIDEO_STUDIO) },
                            onStartVoiceCall = { onLaunchLiveCall(LiveCallMode.VOICE_CALL) },
                            onStartVideoCall = { onLaunchLiveCall(LiveCallMode.VIDEO_CALL) },
                            onQuickPrompt = { prompt, switchVideo ->
                                if (switchVideo) onComposerModeChange(ComposerMode.VIDEO)
                                inputText = prompt
                            }
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            overscrollEffect = null,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(state.messages, key = { it.id }) { msg ->
                                val isThisStreaming = state.isStreaming && state.streamingMessageId == msg.id
                                val displayText = if (isThisStreaming) state.streamingText else msg.content
                                val displayReasoning = if (isThisStreaming) state.streamingReasoning else msg.reasoningContent
                                val linkedVideo = msg.videoTaskId?.let { vid ->
                                    state.videoTasks.firstOrNull { it.id == vid }
                                }

                                if (msg.role == "user") {
                                    UserMessageItem(
                                        message = msg,
                                        onAttachmentClick = { previewAttachment = it }
                                    )
                                } else {
                                    val isThisSpeaking = ttsState.activeMessageId == msg.id && ttsState.isSpeaking
                                    val isThisSynth = ttsState.activeMessageId == msg.id && ttsState.isSynthesizing
                                    AssistantMessageItem(
                                        message = msg,
                                        displayText = displayText,
                                        displayReasoning = displayReasoning,
                                        showReasoning = state.preferences.showReasoning,
                                        isStreaming = isThisStreaming,
                                        isSpeaking = isThisSpeaking,
                                        isSynthesizingVoice = isThisSynth,
                                        linkedVideoTask = linkedVideo,
                                        linkedZipExport = state.messageZipExports[msg.id],
                                        onPlayVideo = { activeVideoPlayer = it },
                                        onDeleteVideo = onDeleteVideoTask,
                                        onOpenWorkspace = { onNavigate(AppScreen.WORKSPACE) },
                                        onOpenUrl = onOpenUrl,
                                        imageFetchConfig = imageFetchConfig,
                                        onSpeakToggle = { onSpeakMessage(msg.id, displayText) },
                                        onRegenerate = { onRegenerateMessage(msg) },
                                        onDelete = { onDeleteMessage(msg.id) }
                                    )
                                }
                            }
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showScrollToBottom && state.messages.isNotEmpty(),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 14.dp, bottom = 12.dp)
                        ) {
                            SmallFloatingActionButton(
                                onClick = {
                                    scope.launch {
                                        if (state.messages.isNotEmpty()) {
                                            listState.animateScrollToItem(state.messages.lastIndex)
                                        }
                                    }
                                },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("scroll_to_bottom_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "回到底部",
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = state.pendingCleanupPlan != null) {
                    state.pendingCleanupPlan?.let { plan ->
                        CleanupConfirmCard(
                            plan = plan,
                            previewHint = state.pendingCleanupHint,
                            onConfirm = onConfirmCleanup,
                            onConfirmDeleteAll = onConfirmCleanupDeleteAll,
                            onDismiss = onDismissCleanup,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = ttsState.isSpeaking || ttsState.isSynthesizing) {
                    VoicePlaybackBar(
                        statusText = ttsState.currentStatusText.ifBlank {
                            if (ttsState.isSynthesizing) "正在准备语音..." else "正在自然朗读..."
                        },
                        isSynthesizing = ttsState.isSynthesizing,
                        onOpenSettings = { onNavigate(AppScreen.SETTINGS) },
                        onStop = onStopSpeaking
                    )
                }

                if (state.isImportingAttachment) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                AnimatedVisibility(visible = voiceState.isListening || voiceState.isProcessing || voiceState.errorMessage != null) {
                    VoiceListeningBar(
                        voiceState = voiceState,
                        sttMode = state.preferences.sttMode,
                        onSttModeChange = { mode ->
                            onSttModeChange(mode)
                            voiceController.clearError()
                        },
                        onLanguageChange = { mode ->
                            onSttLanguageChange(mode)
                            voiceController.setLanguageMode(mode)
                        },
                        onOpenSherpaSettings = {
                            voiceController.clearError()
                            onNavigate(AppScreen.SETTINGS)
                        },
                        onOpenSystemFallback = {
                            voiceController.clearError()
                            runCatching {
                                systemSpeechLauncher.launch(
                                    VoiceInputController.buildRecognizerIntent(voiceState.languageMode)
                                )
                            }.onFailure {
                                onShowToast("设备暂未提供系统语音弹窗")
                            }
                        },
                        onStopOrDismiss = {
                            if (voiceState.isListening) voiceController.stop()
                            else if (voiceState.isProcessing) voiceController.cancel()
                            else voiceController.clearError()
                        }
                    )
                }

                // Multimodal Bottom Composer
                ChatComposerBar(
                    text = inputText,
                    onTextChange = { inputText = it },
                    composerMode = state.composerMode,
                    onModeChange = onComposerModeChange,
                    supportsVideo = state.activeProvider?.supportsVideo == true,
                    attachments = state.pendingAttachments,
                    onRemoveAttachment = onRemoveAttachment,
                    onPreviewAttachment = { previewAttachment = it },
                    isStreaming = state.isStreaming,
                    isListeningVoice = voiceState.isListening,
                    voiceLanguageShort = voiceState.languageMode.shortLabel,
                    onAttachClick = { showAttachSheet = true },
                    onMicClick = { onMicClick() },
                    onVoiceCallClick = { onLaunchLiveCall(LiveCallMode.VOICE_CALL) },
                    onVideoCallClick = { onLaunchLiveCall(LiveCallMode.VIDEO_CALL) },
                    onBrowserClick = { onNavigate(AppScreen.BROWSER) },
                    onSendClick = {
                        if (voiceState.isListening) voiceController.stop()
                        val toSend = inputText
                        inputText = ""
                        onSendMessage(toSend)
                    },
                    onStopClick = onStopStreaming
                )
            }
        }
    }

    if (showAttachSheet) {
        AttachmentPickerSheet(
            onDismiss = { showAttachSheet = false },
            onTakePhoto = { launchDirectPhotoCapture() },
            onRecordVideo = { launchDirectVideoCapture() },
            onPickImage = {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickDocument = {
                docPicker.launch(
                    arrayOf(
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/pdf",
                        "text/*",
                        "application/json",
                        "application/xml",
                        "application/octet-stream"
                    )
                )
            },
            onPickCodeFile = {
                codePicker.launch(arrayOf("*/*"))
            },
            onPasteCode = { showPasteCodeDialog = true }
        )
    }

    if (showPasteCodeDialog) {
        PasteCodeDialog(
            onDismiss = { showPasteCodeDialog = false },
            onConfirm = onAddPastedCode
        )
    }

    if (showModelSwitcher) {
        ModelSwitcherSheet(
            providers = state.providers,
            activeProviderId = state.activeProvider?.id,
            activeModel = state.activeModel,
            autoRouteEnabled = state.preferences.autoRouteEnabled,
            healthRecords = state.healthRecords,
            onOpenHealthManager = { showHealthSheet = true },
            onToggleAutoRoute = onToggleAutoRoute,
            onSelect = onSelectProviderModel,
            onManageProviders = { onNavigate(AppScreen.PROVIDERS) },
            onDismiss = { showModelSwitcher = false }
        )
    }

    if (showHealthSheet) {
        ModelHealthSheet(
            providers = state.providers,
            healthRecords = state.healthRecords,
            recheckHours = state.preferences.modelRecheckHours,
            isProbing = state.isProbingHealth,
            probeProgressText = state.healthProbeProgress,
            onRecheckHoursChange = onRecheckHoursChange,
            onRecheckAllDue = onRecheckAllHealth,
            onRecheckSingle = onRecheckSingleHealth,
            onReleaseSingle = onReleaseSingleHealth,
            onReleaseAll = onReleaseAllHealth,
            onToggleManualDisable = onToggleManualDisable,
            onDismiss = { showHealthSheet = false }
        )
    }

    previewAttachment?.let { att ->
        AttachmentPreviewDialog(attachment = att, onDismiss = { previewAttachment = null })
    }

    activeVideoPlayer?.let { task ->
        VideoPlayerDialog(task = task, onDismiss = { activeVideoPlayer = null })
    }

    renameTarget?.let { conv ->
        var newTitle by remember(conv.id) { mutableStateOf(conv.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("对话操作") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("重命名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilterChip(
                        selected = conv.pinned,
                        onClick = {
                            onTogglePinConversation(conv.id, !conv.pinned)
                            renameTarget = null
                        },
                        leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (conv.pinned) "取消置顶" else "置顶该对话") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onRenameConversation(conv.id, newTitle)
                    renameTarget = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ChatTopBar(
    providerName: String?,
    modelName: String,
    autoRouteEnabled: Boolean,
    isKeyReady: Boolean,
    onMenuClick: () -> Unit,
    onModelPillClick: () -> Unit,
    onVoiceCallClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onProvidersClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onMenuClick,
            modifier = Modifier.testTag("top_menu_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = stringResource(R.string.desc_menu),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onModelPillClick)
                    .testTag("model_switcher_pill"),
                shape = RoundedCornerShape(999.dp),
                color = if (autoRouteEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (autoRouteEnabled) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "万阳智能路由已开启",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isKeyReady) StatusGreen else StatusAmber)
                        )
                    }
                    Text(
                        text = when {
                            autoRouteEnabled -> "万阳路由"
                            modelName.isNotBlank() -> modelName
                            else -> providerName ?: "点击配置 API"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 148.dp)
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        IconButton(
            onClick = onVoiceCallClick,
            modifier = Modifier.testTag("top_voice_call_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Call,
                contentDescription = "实时语音/视频通话",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        IconButton(
            onClick = onNewChatClick,
            modifier = Modifier.testTag("top_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.AddComment,
                contentDescription = stringResource(R.string.desc_new_chat),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        IconButton(
            onClick = onProvidersClick,
            modifier = Modifier.testTag("top_providers_button")
        ) {
            Box {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = stringResource(R.string.desc_providers),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isKeyReady) StatusGreen else StatusAmber)
                        .align(Alignment.TopEnd)
                )
            }
        }
    }
}

@Composable
private fun EmptyChatWelcome(
    hasActiveProvider: Boolean,
    onSetupApiClick: () -> Unit,
    onOpenVideoStudio: () -> Unit,
    onStartVoiceCall: () -> Unit,
    onStartVideoCall: () -> Unit,
    onQuickPrompt: (String, Boolean) -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_chat_orb)
    } else null

    LazyColumn(
        overscrollEffect = null,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(CircleShape)
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                        CircleShape
                    )
            ) {
                AsyncImage(
                    model = R.drawable.img_empty_chat_orb,
                    contentDescription = stringResource(R.string.desc_empty_orb),
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        item {
            Text(
                text = "OmniChat 多协议工作台",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "自由接入 OpenAI、Google Gemini、Claude、DeepSeek 或任意兼容接口 · 支持代码/文件上传与视频生成",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (!hasActiveProvider) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            RoundedCornerShape(18.dp)
                        )
                        .clickable(onClick = onSetupApiClick)
                        .testTag("empty_setup_api_card"),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "先配置你的 API 地址与 Key",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "密钥仅加密保存在本机 Keystore 中，直连官方或自建接口",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickSuggestionCard(
                        icon = Icons.Rounded.Call,
                        title = "实时语音电话",
                        prompt = "语音通话",
                        onClick = { onStartVoiceCall() },
                        modifier = Modifier.weight(1f)
                    )
                    QuickSuggestionCard(
                        icon = Icons.Rounded.Videocam,
                        title = "视频识物解答",
                        prompt = "视频识别",
                        onClick = { onStartVideoCall() },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickSuggestionCard(
                        icon = Icons.Rounded.Code,
                        title = "审查代码",
                        prompt = "请帮我审查这段代码的性能瓶颈、边界条件和可维护性，并给出优化后的完整代码。",
                        onClick = { onQuickPrompt(it, false) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickSuggestionCard(
                        icon = Icons.Rounded.Description,
                        title = "总结文档",
                        prompt = "请总结我上传文件的核心观点，用结构化清单输出关键数据和待办建议。",
                        onClick = { onQuickPrompt(it, false) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickSuggestionCard(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "润色翻译",
                        prompt = "请将下面内容翻译为地道自然的中文与英文双语对照版本。",
                        onClick = { onQuickPrompt(it, false) },
                        modifier = Modifier.weight(1f)
                    )
                    QuickSuggestionCard(
                        icon = Icons.Rounded.MovieCreation,
                        title = "视频工坊",
                        prompt = "赛博朋克雨夜东京街头，霓虹倒映在湿润沥青路面，镜头缓缓推进，电影级光影 4K",
                        onClick = {
                            if (hasActiveProvider) onQuickPrompt(it, true)
                            else onOpenVideoStudio()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickSuggestionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    prompt: String,
    onClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick(prompt) },
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UserMessageItem(
    message: MessageEntity,
    onAttachmentClick: (ChatAttachment) -> Unit
) {
    val attachments = remember(message.attachmentsJson) { ChatAttachment.listFromJson(message.attachmentsJson) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (attachments.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                reverseLayout = true
            ) {
                items(attachments, key = { it.id }) { att ->
                    if (att.type == AttachmentType.IMAGE && File(att.localPath).exists()) {
                        AsyncImage(
                            model = File(att.localPath),
                            contentDescription = att.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(110.dp)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onAttachmentClick(att) }
                        )
                    } else {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onAttachmentClick(att) },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (att.type == AttachmentType.CODE) Icons.Rounded.Code
                                    else Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column {
                                    Text(
                                        text = att.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 160.dp)
                                    )
                                    Text(
                                        text = buildString {
                                            append(formatFileSize(att.sizeBytes))
                                            if (att.lineCount > 0) append(" · ${att.lineCount} 行")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (message.content.isNotBlank()) {
            Surface(
                modifier = Modifier.widthIn(max = 310.dp),
                shape = RoundedCornerShape(18.dp, 4.dp, 18.dp, 18.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                SelectionContainer {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageItem(
    message: MessageEntity,
    displayText: String,
    displayReasoning: String,
    showReasoning: Boolean,
    isStreaming: Boolean,
    isSpeaking: Boolean,
    isSynthesizingVoice: Boolean,
    linkedVideoTask: VideoTaskEntity?,
    linkedZipExport: RepackResult?,
    onPlayVideo: (VideoTaskEntity) -> Unit,
    onDeleteVideo: (String) -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenUrl: (String) -> Unit = {},
    imageFetchConfig: WebFetchConfig = WebFetchConfig(),
    onSpeakToggle: () -> Unit,
    onRegenerate: () -> Unit,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = message.modelUsed.ifBlank { "AI 助手" },
                fontFamily = JetBrainsMono,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (!isStreaming && (message.latencyMs > 0 || message.tokenHint.isNotBlank())) {
                Text(
                    text = buildString {
                        if (message.latencyMs > 0) append("${String.format("%.1f", message.latencyMs / 1000.0)}s")
                        if (message.tokenHint.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(message.tokenHint)
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }

        if (showReasoning && displayReasoning.isNotBlank()) {
            ReasoningAccordion(
                reasoning = displayReasoning,
                isStreaming = isStreaming && displayText.isBlank()
            )
        }

        if (isStreaming && displayText.isBlank()) {
            StreamingPulseDots()
        } else if (message.isError) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                SelectionContainer {
                    Text(
                        text = displayText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            SelectionContainer {
                MarkdownMessageBody(
                    content = displayText,
                    onOpenUrl = onOpenUrl,
                    imageFetchConfig = imageFetchConfig
                )
            }
        }

        if (linkedVideoTask != null) {
            VideoTaskCard(
                task = linkedVideoTask,
                onPlayClick = onPlayVideo,
                onDeleteClick = { onDeleteVideo(linkedVideoTask.id) }
            )
        }

        if (linkedZipExport != null) {
            ZipExportCard(
                export = linkedZipExport,
                onOpenWorkspace = onOpenWorkspace
            )
        }

        if (!isStreaming && displayText.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onSpeakToggle,
                    modifier = Modifier.testTag("message_speak_button")
                ) {
                    when {
                        isSynthesizingVoice -> CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        isSpeaking -> Icon(
                            imageVector = Icons.Rounded.StopCircle,
                            contentDescription = stringResource(R.string.desc_stop_speak),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                        else -> Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = stringResource(R.string.desc_speak),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(displayText))
                        copied = true
                    }
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.desc_copy),
                        tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRegenerate) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.desc_regenerate),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.desc_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VoicePlaybackBar(
    statusText: String,
    isSynthesizing: Boolean,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isSynthesizing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "语音设置",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onStop,
                modifier = Modifier.testTag("voice_bar_stop_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.StopCircle,
                    contentDescription = stringResource(R.string.desc_stop_speak),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun StreamingPulseDots() {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "dot_alpha"
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(vertical = 8.dp)
    ) {
        repeat(3) { idx ->
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .alpha((alpha + idx * 0.2f).coerceIn(0.2f, 1f))
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}

@Composable
private fun VoiceListeningBar(
    voiceState: VoiceInputState,
    sttMode: SttMode,
    onSttModeChange: (SttMode) -> Unit,
    onLanguageChange: (VoiceLanguageMode) -> Unit,
    onOpenSherpaSettings: () -> Unit,
    onOpenSystemFallback: () -> Unit,
    onStopOrDismiss: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = when {
            voiceState.remainingSeconds in 1..10 ->
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.96f)
            voiceState.isListening || voiceState.isProcessing ->
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f)
            else -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.9f)
        },
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (voiceState.isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = if (voiceState.isListening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = null,
                        tint = when {
                            voiceState.remainingSeconds in 1..10 -> MaterialTheme.colorScheme.error
                            voiceState.isListening -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = when {
                        voiceState.isProcessing -> voiceState.statusHint.ifBlank { "正在识别语音..." }
                        voiceState.partialText.isNotBlank() -> voiceState.partialText
                        voiceState.isListening -> "正在聆听（${sttMode.shortLabel} · ${voiceState.languageMode.shortLabel} · 最长 ${VoiceInputController.formatDuration(voiceState.maxDurationSeconds)}）"
                        else -> voiceState.errorMessage.orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        voiceState.remainingSeconds in 1..10 -> MaterialTheme.colorScheme.error
                        voiceState.isListening || voiceState.isProcessing -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onErrorContainer
                    },
                    maxLines = if (voiceState.errorMessage != null) 6 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (voiceState.isListening && voiceState.elapsedSeconds > 0) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (voiceState.remainingSeconds in 1..10) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        }
                    ) {
                        Text(
                            text = if (voiceState.remainingSeconds in 1..10) {
                                "滴 ${voiceState.remainingSeconds}s"
                            } else {
                                VoiceInputController.formatDuration(voiceState.elapsedSeconds)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (voiceState.remainingSeconds in 1..10) {
                                MaterialTheme.colorScheme.onError
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (voiceState.suggestDownloadSherpa) {
                    TextButton(onClick = onOpenSherpaSettings) {
                        Text("下载离线包", fontSize = 12.sp)
                    }
                }
                if (voiceState.needsSystemFallback) {
                    TextButton(onClick = onOpenSystemFallback) {
                        Text("系统语音", fontSize = 12.sp)
                    }
                }
                IconButton(onClick = onStopOrDismiss) {
                    Icon(
                        imageVector = if (voiceState.isListening) Icons.Rounded.StopCircle else Icons.Rounded.Close,
                        contentDescription = if (voiceState.isListening) "结束录音" else "关闭提示",
                        tint = if (voiceState.isListening || voiceState.isProcessing) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SttMode.entries.forEach { mode ->
                    FilterChip(
                        selected = sttMode == mode,
                        onClick = { onSttModeChange(mode) },
                        label = { Text(mode.shortLabel, fontSize = 11.sp) }
                    )
                }
            }

            if (voiceState.isListening) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VoiceLanguageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = voiceState.languageMode == mode,
                            onClick = { onLanguageChange(mode) },
                            label = { Text(mode.label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    composerMode: ComposerMode,
    onModeChange: (ComposerMode) -> Unit,
    supportsVideo: Boolean,
    attachments: List<ChatAttachment>,
    onRemoveAttachment: (String) -> Unit,
    onPreviewAttachment: (ChatAttachment) -> Unit,
    isStreaming: Boolean,
    isListeningVoice: Boolean,
    voiceLanguageShort: String,
    onAttachClick: () -> Unit,
    onMicClick: () -> Unit,
    onVoiceCallClick: () -> Unit,
    onVideoCallClick: () -> Unit,
    onBrowserClick: () -> Unit = {},
    onSendClick: () -> Unit,
    onStopClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(visible = attachments.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(attachments, key = { it.id }) { att ->
                        Box {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clickable { onPreviewAttachment(att) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = 28.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (att.type == AttachmentType.IMAGE && File(att.localPath).exists()) {
                                        AsyncImage(
                                            model = File(att.localPath),
                                            contentDescription = att.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp))
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (att.type == AttachmentType.CODE) Icons.Rounded.Code
                                            else Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = att.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 120.dp)
                                        )
                                        Text(
                                            text = formatFileSize(att.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onRemoveAttachment(att.id) },
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.desc_remove_attachment),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = composerMode == ComposerMode.CHAT,
                    onClick = { onModeChange(ComposerMode.CHAT) },
                    label = { Text("对话") },
                    leadingIcon = {
                        Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    modifier = Modifier.testTag("mode_chat_chip")
                )
                FilterChip(
                    selected = composerMode == ComposerMode.VIDEO,
                    onClick = { onModeChange(ComposerMode.VIDEO) },
                    label = { Text(if (supportsVideo) "视频生成" else "视频生成 · 需配置") },
                    leadingIcon = {
                        Icon(Icons.Rounded.MovieCreation, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    modifier = Modifier.testTag("mode_video_chip")
                )
                FilterChip(
                    selected = false,
                    onClick = onVoiceCallClick,
                    label = { Text("语音通话") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Call, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    modifier = Modifier.testTag("mode_voice_call_chip")
                )
                FilterChip(
                    selected = false,
                    onClick = onVideoCallClick,
                    label = { Text("视频识物") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Videocam, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    modifier = Modifier.testTag("mode_video_call_chip")
                )
                FilterChip(
                    selected = false,
                    onClick = onBrowserClick,
                    label = { Text("网页") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    modifier = Modifier.testTag("mode_browser_chip")
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                IconButton(
                    onClick = onAttachClick,
                    modifier = Modifier.testTag("composer_attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.desc_attach),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp, horizontal = 4.dp)
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = if (composerMode == ComposerMode.VIDEO)
                                "描述你想生成的视频画面（可附带参考图）..."
                            else "输入消息，或点右侧麦克风语音输入...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("composer_text_input")
                    )
                }

                IconButton(
                    onClick = onMicClick,
                    modifier = Modifier.testTag("composer_mic_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (isListeningVoice) MaterialTheme.colorScheme.error.copy(alpha = 0.2f)
                                else MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isListeningVoice) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = "语音输入（$voiceLanguageShort）",
                            tint = if (isListeningVoice) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                val canSend = text.isNotBlank() || attachments.isNotEmpty()
                IconButton(
                    onClick = { if (isStreaming) onStopClick() else if (canSend) onSendClick() },
                    enabled = isStreaming || canSend,
                    modifier = Modifier.testTag(if (isStreaming) "composer_stop_button" else "composer_send_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isStreaming -> MaterialTheme.colorScheme.error
                                    canSend -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isStreaming) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                            contentDescription = if (isStreaming) stringResource(R.string.desc_stop)
                            else stringResource(R.string.desc_send),
                            tint = when {
                                isStreaming -> MaterialTheme.colorScheme.onError
                                canSend -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
