package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "omnichat_prefs")

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val streamingEnabled: Boolean = true,
    val showReasoning: Boolean = true,
    val globalSystemPrompt: String = "你是一个专业、清晰、可靠的 AI 助手，擅长解答问题、编写和审查代码、分析文档与创意写作。请优先使用用户的提问语言回复，代码请给出规范且完整的实现。",
    val lastConversationId: String? = null
)

class PreferencesStore(private val context: Context) {
    private val keyThemeMode = stringPreferencesKey("theme_mode")
    private val keyStreaming = booleanPreferencesKey("streaming_enabled")
    private val keyShowReasoning = booleanPreferencesKey("show_reasoning")
    private val keyGlobalSystemPrompt = stringPreferencesKey("global_system_prompt")
    private val keyLastConversationId = stringPreferencesKey("last_conversation_id")

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        AppPreferences(
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[keyThemeMode] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK),
            streamingEnabled = prefs[keyStreaming] ?: true,
            showReasoning = prefs[keyShowReasoning] ?: true,
            globalSystemPrompt = prefs[keyGlobalSystemPrompt]
                ?: "你是一个专业、清晰、可靠的 AI 助手，擅长解答问题、编写和审查代码、分析文档与创意写作。请优先使用用户的提问语言回复，代码请给出规范且完整的实现。",
            lastConversationId = prefs[keyLastConversationId]
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[keyThemeMode] = mode.name }
    }

    suspend fun setStreamingEnabled(enabled: Boolean) {
        context.dataStore.edit { it[keyStreaming] = enabled }
    }

    suspend fun setShowReasoning(show: Boolean) {
        context.dataStore.edit { it[keyShowReasoning] = show }
    }

    suspend fun setGlobalSystemPrompt(prompt: String) {
        context.dataStore.edit { it[keyGlobalSystemPrompt] = prompt }
    }

    suspend fun setLastConversationId(id: String?) {
        context.dataStore.edit {
            if (id == null) it.remove(keyLastConversationId)
            else it[keyLastConversationId] = id
        }
    }
}
