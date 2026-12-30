package com.example.speech

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VoiceLanguageMode(val label: String, val shortLabel: String, val primaryLocale: String) {
    AUTO_ZH_EN("中/英自动", "中/英", "zh-CN"),
    ZH_CN("仅简体中文", "中文", "zh-CN"),
    EN_US("仅英语", "EN", "en-US")
}

data class VoiceInputState(
    val isListening: Boolean = false,
    val isProcessing: Boolean = false,
    val partialText: String = "",
    val finalText: String = "",
    val rmsDb: Float = 0f,
    val languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO_ZH_EN,
    val activeSourceLabel: String = "",
    val statusHint: String = "",
    val errorMessage: String? = null,
    val needsSystemFallback: Boolean = false,
    val suggestDownloadSherpa: Boolean = false,
    val elapsedSeconds: Int = 0,
    val remainingSeconds: Int = -1,
    val maxDurationSeconds: Int = 120
)

/**
 * Local voice input controller supporting:
 * 1. Local Offline Open-Source Sherpa-ONNX (SenseVoice) via native AudioRecord
 * 2. Android native SpeechRecognizer mode / automatic fallback when offline pack is missing
 */
class VoiceInputController(
    context: Context,
    private val sttCoordinator: SttEngineCoordinator,
    private val sttModeProvider: () -> SttMode,
    private val maxDurationSecondsProvider: () -> Int = { DEFAULT_MAX_DURATION_SECONDS },
    private val onNotice: (String) -> Unit = {},
    private val onFinalResult: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var systemRecognizer: SpeechRecognizer? = null
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private val recordedChunks = mutableListOf<ShortArray>()
    private val chunksLock = Any()

    private val _state = MutableStateFlow(VoiceInputState())
    val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    fun isSystemSpeechAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    }.getOrDefault(false)

    fun setLanguageMode(mode: VoiceLanguageMode) {
        val wasListening = _state.value.isListening
        _state.update { it.copy(languageMode = mode, errorMessage = null) }
        if (wasListening) {
            cancel()
            start(mode)
        }
    }

    fun clearError() {
        _state.update {
            it.copy(
                errorMessage = null,
                needsSystemFallback = false,
                suggestDownloadSherpa = false,
                statusHint = ""
            )
        }
    }

    fun start(mode: VoiceLanguageMode = _state.value.languageMode) {
        val sttMode = sttModeProvider()
        if (sttMode == SttMode.SYSTEM_NATIVE) {
            startSystemRecognizer(mode)
            return
        }
        if (!sttCoordinator.sherpaManager.isModelReady() && isSystemSpeechAvailable()) {
            onNotice("本地 Sherpa-ONNX 离线包尚未下载，已使用本机系统语音（可在设置中下载离线包）")
            startSystemRecognizer(mode)
            return
        }
        startBuiltInRecorder(mode, sttMode)
    }

    @SuppressLint("MissingPermission")
    private fun startBuiltInRecorder(languageMode: VoiceLanguageMode, sttMode: SttMode) {
        stopRecorderOnly()
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder?.release()
            _state.update {
                it.copy(
                    isListening = false,
                    needsSystemFallback = true,
                    errorMessage = "无法打开麦克风录音，请检查录音权限或占用情况"
                )
            }
            return
        }

        synchronized(chunksLock) { recordedChunks.clear() }
        audioRecord = recorder
        val modeLabel = when (sttMode) {
            SttMode.SHERPA_LOCAL -> "本地开源 Sherpa-ONNX"
            SttMode.SYSTEM_NATIVE -> "本机系统语音"
        }

        val maxDurationSec = maxDurationSecondsProvider().coerceIn(30, 180)
        val maxDurationMs = maxDurationSec * 1000L

        _state.update {
            it.copy(
                isListening = true,
                isProcessing = false,
                partialText = "",
                finalText = "",
                rmsDb = 0f,
                languageMode = languageMode,
                activeSourceLabel = modeLabel,
                statusHint = "正在聆听…最长 $maxDurationSec 秒，说完点停止转写",
                errorMessage = null,
                needsSystemFallback = false,
                suggestDownloadSherpa = false,
                elapsedSeconds = 0,
                remainingSeconds = -1,
                maxDurationSeconds = maxDurationSec
            )
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val readBuf = ShortArray(1600) // 100ms at 16kHz
            var toneGen: ToneGenerator? = null
            try {
                recorder.startRecording()
                var lastVoiceAt = System.currentTimeMillis()
                var heardSpeech = false
                val startAt = lastVoiceAt
                var lastElapsedSec = 0
                var lastBeepRemainSec = -1

                while (isActive && _state.value.isListening) {
                    val read = recorder.read(readBuf, 0, readBuf.size)
                    if (read > 0) {
                        val copy = readBuf.copyOf(read)
                        synchronized(chunksLock) {
                            recordedChunks.add(copy)
                        }
                        val rms = SttAudioUtils.computeRmsDb(readBuf, read)
                        val now = System.currentTimeMillis()
                        if (rms >= 3.0f) {
                            heardSpeech = true
                            lastVoiceAt = now
                        }
                        val elapsedMs = now - startAt
                        val elapsedSec = (elapsedMs / 1000L).toInt()
                        val remainMs = (maxDurationMs - elapsedMs).coerceAtLeast(0L)
                        val remainSec = if (remainMs <= COUNTDOWN_WARN_MS) {
                            ((remainMs + 999L) / 1000L).toInt().coerceIn(1, 10)
                        } else -1

                        if (remainSec in 1..10 && remainSec != lastBeepRemainSec) {
                            lastBeepRemainSec = remainSec
                            runCatching {
                                val gen = toneGen ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70).also { toneGen = it }
                                gen.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
                            }
                        }

                        if (elapsedSec != lastElapsedSec || remainSec != _state.value.remainingSeconds) {
                            lastElapsedSec = elapsedSec
                            _state.update { st ->
                                st.copy(
                                    rmsDb = rms,
                                    elapsedSeconds = elapsedSec,
                                    remainingSeconds = remainSec,
                                    partialText = when {
                                        remainSec in 1..10 -> "录音即将结束 · 滴 $remainSec 秒"
                                        heardSpeech -> "已持续 ${formatDuration(elapsedSec)} / ${formatDuration(maxDurationSec)}，停顿 5 秒或点停止转写"
                                        else -> "等待说话…最长 ${formatDuration(maxDurationSec)}"
                                    }
                                )
                            }
                        } else {
                            _state.update { st -> st.copy(rmsDb = rms) }
                        }

                        // Relaxed auto-stop after 5.0s trailing silence so long 1-2 minute dictation is never cut off mid-thought
                        if (heardSpeech && (now - lastVoiceAt) >= TRAILING_SILENCE_STOP_MS && elapsedMs >= 1500L) {
                            withContext(Dispatchers.Main) {
                                stopAndTranscribe()
                            }
                            break
                        }
                        if (elapsedMs >= maxDurationMs) {
                            withContext(Dispatchers.Main) {
                                stopAndTranscribe()
                            }
                            break
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _state.update {
                        it.copy(
                            isListening = false,
                            isProcessing = false,
                            rmsDb = 0f,
                            elapsedSeconds = 0,
                            remainingSeconds = -1,
                            errorMessage = e.message ?: "录音中断"
                        )
                    }
                }
            } finally {
                runCatching { toneGen?.release() }
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
                if (audioRecord === recorder) {
                    audioRecord = null
                }
            }
        }
    }

    fun stop() {
        val sttMode = sttModeProvider()
        if (sttMode == SttMode.SYSTEM_NATIVE || (!sttCoordinator.sherpaManager.isModelReady() && systemRecognizer != null)) {
            runCatching { systemRecognizer?.stopListening() }
            _state.update { it.copy(isListening = false, rmsDb = 0f) }
            return
        }
        stopAndTranscribe()
    }

    private fun stopAndTranscribe() {
        val wasListening = _state.value.isListening
        stopRecorderOnly()
        if (!wasListening) return

        val pcmShorts = synchronized(chunksLock) {
            val combined = SttAudioUtils.combineChunks(recordedChunks)
            recordedChunks.clear()
            combined
        }

        if (pcmShorts.isEmpty()) {
            _state.update {
                it.copy(
                    isListening = false,
                    isProcessing = false,
                    rmsDb = 0f,
                    errorMessage = "未检测到麦克风声音"
                )
            }
            return
        }

        val lang = _state.value.languageMode
        val mode = sttModeProvider()
        _state.update {
            it.copy(
                isListening = false,
                isProcessing = true,
                rmsDb = 0f,
                partialText = "",
                statusHint = "正在语音转文本..."
            )
        }

        scope.launch {
            val result = sttCoordinator.transcribeAudio(
                pcmShorts = pcmShorts,
                mode = mode,
                languageMode = lang,
                onStatus = { status ->
                    _state.update { it.copy(statusHint = status) }
                }
            )
            when (result) {
                is SttTranscribeResult.Success -> {
                    result.notice?.let(onNotice)
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            finalText = result.text,
                            activeSourceLabel = result.sourceLabel,
                            statusHint = "识别完成 · ${result.sourceLabel}",
                            errorMessage = null,
                            suggestDownloadSherpa = false,
                            needsSystemFallback = false
                        )
                    }
                    onFinalResult(result.text)
                }
                is SttTranscribeResult.Failure -> {
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            statusHint = "",
                            errorMessage = result.message,
                            suggestDownloadSherpa = result.suggestDownloadSherpa,
                            needsSystemFallback = result.suggestSystemFallback
                        )
                    }
                }
            }
        }
    }

    fun cancel() {
        stopRecorderOnly()
        synchronized(chunksLock) { recordedChunks.clear() }
        runCatching { systemRecognizer?.cancel() }
        _state.update {
            it.copy(
                isListening = false,
                isProcessing = false,
                partialText = "",
                rmsDb = 0f,
                statusHint = "",
                errorMessage = null,
                elapsedSeconds = 0,
                remainingSeconds = -1
            )
        }
    }

    fun release() {
        cancel()
        runCatching { systemRecognizer?.destroy() }
        systemRecognizer = null
    }

    private fun stopRecorderOnly() {
        _state.update { it.copy(isListening = false, rmsDb = 0f) }
        val activeJob = captureJob
        captureJob = null
        activeJob?.cancel()
        // If captureJob was never started (or already completed), clean up any lingering AudioRecord safely.
        if (activeJob == null || !activeJob.isActive) {
            val rec = audioRecord
            audioRecord = null
            if (rec != null) {
                runCatching {
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        rec.stop()
                    }
                }
                runCatching { rec.release() }
            }
        }
    }

    private fun startSystemRecognizer(mode: VoiceLanguageMode) {
        if (!isSystemSpeechAvailable()) {
            _state.update {
                it.copy(
                    isListening = false,
                    needsSystemFallback = true,
                    errorMessage = "当前设备未检测到默认系统语音识别服务，请前往「偏好设置」下载「本地 Sherpa-ONNX」离线包"
                )
            }
            return
        }
        try {
            if (systemRecognizer == null) {
                systemRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                    setRecognitionListener(systemListener)
                }
            }
            _state.update {
                it.copy(
                    isListening = true,
                    isProcessing = false,
                    partialText = "",
                    finalText = "",
                    rmsDb = 0f,
                    languageMode = mode,
                    activeSourceLabel = "本机系统语音",
                    statusHint = "系统语音聆听中...",
                    errorMessage = null,
                    needsSystemFallback = false,
                    suggestDownloadSherpa = false
                )
            }
            systemRecognizer?.startListening(buildRecognizerIntent(mode))
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isListening = false,
                    needsSystemFallback = true,
                    errorMessage = e.message ?: "无法启动系统语音识别"
                )
            }
        }
    }

    private val systemListener = object : RecognitionListener {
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
            val rawBest = matches?.firstOrNull().orEmpty()
            val best = SttAudioUtils.cleanTranscript(rawBest)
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
                sttCoordinator.recordSystemSpeechSuccess()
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
        const val DEFAULT_MAX_DURATION_SECONDS = 120
        const val COUNTDOWN_WARN_MS = 10_000L
        const val TRAILING_SILENCE_STOP_MS = 5_000L

        fun formatDuration(seconds: Int): String {
            val s = seconds.coerceAtLeast(0)
            return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60)
        }

        fun buildRecognizerIntent(mode: VoiceLanguageMode): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, mode.primaryLocale)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, mode.primaryLocale)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
                if (mode == VoiceLanguageMode.AUTO_ZH_EN) {
                    putStringArrayListExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayListOf("en-US"))
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "请说简体中文或英语...")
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
                "系统语音网络连接失败，建议下载并切至「本地 Sherpa-ONNX」离线包" to false
            SpeechRecognizer.ERROR_NO_MATCH -> "未听清您说的话，请靠近麦克风重试" to false
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音服务繁忙，请稍后再试" to false
            SpeechRecognizer.ERROR_SERVER -> "语音识别服务器暂不可用" to false
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "未检测到说话声音" to false
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "当前系统语音不支持该语言，可切为「本地 Sherpa-ONNX」" to true
            else -> "语音识别失败 ($code)" to false
        }
    }
}
