package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import com.example.data.model.maskApiKey
import com.example.data.remote.AiApiClient
import com.example.data.remote.ConnectionTestResult
import com.example.data.remote.StreamEvent
import com.example.data.remote.VideoApiClient
import com.example.data.repository.ChatRepository
import com.example.tts.TtsEngineType
import com.example.tts.TtsManager
import com.example.tts.TtsUiState
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class AppScreen {
    CHAT,
    PROVIDERS,
    VIDEO_STUDIO,
    SETTINGS
}

enum class ComposerMode(val label: String) {
    CHAT("对话"),
    VIDEO("视频生成")
}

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
    val isStreaming: Boolean = false,
    val streamingMessageId: String? = null,
    val streamingText: String = "",
    val streamingReasoning: String = "",
    val preferences: AppPreferences = AppPreferences(),
    val toastMessage: String? = null
)

class OmniChatViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val keyVault = KeyVault(application)
    private val repository = ChatRepository(
        providerDao = db.providerDao(),
        conversationDao = db.conversationDao(),
        messageDao = db.messageDao(),
        videoTaskDao = db.videoTaskDao(),
        keyVault = keyVault,
        preferencesStore = PreferencesStore(application)
    )

    val ttsManager = TtsManager(
        context = application,
        onError = { msg -> showToast(msg) }
    )
    val ttsState: StateFlow<TtsUiState> = ttsManager.state

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var messagesJob: Job? = null
    private var streamingJob: Job? = null
    private val pollingJobs = mutableMapOf<String, Job>()

    init {
        observeState()
    }

    private fun observeState() {
        viewModelScope.launch {
            repository.preferencesStore.preferencesFlow.collectLatest { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
                if (_uiState.value.currentConversationId == null && prefs.lastConversationId != null) {
                    val exists = repository.getMessagesOnce(prefs.lastConversationId)
                    if (exists.isNotEmpty() || _uiState.value.conversations.any { it.id == prefs.lastConversationId }) {
                        selectConversation(prefs.lastConversationId)
                    }
                }
            }
        }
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
        viewModelScope.launch {
            repository.deleteConversation(id)
            if (_uiState.value.currentConversationId == id) {
                startNewChat()
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            stopStreaming()
            repository.clearAllConversations()
            repository.clearVideoTasks()
            startNewChat()
            showToast("已清空所有对话与视频记录")
        }
    }

    fun selectProviderAndModel(providerId: String, model: String) {
        viewModelScope.launch {
            repository.setActiveProvider(providerId)
            repository.updateProviderModel(providerId, model)
            _uiState.update { it.copy(activeModel = model) }
        }
    }

    fun saveProvider(config: ProviderConfig, onSaved: (() -> Unit)? = null) {
        viewModelScope.launch {
            val saved = repository.saveProvider(config)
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
            showToast("已删除接口配置")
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
            _uiState.update { it.copy(pendingAttachments = emptyList()) }
            submitVideoFromChat(
                provider = provider,
                prompt = prompt,
                referenceImage = attachments.firstOrNull { it.type == AttachmentType.IMAGE }
            )
            return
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
            runAssistantStream(convId, provider, activeModel)
        }
    }

    fun regenerateMessage(message: MessageEntity) {
        val state = _uiState.value
        if (state.isStreaming) return
        val provider = state.activeProvider ?: run {
            showToast("请先配置 AI 接口")
            return
        }
        val activeModel = state.activeModel.ifBlank { provider.defaultModel }
        val convId = state.currentConversationId ?: return

        viewModelScope.launch {
            if (message.role == "assistant") {
                repository.deleteMessagesFrom(convId, message.timestamp)
            }
            delay(50)
            runAssistantStream(convId, provider, activeModel)
        }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch {
            repository.deleteMessage(id)
        }
    }

    fun stopStreaming() {
        val job = streamingJob ?: return
        job.cancel()
        streamingJob = null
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

    private suspend fun runAssistantStream(
        conversationId: String,
        provider: ProviderConfig,
        model: String
    ) {
        val history = repository.getMessagesOnce(conversationId)
        val assistantMsgId = UUID.randomUUID().toString()
        val startTime = System.currentTimeMillis()

        val placeholder = MessageEntity(
            id = assistantMsgId,
            conversationId = conversationId,
            role = "assistant",
            content = "",
            modelUsed = model,
            timestamp = startTime
        )
        repository.upsertMessage(placeholder)

        _uiState.update {
            it.copy(
                isStreaming = true,
                streamingMessageId = assistantMsgId,
                streamingText = "",
                streamingReasoning = ""
            )
        }

        streamingJob?.cancel()
        streamingJob = viewModelScope.launch {
            val rawContentBuilder = StringBuilder()
            val explicitReasoningBuilder = StringBuilder()
            var lastDbFlush = 0L
            var tokenHint = ""
            var errorMsg: String? = null

            try {
                val prefs = repository.preferencesStore.preferencesFlow.first()
                AiApiClient.streamChat(
                    provider = provider,
                    model = model,
                    history = history,
                    systemPrompt = prefs.globalSystemPrompt,
                    streamEnabled = prefs.streamingEnabled
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Reasoning -> {
                            explicitReasoningBuilder.append(event.text)
                            _uiState.update {
                                it.copy(streamingReasoning = explicitReasoningBuilder.toString())
                            }
                        }
                        is StreamEvent.Delta -> {
                            rawContentBuilder.append(event.text)
                            val (parsedReasoning, parsedContent) = splitThinkTags(rawContentBuilder.toString())
                            val combinedReasoning = buildString {
                                if (explicitReasoningBuilder.isNotEmpty()) append(explicitReasoningBuilder)
                                if (parsedReasoning.isNotEmpty()) {
                                    if (isNotEmpty()) append("\n")
                                    append(parsedReasoning)
                                }
                            }
                            _uiState.update {
                                it.copy(
                                    streamingText = parsedContent,
                                    streamingReasoning = combinedReasoning
                                )
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastDbFlush > 450L) {
                                lastDbFlush = now
                                repository.updateMessage(
                                    placeholder.copy(
                                        content = parsedContent,
                                        reasoningContent = combinedReasoning
                                    )
                                )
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
            } catch (_: CancellationException) {
                // User tapped Stop — keep partial output cleanly
            } finally {
                val (parsedReasoning, parsedContent) = splitThinkTags(rawContentBuilder.toString())
                val combinedReasoning = buildString {
                    if (explicitReasoningBuilder.isNotEmpty()) append(explicitReasoningBuilder)
                    if (parsedReasoning.isNotEmpty()) {
                        if (isNotEmpty()) append("\n")
                        append(parsedReasoning)
                    }
                }
                val finalContent = when {
                    errorMsg != null && parsedContent.isBlank() -> errorMsg!!
                    errorMsg != null -> "$parsedContent\n\n> 请求中断：$errorMsg"
                    parsedContent.isBlank() -> "（已停止生成）"
                    else -> parsedContent
                }
                val latency = System.currentTimeMillis() - startTime
                repository.updateMessage(
                    placeholder.copy(
                        content = finalContent,
                        reasoningContent = combinedReasoning,
                        latencyMs = latency,
                        tokenHint = tokenHint,
                        isError = errorMsg != null && parsedContent.isBlank()
                    )
                )
                repository.touchConversation(conversationId, provider.id, model)
                _uiState.update {
                    it.copy(
                        isStreaming = false,
                        streamingMessageId = null,
                        streamingText = "",
                        streamingReasoning = ""
                    )
                }
                streamingJob = null

                // Auto-read finished assistant message when enabled
                val prefsAfter = _uiState.value.preferences
                if (prefsAfter.ttsAutoRead && errorMsg == null && parsedContent.isNotBlank()) {
                    speakMessage(assistantMsgId, parsedContent)
                }
            }
        }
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
    fun speakMessage(messageId: String, text: String) {
        val prefs = _uiState.value.preferences
        val ttsKey = keyVault.getKey(TTS_KEY_ID)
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
            apiVoice = prefs.ttsApiVoice
        )
    }

    fun previewVoice(sampleText: String = "你好，我是 OmniChat 语音助手。这段话不会念出任何逗号、句号或标点符号，听起来会更加自然流畅。") {
        speakMessage("preview_sample", sampleText)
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

    fun saveTtsApiConfig(baseUrl: String, model: String, voice: String, newApiKey: String) {
        viewModelScope.launch {
            val hint = if (newApiKey.isNotBlank()) {
                keyVault.saveKey(TTS_KEY_ID, newApiKey.trim())
                maskApiKey(newApiKey.trim())
            } else {
                null
            }
            repository.preferencesStore.setTtsApiConfig(baseUrl, model, voice, hint)
            showToast("开源语音接口配置已保存")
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

    override fun onCleared() {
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
    }
}
