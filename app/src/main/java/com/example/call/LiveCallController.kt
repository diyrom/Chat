package com.example.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import com.example.speech.SttAudioUtils
import com.example.speech.SttEngineCoordinator
import com.example.speech.SttMode
import com.example.speech.SttTranscribeResult
import com.example.speech.VoiceLanguageMode
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    val isSpeechDetected: Boolean = false,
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
 * Pure-Kotlin adaptive energy VAD gate for phone mics with varying hardware gain
 * (especially during simultaneous CameraX preview in video calls).
 *
 * Tracks three signals so real-world room noise / fan / mic hiss above -43 dBFS
 * never keeps the pause timer stuck forever:
 * 1. [noiseFloor]: ambient baseline tracked when idle (up to 7.0f, not capped at 3.0f)
 * 2. [utteranceFloor]: quietest rolling baseline observed during the active utterance
 * 3. [smoothedPeak]: EMA-smoothed speech loudness (ignores single 100ms clicks/pops)
 */
class AdaptiveVadGate {
    var noiseFloor: Float = 0.8f
        private set
    private var utteranceFloor: Float = 0.8f
    private var smoothedPeak: Float = 0f
    private var hasUtteranceBaseline: Boolean = false

    fun startThreshold(): Float = (noiseFloor + 1.5f).coerceIn(2.2f, 8.5f)

    fun keepThreshold(): Float {
        val ambientBased = noiseFloor + 1.25f
        val utteranceBased = if (hasUtteranceBaseline) utteranceFloor + 1.15f else ambientBased
        val peakBased = if (smoothedPeak > 0f) smoothedPeak - 3.2f else 0f
        return maxOf(ambientBased, utteranceBased, peakBased).coerceIn(1.7f, 9.5f)
    }

    fun reset() {
        noiseFloor = 0.8f
        resetUtterance()
    }

    fun beginUtterance(initialRms: Float) {
        utteranceFloor = noiseFloor
        smoothedPeak = initialRms.coerceIn(0f, 14f)
        hasUtteranceBaseline = false
    }

    fun resetUtterance() {
        utteranceFloor = noiseFloor
        smoothedPeak = 0f
        hasUtteranceBaseline = false
    }

    fun updateAmbient(rmsDb: Float) {
        val clamped = rmsDb.coerceIn(0f, 7.0f)
        // Track downward quickly and upward smoothly so steady room noise / mic hiss adapts cleanly
        noiseFloor = if (clamped < noiseFloor) {
            noiseFloor * 0.72f + clamped * 0.28f
        } else {
            noiseFloor * 0.90f + clamped * 0.10f
        }
    }

    fun updateDuringSpeech(rmsDb: Float) {
        val clamped = rmsDb.coerceIn(0f, 14f)
        // Smooth peak upward so single 100ms coughs/clicks don't blow up the threshold
        if (clamped > smoothedPeak) {
            smoothedPeak = smoothedPeak * 0.60f + clamped * 0.40f
        } else {
            smoothedPeak = maxOf(noiseFloor + 1.4f, smoothedPeak * 0.992f)
        }
        // Track quietest rolling floor during the utterance to adapt even if noise jumps mid-sentence
        if (!hasUtteranceBaseline) {
            utteranceFloor = minOf(utteranceFloor, clamped).coerceAtLeast(0f)
            if (clamped < smoothedPeak - 1.5f) {
                utteranceFloor = clamped.coerceIn(0f, 7.5f)
                hasUtteranceBaseline = true
            }
        } else {
            utteranceFloor = if (clamped < utteranceFloor) {
                utteranceFloor * 0.70f + clamped * 0.30f
            } else {
                // Allow slow upward drift if room noise genuinely rises while keeping speech above floor
                val target = clamped.coerceAtMost(smoothedPeak - 1.6f).coerceAtLeast(utteranceFloor)
                utteranceFloor * 0.94f + target * 0.06f
            }
        }
    }

    fun isSpeechStart(rmsDb: Float): Boolean = rmsDb >= startThreshold()

