package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers ORDER BY isActive DESC, createdAt DESC")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers ORDER BY isActive DESC, createdAt DESC")
    suspend fun getAllOnce(): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProviderEntity?

    @Query("SELECT * FROM providers WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveOnce(): ProviderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProviderEntity)

    @Query("UPDATE providers SET isActive = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setActive(id: String)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE conversations SET updatedAt = :updatedAt, providerId = :providerId, modelName = :modelName WHERE id = :id")
    suspend fun touch(id: String, providerId: String?, modelName: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversations")
    suspend fun clearAll()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    fun observeByConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC")
    suspend fun getByConversationOnce(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId != :excludedConversationId")
    suspend fun getMessagesExcludingConversation(excludedConversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId NOT IN (:excludedIds)")
    suspend fun getMessagesExcludingConversations(excludedIds: List<String>): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId IN (:conversationIds)")
    suspend fun getMessagesForConversations(conversationIds: List<String>): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageEntity)

    @Update
    suspend fun update(entity: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND timestamp >= :fromTimestamp")
    suspend fun deleteFromTimestamp(conversationId: String, fromTimestamp: Long)
}

@Dao
interface VideoTaskDao {
    @Query("SELECT * FROM video_tasks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VideoTaskEntity>>

    @Query("SELECT * FROM video_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VideoTaskEntity?

    @Query("SELECT * FROM video_tasks WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<VideoTaskEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: VideoTaskEntity)

    @Query("DELETE FROM video_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM video_tasks")
    suspend fun clearAll()
}
