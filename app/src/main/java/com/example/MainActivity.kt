package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.browser.WebFetchHelper
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppScreen
import com.example.ui.OmniChatViewModel
import com.example.ui.components.YuyiSplashOverlay
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.LiveCallOverlay
import com.example.ui.screens.ProvidersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VideoStudioScreen
import com.example.ui.screens.WorkspaceScreen
import com.example.ui.theme.OmniChatTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OmniChatRoot()
        }
    }
}

@Composable
fun OmniChatRoot(viewModel: OmniChatViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ttsState by viewModel.ttsState.collectAsStateWithLifecycle()
    val sherpaState by viewModel.sherpaState.collectAsStateWithLifecycle()
    val sttRuntimeStatus by viewModel.sttRuntimeStatus.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val liveCallState by viewModel.liveCallState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showYuyiSplash by rememberSaveable { mutableStateOf(true) }
    var lastCrashReport by remember { mutableStateOf(OmniChatApplication.getLastCrashReport(context)) }

    LaunchedEffect(state.toastMessage) {
        state.toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    OmniChatTheme(themeMode = state.preferences.themeMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            Crossfade(
                targetState = state.currentScreen,
                label = "screen_crossfade"
            ) { screen ->
                when (screen) {
                    AppScreen.CHAT -> ChatScreen(
                        state = state,
                        ttsState = ttsState,
                        onNavigate = viewModel::navigateTo,
                        onNewChat = viewModel::startNewChat,
                        onSelectConversation = viewModel::selectConversation,
                        onRenameConversation = viewModel::renameConversation,
                        onTogglePinConversation = viewModel::togglePinConversation,
                        onDeleteConversation = viewModel::deleteConversation,
                        onSelectProviderModel = viewModel::selectProviderAndModel,
                        onToggleAutoRoute = viewModel::toggleAutoRoute,
                        onRecheckHoursChange = viewModel::updateRecheckHours,
                        onRecheckAllHealth = viewModel::recheckAllHealthModels,
                        onRecheckSingleHealth = viewModel::recheckSingleHealthModel,
                        onReleaseSingleHealth = viewModel::releaseHealthModel,
                        onReleaseAllHealth = viewModel::releaseAllHealthModels,
                        onToggleManualDisable = viewModel::toggleManualModelDisabled,
                        onComposerModeChange = viewModel::setComposerMode,
                        onImportAttachment = viewModel::importAttachment,
                        onImportAttachments = viewModel::importAttachments,
                        onAddPastedCode = viewModel::addPastedCode,
                        onRemoveAttachment = viewModel::removePendingAttachment,
                        onSendMessage = viewModel::sendMessage,
                        onStopStreaming = viewModel::stopStreaming,
                        onRegenerateMessage = viewModel::regenerateMessage,
                        onDeleteMessage = viewModel::deleteMessage,
                        onDeleteVideoTask = viewModel::deleteVideoTask,
                        onSpeakMessage = viewModel::speakMessage,
                        onStopSpeaking = viewModel::stopSpeaking,
                        onConfirmCleanup = { viewModel.confirmCleanupPlan(forceDeleteAllFiles = false) },
                        onConfirmCleanupDeleteAll = { viewModel.confirmCleanupPlan(forceDeleteAllFiles = true) },
                        onDismissCleanup = viewModel::dismissCleanupPlan,
                        onResolvePendingWeather = viewModel::resolvePendingWeatherAfterPermission,
                        sttCoordinator = viewModel.sttCoordinator,
                        onSttModeChange = viewModel::updateSttMode,
                        onSttLanguageChange = viewModel::updateSttLanguageMode,
                        onStartLiveCall = viewModel::startLiveCall,
                        onShowToast = viewModel::showToast,
                        onOpenUrl = { rawUrl ->
                            if (WebFetchHelper.isSafeHttpUrl(rawUrl)) {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)))
                                }.onFailure {
                                    viewModel.showToast("未找到系统浏览器")
                                }
                            } else {
                                viewModel.showToast("仅支持打开 http/https 安全链接")
                            }
                        },
                        imageFetchConfig = viewModel.buildWebFetchConfig()
                    )

                    AppScreen.PROVIDERS -> ProvidersScreen(
                        providers = state.providers,
                        onBack = { viewModel.navigateTo(AppScreen.CHAT) },
                        onSaveProvider = viewModel::saveProvider,
                        onDeleteProvider = viewModel::deleteProvider,
                        onSetActiveProvider = viewModel::setActiveProvider,
                        onTestConnection = viewModel::testProviderConnection,
                        onFetchModels = viewModel::fetchModelsForConfig
                    )

                    AppScreen.VIDEO_STUDIO -> VideoStudioScreen(
                        providers = state.providers,
                        activeProvider = state.activeProvider,
                        videoTasks = state.videoTasks,
                        onBack = { viewModel.navigateTo(AppScreen.CHAT) },
                        onOpenProviders = { viewModel.navigateTo(AppScreen.PROVIDERS) },
                        onGenerate = viewModel::generateVideoInStudio,
                        onDeleteTask = viewModel::deleteVideoTask
                    )

                    AppScreen.WORKSPACE -> WorkspaceScreen(
                        summary = state.storageSummary,
                        conversationCount = state.conversations.size,
                        onBack = { viewModel.navigateTo(AppScreen.CHAT) },
                        onRefresh = viewModel::refreshStorageSummary,
                        onDeleteItem = viewModel::deleteWorkspaceItem,
                        onClearCategory = viewModel::clearWorkspaceCategory,
                        onPruneKeepLatest = viewModel::pruneKeepLatestFiles,
                        onKeepLatestConversations = viewModel::keepLatestConversations,
                        onClearTtsCache = viewModel::clearTtsCache
                    )

                    AppScreen.SETTINGS -> SettingsScreen(
                        preferences = state.preferences,
                        ttsState = ttsState,
                        hasActiveProviderKey = state.activeProvider?.apiKey?.isNotBlank() == true,
                        geminiProxySummary = viewModel.geminiTtsProxySummary(state.providers, state.activeProvider?.id),
                        conversationCount = state.conversations.size,
                        videoCount = state.videoTasks.size,
                        onBack = { viewModel.navigateTo(AppScreen.CHAT) },
                        onThemeChange = viewModel::updateThemeMode,
                        onStreamingChange = viewModel::updateStreamingEnabled,
                        onShowReasoningChange = viewModel::updateShowReasoning,
                        onSaveSystemPrompt = viewModel::updateGlobalSystemPrompt,
                        onTtsEngineChange = viewModel::updateTtsEngine,
                        onTtsAutoReadChange = viewModel::updateTtsAutoRead,
                        onTtsSkipCodeChange = viewModel::updateTtsSkipCode,
                        onTtsRateChange = viewModel::updateTtsRate,
                        onTtsPitchChange = viewModel::updateTtsPitch,
                        onTtsSystemVoiceChange = viewModel::updateTtsSystemVoice,
                        onTtsGeminiVoiceChange = viewModel::updateTtsGeminiVoice,
                        onTtsToneStyleChange = viewModel::updateTtsToneStyle,
                        onSaveTtsApiConfig = viewModel::saveTtsApiConfig,
                        onReuseActiveKeyForTts = viewModel::reuseActiveProviderKeyForTts,
                        onPreviewVoice = { viewModel.previewVoice() },
                        onRetryVoiceAfterResetCooldown = viewModel::retryVoiceAfterResetCooldown,
                        onStopVoice = viewModel::stopSpeaking,
                        sherpaState = sherpaState,
                        sttRuntimeStatus = sttRuntimeStatus,
                        onSttModeChange = viewModel::updateSttMode,
                        onSttLanguageChange = viewModel::updateSttLanguageMode,
                        onSttMaxDurationChange = viewModel::updateSttMaxDurationSeconds,
                        onSherpaDownloadConfigChange = viewModel::updateSherpaDownloadConfig,
                        onDownloadOrUpdateSherpa = viewModel::downloadOrUpdateSherpaModel,
                        onCheckSherpaUpdate = viewModel::checkSherpaModelUpdate,
                        onCancelSherpaDownload = viewModel::cancelSherpaDownload,
                        onDeleteSherpaModel = viewModel::deleteSherpaModel,
                        appUpdateState = appUpdateState,
                        onSaveAppUpdateConfig = viewModel::updateAppUpdateConfig,
                        onCheckAppUpdate = { url -> viewModel.checkAppUpdateManual(url) },
                        onDownloadAndInstallUpdate = viewModel::downloadAndInstallAppUpdate,
                        browserHasProxyPassword = state.browserHasProxyPassword,
                        browserHasGatewayToken = state.browserHasGatewayToken,
                        browserTesting = state.browserTesting,
                        browserTestMessage = state.browserTestMessage,
                        onSaveBrowserProxyConfig = viewModel::saveBrowserProxyConfig,
                        onTestBrowserProxy = { viewModel.testBrowserProxyConnection() },
                        onAutoWebSearchChange = viewModel::updateAutoWebSearchEnabled,
                        onSaveCustomHotwords = viewModel::updateCustomSttHotwords,
                        longTermMemories = state.longTermMemories,
                        onMemoryAutoLearnChange = viewModel::updateMemoryAutoLearn,
                        onAddManualMemory = viewModel::addManualMemory,
                        onToggleMemoryLock = viewModel::toggleMemoryLock,
                        onDeleteUnlockedMemory = viewModel::deleteUnlockedMemory,
                        onClearAllMemoriesConfirmed = viewModel::clearAllMemoriesConfirmed,
                        onShowToast = viewModel::showToast,
                        onClearAllHistory = viewModel::clearAllHistory
                    )
                }
            }

            if (liveCallState.isActive) {
                LiveCallOverlay(
                    state = liveCallState,
                    onEndCall = viewModel.liveCallController::endCall,
                    onSwitchMode = viewModel.liveCallController::switchMode,
                    onToggleMute = viewModel.liveCallController::toggleMute,
                    onToggleCameraFacing = viewModel.liveCallController::toggleCameraFacing,
                    onToggleAutoVision = viewModel.liveCallController::toggleAutoVisionScan,
                    onToggleFreeze = viewModel.liveCallController::toggleFrameFreeze,
                    onManualIdentify = viewModel.liveCallController::triggerManualVisionIdentify,
                    onInterruptSpeaking = viewModel.liveCallController::interruptSpeaking,
                    onFrameCaptured = viewModel.liveCallController::updateLatestCameraFrame,
                    onDismissError = viewModel.liveCallController::clearErrorNotice,
                    onMicPermissionGranted = viewModel.liveCallController::onMicPermissionGranted,
                    onForceFinishSpeaking = viewModel.liveCallController::forceFinishSpeaking
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 84.dp, start = 16.dp, end = 16.dp)
            )

            if (showYuyiSplash) {
                YuyiSplashOverlay(
                    onFinished = { showYuyiSplash = false }
                )
            }

            if (!showYuyiSplash && lastCrashReport != null) {
                val reportText = lastCrashReport.orEmpty()
                AlertDialog(
                    onDismissRequest = {
                        OmniChatApplication.clearLastCrashReport(context)
                        lastCrashReport = null
                    },
                    title = { Text("检测到上次异常退出记录") },
                    text = {
                        Text(
                            text = reportText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            ),
                            modifier = Modifier.verticalScroll(rememberScrollState())
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("OmniChat Crash Log", reportText))
                                OmniChatApplication.clearLastCrashReport(context)
                                lastCrashReport = null
                                viewModel.showToast("已复制错误日志，可直接粘贴反馈定位")
                            },
                            modifier = Modifier.testTag("crash_log_copy_button")
                        ) {
                            Text("复制日志")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                OmniChatApplication.clearLastCrashReport(context)
                                lastCrashReport = null
                            },
                            modifier = Modifier.testTag("crash_log_dismiss_button")
                        ) {
                            Text("忽略")
                        }
                    }
                )
            }
        }
    }
}
