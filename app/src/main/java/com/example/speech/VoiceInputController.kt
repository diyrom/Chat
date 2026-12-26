package com.example.speech

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VoiceLanguageMode(val label: String, val shortLabel: String, val primaryLocale: String) {
    AUTO_ZH_EN("中/英自动", "中/英", "zh-CN"),
    ZH_CN("仅简体中文", "中文", "zh-CN"),
    EN_US("仅英语", "EN", "en-US")
}

data class VoiceInputState(
    val isListening: Boolean = false,
    val partialText: String = "",
    val finalText: String = "",
    val rmsDb: Float = 0f,
    val languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO_ZH_EN,
    val errorMessage: String? = null,
    val needsSystemFallback: Boolean = false
)

/**
 * Wraps Android's native [SpeechRecognizer] for live Simplified Chinese / English voice input
 * with graceful error messages and a system-dialog fallback intent for ROMs without a bound service.
 */
class VoiceInputController(
    context: Context,
    private val onFinalResult: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    fun isAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    }.getOrDefault(false)

    fun setLanguageMode(mode: VoiceLanguageMode) {
        val wasListening = _state.value.isListening
        _state.update { it.copy(languageMode = mode, errorMessage = null) }
        if (wasListening) {
            stop()
            start(mode)
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null, needsSystemFallback = false) }
    }

    fun start(mode: VoiceLanguageMode = _state.value.languageMode) {
        if (!isAvailable()) {
            _state.update {
                it.copy(
                    isListening = false,
                    needsSystemFallback = true,
                    errorMessage = "当前设备未检测到默认语音识别服务，将尝试打开系统语音弹窗"
                )
            }
            return
        }

        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                    setRecognitionListener(listener)
                }
            }
            _state.update {
                it.copy(
                    isListening = true,
                    partialText = "",
                    finalText = "",
                    rmsDb = 0f,
                    languageMode = mode,
                    errorMessage = null,
                    needsSystemFallback = false
                )
            }
            recognizer?.startListening(buildRecognizerIntent(mode))
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isListening = false,
                    needsSystemFallback = true,
                    errorMessage = e.message ?: "无法启动语音识别"
                )
            }
        }
    }

    fun stop() {
        runCatching { recognizer?.stopListening() }
        _state.update { it.copy(isListening = false, rmsDb = 0f) }
    }

    fun cancel() {
        runCatching { recognizer?.cancel() }
        _state.update { it.copy(isListening = false, partialText = "", rmsDb = 0f, errorMessage = null) }
    }

    fun release() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.update { it.copy(isListening = true, errorMessage = null) }
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            _state.update { it.copy(rmsDb = rmsdB.coerceAtLeast(0f)) }
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _state.update { it.copy(isListening = false, rmsDb = 0f) }
        }

        override fun onError(error: Int) {
            val (msg, fallback) = mapSpeechError(error)
            _state.update {
                it.copy(
                    isListening = false,
                    rmsDb = 0f,
                    errorMessage = msg,
                    needsSystemFallback = fallback
                )
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull()?.trim().orEmpty()
            _state.update {
                it.copy(
                    isListening = false,
                    rmsDb = 0f,
                    partialText = "",
                    finalText = best,
                    errorMessage = if (best.isEmpty()) "未识别到有效语音，请再试一次" else null
                )
            }
            if (best.isNotEmpty()) {
                onFinalResult(best)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                _state.update { it.copy(partialText = text) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        fun buildRecognizerIntent(mode: VoiceLanguageMode): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, mode.primaryLocale)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, mode.primaryLocale)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                if (mode == VoiceLanguageMode.AUTO_ZH_EN) {
                    // Hints supporting engines (Google/Samsung) to recognize mixed or pure English alongside Simplified Chinese
                    putStringArrayListExtra(
                        "android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES",
                        arrayListOf("en-US")
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_PROMPT,
                        "请说简体中文或英语..."
                    )
                } else if (mode == VoiceLanguageMode.ZH_CN) {
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "请说简体中文...")
                } else {
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak in English...")
                }
            }

        private fun mapSpeechError(code: Int): Pair<String?, Boolean> = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "录音设备异常，请检查麦克风是否被占用" to false
            SpeechRecognizer.ERROR_CLIENT -> null to false
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "请先授予麦克风录音权限" to false
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "语音识别网络连接失败，请检查网络或下载离线中文语音包" to false
            SpeechRecognizer.ERROR_NO_MATCH -> "未听清您说的话，请靠近麦克风重试" to false
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音服务繁忙，请稍后再试" to false
            SpeechRecognizer.ERROR_SERVER -> "语音识别服务器暂不可用" to false
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未检测到说话声音" to false
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "当前语音引擎暂不支持该语言包，请切换语言或系统语音弹窗" to true
            else -> "语音识别失败 ($code)" to false
        }
    }
}
