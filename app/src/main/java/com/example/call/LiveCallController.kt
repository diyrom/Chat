package com.example.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.example.data.model.ProviderConfig
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttTranscribeResult
import com.example.speech.VoiceLanguageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayDeque

enum class LiveCallMode(val label: String) {
    VOICE_CALL("实时语音通话"),
    VIDEO_CALL("实时视频识别")
}

enum class LiveCallPhase(val label: String) {
    IDLE("待机"),
    LISTENING("正在聆听…"),
    TRANSCRIBING("正在识别语音…"),
    THINKING("正在分析与思考…"),
    SPEAKING("正在语音回复…"),
    PAUSED("麦克风已静音")
}

data class LiveCallTurn(
    val id: String,
    val role: String, // "user" | "assistant" | "system"
    val text: String,
    val visionTag: String = ""
)

data class LiveCallUiState(
    val isActive: Boolean = false,
    val mode: LiveCallMode = LiveCallMode.VOICE_CALL,
    val phase: LiveCallPhase = LiveCallPhase.IDLE,
    val isMuted: Boolean = false,
    val useFrontCamera: Boolean = false,
    val autoVisionScan: Boolean = false,
    val isFrameFrozen: Boolean = false,
    val rmsDb: Float = 0f,
    val liveUserSubtitle: String = "",
    val liveAiSubtitle: String = "",
    val statusDetail: String = "",
    val activeSttSource: String = "",
    val activeVisionModelLabel: String = "",
    val errorNotice: String? = null,
    val turns: List<LiveCallTurn> = emptyList(),
    val callDurationSec: Long = 0L
)

/**
 * Orchestrates continuous hands-free AI Voice / Video Call sessions:
 * - Native 16kHz AudioRecord + energy VAD loop (no third-party speech SDK required)
 * - Routes utterances through SttEngineCoordinator (Gemini proxy quota cascade -> local Sherpa-ONNX)
 * - Captures latest camera frame in Video Call mode for species/object/problem recognition
 * - Auto-plays AI replies via TtsManager and supports instant barge-in interruption
 */