    fun isSpeechContinue(rmsDb: Float): Boolean = rmsDb >= keepThreshold()
}

/**
 * Orchestrates continuous hands-free AI Voice / Video Call sessions:
 * - Native 16kHz AudioRecord with automatic AudioSource fallback (MIC -> VOICE_COMMUNICATION -> VOICE_RECOGNITION)
 * - Adaptive energy VAD loop that reliably hears arm's-length speech in both voice and video calls
 * - Automatic crash/hang recovery back to LISTENING on any STT error
 * - Safe AudioRecord handoff across stop/start/interrupt cycles
 * - Auto-plays AI replies via TtsManager with barge-in interruption and stuck-TTS watchdog
 */
class LiveCallController(
    private val context: Context,
    private val sttCoordinator: SttEngineCoordinator,
    private val sttModeProvider: () -> SttMode,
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
    private val vadSessionSeq = AtomicInteger(0)
    private val forceFlushRequested = AtomicBoolean(false)

    private val latestFrameLock = Any()
    private var latestFrameFile: File? = null
    private var lastAutoScanAt: Long = 0L
    @Volatile
    private var userCurrentlySpeaking: Boolean = false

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
        val previousVad = vadJob
        endCall()
        lastAutoScanAt = 0L
        val sherpaReady = sttCoordinator.sherpaManager.isModelReady()
        val initialError = if (!sherpaReady) {
            "本地离线语音包尚未下载，通话暂无法转写语音；请先到「偏好设置」一键下载 Sherpa-ONNX 离线包"
        } else null
        _state.value = LiveCallUiState(
            isActive = true,
            mode = mode,
            phase = LiveCallPhase.LISTENING,
            autoVisionScan = false,
            activeVisionModelLabel = visionModelLabel,
            activeSttSource = if (sherpaReady) "本地 Sherpa-ONNX" else "",
            errorNotice = initialError,
            statusDetail = if (mode == LiveCallMode.VIDEO_CALL) {
                "视频通话已接通，直接说话即可结合画面解答（或点立即识别）"
            } else {
                "语音电话已接通，请直接说话…"
            }
        )
        startDurationTimer()
        startVadLoop(waitForJob = previousVad)
    }

    fun onMicPermissionGranted() {
        if (_state.value.isActive && !_state.value.isMuted) {
            clearErrorNotice()
            startVadLoop(waitForJob = vadJob)
        }
    }

    fun forceFinishSpeaking() {
        if (_state.value.isActive && _state.value.phase == LiveCallPhase.LISTENING) {
            forceFlushRequested.set(true)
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
        if (mode == LiveCallMode.VIDEO_CALL && _state.value.autoVisionScan) {
            startAutoVisionLoop()
        } else if (mode != LiveCallMode.VIDEO_CALL) {
            autoScanJob?.cancel()
            autoScanJob = null
        }
        if (!_state.value.isMuted) {
            startVadLoop()
        }
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        _state.update {
            it.copy(
                isMuted = next,
                rmsDb = 0f,
                isSpeechDetected = false,
                phase = if (next && it.phase == LiveCallPhase.LISTENING) LiveCallPhase.PAUSED
                else if (!next && it.phase == LiveCallPhase.PAUSED) LiveCallPhase.LISTENING
                else it.phase,
                statusDetail = if (next) "已静音" else "已恢复聆听…"
            )
        }
        if (!next && _state.value.isActive) {
            startVadLoop(waitForJob = vadJob)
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
            displayPrompt = "",
            frameFile = frameCopy,
            isAutoScan = true
        )
    }

    fun interruptSpeaking() {
        onStopSpeaking()
        turnJob?.cancel()
        turnJob = null
        forceFlushRequested.set(false)
        if (_state.value.isActive && !_state.value.isMuted) {
            _state.update {
                it.copy(
                    phase = LiveCallPhase.LISTENING,
                    isSpeechDetected = false,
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
                    isSpeechDetected = false,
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
        vadSessionSeq.incrementAndGet()
        forceFlushRequested.set(false)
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
                    !userCurrentlySpeaking &&
                    !isTtsBusyProvider() &&
                    (now - lastAutoScanAt) >= 10_000L
                ) {
                    val frame = snapshotCurrentFrameCopy()
                    if (frame != null) {
                        lastAutoScanAt = now
                        processTurn(
                            userPrompt = "你正在实时视频通话中。请用 2 到 3 句口语简明识别画面最核心的物种、物体或异常情况，并给出一条直接可行的解决方案或注意事项；如果画面模糊或无明显目标请简短提示对准物体。",
                            displayPrompt = "",
                            frameFile = frame,
                            isAutoScan = true
                        )
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(audioSource: Int, sampleRate: Int): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val recorder = runCatching {
            AudioRecord(
                audioSource,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull() ?: return null
        return if (recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder
        } else {
            runCatching { recorder.release() }
            null
        }
    }

    private fun startVadLoop(waitForJob: Job? = null) {
        if (!_state.value.isActive || _state.value.isMuted) return
        if (vadJob?.isActive == true && waitForJob == null) return

        val mySessionId = vadSessionSeq.incrementAndGet()
        forceFlushRequested.set(false)
        val jobToAwait = waitForJob ?: vadJob
        if (jobToAwait != null && jobToAwait !== vadJob) {
            jobToAwait.cancel()
        } else if (waitForJob != null) {
            vadJob?.cancel()
        }

        vadJob = scope.launch(Dispatchers.IO) {
            // Wait briefly for any previous AudioRecord instance to release the hardware mic cleanly
            if (jobToAwait != null) {
                withTimeoutOrNull(600L) { runCatching { jobToAwait.join() } }
            }
            if (!isActive || mySessionId != vadSessionSeq.get() || !_state.value.isActive || _state.value.isMuted) {
                return@launch
            }

            // Prefer MIC first (works reliably alongside CameraX & has stronger gain on most OEM ROMs)
            val sources = listOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            )
            var sourceIndex = 0
            val sampleRate = 16000
            val vadGate = AdaptiveVadGate()

            while (isActive && mySessionId == vadSessionSeq.get() && _state.value.isActive && !_state.value.isMuted) {
                val chosenSource = sources[sourceIndex % sources.size]
                val recorder = createAudioRecord(chosenSource, sampleRate)
                if (recorder == null) {
                    sourceIndex++
                    if (sourceIndex >= sources.size) {
                        _state.update {
                            it.copy(errorNotice = "麦克风初始化失败，请确认录音权限已授予且未被其他应用占用")
                        }
                        return@launch
                    }
                    delay(120L)
                    continue
                }

                val buf = ShortArray(1600) // 100ms chunks at 16kHz
                val preRoll = ArrayDeque<ShortArray>(8)
                val speechChunks = mutableListOf<ShortArray>()
                var inSpeech = false
                var speechStartAt = 0L
                var lastVoiceAt = 0L
                var voicedChunks = 0
                var resumeStreak = 0
                var lastDisplayedCountdownSec = -1
                var utteranceToneGen: ToneGenerator? = null
                var consecutiveBadReads = 0
                var consecutiveAllZeros = 0
                var needsSourceFallback = false

                try {
                    val startedOk = runCatching {
                        recorder.startRecording()
                        recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
                    }.getOrDefault(false)
                    if (!startedOk) {
                        needsSourceFallback = true
                    }

                    while (!needsSourceFallback &&
                        isActive &&
                        mySessionId == vadSessionSeq.get() &&
                        _state.value.isActive &&
                        !_state.value.isMuted
                    ) {
                        val read = runCatching { recorder.read(buf, 0, buf.size) }.getOrDefault(-1)
                        if (read <= 0) {
                            consecutiveBadReads++
                            delay(40L)
                            if (consecutiveBadReads >= 12) {
                                needsSourceFallback = true
                            }
                            continue
                        }
                        consecutiveBadReads = 0

                        val curPhase = _state.value.phase
                        // Pause VAD capture while AI is actively transcribing, thinking, or speaking
                        if (curPhase != LiveCallPhase.LISTENING || isTtsBusyProvider()) {
                            preRoll.clear()
                            speechChunks.clear()
                            inSpeech = false
                            userCurrentlySpeaking = false
                            voicedChunks = 0
                            forceFlushRequested.set(false)
                            _state.update {
                                if (it.rmsDb == 0f && !it.isSpeechDetected) it
                                else it.copy(rmsDb = 0f, isSpeechDetected = false)
                            }
                            delay(30L)
                            continue
                        }

                        // Detect dead/muted hardware audio stream (all literal zeros while listening)
                        var hasNonZero = false
                        for (i in 0 until read) {
                            if (buf[i].toInt() != 0) {
                                hasNonZero = true
                                break
                            }
                        }
                        if (!hasNonZero) {
                            consecutiveAllZeros++
                            if (consecutiveAllZeros >= 20 && sourceIndex < sources.lastIndex) {
                                needsSourceFallback = true
                                continue
                            }
                        } else {
                            consecutiveAllZeros = 0
                        }

                        val chunk = buf.copyOf(read)
                        val rms = SttAudioUtils.computeRmsDb(chunk, read)
                        val now = System.currentTimeMillis()
                        _state.update { it.copy(rmsDb = rms) }

                        if (!inSpeech) {
                            vadGate.updateAmbient(rms)
                            if (preRoll.size >= 6) preRoll.removeFirst()
                            preRoll.addLast(chunk)
                            if (vadGate.isSpeechStart(rms)) {
                                inSpeech = true
                                userCurrentlySpeaking = true
                                speechStartAt = now
                                lastVoiceAt = now
                                voicedChunks = 1
                                resumeStreak = 0
                                lastDisplayedCountdownSec = -1
                                vadGate.beginUtterance(rms)
                                speechChunks.clear()
                                speechChunks.addAll(preRoll)
                                preRoll.clear()
                                _state.update {
                                    it.copy(
                                        isSpeechDetected = true,
                                        statusDetail = "正在听你说…"
                                    )
                                }
                            } else if (forceFlushRequested.getAndSet(false)) {
                                _state.update { it.copy(statusDetail = "还未检测到说话声，请靠近麦克风重试") }
                            }
                        } else {
                            speechChunks.add(chunk)
                            vadGate.updateDuringSpeech(rms)
                            val chunkIsSpeech = vadGate.isSpeechContinue(rms)
                            if (chunkIsSpeech) {
                                // Require 2 consecutive voiced chunks (200ms) to cancel an active pause countdown
                                // so a single cough/desk-tap/click never resets the 3.5s auto-send timer.
                                val silenceSoFar = now - lastVoiceAt
                                if (silenceSoFar < 300L) {
                                    lastVoiceAt = now
                                    voicedChunks++
                                    resumeStreak = 0
                                } else {
                                    resumeStreak++
                                    if (resumeStreak >= 2) {
                                        lastVoiceAt = now
                                        voicedChunks += resumeStreak
                                        resumeStreak = 0
                                        if (lastDisplayedCountdownSec != -1) {
                                            lastDisplayedCountdownSec = -1
                                            _state.update { it.copy(statusDetail = "正在听你说…") }
                                        }
                                    }
                                }
                            } else {
                                resumeStreak = 0
                            }
                            val silenceMs = now - lastVoiceAt
                            val durMs = now - speechStartAt
                            val remainCapMs = (MAX_UTTERANCE_MS - durMs).coerceAtLeast(0L)
                            if (remainCapMs <= 10_000L && silenceMs < 500L) {
                                val sec = ((remainCapMs + 999L) / 1000L).toInt().coerceIn(1, 10)
                                if (sec != lastDisplayedCountdownSec) {
                                    lastDisplayedCountdownSec = sec
                                    runCatching {
                                        val gen = utteranceToneGen ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65).also { utteranceToneGen = it }
                                        gen.startTone(ToneGenerator.TONE_PROP_BEEP, 85)
                                    }
                                    _state.update {
                                        it.copy(statusDetail = "单次发言即将结束 · 滴 $sec 秒")
                                    }
                                }
                            } else if (silenceMs >= 500L) {
                                val remainSec = ((AUTO_SEND_SILENCE_MS - silenceMs + 999L) / 1000L)
                                    .toInt()
                                    .coerceIn(1, 3)
                                if (remainSec != lastDisplayedCountdownSec) {
                                    lastDisplayedCountdownSec = remainSec
                                    _state.update {
                                        it.copy(statusDetail = "停顿中 · 约 $remainSec 秒后自动发送…")
                                    }
                                }
                            }
                            val manualFlush = forceFlushRequested.getAndSet(false)
                            if (manualFlush || (silenceMs >= AUTO_SEND_SILENCE_MS && durMs >= 450L) || durMs >= MAX_UTTERANCE_MS) {
                                val totalVoicedMs = voicedChunks * 100L
                                val hasEnoughSpeech = if (manualFlush) {
                                    speechChunks.size >= 3
                                } else {
                                    voicedChunks >= 2 && durMs >= 450L
                                }
                                val captured = if (hasEnoughSpeech) SttAudioUtils.combineChunks(speechChunks) else ShortArray(0)
                                speechChunks.clear()
                                inSpeech = false
                                userCurrentlySpeaking = false
                                voicedChunks = 0
                                resumeStreak = 0
                                lastDisplayedCountdownSec = -1
                                vadGate.resetUtterance()
                                _state.update { it.copy(isSpeechDetected = false) }
                                if (hasEnoughSpeech && captured.isNotEmpty()) {
                                    withContext(Dispatchers.Main) {
                                        handleCapturedUtterance(captured, totalVoicedMs)
                                    }
                                } else {
                                    _state.update { it.copy(statusDetail = "继续聆听中…") }
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    needsSourceFallback = true
                } finally {
                    userCurrentlySpeaking = false
                    runCatching { utteranceToneGen?.release() }
                    utteranceToneGen = null
                    runCatching {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                        recorder.release()
                    }
                }

                if (needsSourceFallback &&
                    isActive &&
                    mySessionId == vadSessionSeq.get() &&
                    _state.value.isActive &&
                    !_state.value.isMuted
                ) {
                    sourceIndex++
                    if (sourceIndex >= sources.size * 2) {
                        _state.update {
                            it.copy(
                                isSpeechDetected = false,
                                errorNotice = "麦克风持续返回空数据，请检查系统录音权限或关闭占用麦克风的其他应用"
                            )
                        }
                        return@launch
                    }
                    delay(160L)
                } else {
                    break
                }
            }
        }
    }

    private fun stopVadOnly() {
        vadSessionSeq.incrementAndGet()
        vadJob?.cancel()
        vadJob = null
        userCurrentlySpeaking = false
    }

    private fun handleCapturedUtterance(pcmShorts: ShortArray, voicedMs: Long) {
        if (!_state.value.isActive) return
        _state.update {
            it.copy(
                phase = LiveCallPhase.TRANSCRIBING,
                rmsDb = 0f,
                isSpeechDetected = false,
                statusDetail = "正在转写语音…"
            )
        }
        turnJob?.cancel()
        turnJob = scope.launch {
            val sttResult = try {
                sttCoordinator.transcribeAudio(
                    pcmShorts = pcmShorts,
                    mode = sttModeProvider(),
                    languageMode = languageModeProvider(),
                    onStatus = { msg -> _state.update { it.copy(statusDetail = msg) } }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                SttTranscribeResult.Failure(
                    message = "语音识别异常：${t.message ?: "请重试"}"
                )
            }

            if (!_state.value.isActive) return@launch

            when (sttResult) {
                is SttTranscribeResult.Failure -> {
                    _state.update {
                        it.copy(
                            phase = if (it.isMuted) LiveCallPhase.PAUSED else LiveCallPhase.LISTENING,
                            isSpeechDetected = false,
                            statusDetail = sttResult.message,
                            errorNotice = if (sttResult.suggestDownloadSherpa) sttResult.message else null
                        )
                    }
                    if (!_state.value.isMuted) startVadLoop()
                }
                is SttTranscribeResult.Success -> {
                    val userText = sttResult.text
                    if (isLikelyNoiseHallucination(userText, voicedMs)) {
                        _state.update {
                            it.copy(
                                phase = if (it.isMuted) LiveCallPhase.PAUSED else LiveCallPhase.LISTENING,
                                rmsDb = 0f,
                                isSpeechDetected = false,
                                statusDetail = "继续聆听中…"
                            )
                        }
                        if (!_state.value.isMuted) startVadLoop()
                        return@launch
                    }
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
        val showUserLine = !isAutoScan && displayPrompt.isNotBlank()
        val userTurn = if (showUserLine) {
            LiveCallTurn(
                id = "u_${System.currentTimeMillis()}",
                role = "user",
                text = displayPrompt,
                visionTag = if (frameFile != null) "附带实时镜头画面" else ""
            )
        } else null
        _state.update {
            it.copy(
                phase = LiveCallPhase.THINKING,
                isSpeechDetected = false,
                liveUserSubtitle = if (showUserLine) displayPrompt else "",
                liveAiSubtitle = "",
                statusDetail = when {
                    isAutoScan -> "正在自动识别当前画面…"
                    frameFile != null -> "正在结合镜头画面识别解答…"
                    else -> "万阳正在思考回复…"
                },
                turns = if (userTurn != null) (it.turns + userTurn).takeLast(20) else it.turns
            )
        }

        turnJob = scope.launch {
            val (replyText, modelUsedLabel) = try {
                onSendTurnToAi(userPrompt, frameFile, isAutoScan) { statusMsg ->
                    if (_state.value.isActive && _state.value.phase == LiveCallPhase.THINKING) {
                        _state.update { it.copy(statusDetail = statusMsg) }
                    }
                }
            } catch (ce: CancellationException) {
                frameFile?.delete()
                throw ce
            } catch (e: Exception) {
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
                    statusDetail = "正在语音回复（点球体/画面可随时打断）",
                    turns = (it.turns + aiTurn).takeLast(20)
                )
            }
            onSpeakReply(aiTurnId, replyText)

            // Watchdog: reliably return to LISTENING once TTS finishes (even if a TTS callback is missed)
            var idleChecks = 0
            val startedAt = System.currentTimeMillis()
            while (isActive && _state.value.isActive && _state.value.phase == LiveCallPhase.SPEAKING) {
                delay(500L)
                if (!isTtsBusyProvider()) {
                    idleChecks++
                    if (idleChecks >= 2) {
                        notifyTtsPlaybackFinished()
                        break
                    }
                } else {
                    idleChecks = 0
                }
                if (System.currentTimeMillis() - startedAt >= 45_000L) {
                    notifyTtsPlaybackFinished()
                    break
                }
            }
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

    companion object {
        const val AUTO_SEND_SILENCE_MS = 3500L
        const val MAX_UTTERANCE_MS = 90_000L

        private val NOISE_FILLER_TOKENS = setOf(
            "啊", "是", "嘘", "嗯", "哦", "呃", "哎", "诶", "哈", "额",
            "呼", "哼", "呀", "啦", "吧", "呢", "吗", "噢", "喔", "唉",
            "嘶", "唔", "嘿", "喂", "咦", "阿", "啊哈", "啊啊", "嗯嗯",
            "哦哦", "哈哈", "呵呵", "a", "ah", "eh", "oh", "uh", "um",
            "er", "hm", "hmm", "sh", "shh", "ha"
        )

        /**
         * Rejects common single-syllable breath/silence hallucinations emitted by ASR on quiet room noise.
         */
        fun isLikelyNoiseHallucination(text: String, voicedMs: Long): Boolean {
            val cleaned = text.trim()
                .replace(Regex("""[\s\p{P}\p{S}]+"""), "")
                .lowercase()
            if (cleaned.isEmpty()) return true
            if (cleaned in NOISE_FILLER_TOKENS) return true
            if (cleaned.length == 1 && cleaned[0].code in 0x4E00..0x9FFF && voicedMs < 700L) {
                return true
            }
            return false
        }
    }
}
