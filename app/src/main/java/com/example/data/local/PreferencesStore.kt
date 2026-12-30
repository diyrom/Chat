package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.speech.SherpaDownloadSource
import com.example.speech.SttMode
import com.example.speech.VoiceLanguageMode
import com.example.tts.TtsEngineType
import com.example.ui.theme.ThemeMode
import com.example.update.AppUpdater
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "omnichat_prefs")

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val streamingEnabled: Boolean = true,
    val showReasoning: Boolean = true,
    val autoRouteEnabled: Boolean = false,
    val modelRecheckHours: Int = 24,
    val lastAutoRecheckAt: Long = 0L,
    val globalSystemPrompt: String = "你的名字叫万阳，是 OmniChat 内置的智能路由助手。当用户问起你叫什么名字时，请直接回复：你好，我叫万阳，很高兴认识你。你擅长解答问题、编写和审查代码、分析文档与创意写作，请优先使用用户的提问语言回复，代码请给出规范且完整的实现。",
    val lastConversationId: String? = null,
    // Voice Readout (TTS) Preferences
    val ttsEngine: TtsEngineType = TtsEngineType.ANDROID_ENHANCED,
    val ttsAutoRead: Boolean = false,
    val ttsSkipCode: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val ttsSystemVoiceName: String = "",
    val ttsApiBaseUrl: String = "http://192.168.1.100:8880/v1",
    val ttsApiModel: String = "kokoro",
    val ttsApiVoice: String = "zf_xiaobei",
    val ttsApiKeyHint: String = "",
    val ttsGeminiVoice: String = "Aoede",
    val ttsToneStyle: String = "NATURAL",
    // Speech-to-Text (STT) Preferences
    val sttMode: SttMode = SttMode.SHERPA_LOCAL,
    val sherpaDownloadSource: SherpaDownloadSource = SherpaDownloadSource.AUTO_RACE,
    val sherpaCustomUrl: String = "",
    val sttLanguageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO_ZH_EN,
    // App Self-Update Preferences
    val appUpdateUrl: String = AppUpdater.DEFAULT_UPDATE_URL,
    val autoCheckAppUpdate: Boolean = true,
    val lastAppUpdateCheckAt: Long = 0L,
    // Permanent Cross-Conversation Memory Preferences
    val memoryAutoLearnEnabled: Boolean = true
)

class PreferencesStore(private val context: Context) {
    private val keyThemeMode = stringPreferencesKey("theme_mode")
    private val keyStreaming = booleanPreferencesKey("streaming_enabled")
    private val keyShowReasoning = booleanPreferencesKey("show_reasoning")
    private val keyAutoRoute = booleanPreferencesKey("auto_route_enabled")
    private val keyRecheckHours = intPreferencesKey("model_recheck_hours")
    private val keyLastAutoRecheckAt = longPreferencesKey("last_auto_recheck_at")
    private val keyGlobalSystemPrompt = stringPreferencesKey("global_system_prompt")
    private val keyLastConversationId = stringPreferencesKey("last_conversation_id")

    private val keyTtsEngine = stringPreferencesKey("tts_engine")
    private val keyTtsAutoRead = booleanPreferencesKey("tts_auto_read")
    private val keyTtsSkipCode = booleanPreferencesKey("tts_skip_code")
    private val keyTtsRate = floatPreferencesKey("tts_rate")
    private val keyTtsPitch = floatPreferencesKey("tts_pitch")
    private val keyTtsSysVoice = stringPreferencesKey("tts_sys_voice")
    private val keyTtsApiBase = stringPreferencesKey("tts_api_base")
    private val keyTtsApiModel = stringPreferencesKey("tts_api_model")
    private val keyTtsApiVoice = stringPreferencesKey("tts_api_voice")
    private val keyTtsApiKeyHint = stringPreferencesKey("tts_api_key_hint")
    private val keyTtsGeminiVoice = stringPreferencesKey("tts_gemini_voice")
    private val keyTtsToneStyle = stringPreferencesKey("tts_tone_style")

    private val keySttMode = stringPreferencesKey("stt_mode")
    private val keySherpaSource = stringPreferencesKey("sherpa_download_source")
    private val keySherpaCustomUrl = stringPreferencesKey("sherpa_custom_url")
    private val keySttLanguageMode = stringPreferencesKey("stt_language_mode")
    private val keyAppUpdateUrl = stringPreferencesKey("app_update_url")
    private val keyAutoCheckAppUpdate = booleanPreferencesKey("auto_check_app_update")
    private val keyLastAppUpdateCheckAt = longPreferencesKey("last_app_update_check_at")
    private val keyMemoryAutoLearn = booleanPreferencesKey("memory_auto_learn_enabled")