class LiveCallController(
    private val context: Context,
    private val sttCoordinator: SttEngineCoordinator,
    private val providersProvider: () -> List<ProviderConfig>,
    private val activeProviderIdProvider: () -> String?,
    private val sttModeProvider: () -> SttMode,
    private val preferredSttProviderIdProvider: () -> String?,
    private val languageModeProvider: () -> VoiceLanguageMode,
    private val onSendTurnToAi: suspend (
        userPrompt: String,
        imageFile: File?,
        isAutoScan: Boolean,
        onStatusUpdate: (String) -> Unit
    ) -> Pair<String, String>,
    private val onSpeakReply: (turnId: String, text: String) -> Unit,
    private val onStopSpeaking: () -> Unit,
    private val isTtsBusyProvider: () -> Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(LiveCallUiState())
    val state: StateFlow<LiveCallUiState> = _state.asStateFlow()

    private var vadJob: Job? = null
    private var timerJob: Job? = null
    private var autoScanJob: Job? = null
    private var turnJob: Job? = null
    private var audioRecord: AudioRecord? = null

    private val latestFrameLock = Any()
    private var latestFrameFile: File? = null
    private var lastAutoScanAt: Long = 0L

    fun updateLatestCameraFrame(jpegBytes: ByteArray) {
        if (_state.value.isFrameFrozen || jpegBytes.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "live_call_frames").apply { mkdirs() }
                val file = File(dir, "latest_frame.jpg")
                file.writeBytes(jpegBytes)
                synchronized(latestFrameLock) {
                    latestFrameFile = file
                }
            }
        }
    }

    fun startCall(mode: LiveCallMode, visionModelLabel: String) {
        endCall()
        lastAutoScanAt = 0L
        _state.value = LiveCallUiState(
            isActive = true,
            mode = mode,
            phase = LiveCallPhase.LISTENING,
            autoVisionScan = mode == LiveCallMode.VIDEO_CALL,
            activeVisionModelLabel = visionModelLabel,
            statusDetail = if (mode == LiveCallMode.VIDEO_CALL) {
                "已开启实时视频识物，对着物体说话或打开自动识别"
            } else {
                "语音电话已接通，请直接说话…"
            }
        )
        startDurationTimer()
        startVadLoop()
        if (mode == LiveCallMode.VIDEO_CALL) {
            startAutoVisionLoop()
        }
    }

    fun switchMode(mode: LiveCallMode) {
        if (!_state.value.isActive) return
        _state.update {
            it.copy(
                mode = mode,
                autoVisionScan = mode == LiveCallMode.VIDEO_CALL && it.autoVisionScan,
                statusDetail = if (mode == LiveCallMode.VIDEO_CALL) {
                    "已切换到视频识别通话"
                } else {
                    "已切换到纯语音电话"
                }
            )
        }
        if (mode == LiveCallMode.VIDEO_CALL) {
            startAutoVisionLoop()
        } else {
            autoScanJob?.cancel()
            autoScanJob = null
        }
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        _state.update {
            it.copy(
                isMuted = next,
                rmsDb = 0f,
                phase = if (next && it.phase == LiveCallPhase.LISTENING) LiveCallPhase.PAUSED
                else if (!next && it.phase == LiveCallPhase.PAUSED) LiveCallPhase.LISTENING
                else it.phase,
                statusDetail = if (next) "已静音" else "已恢复聆听…"
            )
        }
        if (!next && _state.value.isActive) {
            startVadLoop()
        } else if (next) {
            stopVadOnly()
        }
    }

    fun toggleCameraFacing() {
        _state.update { it.copy(useFrontCamera = !it.useFrontCamera, isFrameFrozen = false) }
    }

    fun toggleAutoVisionScan() {
        val next = !_state.value.autoVisionScan
        _state.update {
            it.copy(
                autoVisionScan = next,
                statusDetail = if (next) "已开启自动镜头识物解答" else "已暂停自动扫描，请语音提问或点识别"
            )
        }
        if (next && _state.value.mode == LiveCallMode.VIDEO_CALL) {
            startAutoVisionLoop()
        } else {
            autoScanJob?.cancel()
            autoScanJob = null
        }
    }

    fun toggleFrameFreeze() {
        _state.update {
            val next = !it.isFrameFrozen
            it.copy(
                isFrameFrozen = next,
                statusDetail = if (next) "已定格当前画面方便识别" else "已恢复实时画面"
            )
        }
    }

    fun triggerManualVisionIdentify() {
        if (!_state.value.isActive || _state.value.mode != LiveCallMode.VIDEO_CALL) return
        if (_state.value.phase == LiveCallPhase.THINKING || _state.value.phase == LiveCallPhase.TRANSCRIBING) return
        interruptSpeaking()
        val frameCopy = snapshotCurrentFrameCopy()
        if (frameCopy == null) {
            _state.update { it.copy(errorNotice = "正在等待相机画面就绪，请稍候 1 秒") }
            return
        }
        processTurn(
            userPrompt = "请帮我识别当前镜头画面里的物种、物品或问题，并给出清晰实用的解决方案或建议。",
            displayPrompt = "识别当前镜头画面",
            frameFile = frameCopy,
            isAutoScan = true
        )
    }

    fun interruptSpeaking() {
        onStopSpeaking()
        turnJob?.cancel()
        turnJob = null
        if (_state.value.isActive && !_state.value.isMuted) {
            _state.update {
                it.copy(
                    phase = LiveCallPhase.LISTENING,
                    statusDetail = "已打断，请继续说话…"
                )
            }
            startVadLoop()
        }
    }

    fun notifyTtsPlaybackFinished() {
        if (!_state.value.isActive) return
        if (_state.value.phase == LiveCallPhase.SPEAKING) {
            _state.update {
                it.copy(
                    phase = if (it.isMuted) LiveCallPhase.PAUSED else LiveCallPhase.LISTENING,
                    statusDetail = if (it.isMuted) "已静音" else "继续聆听中…"
                )
            }
            if (!_state.value.isMuted) {
                startVadLoop()
            }
        }
    }

    fun clearErrorNotice() {
        _state.update { it.copy(errorNotice = null) }
    }

    fun endCall() {
        autoScanJob?.cancel()
        autoScanJob = null
        timerJob?.cancel()
        timerJob = null
        turnJob?.cancel()
        turnJob = null
        stopVadOnly()
        onStopSpeaking()
        _state.value = LiveCallUiState()
    }

    private fun startDurationTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && _state.value.isActive) {
                delay(1000L)
                _state.update { it.copy(callDurationSec = it.callDurationSec + 1L) }
            }
        }
    }

    private fun startAutoVisionLoop() {
        autoScanJob?.cancel()
        autoScanJob = scope.launch {
            delay(3500L)
            while (isActive && _state.value.isActive && _state.value.mode == LiveCallMode.VIDEO_CALL) {
                delay(2000L)
                val st = _state.value
                val now = System.currentTimeMillis()
                if (st.autoVisionScan &&
                    st.phase == LiveCallPhase.LISTENING &&
                    !isTtsBusyProvider() &&
                    (now - lastAutoScanAt) >= 9500L
                ) {
                    val frame = snapshotCurrentFrameCopy()
                    if (frame != null) {
                        lastAutoScanAt = now
                        processTurn(
                            userPrompt = "你正在实时视频通话中。请用 2 到 3 句口语简明识别画面最核心的物种、物体或异常情况，并给出一条直接可行的解决方案或注意事项；如果画面模糊或无明显目标请简短提示对准物体。",
                            displayPrompt = "自动镜头识别",
                            frameFile = frame,
                            isAutoScan = true
                        )
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startVadLoop() {
        if (!_state.value.isActive || _state.value.isMuted) return
        if (vadJob?.isActive == true) return

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull() ?: runCatching {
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
            _state.update { it.copy(errorNotice = "麦克风初始化失败，请确认录音权限已授予") }
            return
        }

        audioRecord = recorder
        vadJob = scope.launch(Dispatchers.IO) {
            val buf = ShortArray(1600) // 100ms chunks
            val preRoll = ArrayDeque<ShortArray>(8)
            val speechChunks = mutableListOf<ShortArray>()
            var inSpeech = false
            var speechStartAt = 0L
            var lastVoiceAt = 0L

            try {
                recorder.startRecording()
                while (isActive && _state.value.isActive && !_state.value.isMuted) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read <= 0) continue

                    val curPhase = _state.value.phase
                    // Pause VAD capture while AI is actively transcribing, thinking, or speaking
                    if (curPhase != LiveCallPhase.LISTENING || isTtsBusyProvider()) {
                        preRoll.clear()
                        speechChunks.clear()
                        inSpeech = false
                        _state.update { it.copy(rmsDb = 0f) }
                        continue
                    }

                    val chunk = buf.copyOf(read)
                    val rms = SttAudioUtils.computeRmsDb(chunk, read)
                    val now = System.currentTimeMillis()
                    _state.update { it.copy(rmsDb = rms) }

                    if (!inSpeech) {
                        if (preRoll.size >= 6) preRoll.removeFirst()
                        preRoll.addLast(chunk)
                        if (rms >= 3.6f) {
                            inSpeech = true
                            speechStartAt = now
                            lastVoiceAt = now
                            speechChunks.clear()
                            speechChunks.addAll(preRoll)
                            preRoll.clear()
                            _state.update { it.copy(statusDetail = "听到你的声音了…") }
                        }
                    } else {
                        speechChunks.add(chunk)
                        if (rms >= 3.0f) {
                            lastVoiceAt = now
                        }
                        val silenceMs = now - lastVoiceAt
                        val durMs = now - speechStartAt
                        if ((silenceMs >= 1150L && durMs >= 450L) || durMs >= 18_000L) {
                            val captured = SttAudioUtils.combineChunks(speechChunks)
                            speechChunks.clear()
                            inSpeech = false
                            withContext(Dispatchers.Main) {
                                handleCapturedUtterance(captured)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                    recorder.release()
                }
                if (audioRecord === recorder) audioRecord = null
            }
        }
    }

    private fun stopVadOnly() {
        vadJob?.cancel()
        vadJob = null
        runCatching {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
                rec.release()
            }
        }
        audioRecord = null
    }

    private fun handleCapturedUtterance(pcmShorts: ShortArray) {
        if (!_state.value.isActive) return
        _state.update {
            it.copy(
                phase = LiveCallPhase.TRANSCRIBING,
                rmsDb = 0f,
                statusDetail = "正在转写语音…"
            )
        }
        turnJob?.cancel()
        turnJob = scope.launch {
            val sttResult = sttCoordinator.transcribeAudio(
                pcmShorts = pcmShorts,
                mode = sttModeProvider(),
                languageMode = languageModeProvider(),
                providers = providersProvider(),
                activeProviderId = activeProviderIdProvider(),
                preferredSttProviderId = preferredSttProviderIdProvider(),
                onStatus = { msg -> _state.update { it.copy(statusDetail = msg) } }
            )

            when (sttResult) {
                is SttTranscribeResult.Failure -> {
                    _state.update {
                        it.copy(
                            phase = if (it.isMuted) LiveCallPhase.PAUSED else LiveCallPhase.LISTENING,
                            statusDetail = sttResult.message,
                            errorNotice = if (sttResult.suggestDownloadSherpa) sttResult.message else null
                        )
                    }
                }
                is SttTranscribeResult.Success -> {
                    val userText = sttResult.text
                    _state.update {
                        it.copy(
                            activeSttSource = sttResult.sourceLabel,
                            liveUserSubtitle = userText,
                            errorNotice = sttResult.notice
                        )
                    }
                    val frame = if (_state.value.mode == LiveCallMode.VIDEO_CALL) {
                        snapshotCurrentFrameCopy()
                    } else null
                    lastAutoScanAt = System.currentTimeMillis()
                    processTurn(
                        userPrompt = userText,
                        displayPrompt = userText,
                        frameFile = frame,
                        isAutoScan = false
                    )
                }
            }
        }
    }

    private fun processTurn(
        userPrompt: String,
        displayPrompt: String,
        frameFile: File?,
        isAutoScan: Boolean
    ) {
        val userTurn = LiveCallTurn(
            id = "u_${System.currentTimeMillis()}",
            role = "user",
            text = displayPrompt,
            visionTag = if (frameFile != null) "附带实时镜头画面" else ""
        )
        _state.update {
            it.copy(
                phase = LiveCallPhase.THINKING,
                liveUserSubtitle = displayPrompt,
                liveAiSubtitle = "",
                statusDetail = if (frameFile != null) "正在结合镜头画面识别解答…" else "万阳正在思考回复…",
                turns = (it.turns + userTurn).takeLast(20)
            )
        }

        turnJob = scope.launch {
            val (replyText, modelUsedLabel) = runCatching {
                onSendTurnToAi(userPrompt, frameFile, isAutoScan) { statusMsg ->
                    if (_state.value.isActive && _state.value.phase == LiveCallPhase.THINKING) {
                        _state.update { it.copy(statusDetail = statusMsg) }
                    }
                }
            }.getOrElse { e ->
                "抱歉，刚才是网络波动：${e.message ?: "请求失败"}" to ""
            }
            frameFile?.delete()

            if (!_state.value.isActive) return@launch
            val aiTurnId = "a_${System.currentTimeMillis()}"
            val aiTurn = LiveCallTurn(
                id = aiTurnId,
                role = "assistant",
                text = replyText
            )
            _state.update {
                it.copy(
                    phase = LiveCallPhase.SPEAKING,
                    liveAiSubtitle = replyText,
                    activeVisionModelLabel = modelUsedLabel.ifBlank { it.activeVisionModelLabel },
                    statusDetail = "正在语音回复（点球体可随时打断）",
                    turns = (it.turns + aiTurn).takeLast(20)
                )
            }
            onSpeakReply(aiTurnId, replyText)
        }
    }

    private fun snapshotCurrentFrameCopy(): File? {
        synchronized(latestFrameLock) {
            val src = latestFrameFile ?: return null
            if (!src.exists() || src.length() < 1024L) return null
            val dir = File(context.cacheDir, "live_call_frames").apply { mkdirs() }
            val copy = File(dir, "snap_${System.currentTimeMillis()}.jpg")
            return runCatching {
                src.copyTo(copy, overwrite = true)
                copy
            }.getOrNull()
        }
    }
}
