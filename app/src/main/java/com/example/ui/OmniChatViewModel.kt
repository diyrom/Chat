package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.browser.BrowserProxyMode
import com.example.browser.WebFetchConfig
import com.example.browser.WebFetchHelper
import com.example.browser.WebSearchHelper
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.AttachmentHelper
import com.example.data.local.ConversationEntity
import com.example.data.local.KeyVault
import com.example.data.local.MessageEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.VideoTaskEntity
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import com.example.data.model.ProviderConfig
import com.example.data.model.VideoTaskStatus
import com.example.data.local.ChatCleanupAgent
import com.example.data.local.CleanupPlan
import com.example.data.local.RepackResult
import com.example.data.local.StorageSummary
import com.example.data.local.WorkspaceAgent
import com.example.data.local.WorkspaceItem
import com.example.data.local.WorkspaceItemKind
import com.example.data.local.WorkspaceManager
import com.example.data.model.formatFileSize
import com.example.data.model.maskApiKey
import com.example.data.remote.AiApiClient
import com.example.data.remote.ConnectionTestResult
import com.example.data.remote.StreamEvent
import com.example.data.remote.VideoApiClient
import com.example.data.repository.ChatRepository
import com.example.routing.AppCommand
import com.example.routing.AppControlAgent
import com.example.routing.AutoModelRouter
import com.example.routing.ModelCatalogInspector
import com.example.routing.ModelHealthManager
import com.example.routing.ModelHealthRecord
import com.example.routing.ModelHealthStatus
import com.example.routing.ProviderRefreshSummary
import com.example.routing.RecheckInterval
import com.example.routing.RouteCandidate
import com.example.routing.RouteTaskType
import com.example.memory.LongTermMemoryManager
import com.example.memory.MemoryCategory
import com.example.memory.MemoryEntry
import com.example.service.StreamingForegroundService
import com.example.data.model.ApiProtocol
import com.example.call.LiveCallController
import com.example.call.LiveCallMode
import com.example.call.LiveCallUiState
import com.example.speech.SherpaDownloadSource
import com.example.speech.SherpaModelUiState
import com.example.speech.SpeechTechNormalizer
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttRuntimeStatus
import com.example.speech.VoiceLanguageMode
import com.example.tts.GeminiTtsCandidate
import com.example.tts.GeminiTtsResolver
import com.example.tts.TtsEngineType
import com.example.tts.TtsManager
import com.example.tts.TtsPresets
import com.example.tts.TtsToneStyle
import com.example.tts.TtsUiState
import com.example.ui.theme.ThemeMode
import com.example.update.AppUpdateController
import com.example.update.AppUpdateUiState
import com.example.update.AppUpdater
import com.example.weather.WanyangIdentity
import com.example.weather.WeatherAssistant
import com.example.weather.WeatherIntent
import com.example.weather.WeatherResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.util.UUID

enum class AppScreen {
    CHAT,
    PROVIDERS,
    VIDEO_STUDIO,
    WORKSPACE,
    SETTINGS
}

enum class ComposerMode(val label: String) {
    CHAT("对话"),
    VIDEO("视频生成")
}

data class ActiveStreamState(
    val conversationId: String,
    val messageId: String,
    val text: String = "",
    val reasoning: String = ""
)

data class MainUiState(
    val currentScreen: AppScreen = AppScreen.CHAT,
    val composerMode: ComposerMode = ComposerMode.CHAT,
    val providers: List<ProviderConfig> = emptyList(),
    val activeProvider: ProviderConfig? = null,
    val activeModel: String = "",
    val conversations: List<ConversationEntity> = emptyList(),
    val currentConversationId: String? = null,
    val messages: List<MessageEntity> = emptyList(),
    val videoTasks: List<VideoTaskEntity> = emptyList(),
    val pendingAttachments: List<ChatAttachment> = emptyList(),
    val isImportingAttachment: Boolean = false,
    val activeStreams: Map<String, ActiveStreamState> = emptyMap(),
    val preferences: AppPreferences = AppPreferences(),
    val storageSummary: StorageSummary = StorageSummary(),
    val pendingCleanupPlan: CleanupPlan? = null,
    val pendingCleanupHint: String = "",
    val messageZipExports: Map<String, RepackResult> = emptyMap(),
    val healthRecords: Map<String, ModelHealthRecord> = emptyMap(),
    val longTermMemories: List<MemoryEntry> = emptyList(),
    val isProbingHealth: Boolean = false,
    val healthProbeProgress: String = "",
    val pendingWeatherRequestId: String? = null,
    val browserTesting: Boolean = false,
    val browserTestMessage: String = "",
    val browserHasProxyPassword: Boolean = false,
    val browserHasGatewayToken: Boolean = false,
    val toastMessage: String? = null
) {
    val isStreaming: Boolean
        get() = currentConversationId != null && activeStreams.containsKey(currentConversationId)
    val streamingMessageId: String?
        get() = currentConversationId?.let { activeStreams[it]?.messageId }
    val streamingText: String
        get() = currentConversationId?.let { activeStreams[it]?.text }.orEmpty()
    val streamingReasoning: String
        get() = currentConversationId?.let { activeStreams[it]?.reasoning }.orEmpty()
}

class OmniChatViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val keyVault = KeyVault(application)
    private val healthManager = ModelHealthManager.createAndroid(application)
    private val memoryManager = LongTermMemoryManager.createAndroid(application)
    private val repository = ChatRepository(
        providerDao = db.providerDao(),
        conversationDao = db.conversationDao(),
        messageDao = db.messageDao(),
        videoTaskDao = db.videoTaskDao(),
        keyVault = keyVault,
        preferencesStore = PreferencesStore(application)
    )

    val ttsManager: TtsManager = TtsManager(
        context = application,
        onError = { msg ->
            showToast(msg)
            val ts = ttsManager.state.value
            if (!ts.isSpeaking && !ts.isSynthesizing) {
                liveCallController.notifyTtsPlaybackFinished()
            }
        },
        onNotice = { msg -> showToast(msg) }
    )
    val ttsState: StateFlow<TtsUiState> = ttsManager.state

    val sttCoordinator = SttEngineCoordinator(application)
    val sherpaState: StateFlow<SherpaModelUiState> = sttCoordinator.sherpaManager.state
    val sttRuntimeStatus: StateFlow<SttRuntimeStatus> = sttCoordinator.status

    val appUpdateController = AppUpdateController(application)
    val appUpdateState: StateFlow<AppUpdateUiState> = appUpdateController.state

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val liveCallController = LiveCallController(
        context = application,
        sttCoordinator = sttCoordinator,
        sttModeProvider = { _uiState.value.preferences.sttMode },
        languageModeProvider = { _uiState.value.preferences.sttLanguageMode },
        onSendTurnToAi = { prompt, imageFile, isAutoScan, onStatusUpdate ->
            sendLiveCallTurn(prompt, imageFile, isAutoScan, onStatusUpdate)
        },
        onSpeakReply = { turnId, text -> speakMessage(turnId, text) },
        onStopSpeaking = { ttsManager.stop() },
        isTtsBusyProvider = {
            val t = ttsManager.state.value
            t.isSpeaking || t.isSynthesizing
        }
    )
    val liveCallState: StateFlow<LiveCallUiState> = liveCallController.state

    private var messagesJob: Job? = null
    private val activeStreamJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val pollingJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var didAutoRecheckThisSession = false
    private var didAutoCheckAppUpdateThisSession = false
    private var didRestoreLastConversation = false
    private var didPromptLocationThisSession = false
    private var pendingWeatherPrompt: String? = null
    private var pendingWeatherIntent: WeatherIntent? = null
    // Tracks failed provider::model pairs per conversation so Retry always advances to the next model
    private val failedKeysByConversation = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
    private val lastWebSearchContextByConversation = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    // Tracks last successful (providerId, model) per conversation to preserve context stability across follow-up turns
    private val lastSuccessfulByConversation = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private var lastWorkingVoiceCallCandidate: Pair<String, String>? = null
    private var lastWorkingVideoCallCandidate: Pair<String, String>? = null
    // Tracks failed provider::model pairs within an active live call session so it never rotates the same dead models
    private val callSessionFailedKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    // Tracks providers whose API key returned 401 during this session (cleared when provider is edited/saved)
    private val authFailedProviderIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val failedVideoProviderIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        observeState()
        refreshStorageSummary()
    }

    private fun observeState() {
        viewModelScope.launch {
            healthManager.records.collectLatest { map ->
                _uiState.update { it.copy(healthRecords = map) }
            }
        }
        viewModelScope.launch {
            memoryManager.memories.collectLatest { list ->
                _uiState.update { it.copy(longTermMemories = list) }
            }
        }
        viewModelScope.launch {
            repository.preferencesStore.preferencesFlow.collectLatest { prefs ->
                SpeechTechNormalizer.setCustomHotwords(prefs.customSttHotwords)
                _uiState.update { it.copy(preferences = prefs) }
                if (!didRestoreLastConversation) {
                    didRestoreLastConversation = true
                    if (_uiState.value.currentConversationId == null && prefs.lastConversationId != null) {
                        val exists = repository.getMessagesOnce(prefs.lastConversationId)
                        if (exists.isNotEmpty() || _uiState.value.conversations.any { it.id == prefs.lastConversationId }) {
                            selectConversation(prefs.lastConversationId)
                        }
                    }
                }
                if (!didAutoCheckAppUpdateThisSession) {
                    didAutoCheckAppUpdateThisSession = true
                    maybeAutoCheckAppUpdate(prefs)
                }
            }
        }
        refreshBrowserSecretFlags()
        viewModelScope.launch {
            repository.providersFlow.collectLatest { list ->
                val active = list.firstOrNull { it.isActive } ?: list.firstOrNull()
                _uiState.update { state ->
                    val model = if (state.activeProvider?.id == active?.id && state.activeModel.isNotBlank()) {
                        state.activeModel
                    } else {
                        active?.defaultModel.orEmpty()
                    }
                    state.copy(
                        providers = list,
                        activeProvider = active,
                        activeModel = model
                    )
                }
                if (!didAutoRecheckThisSession && list.isNotEmpty()) {
                    didAutoRecheckThisSession = true
                    maybeRunAutoHealthRecheck(list)
                }
            }
        }
        viewModelScope.launch {
            repository.conversationsFlow.collectLatest { list ->
                _uiState.update { it.copy(conversations = list) }
            }
        }
        viewModelScope.launch {
            repository.videoTasksFlow.collectLatest { list ->
                _uiState.update { it.copy(videoTasks = list) }
            }
        }
        viewModelScope.launch {
            var wasBusy = false
            ttsManager.state.collectLatest { ts ->
                val isBusy = ts.isSpeaking || ts.isSynthesizing
                if (wasBusy && !isBusy) {
                    liveCallController.notifyTtsPlaybackFinished()
                }
                wasBusy = isBusy
            }
        }
    }

    fun navigateTo(screen: AppScreen) {
        _uiState.update { it.copy(currentScreen = screen) }
    }

    fun setComposerMode(mode: ComposerMode) {
        _uiState.update { it.copy(composerMode = mode) }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun selectConversation(conversationId: String?) {
        messagesJob?.cancel()
        _uiState.update {
            it.copy(
                currentConversationId = conversationId,
                messages = emptyList(),
                currentScreen = AppScreen.CHAT
            )
        }
        viewModelScope.launch {
            repository.preferencesStore.setLastConversationId(conversationId)
        }
        if (conversationId != null) {
            messagesJob = viewModelScope.launch {
                repository.observeMessages(conversationId).collectLatest { msgs ->
                    _uiState.update { it.copy(messages = msgs) }
                }
            }
        }
    }

    fun startNewChat() {
        stopStreaming()
        messagesJob?.cancel()
        _uiState.update {
            it.copy(
                currentConversationId = null,
                messages = emptyList(),
                pendingAttachments = emptyList(),
                composerMode = ComposerMode.CHAT,
                currentScreen = AppScreen.CHAT
            )
        }
        viewModelScope.launch {
            repository.preferencesStore.setLastConversationId(null)
        }
    }

    fun renameConversation(id: String, title: String) {
        viewModelScope.launch {
            repository.renameConversation(id, title)
        }
    }

    fun togglePinConversation(id: String, pinned: Boolean) {
        viewModelScope.launch {
            repository.togglePinConversation(id, pinned)
        }
    }

    fun deleteConversation(id: String) {
        activeStreamJobs.remove(id)?.cancel()
        removeActiveStream(id)
        syncStreamingForegroundService()
        viewModelScope.launch {
            val deletedMessages = repository.getMessagesOnce(id)
            val remainingMessages = repository.getMessagesExcludingConversation(id)
            val linkedVideos = _uiState.value.videoTasks.filter { it.conversationId == id }
            val protectedPaths = _uiState.value.pendingAttachments.mapNotNull {
                it.localPath.takeIf(String::isNotBlank)
            }.toSet()

            linkedVideos.forEach { task ->
                pollingJobs.remove(task.id)?.cancel()
                repository.deleteVideoTask(task.id)
            }
            repository.deleteConversation(id)

            val (deletedCount, freedBytes) = WorkspaceManager.deleteConversationFiles(
                context = getApplication(),
                deletedMessages = deletedMessages,
                remainingMessages = remainingMessages,
                deletedVideoPaths = linkedVideos.map { it.localVideoPath },
                protectedPaths = protectedPaths
            )
            failedKeysByConversation.remove(id)
            lastSuccessfulByConversation.remove(id)
            if (_uiState.value.currentConversationId == id) {
                startNewChat()
            }
            refreshStorageSummary()
            if (deletedCount > 0) {
                showToast("已删除对话，并清理 $deletedCount 个关联文件（释放 ${formatFileSize(freedBytes)}）")
            } else {
                showToast("已删除对话")
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            stopStreaming()
            repository.clearAllConversations()
            repository.clearVideoTasks()
            val (deletedCount, freedBytes) = WorkspaceManager.clearAllUserFiles(getApplication())
            failedKeysByConversation.clear()
            lastWebSearchContextByConversation.clear()
            lastSuccessfulByConversation.clear()
            _uiState.update { it.copy(pendingAttachments = emptyList(), messageZipExports = emptyMap()) }
            startNewChat()
            refreshStorageSummary()
            showToast(
                if (deletedCount > 0) "已清空所有对话与 $deletedCount 个关联文件（释放 ${formatFileSize(freedBytes)}）"
                else "已清空所有对话与视频记录"
            )
        }
    }

    fun selectProviderAndModel(providerId: String, model: String) {
        viewModelScope.launch {
            repository.preferencesStore.setAutoRouteEnabled(false)
            repository.setActiveProvider(providerId)
            repository.updateProviderModel(providerId, model)
            _uiState.update { it.copy(activeModel = model) }
        }
    }

    fun toggleAutoRoute(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.setAutoRouteEnabled(enabled)
            val readyCount = _uiState.value.providers.count { it.hasKeyOrLocal }
            val msg = if (enabled) {
                if (readyCount > 0) "已开启「万阳」全自动智能路由（将从 $readyCount 个可用接口自动选型与故障回退）"
                else "已开启「万阳」全自动智能路由，请先添加至少一个 AI 接口"
            } else {
                "已切换为手动选择模型"
            }
            showToast(msg)
        }
    }

    fun saveProvider(config: ProviderConfig, onSaved: (() -> Unit)? = null) {
        viewModelScope.launch {
            val saved = repository.saveProvider(config)
            // Reset auth/failure exclusions after the user edits/updates this provider's key or URL
            authFailedProviderIds.remove(saved.id)
            failedVideoProviderIds.remove(saved.id)
            failedKeysByConversation.values.forEach { set ->
                set.removeAll { it.startsWith("${saved.id}::") }
            }
            callSessionFailedKeys.removeAll { it.startsWith("${saved.id}::") }
            _uiState.update {
                if (saved.isActive) it.copy(activeProvider = saved, activeModel = saved.defaultModel)
                else it
            }
            showToast("已保存「${saved.name}」")
            onSaved?.invoke()
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            repository.deleteProvider(id)
            healthManager.removeProviderRecords(id)
            authFailedProviderIds.remove(id)
            failedVideoProviderIds.remove(id)
            failedKeysByConversation.values.forEach { set ->
                set.removeAll { it.startsWith("${id}::") }
            }
            callSessionFailedKeys.removeAll { it.startsWith("${id}::") }
            lastSuccessfulByConversation.entries.removeAll { it.value.first == id }
            showToast("已删除接口配置")
        }
    }

    fun updateRecheckHours(hours: Int) {
        viewModelScope.launch {
            repository.preferencesStore.setModelRecheckHours(hours)
            val label = RecheckInterval.fromHours(hours).label
            showToast("已设置自动放风复检周期：$label")
        }
    }

    fun releaseHealthModel(key: String) {
        healthManager.releaseModel(key)
        callSessionFailedKeys.remove(key)
        showToast("已恢复启用该模型")
    }

    fun releaseAllHealthModels() {
        healthManager.releaseAllCooldowns(keepManualDisabled = true)
        callSessionFailedKeys.clear()
        showToast("已释放全部冷冻与今日停用模型（手动禁用列表已保留）")
    }

    fun toggleManualModelDisabled(providerId: String, model: String, disabled: Boolean) {
        val key = ModelHealthManager.makeKey(providerId, model)
        if (disabled) {
            healthManager.disableModel(providerId, model, "用户手动禁用")
            callSessionFailedKeys.add(key)
            lastSuccessfulByConversation.entries.removeIf { (_, pair) ->
                ModelHealthManager.makeKey(pair.first, pair.second) == key
            }
            if (lastWorkingVoiceCallCandidate == (providerId to model)) {
                lastWorkingVoiceCallCandidate = null
            }
            if (lastWorkingVideoCallCandidate == (providerId to model)) {
                lastWorkingVideoCallCandidate = null
            }
            showToast("已手动禁用「$model」，智能路由将不再调用")
        } else {
            healthManager.releaseModel(key)
            callSessionFailedKeys.remove(key)
            showToast("已恢复启用「$model」")
        }
    }

    fun recheckSingleHealthModel(record: ModelHealthRecord) {
        if (_uiState.value.isProbingHealth) return
        val provider = _uiState.value.providers.firstOrNull { it.id == record.providerId } ?: run {
            healthManager.releaseModel(record.key)
            showToast("对应接口已删除，已移除记录")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingHealth = true, healthProbeProgress = "复检中...") }
            healthManager.markProbed(record.key)
            val res = AiApiClient.probeModel(provider, record.model)
            res.fold(
                onSuccess = {
                    healthManager.recordSuccess(provider.id, record.model)
                    showToast("「${record.model}」已恢复正常，已放出小黑屋！")
                },
                onFailure = { err ->
                    val updated = healthManager.recordFailure(
                        provider.id,
                        record.model,
                        err.message ?: "复检失败"
                    )
                    val wait = updated?.let { ModelHealthManager.formatDurationCompact(it.remainingMs()) }.orEmpty()
                    showToast("「${record.model}」仍不可用，已顺延冷冻 $wait")
                }
            )
            _uiState.update { it.copy(isProbingHealth = false, healthProbeProgress = "") }
        }
    }

    fun recheckAllHealthModels() {
        if (_uiState.value.isProbingHealth) return
        val now = System.currentTimeMillis()
        val targets = healthManager.records.value.values.filter {
            !it.permanentlyDisabled &&
                it.status(now) == ModelHealthStatus.DUE_RECHECK
        }
        if (targets.isEmpty()) {
            showToast("当前没有到期需要复检的模型（手动禁用与禁闭中的模型不会自动复检）")
            return
        }
        runHealthProbeBatch(targets.take(12), isAuto = false)
    }

    fun updateAppUpdateConfig(url: String, autoCheck: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.setAppUpdateConfig(url, autoCheck)
            showToast("已保存更新源设置")
        }
    }

    fun updateMemoryAutoLearn(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.setMemoryAutoLearnEnabled(enabled)
            showToast(if (enabled) "已开启自动学习与跨对话永久记忆" else "已暂停自动学习（现有记忆仍受保护保留）")
        }
    }

    fun addManualMemory(content: String, category: MemoryCategory) {
        val saved = memoryManager.addManualMemory(content, category)
        if (saved != null) {
            showToast("已永久记住（已锁定保护，删对话不会丢失）")
        } else {
            showToast("请输入有效的记忆内容")
        }
    }

    fun toggleMemoryLock(id: String, locked: Boolean) {
        if (memoryManager.setLocked(id, locked)) {
            showToast(if (locked) "已锁定保护，防止误删" else "已解锁该条记忆，现可手动删除")
        }
    }

    fun deleteUnlockedMemory(id: String) {
        if (memoryManager.deleteIfUnlocked(id)) {
            showToast("已删除该条未锁定记忆")
        } else {
            showToast("该条记忆处于锁定保护状态，请先解锁再删除")
        }
    }

    fun clearAllMemoriesConfirmed() {
        memoryManager.clearAllExplicitlyConfirmed()
        showToast("已永久清空长期记忆库")
    }

    fun checkAppUpdateManual(rawUrl: String? = null) {
        viewModelScope.launch {
            val prefs = repository.preferencesStore.preferencesFlow.first()
            val url = (rawUrl ?: prefs.appUpdateUrl).trim().ifBlank { AppUpdater.DEFAULT_UPDATE_URL }
            if (url != prefs.appUpdateUrl) {
                repository.preferencesStore.setAppUpdateConfig(url, prefs.autoCheckAppUpdate)
            }
            repository.preferencesStore.setLastAppUpdateCheckAt(System.currentTimeMillis())
            val release = appUpdateController.check(url, silentIfUpToDate = false)
            if (release != null) {
                showToast("发现新版本 v${release.versionName}，可点击一键更新")
            }
        }
    }

    fun downloadAndInstallAppUpdate() {
        val release = appUpdateController.state.value.availableUpdate ?: return
        viewModelScope.launch {
            val msg = appUpdateController.downloadAndInstall(release)
            showToast(msg)
        }
    }

    private fun maybeAutoCheckAppUpdate(prefs: AppPreferences) {
        if (!prefs.autoCheckAppUpdate) return
        val now = System.currentTimeMillis()
        if ((now - prefs.lastAppUpdateCheckAt) < AppUpdater.AUTO_CHECK_INTERVAL_MS) return
        viewModelScope.launch {
            repository.preferencesStore.setLastAppUpdateCheckAt(now)
            val release = appUpdateController.check(prefs.appUpdateUrl, silentIfUpToDate = true)
            if (release != null) {
                showToast("检测到新版本 v${release.versionName}，可在「设置 → 软件更新」一键更新")
            }
        }
    }

    private fun maybeRunAutoHealthRecheck(providers: List<ProviderConfig>) {
        if (providers.none { it.hasKeyOrLocal }) return
        viewModelScope.launch {
            val prefs = repository.preferencesStore.preferencesFlow.first()
            val interval = RecheckInterval.fromHours(prefs.modelRecheckHours)
            if (interval == RecheckInterval.MANUAL) return@launch
            val now = System.currentTimeMillis()
            val due = healthManager.getModelsDueForRecheck(
                recheckIntervalMs = interval.durationMs,
                nowMs = now,
                maxBatch = 6
            )
            if (due.isEmpty()) return@launch
            // Throttle background sweeps so we don't spam APIs on every screen reopen
            val cooldownExpiredAny = due.any { it.cooldownUntil <= now }
            if (!cooldownExpiredAny && (now - prefs.lastAutoRecheckAt) < interval.durationMs) return@launch
            repository.preferencesStore.setLastAutoRecheckAt(now)
            runHealthProbeBatch(due, isAuto = true)
        }
    }

    private fun runHealthProbeBatch(targets: List<ModelHealthRecord>, isAuto: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingHealth = true, healthProbeProgress = "0/${targets.size}") }
            val providersMap = _uiState.value.providers.associateBy { it.id }
            var recovered = 0
            var stillBad = 0
            targets.forEachIndexed { idx, record ->
                _uiState.update { it.copy(healthProbeProgress = "${idx + 1}/${targets.size}") }
                val provider = providersMap[record.providerId]
                if (provider == null || !provider.hasKeyOrLocal) {
                    healthManager.releaseModel(record.key)
                    return@forEachIndexed
                }
                healthManager.markProbed(record.key)
                val res = AiApiClient.probeModel(provider, record.model)
                res.fold(
                    onSuccess = {
                        healthManager.recordSuccess(provider.id, record.model)
                        recovered++
                    },
                    onFailure = { err ->
                        healthManager.recordFailure(provider.id, record.model, err.message ?: "自动复检失败")
                        stillBad++
                    }
                )
            }
            _uiState.update { it.copy(isProbingHealth = false, healthProbeProgress = "") }
            if (!isAuto || recovered > 0) {
                showToast("复检完成：$recovered 个已恢复放出，$stillBad 个继续冷冻/关小黑屋")
            }
        }
    }

    fun setActiveProvider(id: String) {
        viewModelScope.launch {
            repository.setActiveProvider(id)
            val provider = repository.getProviderById(id)
            if (provider != null) {
                _uiState.update { it.copy(activeProvider = provider, activeModel = provider.defaultModel) }
                showToast("已切换至「${provider.name}」")
            }
        }
    }

    suspend fun testProviderConnection(config: ProviderConfig): ConnectionTestResult {
        val result = AiApiClient.testConnection(config)
        if (result.ok && result.discoveredModels.isNotEmpty() && config.id.isNotBlank()) {
            val existing = repository.getProviderById(config.id)
            if (existing != null) {
                repository.updateProviderModelsList(
                    config.id,
                    (existing.availableModels + result.discoveredModels).distinct()
                )
            }
        }
        return result
    }

    suspend fun fetchModelsForConfig(config: ProviderConfig): Result<List<String>> {
        return AiApiClient.fetchModels(config)
    }

    fun importAttachments(uris: List<Uri>, forceType: AttachmentType? = null) {
        if (uris.isEmpty()) return
        if (uris.size == 1) {
            importAttachment(uris.first(), forceType)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingAttachment = true) }
            val imported = mutableListOf<ChatAttachment>()
            var failCount = 0
            var lastErr: String? = null
            for (uri in uris) {
                val res = AttachmentHelper.importUri(getApplication(), uri, forceType)
                res.fold(
                    onSuccess = { imported.add(it) },
                    onFailure = { err ->
                        failCount++
                        lastErr = err.message
                    }
                )
            }
            _uiState.update {
                it.copy(
                    pendingAttachments = it.pendingAttachments + imported,
                    isImportingAttachment = false
                )
            }
            val msg = when {
                imported.isNotEmpty() && failCount == 0 -> "已添加 ${imported.size} 个附件"
                imported.isNotEmpty() -> "已添加 ${imported.size} 个附件（$failCount 个失败）"
                else -> lastErr ?: "导入文件失败"
            }
            showToast(msg)
        }
    }

    fun importAttachment(uri: Uri, forceType: AttachmentType? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingAttachment = true) }
            val result = AttachmentHelper.importUri(getApplication(), uri, forceType)
            result.fold(
                onSuccess = { att ->
                    _uiState.update {
                        it.copy(
                            pendingAttachments = it.pendingAttachments + att,
                            isImportingAttachment = false
                        )
                    }
                    showToast("已添加${att.type.label}：${att.name}")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isImportingAttachment = false) }
                    showToast(err.message ?: "导入文件失败")
                }
            )
        }
    }

    fun addPastedCode(fileName: String, language: String, code: String) {
        if (code.isBlank()) return
        viewModelScope.launch {
            val att = AttachmentHelper.createPastedCodeAttachment(getApplication(), fileName, language, code)
            _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + att) }
            showToast("已添加代码片段：${att.name}")
        }
    }

    fun removePendingAttachment(id: String) {
        _uiState.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == id })
        }
    }

    fun sendMessage(rawPrompt: String) {
        val state = _uiState.value
        val prompt = rawPrompt.trim()
        val attachments = state.pendingAttachments
        if (prompt.isEmpty() && attachments.isEmpty()) return
        if (state.isStreaming) return

        // Intercept pure single-intent cleanup, memory, control, identity, and weather requests locally.
        // Never hijack multi-part/mixed-topic messages and drop the user's remaining questions.
        if (attachments.isEmpty()) {
            val isMultiPart = WeatherAssistant.hasAdditionalTopic(prompt)
            val cleanupPlan = if (!isMultiPart) ChatCleanupAgent.detectCleanupIntent(prompt) else null
            if (cleanupPlan != null) {
                proposeCleanupPlan(cleanupPlan)
                return
            }
            if (LongTermMemoryManager.isBlockedClearMemoryCommand(prompt)) {
                replyLocallyAsWanyang(
                    prompt,
                    "长期记忆库已启用**防误删锁定保护**，无法通过对话框一句话直接清空，删除对话或清空全部聊天记录也不会影响它。若确实需要清理，请前往「偏好设置 → 长期记忆库（防误删）」完成解锁与二次验证。",
                    autoSpeak = false
                )
                return
            }
            if (!isMultiPart && LongTermMemoryManager.isMemoryQuery(prompt)) {
                replyLocallyAsWanyang(prompt, memoryManager.buildChatSummaryReport(), autoSpeak = false)
                return
            }
            val explicitRemember = LongTermMemoryManager.detectExplicitRemember(prompt)
            if (explicitRemember != null) {
                val saved = memoryManager.learnFromUserMessage(prompt)
                val note = saved.firstOrNull()?.content ?: explicitRemember
                if (!isMultiPart) {
                    replyLocallyAsWanyang(
                        prompt,
                        "好的，我已将这条内容存入**长期记忆库（已锁定保护）**：\n\n> $note\n\n以后不管你新开对话框、切换模型还是删除所有聊天记录，我都会记得。",
                        autoSpeak = false
                    )
                    return
                } else {
                    showToast("已存入长期记忆，正继续完整回答你的全部问题")
                }
            }
            val appCommand = AppControlAgent.detectCommand(prompt)
            if (appCommand != null && (!isMultiPart || appCommand is AppCommand.SetSystemPrompt)) {
                executeAppCommand(prompt, appCommand)
                return
            }
            if (!isMultiPart && WanyangIdentity.isIdentityQuestion(prompt)) {
                replyLocallyAsWanyang(prompt, WanyangIdentity.buildReply(), autoSpeak = false)
                return
            }
            val weatherIntent = if (!isMultiPart) WeatherAssistant.detectWeatherIntent(prompt) else null
            if (weatherIntent != null) {
                handleWeatherRequest(prompt, weatherIntent)
                return
            }
        }

        val readyProviders = state.providers.filter { it.hasKeyOrLocal }
        val autoRouteOn = state.preferences.autoRouteEnabled

        if (autoRouteOn) {
            if (readyProviders.isEmpty()) {
                showToast("请先添加并配置至少一个带 API Key 的接口")
                navigateTo(AppScreen.PROVIDERS)
                return
            }
            val wasVideoMode = state.composerMode == ComposerMode.VIDEO
            val detectedTask = AutoModelRouter.classifyIntent(
                prompt = prompt,
                attachments = attachments,
                isVideoMode = wasVideoMode
            )
            if (wasVideoMode && detectedTask != RouteTaskType.VIDEO_GEN) {
                _uiState.update { it.copy(composerMode = ComposerMode.CHAT) }
                showToast("已识别为问答咨询，自动切回对话模式")
            }

            // Route video requests automatically to any configured video-capable provider
            if (detectedTask == RouteTaskType.VIDEO_GEN) {
                val videoCandidates = AutoModelRouter.rankCandidates(
                    taskType = RouteTaskType.VIDEO_GEN,
                    providers = readyProviders,
                    activeProviderId = state.activeProvider?.id
                )
                val targetVideoProvider = videoCandidates.firstOrNull()?.provider
                    ?: state.activeProvider
                    ?: readyProviders.first()
                _uiState.update { it.copy(pendingAttachments = emptyList(), composerMode = ComposerMode.CHAT) }
                submitVideoFromChat(
                    provider = targetVideoProvider,
                    prompt = prompt,
                    referenceImage = attachments.firstOrNull { it.type == AttachmentType.IMAGE }
                )
                return
            }

            val routingTask = if (detectedTask == RouteTaskType.IMAGE_GEN) {
                showToast("当前版本暂未接入专用生图接口，已自动匹配对话模型帮你优化生图提示词")
                RouteTaskType.GENERAL_CHAT
            } else detectedTask

            val readyIds = readyProviders.map { it.id }.toSet()
            val activeConv = state.currentConversationId?.let { cid ->
                state.conversations.firstOrNull { it.id == cid }
            }
            val stickyPair = (state.currentConversationId?.let { lastSuccessfulByConversation[it] }
                ?: activeConv?.let { c ->
                    if (!c.providerId.isNullOrBlank() && !c.modelName.isNullOrBlank()) {
                        c.providerId to c.modelName
                    } else null
                })?.takeIf { it.first in readyIds }

            val stickinessBonus = if (stickyPair != null) {
                val stickyModel = stickyPair.second
                when (routingTask) {
                    RouteTaskType.GENERAL_CHAT, RouteTaskType.DOCUMENT -> 45
                    RouteTaskType.VISION -> if (AutoModelRouter.isVisionCapable(stickyModel)) 45 else 0
                    RouteTaskType.CODING -> if (AutoModelRouter.isCodingStrongModel(stickyModel)) 45 else 0
                    RouteTaskType.DEEP_REASONING -> if (AutoModelRouter.isReasoningModel(stickyModel)) 45 else 0
                    else -> 0
                }
            } else 0

            val candidates = AutoModelRouter.rankCandidates(
                taskType = routingTask,
                providers = readyProviders,
                activeProviderId = state.activeProvider?.id,
                healthRecords = state.healthRecords,
                excludedProviderIds = authFailedProviderIds,
                preferredProviderId = stickyPair?.first,
                preferredModel = stickyPair?.second,
                stickinessBonus = stickinessBonus
            ).ifEmpty {
                AutoModelRouter.rankCandidates(
                    taskType = routingTask,
                    providers = readyProviders,
                    activeProviderId = state.activeProvider?.id,
                    healthRecords = state.healthRecords,
                    preferredProviderId = stickyPair?.first,
                    preferredModel = stickyPair?.second,
                    stickinessBonus = stickinessBonus
                )
            }
            if (candidates.isEmpty()) {
                showToast("可用模型均在冷冻/小黑屋中，请打开「模型健康」复检或释放")
                return
            }
            val primary = candidates.first()
            _uiState.update { it.copy(pendingAttachments = emptyList()) }

            viewModelScope.launch {
                val convId = ensureConversation(
                    titleHint = prompt.ifEmpty { attachments.firstOrNull()?.name ?: "新对话" },
                    providerId = primary.provider.id,
                    modelName = primary.model
                )
                val userMsg = MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "user",
                    content = prompt,
                    attachmentsJson = ChatAttachment.listToJson(attachments),
                    timestamp = System.currentTimeMillis()
                )
                repository.upsertMessage(userMsg)
                repository.touchConversation(convId, primary.provider.id, primary.model)
                runAssistantStreamWithCandidates(convId, candidates, isAutoRoute = true)
            }
            return
        }

        val provider = state.activeProvider
        if (provider == null) {
            showToast("请先添加并配置一个 AI 接口（OpenAI / Gemini / DeepSeek 等）")
            navigateTo(AppScreen.PROVIDERS)
            return
        }
        if (!provider.hasKeyOrLocal) {
            showToast("请先为「${provider.name}」填写 API Key")
            navigateTo(AppScreen.PROVIDERS)
            return
        }

        if (state.composerMode == ComposerMode.VIDEO) {
            if (AutoModelRouter.isMetaQuestionOrInquiry(prompt)) {
                _uiState.update { it.copy(composerMode = ComposerMode.CHAT) }
                showToast("已识别为问答咨询，自动切回对话模式")
            } else {
                _uiState.update { it.copy(pendingAttachments = emptyList(), composerMode = ComposerMode.CHAT) }
                submitVideoFromChat(
                    provider = provider,
                    prompt = prompt,
                    referenceImage = attachments.firstOrNull { it.type == AttachmentType.IMAGE }
                )
                return
            }
        }

        val activeModel = state.activeModel.ifBlank { provider.defaultModel }
        _uiState.update { it.copy(pendingAttachments = emptyList()) }

        viewModelScope.launch {
            val convId = ensureConversation(
                titleHint = prompt.ifEmpty { attachments.firstOrNull()?.name ?: "新对话" },
                providerId = provider.id,
                modelName = activeModel
            )
            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = prompt,
                attachmentsJson = ChatAttachment.listToJson(attachments),
                timestamp = System.currentTimeMillis()
            )
            repository.upsertMessage(userMsg)
            repository.touchConversation(convId, provider.id, activeModel)
            runAssistantStreamWithCandidates(
                conversationId = convId,
                candidates = listOf(
                    RouteCandidate(
                        provider = provider,
                        model = activeModel,
                        score = 100,
                        taskType = RouteTaskType.GENERAL_CHAT,
                        reason = provider.name
                    )
                ),
                isAutoRoute = false
            )
        }
    }

    fun regenerateMessage(message: MessageEntity) {
        val state = _uiState.value
        if (state.isStreaming) return
        val convId = state.currentConversationId ?: return

        viewModelScope.launch {
            val readyProviders = state.providers.filter { it.hasKeyOrLocal }
            if (readyProviders.isEmpty()) {
                showToast("请先配置至少一个可用的 AI 接口")
                return@launch
            }

            // Handle retrying a failed video generation message by rotating to the next video provider
            val failedVideoTask = message.videoTaskId?.let { tid ->
                state.videoTasks.firstOrNull { it.id == tid }
            }
            if (failedVideoTask != null && message.role == "assistant") {
                val videoProviders = readyProviders.filter { it.supportsVideo }
                if (videoProviders.isNotEmpty()) {
                    failedVideoProviderIds.add(failedVideoTask.providerId)
                    var nextVideo = videoProviders.firstOrNull { it.id !in failedVideoProviderIds }
                    if (nextVideo == null) {
                        failedVideoProviderIds.clear()
                        nextVideo = videoProviders.firstOrNull { it.id != failedVideoTask.providerId }
                            ?: videoProviders.first()
                    }
                    repository.deleteMessagesFrom(convId, message.timestamp)
                    showToast("已切换至「${nextVideo.name}」重试视频生成")
                    submitVideoFromChat(
                        provider = nextVideo,
                        prompt = failedVideoTask.prompt,
                        referenceImage = null
                    )
                    return@launch
                }
            }

            val failedModelId = AutoModelRouter.extractModelId(message.modelUsed)
            val failedIsProviderWide = AutoModelRouter.isProviderWideError(message.content)
            val shouldAdvanceModel = message.isError || state.preferences.autoRouteEnabled
            val convFailedKeys = failedKeysByConversation.getOrPut(convId) {
                java.util.concurrent.ConcurrentHashMap.newKeySet()
            }

            val convProviderId = state.conversations.firstOrNull { it.id == convId }?.providerId
            val matchingProviders = readyProviders.filter { p ->
                (p.id == convProviderId) ||
                    (p.defaultModel == failedModelId || p.availableModels.contains(failedModelId))
            }

            if (shouldAdvanceModel && failedModelId.isNotBlank()) {
                if (matchingProviders.isNotEmpty()) {
                    matchingProviders.forEach { p ->
                        convFailedKeys.add(ModelHealthManager.makeKey(p.id, failedModelId))
                        if (failedIsProviderWide) {
                            authFailedProviderIds.add(p.id)
                        }
                    }
                } else if (state.activeProvider != null) {
                    convFailedKeys.add(ModelHealthManager.makeKey(state.activeProvider.id, failedModelId))
                    if (failedIsProviderWide) {
                        authFailedProviderIds.add(state.activeProvider.id)
                    }
                }
            }

            if (message.role == "assistant") {
                repository.deleteMessagesFrom(convId, message.timestamp)
            }
            delay(40)

            val lastUser = repository.getMessagesOnce(convId).lastOrNull { it.role == "user" }
            val lastAttachments = ChatAttachment.listFromJson(lastUser?.attachmentsJson)
            val task = AutoModelRouter.classifyIntent(
                prompt = lastUser?.content.orEmpty(),
                attachments = lastAttachments,
                isVideoMode = false
            ).let {
                if (it == RouteTaskType.IMAGE_GEN || it == RouteTaskType.VIDEO_GEN) RouteTaskType.GENERAL_CHAT else it
            }

            if (shouldAdvanceModel) {
                var candidates = AutoModelRouter.rankCandidates(
                    taskType = task,
                    providers = readyProviders,
                    activeProviderId = state.activeProvider?.id,
                    healthRecords = state.healthRecords,
                    excludedKeys = convFailedKeys,
                    excludedProviderIds = authFailedProviderIds
                )
                // If excluding auth-failed providers left nothing, try other models excluding exact failed keys
                if (candidates.isEmpty() && authFailedProviderIds.isNotEmpty()) {
                    candidates = AutoModelRouter.rankCandidates(
                        taskType = task,
                        providers = readyProviders,
                        activeProviderId = state.activeProvider?.id,
                        healthRecords = state.healthRecords,
                        excludedKeys = convFailedKeys
                    )
                }
                // If every healthy candidate has been exhausted on retry, wrap around gracefully
                if (candidates.isEmpty()) {
                    convFailedKeys.clear()
                    val lastKeyOnly = if (failedModelId.isNotBlank() && matchingProviders.size == 1) {
                        setOf(ModelHealthManager.makeKey(matchingProviders.first().id, failedModelId))
                    } else emptySet()
                    candidates = AutoModelRouter.rankCandidates(
                        taskType = task,
                        providers = readyProviders,
                        activeProviderId = state.activeProvider?.id,
                        healthRecords = state.healthRecords,
                        excludedKeys = lastKeyOnly
                    ).ifEmpty {
                        AutoModelRouter.rankCandidates(
                            taskType = task,
                            providers = readyProviders,
                            activeProviderId = state.activeProvider?.id,
                            healthRecords = state.healthRecords
                        )
                    }
                    if (candidates.isNotEmpty()) {
                        showToast("已轮询一圈可用模型，正尝试 ${candidates.first().model}")
                    }
                } else if (failedModelId.isNotBlank() && candidates.first().model != failedModelId) {
                    val next = candidates.first()
                    showToast("已切换至「${next.provider.name} · ${next.model}」重试")
                }

                if (candidates.isNotEmpty()) {
                    runAssistantStreamWithCandidates(
                        conversationId = convId,
                        candidates = candidates,
                        isAutoRoute = state.preferences.autoRouteEnabled || message.isError,
                        allowFallbackOnError = true,
                        isRetryAttempt = true
                    )
                    return@launch
                }
            }

            val provider = state.activeProvider ?: run {
                showToast("请先配置 AI 接口")
                return@launch
            }
            val activeModel = state.activeModel.ifBlank { provider.defaultModel }
            runAssistantStreamWithCandidates(
                conversationId = convId,
                candidates = listOf(
                    RouteCandidate(
                        provider = provider,
                        model = activeModel,
                        score = 100,
                        taskType = RouteTaskType.GENERAL_CHAT,
                        reason = provider.name
                    )
                ),
                isAutoRoute = false,
                allowFallbackOnError = false,
                isRetryAttempt = true
            )
        }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch {
            repository.deleteMessage(id)
        }
    }

    fun stopStreaming() {
        val convId = _uiState.value.currentConversationId ?: return
        activeStreamJobs.remove(convId)?.cancel()
        removeActiveStream(convId)
        syncStreamingForegroundService()
    }

    private fun updateActiveStream(
        conversationId: String,
        messageId: String,
        text: String = "",
        reasoning: String = ""
    ) {
        _uiState.update { st ->
            st.copy(
                activeStreams = st.activeStreams + (
                    conversationId to ActiveStreamState(
                        conversationId = conversationId,
                        messageId = messageId,
                        text = text,
                        reasoning = reasoning
                    )
                )
            )
        }
    }

    private fun patchActiveStream(
        conversationId: String,
        text: String? = null,
        reasoning: String? = null
    ) {
        _uiState.update { st ->
            val current = st.activeStreams[conversationId] ?: return@update st
            st.copy(
                activeStreams = st.activeStreams + (
                    conversationId to current.copy(
                        text = text ?: current.text,
                        reasoning = reasoning ?: current.reasoning
                    )
                )
            )
        }
    }

    private fun removeActiveStream(conversationId: String, expectedMessageId: String? = null) {
        _uiState.update { st ->
            val current = st.activeStreams[conversationId] ?: return@update st
            if (expectedMessageId != null && current.messageId != expectedMessageId) {
                return@update st
            }
            st.copy(activeStreams = st.activeStreams - conversationId)
        }
    }

    private fun syncStreamingForegroundService() {
        val count = activeStreamJobs.size
        if (count > 0) {
            StreamingForegroundService.startOrUpdate(getApplication(), count)
        } else {
            StreamingForegroundService.stop(getApplication())
        }
    }

    private suspend fun ensureConversation(
        titleHint: String,
        providerId: String,
        modelName: String
    ): String {
        val existing = _uiState.value.currentConversationId
        if (existing != null) return existing
        val cleanTitle = titleHint.replace("\n", " ").trim().take(24).ifEmpty { "新对话" }
        val created = repository.createConversation(cleanTitle, providerId, modelName)
        selectConversation(created.id)
        return created.id
    }

    private suspend fun runAssistantStreamWithCandidates(
        conversationId: String,
        candidates: List<RouteCandidate>,
        isAutoRoute: Boolean,
        allowFallbackOnError: Boolean = isAutoRoute,
        isRetryAttempt: Boolean = false
    ) {
        val primary = candidates.firstOrNull() ?: return
        val history = repository.getMessagesOnce(conversationId)
        val assistantMsgId = UUID.randomUUID().toString()
        val startTime = System.currentTimeMillis()

        fun formatModelLabel(candidate: RouteCandidate, fallbackIndex: Int): String {
            return if (!isAutoRoute) {
                candidate.model
            } else if (fallbackIndex == 0 && !isRetryAttempt) {
                "万阳·${candidate.taskType.badge} → ${candidate.model}"
            } else {
                "万阳回退·${candidate.taskType.badge} → ${candidate.model}"
            }
        }

        val placeholder = MessageEntity(
            id = assistantMsgId,
            conversationId = conversationId,
            role = "assistant",
            content = "",
            modelUsed = formatModelLabel(primary, 0),
            timestamp = startTime
        )
        repository.upsertMessage(placeholder)

        updateActiveStream(conversationId = conversationId, messageId = assistantMsgId)

        activeStreamJobs.remove(conversationId)?.cancel()
        val job = viewModelScope.launch {
            val rawContentBuilder = StringBuilder()
            val explicitReasoningBuilder = StringBuilder()
            var lastDbFlush = 0L
            var lastUiFlush = 0L
            var tokenHint = ""
            var errorMsg: String? = null
            var activeCandidate = primary
            var activeLabel = formatModelLabel(primary, 0)
            val fallbackErrors = mutableListOf<String>()
            var cancelled = false
            var repetitionAborted = false
            val toolTraceLines = mutableListOf<String>()
            val executedToolCalls = mutableSetOf<String>()
            var webSearchContext = ""
            var webSearchTraceLine = ""

            val lastArchive = history.asReversed()
                .flatMap { ChatAttachment.listFromJson(it.attachmentsJson) }
                .firstOrNull { it.type == AttachmentType.ARCHIVE }
            val activeProjectDir = lastArchive?.workspaceDirPath
                ?.takeIf(String::isNotBlank)
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.isDirectory }
            val agentHistory = history.toMutableList()

            val skippedAuthProviders = mutableSetOf<String>()
            val convFailedKeys = failedKeysByConversation.getOrPut(conversationId) {
                java.util.concurrent.ConcurrentHashMap.newKeySet()
            }

            try {
                val prefs = repository.preferencesStore.preferencesFlow.first()
                val fetchCfg = buildWebFetchConfig()
                val latestUserMsg = history.lastOrNull { it.role == "user" }
                val latestPromptForSearch = latestUserMsg?.content.orEmpty()
                val latestHasAttachments = latestUserMsg?.let {
                    ChatAttachment.listFromJson(it.attachmentsJson).isNotEmpty()
                } ?: false
                val multiPartWeatherIntent = if (!latestHasAttachments && WeatherAssistant.hasAdditionalTopic(latestPromptForSearch)) {
                    WeatherAssistant.detectWeatherIntent(latestPromptForSearch)
                } else null
                var prefetchedWeatherContext = ""
                if (multiPartWeatherIntent != null) {
                    patchActiveStream(conversationId, text = "正在获取天气并准备综合回答…", reasoning = "")
                    val wRes = WeatherAssistant.queryWeather(getApplication(), multiPartWeatherIntent)
                    if (wRes is WeatherResult.Success) {
                        prefetchedWeatherContext = "[实时天气数据]\n${wRes.formattedMessage}\n请先简要给出以上实时天气，再逐一完整回答用户消息里的其余所有问题。"
                        webSearchTraceLine = "已同步查询实时天气（${wRes.forecast.locationName}）"
                    }
                }
                val directPageUrl = if (!latestHasAttachments) {
                    WebSearchHelper.extractFirstSafeHttpUrl(latestPromptForSearch)
                } else null
                if (directPageUrl != null && prefs.autoWebSearchEnabled) {
                    patchActiveStream(conversationId, text = "正在读取网页正文…", reasoning = "")
                    val pageRes = WebFetchHelper.fetchPagePreferLocal(directPageUrl, fetchCfg)
                    if (pageRes.ok && pageRes.readableText.isNotBlank()) {
                        val pageTitle = pageRes.title.ifBlank { directPageUrl }
                        webSearchContext = buildString {
                            appendLine("[网页正文读取 - 标题：「$pageTitle」· 链接：${pageRes.finalUrl} · 通道：${pageRes.viaLabel}]")
                            appendLine("请直接基于以下真实抓取的网页正文作答，切勿声称无法访问网页。")
                            append(pageRes.readableText.take(4000))
                        }.trim()
                        webSearchTraceLine = "已自动读取网页「$pageTitle」（${pageRes.viaLabel}）"
                    } else {
                        val reason = pageRes.errorMessage ?: "未能提取正文"
                        webSearchContext = "[网页正文读取失败] 已尝试读取 $directPageUrl（通道：${pageRes.viaLabel}），失败原因：$reason。请如实告知用户原因，并建议检查「偏好设置 → 联网检索与香港服务器代理」或在系统浏览器中打开该链接。"
                        webSearchTraceLine = "尝试读取网页失败（${pageRes.viaLabel}）：$reason"
                    }
                } else if (prefs.autoWebSearchEnabled && !latestHasAttachments) {
                    val isFollowUp = WebSearchHelper.isContinuationPrompt(latestPromptForSearch)
                    val priorUserPrompts = history.dropLast(1)
                        .filter { it.role == "user" }
                        .map { it.content }
                    val followUpQuery = if (isFollowUp) {
                        WebSearchHelper.resolveFollowUpSearchQuery(latestPromptForSearch, priorUserPrompts)
                    } else null
                    val shouldRunFreshSearch = WebSearchHelper.shouldAutoSearch(latestPromptForSearch, false) || followUpQuery != null
                    if (shouldRunFreshSearch) {
                        val effectiveQuery = followUpQuery ?: latestPromptForSearch
                        patchActiveStream(conversationId, text = "正在联网检索相关资料…", reasoning = "")
                        val searchRes = WebSearchHelper.search(effectiveQuery, fetchCfg)
                        if (searchRes.ok && searchRes.hits.isNotEmpty()) {
                            webSearchContext = WebSearchHelper.formatForSystemPrompt(searchRes)
                            webSearchTraceLine = "已自动联网检索「${searchRes.query}」· ${searchRes.hits.size} 条结果（${searchRes.viaLabel}）"
                            lastWebSearchContextByConversation[conversationId] = webSearchContext to webSearchTraceLine
                        } else {
                            // If fresh follow-up search fails, reuse cached real results from this conversation when available
                            val cached = lastWebSearchContextByConversation[conversationId]
                            if (isFollowUp && cached != null) {
                                webSearchContext = cached.first
                                webSearchTraceLine = "${cached.second}（延续上轮结果）"
                            } else {
                                val reason = searchRes.errorMessage ?: "当前网络通道未返回结果"
                                webSearchContext = "[联网检索未返回结果] 已尝试检索「${searchRes.query}」（通道：${searchRes.viaLabel}），原因：$reason。请如实告诉用户本次检索失败的原因，并建议在「偏好设置 → 联网检索与香港服务器代理」配置或测试香港网关，切勿假装正在搜索或输出“稍等一下”。"
                                webSearchTraceLine = "已尝试联网检索「${searchRes.query}」，但未拿到结果（${searchRes.viaLabel}）"
                            }
                        }
                    } else if (isFollowUp) {
                        lastWebSearchContextByConversation[conversationId]?.let { cached ->
                            webSearchContext = cached.first
                            webSearchTraceLine = "${cached.second}（延续上轮结果）"
                        }
                    }
                }
                for ((index, candidate) in candidates.withIndex()) {
                    // If this provider already failed with 401 in this chain, jump straight to another provider
                    if (candidate.provider.id in skippedAuthProviders) {
                        continue
                    }

                    activeCandidate = candidate
                    activeLabel = formatModelLabel(candidate, index)
                    rawContentBuilder.clear()
                    explicitReasoningBuilder.clear()
                    toolTraceLines.clear()
                    executedToolCalls.clear()
                    errorMsg = null
                    tokenHint = ""
                    repetitionAborted = false

                    repository.updateMessage(
                        placeholder.copy(modelUsed = activeLabel)
                    )
                    patchActiveStream(conversationId, text = "", reasoning = "")

                    val hasRemainingCandidate = candidates.drop(index + 1)
                        .any { it.provider.id !in skippedAuthProviders }
                    val canFastFail = allowFallbackOnError && hasRemainingCandidate
                    val firstTokenTimeoutMs = when {
                        !canFastFail -> 180_000L
                        AutoModelRouter.isReasoningModel(candidate.model) -> 32_000L
                        else -> 18_000L
                    }

                    var firstTokenReceived = false
                    var timedOutBeforeFirstToken = false
                    var didForceWrapUp = false

                    val maxRounds = if (activeProjectDir != null) WorkspaceAgent.MAX_AGENT_ROUNDS else 2
                    var round = 0
                    var didAutoSearchRecovery = false
                    while (round <= maxRounds) {
                        round++
                        val roundFirstTokenTimeoutMs = if (round == 1) firstTokenTimeoutMs else 300_000L
                        rawContentBuilder.clear()
                        errorMsg = null
                        firstTokenReceived = false
                        timedOutBeforeFirstToken = false
                        repetitionAborted = false

                        val prefixNote = buildString {
                            if (webSearchTraceLine.isNotBlank()) {
                                append(webSearchTraceLine).append("\n\n")
                            }
                            if (toolTraceLines.isNotEmpty()) {
                                append(toolTraceLines.joinToString("\n")).append("\n\n")
                            }
                        }

                        coroutineScope {
                            val collectJob = launch {
                                val effectiveSystemPrompt = buildString {
                                    if (prefs.globalSystemPrompt.isNotBlank()) {
                                        append(prefs.globalSystemPrompt.trim())
                                    }
                                    val latestUserPrompt = history.lastOrNull { it.role == "user" }?.content.orEmpty()
                                    val memoryBlock = memoryManager.buildMemorySystemContext(latestUserPrompt)
                                    if (memoryBlock.isNotBlank()) {
                                        if (isNotEmpty()) append("\n\n")
                                        append(memoryBlock)
                                    }
                                    if (ModelCatalogInspector.shouldInjectInventoryContext(latestUserPrompt)) {
                                        val inv = ModelCatalogInspector.buildCompactInventoryContext(
                                            providers = _uiState.value.providers,
                                            healthRecords = healthManager.records.value
                                        )
                                        if (inv.isNotBlank()) {
                                            if (isNotEmpty()) append("\n\n")
                                            append(inv)
                                        }
                                    }
                                    if (isNotEmpty()) append("\n\n")
                                    append(
                                        WebSearchHelper.buildRuntimeCapabilitySystemContext(
                                            autoWebSearchEnabled = prefs.autoWebSearchEnabled,
                                            config = fetchCfg
                                        )
                                    )
                                    if (prefetchedWeatherContext.isNotBlank()) {
                                        if (isNotEmpty()) append("\n\n")
                                        append(prefetchedWeatherContext)
                                    }
                                    if (webSearchContext.isNotBlank()) {
                                        if (isNotEmpty()) append("\n\n")
                                        append(webSearchContext)
                                    }
                                    if (latestUserPrompt.length >= 40 || WeatherAssistant.hasAdditionalTopic(latestUserPrompt)) {
                                        if (isNotEmpty()) append("\n\n")
                                        append("[审题与完整性要求] 请从头到尾完整阅读用户的全部内容，绝不要只看前半句就作答或遗漏后半段问题。如果消息里包含多个问题点、症状描述或并行需求，请逐项分条全部回答完整；若出现“室温”“温度”“有点热”等词但上下文是在聊身体感受/室内环境/设备问题，请紧扣真实意图，切勿误答成天气预报。切勿重复建议用户已经做过或明确否定的方案。")
                                    }
                                }
                                AiApiClient.streamChat(
                                    provider = candidate.provider,
                                    model = candidate.model,
                                    history = agentHistory,
                                    systemPrompt = effectiveSystemPrompt,
                                    streamEnabled = prefs.streamingEnabled,
                                    fastFail = canFastFail && round == 1
                                ).collect { event ->
                                    when (event) {
                                        is StreamEvent.Reasoning -> {
                                            firstTokenReceived = true
                                            explicitReasoningBuilder.append(event.text)
                                            val now = System.currentTimeMillis()
                                            if (now - lastUiFlush >= 80L) {
                                                lastUiFlush = now
                                                val rText = explicitReasoningBuilder.toString()
                                                if (WorkspaceAgent.detectRunawayRepetition(rText)) {
                                                    repetitionAborted = true
                                                    throw CancellationException("runaway_repetition")
                                                }
                                                patchActiveStream(conversationId, reasoning = rText)
                                            }
                                        }
                                        is StreamEvent.Delta -> {
                                            firstTokenReceived = true
                                            rawContentBuilder.append(event.text)
                                            val now = System.currentTimeMillis()
                                            if (now - lastUiFlush >= 80L) {
                                                lastUiFlush = now
                                                val rawNow = rawContentBuilder.toString()
                                                if (WorkspaceAgent.detectRunawayRepetition(rawNow)) {
                                                    repetitionAborted = true
                                                    throw CancellationException("runaway_repetition")
                                                }
                                                val (parsedReasoning, parsedContent) = splitThinkTags(rawNow)
                                                val combinedReasoning = buildString {
                                                    if (explicitReasoningBuilder.isNotEmpty()) append(explicitReasoningBuilder)
                                                    if (parsedReasoning.isNotEmpty()) {
                                                        if (isNotEmpty()) append("\n")
                                                        append(parsedReasoning)
                                                    }
                                                }
                                                patchActiveStream(
                                                    conversationId = conversationId,
                                                    text = prefixNote + parsedContent,
                                                    reasoning = combinedReasoning
                                                )
                                                if (now - lastDbFlush > 700L) {
                                                    lastDbFlush = now
                                                    repository.updateMessage(
                                                        placeholder.copy(
                                                            modelUsed = activeLabel,
                                                            content = prefixNote + parsedContent,
                                                            reasoningContent = combinedReasoning
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                        is StreamEvent.Done -> {
                                            tokenHint = event.tokenHint
                                        }
                                        is StreamEvent.Error -> {
                                            errorMsg = event.message
                                        }
                                    }
                                }
                            }
                            val watchdogJob = launch {
                                delay(roundFirstTokenTimeoutMs)
                                if (!firstTokenReceived && collectJob.isActive) {
                                    timedOutBeforeFirstToken = true
                                    collectJob.cancel()
                                }
                            }
                            collectJob.join()
                            watchdogJob.cancel()
                        }

                        if (repetitionAborted) {
                            errorMsg = "检测到模型陷入重复输出死循环，已自动中断（非网络问题）"
                            break
                        }

                        // Flush final round output cleanly
                        val (_, roundCleanContent) = splitThinkTags(rawContentBuilder.toString())
                        if (errorMsg != null || cancelled) {
                            break
                        }
                        // Normal chat recovery: catch models (e.g. MiniMax-M1) that emit a fake
                        // "正在为你搜索…稍等一下" / "已联网检索…正在整理" stub and stop early!
                        if (activeProjectDir == null) {
                            val isFakeStub = WebSearchHelper.isFakeSearchStubResponse(roundCleanContent)
                            if (isFakeStub && !didAutoSearchRecovery && round < maxRounds) {
                                didAutoSearchRecovery = true
                                val quotedQuery = WebSearchHelper.extractQuotedSearchQuery(roundCleanContent)
                                val fallbackPrior = history.dropLast(1)
                                    .filter { it.role == "user" }
                                    .map { it.content }
                                val recoveryQuery = quotedQuery
                                    ?: WebSearchHelper.resolveFollowUpSearchQuery(latestPromptForSearch, fallbackPrior)
                                    ?: latestPromptForSearch.takeIf { it.length >= 4 }
                                if (prefs.autoWebSearchEnabled && !latestHasAttachments && !recoveryQuery.isNullOrBlank()) {
                                    patchActiveStream(conversationId, text = "检测到回复提前中断，正在补齐真实联网检索…", reasoning = explicitReasoningBuilder.toString())
                                    val recRes = WebSearchHelper.search(recoveryQuery, fetchCfg)
                                    if (recRes.ok && recRes.hits.isNotEmpty()) {
                                        webSearchContext = WebSearchHelper.formatForSystemPrompt(recRes)
                                        webSearchTraceLine = "已自动联网检索「${recRes.query}」· ${recRes.hits.size} 条结果（${recRes.viaLabel}）"
                                        lastWebSearchContextByConversation[conversationId] = webSearchContext to webSearchTraceLine
                                    }
                                }
                                agentHistory.add(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        conversationId = conversationId,
                                        role = "user",
                                        content = "[系统纠正] 你刚才只输出了“正在搜索/稍等一下/正在整理”等占位提示就结束了回复，没有给出真正答案。不要再输出任何等待或检索中的提示，也不要等待下一轮——请立刻基于系统提示里已附带的真实 [联网检索结果]（若有）或你的知识，直接输出完整、具体、有条理的最终回答。",
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                                continue
                            }
                            break
                        }
                        val hasPatchesAlready = WorkspaceManager.parseFilePatches(roundCleanContent).isNotEmpty() ||
                            WorkspaceManager.parseSearchReplacePatches(roundCleanContent).isNotEmpty()
                        if (hasPatchesAlready) {
                            break
                        }

                        // If we're at the final round and the AI still didn't produce a final answer,
                        // run one explicit wrap-up turn that forbids further tool calls.
                        if (round == maxRounds) {
                            val stillWantsTools = WorkspaceAgent.parseToolCalls(roundCleanContent).isNotEmpty()
                            val cleanNoTools = WorkspaceAgent.stripToolCallMarkup(roundCleanContent)
                            if (!didForceWrapUp && toolTraceLines.isNotEmpty() && (stillWantsTools || cleanNoTools.isBlank())) {
                                didForceWrapUp = true
                                val wrapMsg = "> 已完成代码读取，正在汇总问题并生成最终报告/补丁…"
                                toolTraceLines.add(wrapMsg)
                                patchActiveStream(
                                    conversationId = conversationId,
                                    text = toolTraceLines.joinToString("\n"),
                                    reasoning = explicitReasoningBuilder.toString()
                                )
                                agentHistory.add(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        conversationId = conversationId,
                                        role = "assistant",
                                        content = cleanNoTools.ifBlank { "已完成代码读取，准备汇总最终报告。" },
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                                agentHistory.add(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        conversationId = conversationId,
                                        role = "user",
                                        content = WorkspaceAgent.FORCE_FINALIZE_PROMPT,
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                                continue
                            }
                            break
                        }
                        if (round > maxRounds) {
                            break
                        }

                        val rawToolCalls = WorkspaceAgent.parseToolCalls(roundCleanContent)
                        // Deduplicate across rounds so the model can never loop on the same tool call twice
                        val toolCalls = rawToolCalls.filter { call ->
                            executedToolCalls.add(call.toString())
                        }

                        if (toolCalls.isEmpty()) {
                            val cleanNoTools = WorkspaceAgent.stripToolCallMarkup(roundCleanContent)
                            // Prevent silent empty stops when model exhausted thinking tokens or repeated old tool calls!
                            if (!didForceWrapUp && toolTraceLines.isNotEmpty() && (cleanNoTools.isBlank() || rawToolCalls.isNotEmpty())) {
                                didForceWrapUp = true
                                val wrapMsg = if (rawToolCalls.isNotEmpty()) {
                                    "> 检测到重复读取相同代码段，已自动收尾并生成最终报告…"
                                } else {
                                    "> 已完成深度分析思考，正在输出完整最终报告…"
                                }
                                toolTraceLines.add(wrapMsg)
                                patchActiveStream(
                                    conversationId = conversationId,
                                    text = toolTraceLines.joinToString("\n"),
                                    reasoning = explicitReasoningBuilder.toString()
                                )
                                agentHistory.add(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        conversationId = conversationId,
                                        role = "assistant",
                                        content = cleanNoTools.ifBlank { "已完成代码分析，准备直接输出最终结果。" },
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                                agentHistory.add(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        conversationId = conversationId,
                                        role = "user",
                                        content = WorkspaceAgent.FORCE_FINALIZE_PROMPT,
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                                continue
                            }
                            break
                        }

                        val results = toolCalls.map { call ->
                            WorkspaceAgent.executeToolCall(activeProjectDir, call)
                        }
                        val summaryLine = "> 已自动执行本地工作区工具：${toolCalls.joinToString("、") { it.summaryLabel() }}"
                        toolTraceLines.add(summaryLine)
                        val progressText = toolTraceLines.joinToString("\n") + "\n\n正在基于读取的代码继续分析修复…"
                        patchActiveStream(
                            conversationId = conversationId,
                            text = progressText,
                            reasoning = explicitReasoningBuilder.toString()
                        )
                        repository.updateMessage(
                            placeholder.copy(
                                modelUsed = activeLabel,
                                content = progressText,
                                reasoningContent = explicitReasoningBuilder.toString()
                            )
                        )
                        // Append assistant tool-request + local tool output turn for the next round
                        val shouldForceFinalizeNext = round >= maxRounds - 1
                        agentHistory.add(
                            MessageEntity(
                                id = UUID.randomUUID().toString(),
                                conversationId = conversationId,
                                role = "assistant",
                                content = roundCleanContent.ifBlank {
                                    toolCalls.joinToString("\n") { it.summaryLabel() }
                                },
                                timestamp = System.currentTimeMillis()
                            )
                        )
                        agentHistory.add(
                            MessageEntity(
                                id = UUID.randomUUID().toString(),
                                conversationId = conversationId,
                                role = "user",
                                content = WorkspaceAgent.formatResultsForNextTurn(
                                    results = results,
                                    forceFinalize = shouldForceFinalizeNext
                                ),
                                timestamp = System.currentTimeMillis()
                            )
                        )
                    }

                    val hasOutput = rawContentBuilder.isNotEmpty() ||
                        explicitReasoningBuilder.isNotEmpty() ||
                        toolTraceLines.isNotEmpty()
                    if (timedOutBeforeFirstToken && !hasOutput) {
                        errorMsg = "响应超时（超过 ${firstTokenTimeoutMs / 1000}s 未返回内容）"
                    } else if (errorMsg == null && !hasOutput && !cancelled) {
                        errorMsg = "模型返回空内容"
                    }

                    val currentError = errorMsg
                    val candidateKey = ModelHealthManager.makeKey(candidate.provider.id, candidate.model)

                    // Update persistent model health cooldown / 小黑屋 tracker & retry exclusions
                    if (currentError == null && hasOutput && !repetitionAborted) {
                        healthManager.recordSuccess(candidate.provider.id, candidate.model)
                        convFailedKeys.remove(candidateKey)
                        authFailedProviderIds.remove(candidate.provider.id)
                        lastSuccessfulByConversation[conversationId] = candidate.provider.id to candidate.model
                    } else if (currentError != null && (!hasOutput || repetitionAborted)) {
                        if (!repetitionAborted) {
                            healthManager.recordFailure(candidate.provider.id, candidate.model, currentError)
                        }
                        convFailedKeys.add(candidateKey)
                        if (lastSuccessfulByConversation[conversationId] == (candidate.provider.id to candidate.model)) {
                            lastSuccessfulByConversation.remove(conversationId)
                        }
                        if (AutoModelRouter.isProviderWideError(currentError)) {
                            authFailedProviderIds.add(candidate.provider.id)
                            skippedAuthProviders.add(candidate.provider.id)
                        }
                    }

                    val canRetryNext = allowFallbackOnError &&
                        (!hasOutput || repetitionAborted) &&
                        currentError != null &&
                        (repetitionAborted || AutoModelRouter.isFallbackableError(currentError)) &&
                        candidates.drop(index + 1).any { it.provider.id !in skippedAuthProviders }

                    if (canRetryNext) {
                        val rec = healthManager.getRecord(candidate.provider.id, candidate.model)
                        val hint = when {
                            repetitionAborted -> "重复死循环·已换模型"
                            AutoModelRouter.isAuthError(currentError) -> "鉴权401·已跳过该接口"
                            AutoModelRouter.isBillingError(currentError) -> "额度不足402·已跳过该接口"
                            timedOutBeforeFirstToken -> "超时已跳过·${rec?.stageLabel() ?: "已切换"}"
                            rec?.status() == ModelHealthStatus.DISABLED ->
                                "手动禁用"
                            rec?.status() == ModelHealthStatus.DAILY_PAUSED ->
                                "禁闭1天"
                            rec?.status() == ModelHealthStatus.QUARANTINED ->
                                "${rec.stageLabel()}(剩余${ModelHealthManager.formatDurationCompact(rec.remainingMs())})"
                            rec?.status() == ModelHealthStatus.COOLDOWN ->
                                "${rec.stageLabel()}(剩余${ModelHealthManager.formatDurationCompact(rec.remainingMs())})"
                            else -> currentError.take(24)
                        }
                        fallbackErrors.add("${candidate.model} ($hint)")
                        continue
                    } else {
                        break
                    }
                }
            } catch (_: CancellationException) {
                cancelled = true
            } finally {
                val (parsedReasoning, rawParsedContent) = splitThinkTags(rawContentBuilder.toString())
                val cleanDisplayRaw = if (repetitionAborted) {
                    WorkspaceAgent.stripToolCallMarkup(rawParsedContent).take(400).trimEnd()
                } else {
                    WorkspaceAgent.stripToolCallMarkup(rawParsedContent)
                }
                val parsedContent = buildString {
                    if (webSearchTraceLine.isNotBlank()) {
                        append(webSearchTraceLine).append("\n\n")
                    }
                    if (toolTraceLines.isNotEmpty()) {
                        append(toolTraceLines.joinToString("\n")).append("\n\n")
                    }
                    append(cleanDisplayRaw)
                }.trim()
                val combinedReasoning = buildString {
                    if (explicitReasoningBuilder.isNotEmpty()) append(explicitReasoningBuilder)
                    if (parsedReasoning.isNotEmpty()) {
                        if (isNotEmpty()) append("\n")
                        append(parsedReasoning)
                    }
                }
                val finalContent = when {
                    errorMsg != null && parsedContent.isBlank() && fallbackErrors.isNotEmpty() -> {
                        val triedSummary = fallbackErrors.joinToString(" → ")
                        "已自动尝试 ${fallbackErrors.size + 1} 个模型均失败：\n$triedSummary\n最后错误：$errorMsg"
                    }
                    errorMsg != null && parsedContent.isBlank() -> errorMsg
                    errorMsg != null -> "$parsedContent\n\n> 请求中断：$errorMsg"
                    parsedContent.isBlank() -> if (cancelled) "（已停止生成）" else "（未收到内容）"
                    else -> parsedContent
                }
                val latency = System.currentTimeMillis() - startTime
                repository.updateMessage(
                    placeholder.copy(
                        modelUsed = activeLabel,
                        content = finalContent,
                        reasoningContent = combinedReasoning,
                        latencyMs = latency,
                        tokenHint = tokenHint,
                        isError = errorMsg != null && parsedContent.isBlank()
                    )
                )
                if (errorMsg == null || parsedContent.isNotBlank()) {
                    repository.touchConversation(conversationId, activeCandidate.provider.id, activeCandidate.model)
                }
                if (_uiState.value.preferences.memoryAutoLearnEnabled && errorMsg == null && !repetitionAborted && rawParsedContent.isNotBlank()) {
                    val latestUserPrompt = history.lastOrNull { it.role == "user" }?.content.orEmpty()
                    val convTitle = _uiState.value.conversations.firstOrNull { it.id == conversationId }?.title.orEmpty()
                    memoryManager.learnFromUserMessage(latestUserPrompt)
                    memoryManager.recordConversationTopic(
                        conversationId = conversationId,
                        conversationTitle = convTitle,
                        userMessage = latestUserPrompt,
                        assistantReply = rawParsedContent
                    )
                }
                removeActiveStream(conversationId, expectedMessageId = assistantMsgId)
                activeStreamJobs.remove(conversationId, coroutineContext[Job])
                syncStreamingForegroundService()

                // Auto-detect AI full-file (<<<FILE:...>>>) and surgical (<<<PATCH:...>>>) edits and repack ZIP
                val filePatches = WorkspaceManager.parseFilePatches(rawParsedContent)
                val srPatches = WorkspaceManager.parseSearchReplacePatches(rawParsedContent)
                if ((filePatches.isNotEmpty() || srPatches.isNotEmpty()) && errorMsg == null && !repetitionAborted) {
                    val projectName = lastArchive?.name?.substringBeforeLast('.') ?: "omnichat_code"
                    val repack = WorkspaceManager.applyPatchesAndRepack(
                        context = getApplication(),
                        projectDirPath = lastArchive?.workspaceDirPath?.takeIf(String::isNotBlank),
                        projectId = lastArchive?.language.orEmpty(),
                        projectName = projectName,
                        patches = filePatches,
                        searchReplacePatches = srPatches
                    )
                    repack.onSuccess { res ->
                        _uiState.update { st ->
                            st.copy(messageZipExports = st.messageZipExports + (assistantMsgId to res))
                        }
                        refreshStorageSummary()
                        val failedHint = if (res.failedPatchPaths.isNotEmpty()) {
                            "（部分补丁未匹配：${res.failedPatchPaths.joinToString("、")}）"
                        } else ""
                        showToast("已自动打包修复版 ZIP：${res.zipFileName}$failedHint")
                    }.onFailure { err ->
                        showToast(err.message ?: "自动打包失败")
                    }
                }

                // Auto-read finished assistant message when enabled (only if user is viewing this conversation)
                val prefsAfter = _uiState.value.preferences
                if (prefsAfter.ttsAutoRead && errorMsg == null && !repetitionAborted &&
                    rawParsedContent.isNotBlank() && _uiState.value.currentConversationId == conversationId
                ) {
                    speakMessage(assistantMsgId, WorkspaceAgent.stripToolCallMarkup(rawParsedContent))
                }
            }
        }
        activeStreamJobs[conversationId] = job
        syncStreamingForegroundService()
    }

    private fun submitVideoFromChat(
        provider: ProviderConfig,
        prompt: String,
        referenceImage: ChatAttachment?
    ) {
        viewModelScope.launch {
            val convId = ensureConversation(
                titleHint = "视频：${prompt.take(18)}",
                providerId = provider.id,
                modelName = provider.videoModel.ifBlank { provider.defaultModel }
            )
            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = "生成视频：$prompt",
                attachmentsJson = if (referenceImage != null) {
                    ChatAttachment.listToJson(listOf(referenceImage))
                } else "[]",
                timestamp = System.currentTimeMillis()
            )
            repository.upsertMessage(userMsg)

            val taskId = submitVideoTask(
                provider = provider,
                prompt = prompt,
                aspectRatio = "16:9",
                durationSec = 5,
                referenceImagePath = referenceImage?.localPath,
                referenceImageMime = referenceImage?.mimeType ?: "image/jpeg",
                conversationId = convId
            )

            val assistantMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "assistant",
                content = if (provider.supportsVideo) {
                    "已提交视频生成任务（模型：${provider.videoModel}），完成后将自动显示播放器。"
                } else {
                    "当前接口「${provider.name}」尚未启用视频生成配置，请点击顶部配置按钮开启 Google Veo 或 OpenAI 兼容视频接口。"
                },
                videoTaskId = taskId,
                modelUsed = provider.videoModel.ifBlank { provider.defaultModel },
                isError = !provider.supportsVideo,
                timestamp = System.currentTimeMillis() + 1
            )
            repository.upsertMessage(assistantMsg)
        }
    }

    fun generateVideoInStudio(
        provider: ProviderConfig,
        prompt: String,
        aspectRatio: String,
        durationSec: Int,
        referenceImageUri: Uri?
    ) {
        if (prompt.isBlank()) {
            showToast("请输入视频画面描述")
            return
        }
        viewModelScope.launch {
            var localPath: String? = null
            var mime = "image/jpeg"
            if (referenceImageUri != null) {
                AttachmentHelper.importUri(getApplication(), referenceImageUri, AttachmentType.IMAGE)
                    .onSuccess {
                        localPath = it.localPath
                        mime = it.mimeType
                    }
            }
            submitVideoTask(
                provider = provider,
                prompt = prompt.trim(),
                aspectRatio = aspectRatio,
                durationSec = durationSec,
                referenceImagePath = localPath,
                referenceImageMime = mime,
                conversationId = null
            )
        }
    }

    private suspend fun submitVideoTask(
        provider: ProviderConfig,
        prompt: String,
        aspectRatio: String,
        durationSec: Int,
        referenceImagePath: String?,
        referenceImageMime: String,
        conversationId: String?
    ): String {
        val taskId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val initial = VideoTaskEntity(
            id = taskId,
            conversationId = conversationId,
            providerId = provider.id,
            providerName = provider.name,
            model = provider.videoModel.ifBlank { "未配置" },
            prompt = prompt,
            aspectRatio = aspectRatio,
            durationSec = durationSec,
            status = VideoTaskStatus.PENDING.name,
            createdAt = now,
            updatedAt = now
        )
        repository.upsertVideoTask(initial)

        val refB64 = referenceImagePath?.let { AttachmentHelper.readFileAsBase64(it) }
        val result = VideoApiClient.submitVideo(
            provider = provider,
            prompt = prompt,
            aspectRatio = aspectRatio,
            durationSec = durationSec,
            referenceImageBase64 = refB64,
            referenceImageMime = referenceImageMime
        )
        result.fold(
            onSuccess = { submission ->
                if (submission.isComplete && submission.immediateVideoUrl.isNotBlank()) {
                    val dl = VideoApiClient.downloadVideo(getApplication(), provider, submission.immediateVideoUrl, taskId)
                    repository.upsertVideoTask(
                        initial.copy(
                            status = VideoTaskStatus.COMPLETED.name,
                            remoteVideoUrl = submission.immediateVideoUrl,
                            localVideoPath = dl.getOrDefault(""),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    showToast("视频生成完成")
                } else {
                    val pollingEntity = initial.copy(
                        status = VideoTaskStatus.POLLING.name,
                        remoteOperationId = submission.remoteOperationId,
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.upsertVideoTask(pollingEntity)
                    startPollingVideoTask(provider, pollingEntity)
                    showToast("视频任务已提交，正在云端渲染...")
                }
            },
            onFailure = { err ->
                repository.upsertVideoTask(
                    initial.copy(
                        status = VideoTaskStatus.FAILED.name,
                        errorMessage = err.message ?: "视频任务提交失败",
                        updatedAt = System.currentTimeMillis()
                    )
                )
                showToast(err.message ?: "视频任务提交失败")
            }
        )
        return taskId
    }

    private fun startPollingVideoTask(provider: ProviderConfig, task: VideoTaskEntity) {
        pollingJobs[task.id]?.cancel()
        pollingJobs[task.id] = viewModelScope.launch {
            var attempts = 0
            while (attempts < 72) { // up to ~6 minutes
                delay(5000L)
                attempts++
                val pollResult = VideoApiClient.pollVideo(provider, task.remoteOperationId)
                pollResult.fold(
                    onSuccess = { status ->
                        if (status.isDone) {
                            if (status.videoUrl.isNotBlank()) {
                                val dl = VideoApiClient.downloadVideo(
                                    getApplication(),
                                    provider,
                                    status.videoUrl,
                                    task.id
                                )
                                repository.upsertVideoTask(
                                    task.copy(
                                        status = VideoTaskStatus.COMPLETED.name,
                                        remoteVideoUrl = status.videoUrl,
                                        localVideoPath = dl.getOrDefault(""),
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                                showToast("视频生成完成，点击即可播放")
                            } else {
                                repository.upsertVideoTask(
                                    task.copy(
                                        status = VideoTaskStatus.FAILED.name,
                                        errorMessage = status.errorMessage.ifBlank { "未返回视频" },
                                        updatedAt = System.currentTimeMillis()
                                    )
                                )
                            }
                            return@launch
                        }
                    },
                    onFailure = { err ->
                        if (attempts >= 3) {
                            repository.upsertVideoTask(
                                task.copy(
                                    status = VideoTaskStatus.FAILED.name,
                                    errorMessage = err.message ?: "轮询视频状态失败",
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            return@launch
                        }
                    }
                )
            }
            repository.upsertVideoTask(
                task.copy(
                    status = VideoTaskStatus.FAILED.name,
                    errorMessage = "等待超时，请稍后重试",
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun deleteVideoTask(id: String) {
        pollingJobs.remove(id)?.cancel()
        viewModelScope.launch {
            repository.deleteVideoTask(id)
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.preferencesStore.setThemeMode(mode) }
    }

    fun updateStreamingEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.preferencesStore.setStreamingEnabled(enabled) }
    }

    fun updateShowReasoning(show: Boolean) {
        viewModelScope.launch { repository.preferencesStore.setShowReasoning(show) }
    }

    fun updateGlobalSystemPrompt(prompt: String) {
        viewModelScope.launch {
            repository.preferencesStore.setGlobalSystemPrompt(prompt)
            showToast("全局系统提示词已保存")
        }
    }

    // Voice Readout (TTS) Actions
    fun findGeminiCandidatesForTts(
        providers: List<ProviderConfig> = _uiState.value.providers,
        activeProviderId: String? = _uiState.value.activeProvider?.id
    ): List<GeminiTtsCandidate> {
        return GeminiTtsResolver.rankGeminiTtsCandidates(providers, activeProviderId)
    }

    fun geminiTtsProxySummary(
        providers: List<ProviderConfig> = _uiState.value.providers,
        activeProviderId: String? = _uiState.value.activeProvider?.id
    ): String? {
        val ranked = findGeminiCandidatesForTts(providers, activeProviderId)
        val top = ranked.firstOrNull() ?: return null
        val backupNote = if (ranked.size > 1) " 等 ${ranked.size} 个接口" else ""
        return "「${top.providerName}」(${top.hostSummary})$backupNote"
    }

    fun findGeminiProviderForTts(): ProviderConfig? {
        val topId = findGeminiCandidatesForTts().firstOrNull()?.providerId ?: return null
        return _uiState.value.providers.firstOrNull { it.id == topId }
    }

    fun speakMessage(messageId: String, text: String) {
        val prefs = _uiState.value.preferences
        val ttsKey = keyVault.getKey(TTS_KEY_ID)
        val candidates = findGeminiCandidatesForTts()
        val topCandidate = candidates.firstOrNull()
        val tone = TtsToneStyle.fromId(prefs.ttsToneStyle)
        ttsManager.speak(
            messageId = messageId,
            rawText = text,
            engineType = prefs.ttsEngine,
            skipCodeBlocks = prefs.ttsSkipCode,
            speechRate = prefs.ttsSpeechRate,
            pitch = prefs.ttsPitch,
            systemVoiceName = prefs.ttsSystemVoiceName,
            apiBaseUrl = prefs.ttsApiBaseUrl,
            apiKey = ttsKey,
            apiModel = prefs.ttsApiModel,
            apiVoice = prefs.ttsApiVoice,
            geminiBaseUrl = topCandidate?.baseUrl.orEmpty(),
            geminiApiKey = topCandidate?.apiKey.orEmpty(),
            geminiVoice = prefs.ttsGeminiVoice,
            toneStyle = tone,
            geminiCandidates = candidates
        )
    }

    fun previewVoice(sampleText: String = "你好，我叫万阳，很高兴认识你！现在的语音是不是更自然、更像真人在跟你聊天了？") {
        speakMessage("preview_sample", sampleText)
    }

    fun retryVoiceAfterResetCooldown() {
        ttsManager.resetCooldowns()
        previewVoice()
    }

    private fun replyLocallyAsWanyang(prompt: String, reply: String, autoSpeak: Boolean) {
        viewModelScope.launch {
            val convId = ensureConversation(
                titleHint = prompt.take(24).ifEmpty { "万阳助手" },
                providerId = _uiState.value.activeProvider?.id ?: "wanyang",
                modelName = WanyangIdentity.NAME
            )
            val now = System.currentTimeMillis()
            repository.upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "user",
                    content = prompt,
                    timestamp = now
                )
            )
            val assistantId = UUID.randomUUID().toString()
            repository.upsertMessage(
                MessageEntity(
                    id = assistantId,
                    conversationId = convId,
                    role = "assistant",
                    content = reply,
                    modelUsed = "${WanyangIdentity.NAME}·智能路由",
                    timestamp = now + 1
                )
            )
            if (autoSpeak || _uiState.value.preferences.ttsAutoRead) {
                speakMessage(assistantId, reply)
            }
        }
    }

    private fun executeAppCommand(prompt: String, command: AppCommand) {
        if (command is AppCommand.InspectAllModels) {
            handleInspectAllModelsCommand(prompt, command)
            return
        }
        val reply = applyAppCommand(command)
        replyLocallyAsWanyang(prompt, reply, autoSpeak = false)
    }

    private fun handleInspectAllModelsCommand(prompt: String, command: AppCommand.InspectAllModels) {
        viewModelScope.launch {
            val state = _uiState.value
            val provider = state.activeProvider ?: state.providers.firstOrNull()
            val convId = ensureConversation(
                titleHint = if (command.focusVideoOnly) "视频模型检测" else "全量模型检测",
                providerId = provider?.id ?: "local_wanyang",
                modelName = "万阳·自检"
            )
            val now = System.currentTimeMillis()
            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = prompt,
                timestamp = now
            )
            val assistantId = UUID.randomUUID().toString()
            val initialProviders = _uiState.value.providers
            val placeholderText = if (command.refreshOnline) {
                "正在直连已配置的接口刷新 `/models` 列表并解析全部模型用途…"
            } else {
                ModelCatalogInspector.buildFullCatalogReport(
                    providers = initialProviders,
                    healthRecords = healthManager.records.value,
                    focusVideoOnly = command.focusVideoOnly
                )
            }
            val assistantMsg = MessageEntity(
                id = assistantId,
                conversationId = convId,
                role = "assistant",
                content = placeholderText,
                modelUsed = "万阳·模型检测",
                timestamp = now + 1
            )
            repository.upsertMessage(userMsg)
            repository.upsertMessage(assistantMsg)
            repository.touchConversation(convId, provider?.id ?: "local_wanyang", "万阳·模型检测")

            if (command.refreshOnline) {
                val ready = initialProviders.filter { it.hasKeyOrLocal }
                val summaries = mutableListOf<ProviderRefreshSummary>()
                for (p in ready) {
                    val res = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                        AiApiClient.testConnection(p)
                    } ?: ConnectionTestResult(ok = false, latencyMs = 12_000L, message = "连接超时")
                    var addedCount = 0
                    if (res.ok && res.discoveredModels.isNotEmpty()) {
                        val merged = (p.availableModels + res.discoveredModels)
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                        addedCount = (merged.size - p.availableModels.distinct().size).coerceAtLeast(0)
                        if (addedCount > 0) {
                            repository.saveProvider(p.copy(availableModels = merged))
                        }
                    }
                    summaries.add(
                        ProviderRefreshSummary(
                            providerId = p.id,
                            ok = res.ok,
                            latencyMs = res.latencyMs,
                            message = res.message,
                            addedCount = addedCount
                        )
                    )
                }
                val updatedProviders = repository.providersFlow.first()
                val report = ModelCatalogInspector.buildFullCatalogReport(
                    providers = updatedProviders,
                    healthRecords = healthManager.records.value,
                    refreshSummaries = summaries,
                    focusVideoOnly = command.focusVideoOnly
                )
                repository.updateMessage(assistantMsg.copy(content = report))
            }
        }
    }

    private fun applyAppCommand(command: AppCommand): String {
        val state = _uiState.value
        val providers = state.providers
        val providerNames = providers.associate { it.id to it.name }

        return when (command) {
            is AppCommand.InspectAllModels -> ModelCatalogInspector.buildFullCatalogReport(
                providers = providers,
                healthRecords = healthManager.records.value,
                focusVideoOnly = command.focusVideoOnly
            )
            is AppCommand.ShowSupportedCommands -> AppControlAgent.SUPPORTED_COMMANDS_SUMMARY
            is AppCommand.DisableBelowVersion -> {
                val matches = mutableListOf<Pair<String, String>>()
                providers.forEach { p ->
                    val allModels = (listOf(p.defaultModel) + p.availableModels)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    allModels.forEach { model ->
                        val ver = AppControlAgent.extractModelVersion(model, command.family)
                        if (ver != null && ver < command.maxVersionExclusive) {
                            matches.add(p.id to model)
                        }
                    }
                }
                if (matches.isEmpty()) {
                    "已在当前已加载的模型中检查，没有找到版本低于 ${command.family} ${command.maxVersionExclusive} 的模型。你可以先在「接口管理」里重新拉取模型列表后再说一次。"
                } else {
                    healthManager.disableModels(matches, "用户指令禁用（低于 ${command.family} ${command.maxVersionExclusive}）")
                    val disabledKeys = matches.map { ModelHealthManager.makeKey(it.first, it.second) }.toSet()
                    callSessionFailedKeys.addAll(disabledKeys)
                    lastSuccessfulByConversation.entries.removeIf { (_, pair) ->
                        ModelHealthManager.makeKey(pair.first, pair.second) in disabledKeys
                    }
                    val preview = matches.take(20).joinToString("\n") { (pid, m) ->
                        "• ${providerNames[pid] ?: "接口"} · `$m`"
                    }
                    val extra = if (matches.size > 20) "\n… 等共 ${matches.size} 个模型" else ""
                    "已手动禁用 **${matches.size}** 个低于 `${command.family} ${command.maxVersionExclusive}` 的模型（万阳路由与自动复检都会完全跳过它们）：\n\n$preview$extra\n\n以后想恢复，可在「模型健康与小黑屋」点击恢复，或直接跟我说「恢复 ${command.family}」。"
                }
            }
            is AppCommand.DisableModelsByQuery -> {
                val q = command.query.trim().lowercase()
                val matches = mutableListOf<Pair<String, String>>()
                providers.forEach { p ->
                    val allModels = (listOf(p.defaultModel) + p.availableModels)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    allModels.forEach { model ->
                        if (model.lowercase().contains(q)) {
                            matches.add(p.id to model)
                        }
                    }
                }
                if (matches.isEmpty()) {
                    "当前已添加的接口模型里没找到包含「${command.query}」的模型。你可以输入更精确的模型名（例如 `gemini-2.0-flash`）。"
                } else {
                    healthManager.disableModels(matches, "用户指令手动禁用")
                    val disabledKeys = matches.map { ModelHealthManager.makeKey(it.first, it.second) }.toSet()
                    callSessionFailedKeys.addAll(disabledKeys)
                    lastSuccessfulByConversation.entries.removeIf { (_, pair) ->
                        ModelHealthManager.makeKey(pair.first, pair.second) in disabledKeys
                    }
                    val preview = matches.take(20).joinToString("\n") { (pid, m) ->
                        "• ${providerNames[pid] ?: "接口"} · `$m`"
                    }
                    "已手动禁用 **${matches.size}** 个匹配「${command.query}」的模型：\n\n$preview\n\n以后不会再调用或自动复检这些模型，随时可说「恢复 ${command.query}」解除。"
                }
            }
            is AppCommand.EnableModelsByQuery -> {
                val q = command.query.trim().lowercase()
                val targets = healthManager.records.value.values.filter {
                    it.model.lowercase().contains(q)
                }
                if (targets.isEmpty()) {
                    "小黑屋或禁用列表里没有找到包含「${command.query}」的模型。"
                } else {
                    targets.forEach {
                        healthManager.releaseModel(it.key)
                        callSessionFailedKeys.remove(it.key)
                    }
                    val preview = targets.take(20).joinToString("\n") { "• `${it.model}`" }
                    "已恢复启用 **${targets.size}** 个模型：\n\n$preview"
                }
            }
            is AppCommand.EnableAllModels -> {
                val count = healthManager.records.value.size
                healthManager.releaseAll()
                callSessionFailedKeys.clear()
                if (count > 0) "已将小黑屋与禁用列表中的全部 **$count** 个模型恢复启用。" else "当前没有任何被冷冻或禁用的模型。"
            }
            is AppCommand.ShowDisabledModels -> {
                val all = healthManager.records.value.values
                if (all.isEmpty()) {
                    "当前所有模型都正常可用，没有被冷冻、今日停用或手动禁用的模型。"
                } else {
                    val now = System.currentTimeMillis()
                    val disabled = all.filter { it.status(now) == ModelHealthStatus.DISABLED }
                    val others = all.filter { it.status(now) != ModelHealthStatus.DISABLED }
                    buildString {
                        if (disabled.isNotEmpty()) {
                            append("**手动禁用（${disabled.size} 个）**\n")
                            disabled.take(25).forEach {
                                append("• ${providerNames[it.providerId] ?: "接口"} · `${it.model}`（${it.lastError}）\n")
                            }
                            if (disabled.size > 25) append("… 还有 ${disabled.size - 25} 个\n")
                        }
                        if (others.isNotEmpty()) {
                            if (isNotEmpty()) append("\n")
                            append("**冷冻 / 今日停用 / 待复测（${others.size} 个）**\n")
                            others.take(15).forEach {
                                append("• ${providerNames[it.providerId] ?: "接口"} · `${it.model}`（${it.status(now).label} · 今日 ${it.effectiveDailySlots(now)}/3 · 累计 ${it.failureCount} 次）\n")
                            }
                        }
                    }.trim()
                }
            }
            is AppCommand.SetAutoRoute -> {
                toggleAutoRoute(command.enabled)
                "已为你${if (command.enabled) "开启" else "关闭"}「万阳智能路由」。"
            }
            is AppCommand.SetStreaming -> {
                updateStreamingEnabled(command.enabled)
                "已为你${if (command.enabled) "开启" else "关闭"}流式输出。"
            }
            is AppCommand.SetShowReasoning -> {
                updateShowReasoning(command.enabled)
                "已设置为${if (command.enabled) "显示" else "隐藏"}思考过程。"
            }
            is AppCommand.SetTtsAutoRead -> {
                updateTtsAutoRead(command.enabled)
                "已为你${if (command.enabled) "开启" else "关闭"}自动语音播报。"
            }
            is AppCommand.SetTtsSkipCode -> {
                updateTtsSkipCode(command.skip)
                "已设置为语音播报时${if (command.skip) "跳过" else "保留"}代码块。"
            }
            is AppCommand.SetTtsSpeechRate -> {
                updateTtsRate(command.rate)
                "已将播报语速设为 ${String.format("%.2f", command.rate)} 倍。"
            }
            is AppCommand.SetTtsPitch -> {
                updateTtsPitch(command.pitch)
                "已将播报音调设为 ${String.format("%.2f", command.pitch)}。"
            }
            is AppCommand.SetTtsEngine -> {
                updateTtsEngine(command.engine)
                "已将语音播报切换为「${command.engine.displayName}」。"
            }
            is AppCommand.SetSttMode -> {
                updateSttMode(command.mode)
                "已将语音识别切换为「${command.mode.label}」。"
            }
            is AppCommand.SetSystemPrompt -> {
                updateGlobalSystemPrompt(command.prompt)
                "已更新全局系统提示词为：「${command.prompt.take(40)}${if (command.prompt.length > 40) "…" else ""}」。"
            }
            is AppCommand.SetTheme -> {
                updateThemeMode(command.mode)
                val label = when (command.mode) {
                    ThemeMode.DARK -> "深色模式"
                    ThemeMode.LIGHT -> "浅色模式"
                    ThemeMode.SYSTEM -> "跟随系统"
                }
                "已切换为「$label」。"
            }
            is AppCommand.SetRecheckHours -> {
                updateRecheckHours(command.hours)
                val label = RecheckInterval.fromHours(command.hours).label
                "已将小黑屋自动复检周期设为「$label」（手动禁用的模型不会自动复检）。"
            }
            is AppCommand.SetAutoWebSearch -> {
                updateAutoWebSearchEnabled(command.enabled)
                if (command.enabled) {
                    "已为你**开启**「聊天自动联网搜索」。现在遇到最新消息、价格、查一下或网页链接时会自动检索（当前通道：${WebSearchHelper.formatWebChannelSummary(buildWebFetchConfig())}）。"
                } else {
                    "已为你**关闭**「聊天自动联网搜索」。需要时可随时再说「开启自动联网搜索」。"
                }
            }
            is AppCommand.QueryWebCapabilityStatus -> {
                WebSearchHelper.buildCapabilityStatusReport(
                    autoWebSearchEnabled = state.preferences.autoWebSearchEnabled,
                    config = buildWebFetchConfig()
                )
            }
        }
    }

    private fun handleWeatherRequest(prompt: String, intent: WeatherIntent) {
        // Ask for location permission once per session when user didn't name a city; if denied we auto-fallback to IP
        if (intent.placeName.isNullOrBlank() &&
            !WeatherAssistant.hasLocationPermission(getApplication()) &&
            !didPromptLocationThisSession
        ) {
            didPromptLocationThisSession = true
            pendingWeatherPrompt = prompt
            pendingWeatherIntent = intent
            _uiState.update { it.copy(pendingWeatherRequestId = UUID.randomUUID().toString()) }
            return
        }
        executeWeatherQuery(prompt, intent)
    }

    fun resolvePendingWeatherAfterPermission() {
        val prompt = pendingWeatherPrompt ?: return
        val intent = pendingWeatherIntent ?: return
        pendingWeatherPrompt = null
        pendingWeatherIntent = null
        _uiState.update { it.copy(pendingWeatherRequestId = null) }
        executeWeatherQuery(prompt, intent)
    }

    private fun executeWeatherQuery(prompt: String, intent: WeatherIntent) {
        viewModelScope.launch {
            val convId = ensureConversation(
                titleHint = "天气：${intent.placeName ?: "当前位置"}",
                providerId = _uiState.value.activeProvider?.id ?: "wanyang_weather",
                modelName = "${WanyangIdentity.NAME}·天气"
            )
            val now = System.currentTimeMillis()
            repository.upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "user",
                    content = prompt,
                    timestamp = now
                )
            )
            val assistantId = UUID.randomUUID().toString()
            val placeholder = MessageEntity(
                id = assistantId,
                conversationId = convId,
                role = "assistant",
                content = "正在获取位置与实时天气预报...",
                modelUsed = "${WanyangIdentity.NAME}·天气",
                timestamp = now + 1
            )
            repository.upsertMessage(placeholder)
            updateActiveStream(conversationId = convId, messageId = assistantId)

            val result = WeatherAssistant.queryWeather(getApplication(), intent)
            val latency = System.currentTimeMillis() - now
            when (result) {
                is WeatherResult.Success -> {
                    repository.updateMessage(
                        placeholder.copy(
                            content = result.formattedMessage,
                            latencyMs = latency,
                            isError = false
                        )
                    )
                    if (intent.wantsSpeechBroadcast || _uiState.value.preferences.ttsAutoRead) {
                        speakMessage(assistantId, WeatherAssistant.formatSpokenForecast(result.forecast))
                    }
                }
                is WeatherResult.Error -> {
                    repository.updateMessage(
                        placeholder.copy(
                            content = result.message,
                            latencyMs = latency,
                            isError = true
                        )
                    )
                    showToast(result.message.take(40))
                }
            }
            removeActiveStream(convId, expectedMessageId = assistantId)
        }
    }

    fun stopSpeaking() {
        ttsManager.stop()
    }

    fun updateTtsEngine(engine: TtsEngineType) {
        viewModelScope.launch { repository.preferencesStore.setTtsEngine(engine) }
    }

    fun updateTtsAutoRead(enabled: Boolean) {
        viewModelScope.launch { repository.preferencesStore.setTtsAutoRead(enabled) }
    }

    fun updateTtsSkipCode(skip: Boolean) {
        viewModelScope.launch { repository.preferencesStore.setTtsSkipCode(skip) }
    }

    fun updateTtsRate(rate: Float) {
        viewModelScope.launch { repository.preferencesStore.setTtsRate(rate) }
    }

    fun updateTtsPitch(pitch: Float) {
        viewModelScope.launch { repository.preferencesStore.setTtsPitch(pitch) }
    }

    fun updateTtsSystemVoice(voiceName: String) {
        viewModelScope.launch { repository.preferencesStore.setTtsSystemVoice(voiceName) }
    }

    fun updateTtsGeminiVoice(voiceName: String) {
        viewModelScope.launch { repository.preferencesStore.setTtsGeminiVoice(voiceName) }
    }

    fun updateTtsToneStyle(styleId: String) {
        viewModelScope.launch { repository.preferencesStore.setTtsToneStyle(styleId) }
    }

    fun saveTtsApiConfig(baseUrl: String, model: String, voice: String, newApiKey: String) {
        viewModelScope.launch {
            val hint = if (newApiKey.isNotBlank()) {
                keyVault.saveKey(TTS_KEY_ID, newApiKey.trim())
                maskApiKey(newApiKey.trim())
            } else {
                null
            }
            repository.preferencesStore.setTtsApiConfig(baseUrl, model, voice, hint)
            showToast("开源神经语音配置已保存")
        }
    }

    fun reuseActiveProviderKeyForTts() {
        val active = _uiState.value.activeProvider
        if (active == null || active.apiKey.isBlank()) {
            showToast("当前对话接口未填写 API Key")
            return
        }
        viewModelScope.launch {
            keyVault.saveKey(TTS_KEY_ID, active.apiKey)
            val prefs = _uiState.value.preferences
            repository.preferencesStore.setTtsApiConfig(
                baseUrl = active.baseUrl,
                model = prefs.ttsApiModel,
                voice = prefs.ttsApiVoice,
                keyHint = maskApiKey(active.apiKey)
            )
            showToast("已复用「${active.name}」的接口地址与 Key")
        }
    }

    // Speech-to-Text (STT) & Local Sherpa-ONNX Controls
    fun updateSttMode(mode: SttMode) {
        viewModelScope.launch { repository.preferencesStore.setSttMode(mode) }
    }

    fun updateSttLanguageMode(mode: VoiceLanguageMode) {
        viewModelScope.launch { repository.preferencesStore.setSttLanguageMode(mode) }
    }

    fun updateSttMaxDurationSeconds(seconds: Int) {
        viewModelScope.launch {
            repository.preferencesStore.setSttMaxDurationSeconds(seconds)
            showToast("单次最长录音已设为 ${seconds} 秒（最后 10 秒滴声提醒）")
        }
    }

    fun updateCustomSttHotwords(raw: String) {
        viewModelScope.launch {
            SpeechTechNormalizer.setCustomHotwords(raw)
            repository.preferencesStore.setCustomSttHotwords(raw)
            val count = raw.lineSequence()
                .map { it.trim() }
                .count { it.isNotEmpty() && !it.startsWith("#") }
                .coerceAtMost(120)
            showToast(if (count > 0) "已保存 $count 条自定义语音热词，实时生效" else "已清空自定义语音热词")
        }
    }

    fun updateAutoWebSearchEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.setAutoWebSearchEnabled(enabled)
            showToast(if (enabled) "已开启聊天自动联网搜索" else "已关闭聊天自动联网搜索")
        }
    }

    // Built-in Browser & Hong Kong Server Proxy Controls
    fun buildWebFetchConfig(): WebFetchConfig {
        val prefs = _uiState.value.preferences
        return WebFetchConfig(
            mode = prefs.browserProxyMode,
            proxyHost = prefs.browserProxyHost,
            proxyPort = prefs.browserProxyPort,
            proxyIsSocks = prefs.browserProxyIsSocks,
            proxyUsername = prefs.browserProxyUsername,
            proxyPassword = keyVault.getKey(KEY_BROWSER_PROXY_PASS),
            gatewayUrl = prefs.browserGatewayUrl,
            gatewayToken = keyVault.getKey(KEY_BROWSER_GATEWAY_TOKEN),
            homeUrl = prefs.browserHomeUrl
        )
    }

    fun refreshBrowserSecretFlags() {
        _uiState.update {
            it.copy(
                browserHasProxyPassword = keyVault.getKey(KEY_BROWSER_PROXY_PASS).isNotBlank(),
                browserHasGatewayToken = keyVault.getKey(KEY_BROWSER_GATEWAY_TOKEN).isNotBlank()
            )
        }
    }

    fun saveBrowserProxyConfig(
        mode: BrowserProxyMode,
        proxyHost: String,
        proxyPortText: String,
        proxyIsSocks: Boolean,
        proxyUsername: String,
        newProxyPassword: String,
        gatewayUrl: String,
        newGatewayToken: String,
        homeUrl: String
    ) {
        val port = proxyPortText.trim().toIntOrNull()?.coerceIn(1, 65535) ?: 8080
        viewModelScope.launch {
            if (newProxyPassword.isNotBlank()) {
                keyVault.saveKey(KEY_BROWSER_PROXY_PASS, newProxyPassword.trim())
            }
            if (newGatewayToken.isNotBlank()) {
                keyVault.saveKey(KEY_BROWSER_GATEWAY_TOKEN, newGatewayToken.trim())
            }
            repository.preferencesStore.setBrowserProxyConfig(
                mode = mode,
                proxyHost = proxyHost,
                proxyPort = port,
                proxyIsSocks = proxyIsSocks,
                proxyUsername = proxyUsername,
                gatewayUrl = gatewayUrl,
                homeUrl = homeUrl
            )
            refreshBrowserSecretFlags()
            showToast("已保存浏览器与香港代理配置")
        }
    }

    fun testBrowserProxyConnection(testTargetUrl: String = "https://example.com") {
        viewModelScope.launch {
            _uiState.update { it.copy(browserTesting = true, browserTestMessage = "正在测试连通性…") }
            val cfg = buildWebFetchConfig()
            val res = WebFetchHelper.fetchPage(testTargetUrl, cfg)
            val msg = if (res.ok) {
                "连通成功（${res.viaLabel}）：已读取《${res.title.take(36)}》"
            } else {
                res.errorMessage ?: "连通失败"
            }
            _uiState.update { it.copy(browserTesting = false, browserTestMessage = msg) }
            showToast(if (res.ok) "代理通道测试通过" else "测试失败，请查看提示")
        }
    }

    fun updateSherpaDownloadConfig(source: SherpaDownloadSource, customUrl: String) {
        viewModelScope.launch { repository.preferencesStore.setSherpaDownloadConfig(source, customUrl) }
    }

    fun downloadOrUpdateSherpaModel() {
        val prefs = _uiState.value.preferences
        sttCoordinator.sherpaManager.downloadOrUpdateModel(
            source = prefs.sherpaDownloadSource,
            customUrl = prefs.sherpaCustomUrl
        ) { ok, msg ->
            showToast(msg)
            if (ok) refreshStorageSummary()
        }
    }

    fun checkSherpaModelUpdate() {
        val prefs = _uiState.value.preferences
        sttCoordinator.sherpaManager.checkForUpdate(prefs.sherpaDownloadSource, prefs.sherpaCustomUrl)
    }

    fun cancelSherpaDownload() {
        sttCoordinator.sherpaManager.cancelDownload()
    }

    fun deleteSherpaModel() {
        sttCoordinator.sherpaManager.deleteModel()
        refreshStorageSummary()
        showToast("已清除本地开源 Sherpa-ONNX 离线包")
    }

    // Live Voice & Video Call Actions
    fun startLiveCall(mode: LiveCallMode) {
        callSessionFailedKeys.clear()
        authFailedProviderIds.clear()
        val candidates = resolveCallCandidates(needsVision = mode == LiveCallMode.VIDEO_CALL)
        val first = candidates.firstOrNull()
        if (first == null) {
            showToast("当前可用${if (mode == LiveCallMode.VIDEO_CALL) "视觉" else "对话"}模型均在冷却、今日停用或被手动禁用，请在「模型健康与小黑屋」查看或补充接口")
            return
        }
        stopStreaming()
        ttsManager.stop()
        liveCallController.startCall(mode, "${first.provider.name} · ${first.model}")
    }

    private fun resolveCallCandidates(needsVision: Boolean): List<RouteCandidate> {
        val state = _uiState.value
        val active = state.activeProvider
        val activeModel = state.activeModel.ifBlank { active?.defaultModel.orEmpty() }
        val sticky = if (needsVision) lastWorkingVideoCallCandidate else lastWorkingVoiceCallCandidate
        val preferredPair = when {
            sticky != null -> sticky
            active != null && activeModel.isNotBlank() && (!needsVision || AutoModelRouter.isVisionCapable(activeModel)) ->
                active.id to activeModel
            else -> null
        }

        val taskType = if (needsVision) RouteTaskType.VISION else RouteTaskType.GENERAL_CHAT
        var ranked = AutoModelRouter.rankCandidates(
            taskType = taskType,
            providers = state.providers,
            activeProviderId = active?.id,
            healthRecords = healthManager.records.value,
            excludedKeys = callSessionFailedKeys,
            excludedProviderIds = authFailedProviderIds,
            maxCount = 40,
            preferredProviderId = preferredPair?.first,
            preferredModel = preferredPair?.second,
            stickinessBonus = 30
        )
        if (ranked.isEmpty() && authFailedProviderIds.isNotEmpty()) {
            ranked = AutoModelRouter.rankCandidates(
                taskType = taskType,
                providers = state.providers,
                activeProviderId = active?.id,
                healthRecords = healthManager.records.value,
                excludedKeys = callSessionFailedKeys,
                excludedProviderIds = emptySet(),
                maxCount = 40,
                preferredProviderId = preferredPair?.first,
                preferredModel = preferredPair?.second,
                stickinessBonus = 30
            )
        }
        if (needsVision) {
            val visionOnly = ranked.filter { AutoModelRouter.isVisionCapable(it.model) }
            if (visionOnly.isNotEmpty()) return visionOnly
        }
        return ranked
    }

    private suspend fun sendLiveCallTurn(
        userPrompt: String,
        imageFile: File?,
        isAutoScan: Boolean,
        onStatusUpdate: (String) -> Unit
    ): Pair<String, String> {
        val needsVision = imageFile != null

        // Handle app self-control commands and live weather queries locally inside voice/video calls too
        if (!isAutoScan) {
            val isMultiPartCall = WeatherAssistant.hasAdditionalTopic(userPrompt)
            val appCmd = if (!isMultiPartCall) AppControlAgent.detectCommand(userPrompt) else null
            if (appCmd != null) {
                val reply = applyAppCommand(appCmd)
                val spoken = if (appCmd is AppCommand.InspectAllModels) {
                    ModelCatalogInspector.buildSpokenSummary(
                        providers = _uiState.value.providers,
                        healthRecords = healthManager.records.value
                    )
                } else {
                    reply.replace(Regex("[*`#•]"), "").trim()
                }
                val convId = ensureConversation(
                    titleHint = if (needsVision) "实时视频识别通话" else "实时语音通话",
                    providerId = _uiState.value.activeProvider?.id ?: "wanyang_control",
                    modelName = "${WanyangIdentity.NAME}·自控"
                )
                val now = System.currentTimeMillis()
                repository.upsertMessage(
                    MessageEntity(UUID.randomUUID().toString(), convId, "user", userPrompt, timestamp = now)
                )
                repository.upsertMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = convId,
                        role = "assistant",
                        content = reply,
                        modelUsed = "${WanyangIdentity.NAME}·本地自控",
                        timestamp = now + 1
                    )
                )
                return spoken to "${WanyangIdentity.NAME} · 本地自控"
            }

            val weatherIntent = if (!isMultiPartCall) WeatherAssistant.detectWeatherIntent(userPrompt) else null
            if (weatherIntent != null) {
                onStatusUpdate("正在联网查询实时天气…")
                val weatherRes = WeatherAssistant.queryWeather(getApplication(), weatherIntent)
                val (spokenReply, fullMarkdown) = when (weatherRes) {
                    is WeatherResult.Success ->
                        WeatherAssistant.formatSpokenForecast(weatherRes.forecast) to weatherRes.formattedMessage
                    is WeatherResult.Error ->
                        weatherRes.message to weatherRes.message
                }
                val convId = ensureConversation(
                    titleHint = "天气：${weatherIntent.placeName ?: "当前位置"}",
                    providerId = _uiState.value.activeProvider?.id ?: "wanyang_weather",
                    modelName = "${WanyangIdentity.NAME}·天气"
                )
                val now = System.currentTimeMillis()
                repository.upsertMessage(
                    MessageEntity(UUID.randomUUID().toString(), convId, "user", userPrompt, timestamp = now)
                )
                repository.upsertMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = convId,
                        role = "assistant",
                        content = fullMarkdown,
                        modelUsed = "${WanyangIdentity.NAME}·实时天气",
                        isError = weatherRes is WeatherResult.Error,
                        timestamp = now + 1
                    )
                )
                return spokenReply to "${WanyangIdentity.NAME} · 实时天气"
            }
        }

        val candidates = resolveCallCandidates(needsVision = needsVision)
        val first = candidates.firstOrNull()
        if (first == null) {
            return "当前可用${if (needsVision) "视觉" else "对话"}模型均在冷却、今日停用或被手动禁用，请在「模型健康与小黑屋」查看或补充接口。" to ""
        }

        val convId = ensureConversation(
            titleHint = if (needsVision) "实时视频识别通话" else "实时语音通话",
            providerId = first.provider.id,
            modelName = first.model
        )
        val now = System.currentTimeMillis()
        val displayUserText = if (isAutoScan) "【自动镜头识别】请识别当前画面并给出解答" else userPrompt
        val userEntity = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = convId,
            role = "user",
            content = displayUserText,
            timestamp = now
        )
        if (!isAutoScan) {
            repository.upsertMessage(userEntity)
        }

        val baseHistory = repository.getMessagesOnce(convId).takeLast(12)
        val attachmentsJson = if (imageFile != null && imageFile.exists()) {
            val att = ChatAttachment(
                id = UUID.randomUUID().toString(),
                name = "camera_frame.jpg",
                mimeType = "image/jpeg",
                type = AttachmentType.IMAGE,
                sizeBytes = imageFile.length(),
                localPath = imageFile.absolutePath
            )
            JSONArray().put(att.toJson()).toString()
        } else "[]"

        val callRequestMsg = MessageEntity(
            id = userEntity.id,
            conversationId = convId,
            role = "user",
            content = userPrompt,
            attachmentsJson = attachmentsJson,
            timestamp = now
        )
        val effectiveHistory = if (isAutoScan) {
            listOf(callRequestMsg)
        } else {
            baseHistory.dropLastWhile { it.id == userEntity.id } + callRequestMsg
        }

        val prefs = repository.preferencesStore.preferencesFlow.first()
        val callMemoryBlock = memoryManager.buildMemorySystemContext(userPrompt, maxChars = 1100)
        val callSystemPrompt = buildString {
            append(prefs.globalSystemPrompt.trim())
            if (callMemoryBlock.isNotBlank()) {
                append("\n\n")
                append(callMemoryBlock)
            }
            append("\n\n当前处于实时语音/视频通话模式：")
            append("请用自然、口语化、像真人打电话一样的简体中文直接回复，尽量控制在 2 到 4 句话内，不要输出 Markdown 标题、表格或冗余代码块。")
            if (needsVision) {
                append("如果附带了实时相机画面，请重点辨识图中的物种（植物/动物/昆虫）、物体或界面报错，给出明确名称/判断以及具体可执行的解决方案或养护/处理建议。")
            }
        }

        val skippedAuthProviders = mutableSetOf<String>()
        val failedSteps = mutableListOf<String>()
        var lastError = ""

        for ((index, candidate) in candidates.withIndex()) {
            if (candidate.provider.id in skippedAuthProviders) continue

            val hasRemaining = candidates.drop(index + 1).any { it.provider.id !in skippedAuthProviders }
            if (index > 0) {
                val prevShort = failedSteps.lastOrNull().orEmpty()
                onStatusUpdate(
                    if (prevShort.isNotBlank()) {
                        "$prevShort，正自动切换至「${candidate.provider.name} · ${candidate.model}」…"
                    } else {
                        "正自动切换至「${candidate.provider.name} · ${candidate.model}」…"
                    }
                )
            }

            val contentSb = StringBuilder()
            var errMsg: String? = null
            var firstTokenReceived = false
            var timedOut = false
            val timeoutMs = when {
                !hasRemaining -> 38_000L
                AutoModelRouter.isReasoningModel(candidate.model) -> 18_000L
                else -> 12_000L
            }

            coroutineScope {
                val collectJob = launch {
                    AiApiClient.streamChat(
                        provider = candidate.provider,
                        model = candidate.model,
                        history = effectiveHistory,
                        systemPrompt = callSystemPrompt,
                        streamEnabled = true,
                        fastFail = hasRemaining
                    ).collect { ev ->
                        when (ev) {
                            is StreamEvent.Reasoning -> {
                                firstTokenReceived = true
                            }
                            is StreamEvent.Delta -> {
                                firstTokenReceived = true
                                contentSb.append(ev.text)
                            }
                            is StreamEvent.Error -> {
                                errMsg = ev.message
                            }
                            else -> Unit
                        }
                    }
                }
                val watchdogJob = launch {
                    delay(timeoutMs)
                    if (!firstTokenReceived && collectJob.isActive) {
                        timedOut = true
                        collectJob.cancel()
                    }
                }
                collectJob.join()
                watchdogJob.cancel()
            }

            val (_, cleanReply) = splitThinkTags(contentSb.toString())
            val finalCandidateReply = cleanReply.trim()
            if (timedOut && finalCandidateReply.isBlank()) {
                errMsg = "模型响应超时（${timeoutMs / 1000}s 无首字）"
            } else if (errMsg == null && finalCandidateReply.isBlank()) {
                errMsg = "模型返回空内容"
            }

            val candidateKey = ModelHealthManager.makeKey(candidate.provider.id, candidate.model)
            val currentErr = errMsg
            if (currentErr == null && finalCandidateReply.isNotBlank()) {
                healthManager.recordSuccess(candidate.provider.id, candidate.model)
                callSessionFailedKeys.remove(candidateKey)
                authFailedProviderIds.remove(candidate.provider.id)
                if (needsVision) {
                    lastWorkingVideoCallCandidate = candidate.provider.id to candidate.model
                } else {
                    lastWorkingVoiceCallCandidate = candidate.provider.id to candidate.model
                }
                if (isAutoScan) {
                    repository.upsertMessage(userEntity)
                }
                val modelLabel = "${candidate.provider.name} · ${candidate.model}"
                val usedTag = if (needsVision) "实时视频·${candidate.model}" else "实时通话·${candidate.model}"
                repository.upsertMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = convId,
                        role = "assistant",
                        content = finalCandidateReply,
                        modelUsed = if (index > 0) "切换→$usedTag" else usedTag,
                        isError = false,
                        timestamp = System.currentTimeMillis()
                    )
                )
                repository.touchConversation(convId, candidate.provider.id, candidate.model)
                if (prefs.memoryAutoLearnEnabled && !isAutoScan) {
                    val convTitle = _uiState.value.conversations.firstOrNull { it.id == convId }?.title.orEmpty()
                    memoryManager.learnFromUserMessage(userPrompt)
                    memoryManager.recordConversationTopic(
                        conversationId = convId,
                        conversationTitle = convTitle,
                        userMessage = userPrompt,
                        assistantReply = finalCandidateReply
                    )
                }
                return finalCandidateReply to modelLabel
            }

            // Record failure & advance to next model automatically (never reuse inside this live call session)
            val failReason = currentErr ?: "无响应"
            lastError = failReason
            callSessionFailedKeys.add(candidateKey)
            healthManager.recordFailure(candidate.provider.id, candidate.model, failReason)
            if (AutoModelRouter.isProviderWideError(failReason)) {
                authFailedProviderIds.add(candidate.provider.id)
                skippedAuthProviders.add(candidate.provider.id)
            }
            if (needsVision && lastWorkingVideoCallCandidate == (candidate.provider.id to candidate.model)) {
                lastWorkingVideoCallCandidate = null
            } else if (!needsVision && lastWorkingVoiceCallCandidate == (candidate.provider.id to candidate.model)) {
                lastWorkingVoiceCallCandidate = null
            }
            val reasonTag = when {
                timedOut -> "无响应超时"
                AutoModelRouter.isAuthError(failReason) -> "鉴权失败"
                AutoModelRouter.isBillingError(failReason) -> "额度不足"
                else -> "暂不可用"
            }
            failedSteps.add("${candidate.model}$reasonTag")
        }

        val summaryReply = if (failedSteps.size > 1) {
            "抱歉，已自动轮换 ${failedSteps.size} 个模型均未收到有效回复（${lastError.take(50)}），请稍后重试。"
        } else {
            "抱歉，当前模型无响应（${lastError.take(60)}），请稍后重试。"
        }
        if (!isAutoScan) {
            repository.upsertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "assistant",
                    content = summaryReply,
                    modelUsed = if (needsVision) "实时视频·${first.model}" else "实时通话·${first.model}",
                    isError = true,
                    timestamp = System.currentTimeMillis()
                )
            )
        }
        return summaryReply to "${first.provider.name} · ${first.model}"
    }

    // Workspace & Storage Management
    fun refreshStorageSummary() {
        viewModelScope.launch {
            val summary = WorkspaceManager.inspectStorage(getApplication())
            _uiState.update { it.copy(storageSummary = summary) }
        }
    }

    fun deleteWorkspaceItem(item: WorkspaceItem) {
        viewModelScope.launch {
            val freed = WorkspaceManager.deleteItem(item.path)
            refreshStorageSummary()
            showToast("已删除「${item.name}」，释放 ${formatFileSize(freed)}")
        }
    }

    fun clearWorkspaceCategory(kind: WorkspaceItemKind) {
        viewModelScope.launch {
            val freed = WorkspaceManager.clearCategory(getApplication(), kind)
            refreshStorageSummary()
            showToast("已清空「${kind.label}」，释放 ${formatFileSize(freed)}")
        }
    }

    fun pruneKeepLatestFiles(keepCount: Int) {
        viewModelScope.launch {
            val (count, freed) = WorkspaceManager.pruneKeepLatest(
                context = getApplication(),
                keepLatestExports = keepCount,
                keepLatestProjects = keepCount,
                keepLatestAttachments = (keepCount * 2).coerceAtLeast(1),
                clearTtsCache = true
            )
            refreshStorageSummary()
            showToast("已清理 $count 个旧文件，释放 ${formatFileSize(freed)}")
        }
    }

    fun keepLatestConversations(keepCount: Int) {
        viewModelScope.launch {
            val all = _uiState.value.conversations.sortedByDescending { it.updatedAt }
            val toDelete = all.drop(keepCount.coerceAtLeast(0))
            val deletedIds = toDelete.map { it.id }
            val deletedMessages = repository.getMessagesForConversations(deletedIds)
            val remainingMessages = repository.getMessagesExcludingConversations(deletedIds)
            val linkedVideos = _uiState.value.videoTasks.filter { it.conversationId in deletedIds }
            linkedVideos.forEach { task ->
                pollingJobs.remove(task.id)?.cancel()
                repository.deleteVideoTask(task.id)
            }
            toDelete.forEach {
                repository.deleteConversation(it.id)
                failedKeysByConversation.remove(it.id)
                lastSuccessfulByConversation.remove(it.id)
            }
            val (deletedFiles, freedBytes) = WorkspaceManager.deleteConversationFiles(
                context = getApplication(),
                deletedMessages = deletedMessages,
                remainingMessages = remainingMessages,
                deletedVideoPaths = linkedVideos.map { it.localVideoPath }
            )
            if (_uiState.value.currentConversationId != null &&
                toDelete.any { it.id == _uiState.value.currentConversationId }
            ) {
                startNewChat()
            }
            refreshStorageSummary()
            val fileNote = if (deletedFiles > 0) "，同步清理 $deletedFiles 个关联文件（${formatFileSize(freedBytes)}）" else ""
            showToast("已清理 ${toDelete.size} 条旧对话$fileNote，保留最近 $keepCount 条")
        }
    }

    fun clearTtsCache() {
        viewModelScope.launch {
            val freed = WorkspaceManager.clearTtsCache(getApplication())
            refreshStorageSummary()
            showToast("已清空语音缓存，释放 ${formatFileSize(freed)}")
        }
    }

    private fun proposeCleanupPlan(plan: CleanupPlan) {
        viewModelScope.launch {
            val summary = WorkspaceManager.inspectStorage(getApplication())
            val totalFilesOnDisk = summary.exports.size + summary.projects.size + summary.attachments.size
            val oldExports = summary.exports.drop(plan.keepLatestExports).size
            val oldProjects = summary.projects.drop(plan.keepLatestProjects).size
            val oldAttachments = summary.attachments.drop(plan.keepLatestAttachments).size
            val willDeleteFiles = oldExports + oldProjects + oldAttachments
            val hasCache = summary.cacheBytes > 0L && plan.cleanTtsCache
            val oldChats = _uiState.value.conversations
                .sortedByDescending { it.updatedAt }
                .drop(plan.keepLatestConversations).size

            val hintParts = mutableListOf<String>()
            if (plan.cleanFiles) {
                val diskInfo = "当前共有：${summary.exports.size} 个修复包、${summary.projects.size} 个解压副本、${summary.attachments.size} 个附件（共 ${formatFileSize(summary.totalBytes)}）"
                val actionInfo = if (willDeleteFiles == 0 && !hasCache && totalFilesOnDisk > 0) {
                    "按保留规则本次将删除 0 个（可点下方按钮改为「全部删除」）"
                } else {
                    "预计删除：${oldExports} 个修复包、${oldProjects} 个解压副本、${oldAttachments} 个附件" +
                        if (hasCache) " 及语音缓存" else ""
                }
                hintParts.add("$diskInfo\n$actionInfo")
            }
            if (plan.cleanConversations) {
                hintParts.add("预计清理：$oldChats 条旧对话及其关联文件")
            }
            _uiState.update {
                it.copy(
                    storageSummary = summary,
                    pendingCleanupPlan = plan,
                    pendingCleanupHint = hintParts.joinToString("\n")
                )
            }
        }
    }

    fun dismissCleanupPlan() {
        _uiState.update { it.copy(pendingCleanupPlan = null, pendingCleanupHint = "") }
    }

    fun confirmCleanupPlan(forceDeleteAllFiles: Boolean = false) {
        val rawPlan = _uiState.value.pendingCleanupPlan ?: return
        val plan = if (forceDeleteAllFiles) {
            rawPlan.copy(
                cleanFiles = true,
                keepLatestExports = 0,
                keepLatestProjects = 0,
                keepLatestAttachments = 0,
                cleanTtsCache = true
            )
        } else rawPlan
        _uiState.update { it.copy(pendingCleanupPlan = null, pendingCleanupHint = "") }
        viewModelScope.launch {
            var deletedItems = 0
            var freedBytes = 0L
            if (plan.cleanFiles) {
                val (c, f) = WorkspaceManager.pruneKeepLatest(
                    context = getApplication(),
                    keepLatestExports = plan.keepLatestExports,
                    keepLatestProjects = plan.keepLatestProjects,
                    keepLatestAttachments = plan.keepLatestAttachments,
                    clearTtsCache = plan.cleanTtsCache
                )
                deletedItems += c
                freedBytes += f
                if (plan.keepLatestAttachments == 0) {
                    _uiState.update { it.copy(pendingAttachments = emptyList()) }
                }
                if (plan.keepLatestExports == 0) {
                    _uiState.update { it.copy(messageZipExports = emptyMap()) }
                }
            }
            var deletedChats = 0
            if (plan.cleanConversations) {
                val sorted = _uiState.value.conversations.sortedByDescending { it.updatedAt }
                val toDelete = sorted.drop(plan.keepLatestConversations.coerceAtLeast(0))
                val deletedIds = toDelete.map { it.id }
                val deletedMessages = repository.getMessagesForConversations(deletedIds)
                val remainingMessages = repository.getMessagesExcludingConversations(deletedIds)
                val linkedVideos = _uiState.value.videoTasks.filter { it.conversationId in deletedIds }
                linkedVideos.forEach { task ->
                    pollingJobs.remove(task.id)?.cancel()
                    repository.deleteVideoTask(task.id)
                }
                toDelete.forEach {
                    repository.deleteConversation(it.id)
                    failedKeysByConversation.remove(it.id)
                    lastSuccessfulByConversation.remove(it.id)
                }
                val (convFiles, convFreed) = WorkspaceManager.deleteConversationFiles(
                    context = getApplication(),
                    deletedMessages = deletedMessages,
                    remainingMessages = remainingMessages,
                    deletedVideoPaths = linkedVideos.map { it.localVideoPath }
                )
                deletedItems += convFiles
                freedBytes += convFreed
                deletedChats = toDelete.size
                if (_uiState.value.currentConversationId != null &&
                    toDelete.any { it.id == _uiState.value.currentConversationId }
                ) {
                    startNewChat()
                }
            }
            refreshStorageSummary()
            val summaryMsg = buildString {
                append("清理完成！")
                if (deletedItems > 0 || plan.cleanFiles) {
                    append("删除 $deletedItems 个文件（释放 ${formatFileSize(freedBytes)}）")
                }
                if (deletedChats > 0) {
                    if (deletedItems > 0 || plan.cleanFiles) append("，")
                    append("删除 $deletedChats 条旧对话")
                }
            }
            showToast(summaryMsg)
        }
    }

    override fun onCleared() {
        StreamingForegroundService.stop(getApplication())
        liveCallController.endCall()
        sttCoordinator.sherpaManager.releaseRecognizer()
        ttsManager.release()
        super.onCleared()
    }

    private fun splitThinkTags(raw: String): Pair<String, String> {
        val start = raw.indexOf("<think>")
        if (start == -1) return "" to raw
        val end = raw.indexOf("</think>", start + 7)
        return if (end == -1) {
            val thinking = raw.substring(start + 7)
            val before = raw.substring(0, start).trim()
            thinking.trim() to before
        } else {
            val thinking = raw.substring(start + 7, end).trim()
            val rest = (raw.substring(0, start) + raw.substring(end + 8)).trim()
            thinking to rest
        }
    }

    companion object {
        private const val TTS_KEY_ID = "tts_custom_api_key"
        private const val KEY_BROWSER_PROXY_PASS = "hk_browser_proxy_password"
        private const val KEY_BROWSER_GATEWAY_TOKEN = "hk_browser_gateway_token"
    }
}
