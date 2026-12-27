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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    val sherpaTtsState by viewModel.sherpaTtsState.collectAsStateWithLifecycle()
    val sherpaState by viewModel.sherpaState.collectAsStateWithLifecycle()
    val sttRuntimeStatus by viewModel.sttRuntimeStatus.collectAsStateWithLifecycle()
    val liveCallState by viewModel.liveCallState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showYuyiSplash by rememberSaveable { mutableStateOf(true) }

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
                        onComposerModeChange = viewModel::setComposerMode,
                        onImportAttachment = viewModel::importAttachment,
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
                        onShowToast = viewModel::showToast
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
                        hasSiliconFlowProviderKey = viewModel.findSiliconFlowProviderForTts() != null,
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
                        onReuseSiliconFlowForTts = viewModel::reuseSiliconFlowForTts,
                        onPreviewVoice = { viewModel.previewVoice() },
                        onRetryVoiceAfterResetCooldown = viewModel::retryVoiceAfterResetCooldown,
                        onStopVoice = viewModel::stopSpeaking,
                        sherpaTtsState = sherpaTtsState,
                        onSherpaTtsSpeakerChange = viewModel::updateSherpaTtsSpeakerId,
                        onSherpaTtsDownloadConfigChange = viewModel::updateSherpaTtsDownloadConfig,
                        onDownloadSherpaTts = viewModel::downloadSherpaTtsModel,
                        onCancelSherpaTtsDownload = viewModel::cancelSherpaTtsDownload,
                        onDeleteSherpaTtsModel = viewModel::deleteSherpaTtsModel,
                        sherpaState = sherpaState,
                        sttRuntimeStatus = sttRuntimeStatus,
                        onSttModeChange = viewModel::updateSttMode,
                        onSttLanguageChange = viewModel::updateSttLanguageMode,
                        onSherpaDownloadConfigChange = viewModel::updateSherpaDownloadConfig,
                        onDownloadOrUpdateSherpa = viewModel::downloadOrUpdateSherpaModel,
                        onCheckSherpaUpdate = viewModel::checkSherpaModelUpdate,
                        onCancelSherpaDownload = viewModel::cancelSherpaDownload,
                        onDeleteSherpaModel = viewModel::deleteSherpaModel,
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
                    onDismissError = viewModel.liveCallController::clearErrorNotice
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
        }
    }
}
