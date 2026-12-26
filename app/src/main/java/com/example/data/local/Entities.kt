package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val baseUrl: String,
    val keyHint: String,
    val defaultModel: String,
    val modelsJson: String,
    val videoProtocol: String,
    val videoModel: String,
    val videoEndpoint: String,
    val temperature: Float,
    val maxTokens: Int,
    val systemPrompt: String,
    val isActive: Boolean,
    val createdAt: Long
)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerId: String?,
    val modelName: String?,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String, // "user", "assistant", "system"
    val content: String,
    val reasoningContent: String = "",
    val attachmentsJson: String = "[]",
    val videoTaskId: String? = null,
    val modelUsed: String = "",
    val latencyMs: Long = 0L,
    val tokenHint: String = "",
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "video_tasks")
data class VideoTaskEntity(
    @PrimaryKey val id: String,
    val conversationId: String?,
    val providerId: String,
    val providerName: String,
    val model: String,
    val prompt: String,
    val aspectRatio: String,
    val durationSec: Int,
    val status: String, // PENDING, POLLING, COMPLETED, FAILED
    val remoteOperationId: String = "",
    val remoteVideoUrl: String = "",
    val localVideoPath: String = "",
    val errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
