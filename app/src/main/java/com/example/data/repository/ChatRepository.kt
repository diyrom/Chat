package com.example.data.repository

import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.KeyVault
import com.example.data.local.MessageDao
import com.example.data.local.MessageEntity
import com.example.data.local.PreferencesStore
import com.example.data.local.ProviderDao
import com.example.data.local.ProviderEntity
import com.example.data.local.VideoTaskDao
import com.example.data.local.VideoTaskEntity
import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.data.model.VideoProtocol
import com.example.data.model.maskApiKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.util.UUID

class ChatRepository(
    private val providerDao: ProviderDao,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val videoTaskDao: VideoTaskDao,
    private val keyVault: KeyVault,
    val preferencesStore: PreferencesStore
) {
    val providersFlow: Flow<List<ProviderConfig>> = providerDao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val conversationsFlow: Flow<List<ConversationEntity>> = conversationDao.observeAll()
    val videoTasksFlow: Flow<List<VideoTaskEntity>> = videoTaskDao.observeAll()

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        messageDao.observeByConversation(conversationId)

    suspend fun getMessagesOnce(conversationId: String): List<MessageEntity> =
        messageDao.getByConversationOnce(conversationId)

    suspend fun getMessagesExcludingConversation(excludedConversationId: String): List<MessageEntity> =
        messageDao.getMessagesExcludingConversation(excludedConversationId)

    suspend fun getMessagesExcludingConversations(excludedIds: List<String>): List<MessageEntity> =
        if (excludedIds.isEmpty()) emptyList() else messageDao.getMessagesExcludingConversations(excludedIds)

    suspend fun getMessagesForConversations(conversationIds: List<String>): List<MessageEntity> =
        if (conversationIds.isEmpty()) emptyList() else messageDao.getMessagesForConversations(conversationIds)

    suspend fun saveProvider(config: ProviderConfig): ProviderConfig {
        val id = config.id.ifBlank { UUID.randomUUID().toString() }
        val normalizedUrl = config.baseUrl.trim().trimEnd('/')
        if (config.apiKey.isNotBlank()) {
            keyVault.saveKey(id, config.apiKey)
        } else if (config.keyHint.isEmpty()) {
            keyVault.removeKey(id)
        }
        val finalKey = if (config.apiKey.isNotBlank()) config.apiKey.trim() else keyVault.getKey(id)
        val existingAll = providerDao.getAllOnce()
        val makeActive = config.isActive || existingAll.none { it.isActive }

        val entity = ProviderEntity(
            id = id,
            name = config.name.trim(),
            protocol = config.protocol.name,
            baseUrl = normalizedUrl,
            keyHint = maskApiKey(finalKey),
            defaultModel = config.defaultModel.trim(),
            modelsJson = JSONArray(config.availableModels.distinct()).toString(),
            videoProtocol = config.videoProtocol.name,
            videoModel = config.videoModel.trim(),
            videoEndpoint = config.videoEndpoint.trim(),
            temperature = config.temperature,
            maxTokens = config.maxTokens,
            systemPrompt = config.systemPrompt.trim(),
            isActive = makeActive,
            createdAt = config.createdAt
        )
        providerDao.upsert(entity)
        if (makeActive) {
            providerDao.setActive(id)
        }
        return entity.toDomain()
    }

    suspend fun setActiveProvider(id: String) {
        providerDao.setActive(id)
    }

    suspend fun updateProviderModel(id: String, model: String) {
        val existing = providerDao.getById(id) ?: return
        val models = parseModels(existing.modelsJson).toMutableList()
        if (model !in models && model.isNotBlank()) {
            models.add(0, model)
        }
        providerDao.upsert(
            existing.copy(
                defaultModel = model,
                modelsJson = JSONArray(models.distinct()).toString()
            )
        )
    }

    suspend fun updateProviderModelsList(id: String, models: List<String>) {
        val existing = providerDao.getById(id) ?: return
        providerDao.upsert(existing.copy(modelsJson = JSONArray(models.distinct()).toString()))
    }

    suspend fun deleteProvider(id: String) {
        keyVault.removeKey(id)
        providerDao.deleteById(id)
        val remaining = providerDao.getAllOnce()
        if (remaining.isNotEmpty() && remaining.none { it.isActive }) {
            providerDao.setActive(remaining.first().id)
        }
    }

    suspend fun getProviderById(id: String): ProviderConfig? =
        providerDao.getById(id)?.toDomain()

    suspend fun getActiveProvider(): ProviderConfig? =
        providerDao.getActiveOnce()?.toDomain()

    suspend fun createConversation(
        title: String = "新对话",
        providerId: String? = null,
        modelName: String? = null
    ): ConversationEntity {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = title,
            providerId = providerId,
            modelName = modelName,
            createdAt = now,
            updatedAt = now
        )
        conversationDao.upsert(entity)
        preferencesStore.setLastConversationId(entity.id)
        return entity
    }

    suspend fun renameConversation(id: String, title: String) =
        conversationDao.rename(id, title.trim().ifEmpty { "新对话" })

    suspend fun togglePinConversation(id: String, pinned: Boolean) =
        conversationDao.setPinned(id, pinned)

    suspend fun touchConversation(id: String, providerId: String?, modelName: String?) =
        conversationDao.touch(id, providerId, modelName)

    suspend fun deleteConversation(id: String) = conversationDao.deleteById(id)
    suspend fun clearAllConversations() = conversationDao.clearAll()

    suspend fun upsertMessage(message: MessageEntity) = messageDao.upsert(message)
    suspend fun updateMessage(message: MessageEntity) = messageDao.update(message)
    suspend fun deleteMessage(id: String) = messageDao.deleteById(id)
    suspend fun deleteMessagesFrom(conversationId: String, fromTimestamp: Long) =
        messageDao.deleteFromTimestamp(conversationId, fromTimestamp)

    suspend fun upsertVideoTask(task: VideoTaskEntity) = videoTaskDao.upsert(task)
    suspend fun getVideoTask(id: String): VideoTaskEntity? = videoTaskDao.getById(id)
    fun observeVideoTask(id: String): Flow<VideoTaskEntity?> = videoTaskDao.observeById(id)
    suspend fun deleteVideoTask(id: String) = videoTaskDao.deleteById(id)
    suspend fun clearVideoTasks() = videoTaskDao.clearAll()

    private fun ProviderEntity.toDomain(): ProviderConfig = ProviderConfig(
        id = id,
        name = name,
        protocol = runCatching { ApiProtocol.valueOf(protocol) }.getOrDefault(ApiProtocol.OPENAI_COMPATIBLE),
        baseUrl = baseUrl,
        apiKey = keyVault.getKey(id),
        keyHint = keyHint,
        defaultModel = defaultModel,
        availableModels = parseModels(modelsJson),
        videoProtocol = runCatching { VideoProtocol.valueOf(videoProtocol) }.getOrDefault(VideoProtocol.NONE),
        videoModel = videoModel,
        videoEndpoint = videoEndpoint,
        temperature = temperature,
        maxTokens = maxTokens,
        systemPrompt = systemPrompt,
        isActive = isActive,
        createdAt = createdAt
    )

    private fun parseModels(json: String): List<String> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length())
            .mapNotNull { arr.optString(it).trim().takeIf(String::isNotBlank) }
            .distinct()
    }.getOrDefault(emptyList())
}