    val preferencesFlow: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        AppPreferences(
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[keyThemeMode] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK),
            streamingEnabled = prefs[keyStreaming] ?: true,
            showReasoning = prefs[keyShowReasoning] ?: true,
            autoRouteEnabled = prefs[keyAutoRoute] ?: false,
            modelRecheckHours = prefs[keyRecheckHours] ?: 24,
            lastAutoRecheckAt = prefs[keyLastAutoRecheckAt] ?: 0L,
            globalSystemPrompt = prefs[keyGlobalSystemPrompt]
                ?: "你是一个专业、清晰、可靠的 AI 助手，擅长解答问题、编写和审查代码、分析文档与创意写作。请优先使用用户的提问语言回复，代码请给出规范且完整的实现。",
            lastConversationId = prefs[keyLastConversationId],
            ttsEngine = runCatching {
                TtsEngineType.valueOf(prefs[keyTtsEngine] ?: TtsEngineType.ANDROID_ENHANCED.name)
            }.getOrDefault(TtsEngineType.ANDROID_ENHANCED),
            ttsAutoRead = prefs[keyTtsAutoRead] ?: false,
            ttsSkipCode = prefs[keyTtsSkipCode] ?: true,
            ttsSpeechRate = prefs[keyTtsRate] ?: 1.0f,
            ttsPitch = prefs[keyTtsPitch] ?: 1.0f,
            ttsSystemVoiceName = prefs[keyTtsSysVoice].orEmpty(),
            ttsApiBaseUrl = prefs[keyTtsApiBase] ?: "http://192.168.1.100:8880/v1",
            ttsApiModel = prefs[keyTtsApiModel] ?: "kokoro",
            ttsApiVoice = prefs[keyTtsApiVoice] ?: "zf_xiaobei",
            ttsApiKeyHint = prefs[keyTtsApiKeyHint].orEmpty(),
            ttsGeminiVoice = prefs[keyTtsGeminiVoice] ?: "Aoede",
            ttsToneStyle = prefs[keyTtsToneStyle] ?: "NATURAL",
            sttMode = runCatching {
                SttMode.valueOf(prefs[keySttMode] ?: SttMode.SHERPA_LOCAL.name)
            }.getOrDefault(SttMode.SHERPA_LOCAL),
            sherpaDownloadSource = runCatching {
                SherpaDownloadSource.valueOf(prefs[keySherpaSource] ?: SherpaDownloadSource.AUTO_RACE.name)
            }.getOrDefault(SherpaDownloadSource.AUTO_RACE),
            sherpaCustomUrl = prefs[keySherpaCustomUrl].orEmpty(),
            sttLanguageMode = runCatching {
                VoiceLanguageMode.valueOf(prefs[keySttLanguageMode] ?: VoiceLanguageMode.AUTO_ZH_EN.name)
            }.getOrDefault(VoiceLanguageMode.AUTO_ZH_EN),
            appUpdateUrl = prefs[keyAppUpdateUrl]?.takeIf { it.isNotBlank() } ?: AppUpdater.DEFAULT_UPDATE_URL,
            autoCheckAppUpdate = prefs[keyAutoCheckAppUpdate] ?: true,
            lastAppUpdateCheckAt = prefs[keyLastAppUpdateCheckAt] ?: 0L,
            memoryAutoLearnEnabled = prefs[keyMemoryAutoLearn] ?: true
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

    suspend fun setAutoRouteEnabled(enabled: Boolean) {
        context.dataStore.edit { it[keyAutoRoute] = enabled }
    }

    suspend fun setModelRecheckHours(hours: Int) {
        context.dataStore.edit { it[keyRecheckHours] = hours }
    }

    suspend fun setLastAutoRecheckAt(timestamp: Long) {
        context.dataStore.edit { it[keyLastAutoRecheckAt] = timestamp }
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

    suspend fun setTtsEngine(engine: TtsEngineType) {
        context.dataStore.edit { it[keyTtsEngine] = engine.name }
    }

    suspend fun setTtsAutoRead(enabled: Boolean) {
        context.dataStore.edit { it[keyTtsAutoRead] = enabled }
    }

    suspend fun setTtsSkipCode(skip: Boolean) {
        context.dataStore.edit { it[keyTtsSkipCode] = skip }
    }

    suspend fun setTtsRate(rate: Float) {
        context.dataStore.edit { it[keyTtsRate] = rate }
    }

    suspend fun setTtsPitch(pitch: Float) {
        context.dataStore.edit { it[keyTtsPitch] = pitch }
    }

    suspend fun setTtsSystemVoice(voiceName: String) {
        context.dataStore.edit { it[keyTtsSysVoice] = voiceName }
    }

    suspend fun setTtsGeminiVoice(voiceName: String) {
        context.dataStore.edit { it[keyTtsGeminiVoice] = voiceName }
    }

    suspend fun setTtsToneStyle(styleId: String) {
        context.dataStore.edit { it[keyTtsToneStyle] = styleId }
    }

    suspend fun setTtsApiConfig(baseUrl: String, model: String, voice: String, keyHint: String?) {
        context.dataStore.edit {
            it[keyTtsApiBase] = baseUrl.trim()
            it[keyTtsApiModel] = model.trim()
            it[keyTtsApiVoice] = voice.trim()
            if (keyHint != null) {
                it[keyTtsApiKeyHint] = keyHint
            }
        }
    }

    suspend fun setSttMode(mode: SttMode) {
        context.dataStore.edit { it[keySttMode] = mode.name }
    }

    suspend fun setSherpaDownloadConfig(source: SherpaDownloadSource, customUrl: String) {
        context.dataStore.edit {
            it[keySherpaSource] = source.name
            it[keySherpaCustomUrl] = customUrl.trim()
        }
    }

    suspend fun setSttLanguageMode(mode: VoiceLanguageMode) {
        context.dataStore.edit { it[keySttLanguageMode] = mode.name }
    }

    suspend fun setAppUpdateConfig(url: String, autoCheck: Boolean) {
        context.dataStore.edit {
            it[keyAppUpdateUrl] = url.trim().ifBlank { AppUpdater.DEFAULT_UPDATE_URL }
            it[keyAutoCheckAppUpdate] = autoCheck
        }
    }

    suspend fun setLastAppUpdateCheckAt(timestamp: Long) {
        context.dataStore.edit { it[keyLastAppUpdateCheckAt] = timestamp }
    }

    suspend fun setMemoryAutoLearnEnabled(enabled: Boolean) {
        context.dataStore.edit { it[keyMemoryAutoLearn] = enabled }
    }
}
