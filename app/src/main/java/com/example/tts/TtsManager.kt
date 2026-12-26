package com.example.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import com.example.data.remote.AiApiClient
import com.example.data.remote.UrlResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class VoiceOption(
    val name: String,
    val label: String,
    val localeTag: String,
    val isHighQuality: Boolean
)

data class TtsUiState(
    val isSpeaking: Boolean = false,
    val isSynthesizing: Boolean = false,
    val activeMessageId: String? = null,
    val engineReady: Boolean = false,
    val currentStatusText: String = "",
    val availableVoices: List<VoiceOption> = emptyList()
)

class TtsManager(
    context: Context,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(TtsUiState())
    val state: StateFlow<TtsUiState> = _state.asStateFlow()

    private var androidTts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var synthJob: Job? = null
    private var totalUtterances = 0
    private var completedUtterances = 0
    private var pendingAndroidTask: (() -> Unit)? = null

    init {
        initAndroidTts()
    }

    private fun initAndroidTts() {
        runCatching {
            androidTts = TextToSpeech(appContext) { status ->
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    val voices = loadInstalledVoices()
                    _state.update { it.copy(engineReady = true, availableVoices = voices) }
                    pendingAndroidTask?.invoke()
                    pendingAndroidTask = null
                } else {
                    _state.update { it.copy(engineReady = false) }
                }
            }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = true, isSynthesizing = false) }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null && !utteranceId.startsWith("silence_")) {
                            completedUtterances++
                            if (completedUtterances >= totalUtterances) {
                                _state.update {
                                    it.copy(
                                        isSpeaking = false,
                                        isSynthesizing = false,
                                        activeMessageId = null,
                                        currentStatusText = ""
                                    )
                                }
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.update {
                            it.copy(
                                isSpeaking = false,
                                isSynthesizing = false,
                                activeMessageId = null,
                                currentStatusText = ""
                            )
                        }
                    }
                })
            }
        }
    }

    private fun loadInstalledVoices(): List<VoiceOption> {
        val tts = androidTts ?: return emptyList()
        val voices = runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        return voices
            .filter { v ->
                val lang = v.locale.language.lowercase()
                lang == "zh" || lang == "en"
            }
            .sortedWith(
                compareByDescending<Voice> { it.locale.language.equals("zh", true) }
                    .thenByDescending { it.quality }
                    .thenByDescending { isLikelyNaturalVoice(it) }
                    .thenBy { it.name }
            )
            .take(24)
            .map { v ->
                val isHq = v.quality >= Voice.QUALITY_HIGH || isLikelyNaturalVoice(v)
                val friendlyLoc = when {
                    v.locale.language.equals("zh", true) && v.locale.country.equals("TW", true) -> "繁中"
                    v.locale.language.equals("zh", true) && v.locale.country.equals("HK", true) -> "粤语"
                    v.locale.language.equals("zh", true) -> "中文"
                    else -> "English"
                }
                val shortCode = v.name.substringAfterLast("-").take(14)
                val qualityBadge = if (isHq) " · 自然" else ""
                VoiceOption(
                    name = v.name,
                    label = "$friendlyLoc $shortCode$qualityBadge",
                    localeTag = v.locale.toLanguageTag(),
                    isHighQuality = isHq
                )
            }
    }

    private fun isLikelyNaturalVoice(v: Voice): Boolean {
        val n = v.name.lowercase()
        return n.contains("network") ||
            n.contains("neural") ||
            n.contains("wavenet") ||
            n.contains("natural") ||
            n.contains("xiaoxiao") ||
            n.contains("xiaoyi") ||
            n.contains("yunjian") ||
            n.contains("hq") ||
            n.contains("premium") ||
            n.contains("cmn-cn-x-ccc") ||
            n.contains("cmn-cn-x-ccd") ||
            n.contains("cmn-cn-x-cce")
    }

    fun speak(
        messageId: String,
        rawText: String,
        engineType: TtsEngineType,
        skipCodeBlocks: Boolean,
        speechRate: Float,
        pitch: Float,
        systemVoiceName: String,
        apiBaseUrl: String,
        apiKey: String,
        apiModel: String,
        apiVoice: String,
        geminiBaseUrl: String = "",
        geminiApiKey: String = "",
        geminiVoice: String = "Aoede",
        toneStyle: TtsToneStyle = TtsToneStyle.NATURAL
    ) {
        if (_state.value.activeMessageId == messageId &&
            (_state.value.isSpeaking || _state.value.isSynthesizing)
        ) {
            stop()
            return
        }
        stop()

        val naturalText = SpeechTextCleaner.toNaturalText(rawText, skipCodeBlocks)
        if (naturalText.isBlank()) {
            onError("没有可朗读的有效文字内容")
            return
        }

        when (engineType) {
            TtsEngineType.GEMINI_TTS -> {
                if (geminiApiKey.isBlank()) {
                    onError("未检测到可用的 Gemini API Key，请先在「接口管理」添加 Gemini，或切换至「开源神经语音 / 本机系统语音」")
                    return
                }
                speakWithGeminiTts(
                    messageId = messageId,
                    naturalText = naturalText,
                    baseUrl = geminiBaseUrl,
                    apiKey = geminiApiKey,
                    voiceName = geminiVoice,
                    toneStyle = toneStyle
                )
            }
            TtsEngineType.OPENAI_COMPATIBLE -> {
                if (!UrlResolver.isValidHttpUrl(apiBaseUrl)) {
                    onError("请先在「偏好设置 → 语音播报」中填写有效的开源语音接口地址，或切换为 Gemini / 本机语音")
                    return
                }
                speakWithOpenAiCompatible(
                    messageId = messageId,
                    naturalText = naturalText,
                    baseUrl = apiBaseUrl,
                    apiKey = apiKey,
                    model = apiModel,
                    voice = apiVoice,
                    speed = speechRate,
                    toneStyle = toneStyle
                )
            }
            TtsEngineType.ANDROID_ENHANCED -> {
                val sentenceSegments = SpeechTextCleaner.toSentenceSegments(rawText, skipCodeBlocks)
                if (sentenceSegments.isEmpty()) {
                    onError("没有可朗读的有效文字内容")
                    return
                }
                speakWithAndroidTts(
                    messageId = messageId,
                    segments = sentenceSegments,
                    speechRate = speechRate,
                    pitch = pitch,
                    voiceName = systemVoiceName
                )
            }
        }
    }

    private fun speakWithGeminiTts(
        messageId: String,
        naturalText: String,
        baseUrl: String,
        apiKey: String,
        voiceName: String,
        toneStyle: TtsToneStyle
    ) {
        _state.update {
            it.copy(
                isSynthesizing = true,
                isSpeaking = false,
                activeMessageId = messageId,
                currentStatusText = "正在合成 Gemini 真人语气..."
            )
        }
        synthJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val endpoint = TtsAudioUtils.buildGeminiTtsEndpoint(baseUrl, GeminiTtsVoices.DEFAULT_MODEL)
                    val promptText = "${toneStyle.geminiInstruction}\n\n${naturalText.take(2800)}"
                    val body = JSONObject().apply {
                        put(
                            "contents",
                            JSONArray().put(
                                JSONObject().put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", promptText))
                                )
                            )
                        )
                        put(
                            "generationConfig",
                            JSONObject().apply {
                                put("responseModalities", JSONArray().put("AUDIO"))
                                put(
                                    "speechConfig",
                                    JSONObject().put(
                                        "voiceConfig",
                                        JSONObject().put(
                                            "prebuiltVoiceConfig",
                                            JSONObject().put("voiceName", voiceName.ifBlank { "Aoede" })
                                        )
                                    )
                                )
                            }
                        )
                    }
                    val req = Request.Builder()
                        .url(endpoint)
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", apiKey.trim())
                        .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    val cacheDir = File(appContext.cacheDir, "tts").apply { if (!exists()) mkdirs() }
                    val outFile = File(cacheDir, "gemini_tts_${messageId.take(8)}_${System.currentTimeMillis()}.wav")

                    AiApiClient.httpClient.newCall(req).execute().use { resp ->
                        val rawResp = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            error(AiApiClient.formatHttpError(resp.code, rawResp))
                        }
                        val json = JSONObject(rawResp)
                        val audioPair = TtsAudioUtils.extractFirstAudioPart(json.optJSONArray("candidates"))
                            ?: error("Gemini 未返回音频数据，请确认接口支持 gemini-2.5-flash-preview-tts")
                        val (b64, mime) = audioPair
                        val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                        val wavBytes = if (mime.contains("wav", ignoreCase = true) || mime.contains("mp3", ignoreCase = true)) {
                            rawBytes
                        } else {
                            val sampleRate = TtsAudioUtils.parseSampleRateFromMime(mime, 24000)
                            TtsAudioUtils.pcmToWavBytes(rawBytes, sampleRate = sampleRate)
                        }
                        FileOutputStream(outFile).use { it.write(wavBytes) }
                    }
                    outFile
                }
            }
            result.fold(
                onSuccess = { file ->
                    playAudioFile(messageId, file, "正在播放 Gemini 真人语音...")
                },
                onFailure = { err ->
                    resetIdleState()
                    onError("Gemini 语音合成失败：${err.message ?: "请检查 Gemini Key 或改用硅基流动 CosyVoice2"}")
                }
            )
        }
    }

    private fun speakWithOpenAiCompatible(
        messageId: String,
        naturalText: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        voice: String,
        speed: Float,
        toneStyle: TtsToneStyle
    ) {
        _state.update {
            it.copy(
                isSynthesizing = true,
                isSpeaking = false,
                activeMessageId = messageId,
                currentStatusText = "正在合成开源神经语音..."
            )
        }
        synthJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val cleanBase = baseUrl.trim().trimEnd('/')
                    val endpoint = when {
                        cleanBase.endsWith("/audio/speech", true) -> cleanBase
                        cleanBase.endsWith("/v1", true) -> "$cleanBase/audio/speech"
                        else -> "$cleanBase/v1/audio/speech"
                    }
                    val resolvedModel = model.ifBlank { "tts-1" }
                    val body = JSONObject().apply {
                        put("model", resolvedModel)
                        put("input", naturalText.take(3500))
                        put("voice", voice.ifBlank { "alloy" })
                        put("response_format", "mp3")
                        put("speed", speed.coerceIn(0.6f, 1.6f).toDouble())
                        if (resolvedModel.contains("gpt-4o-mini-tts", ignoreCase = true)) {
                            put("instructions", toneStyle.openaiInstruction)
                        }
                    }
                    val reqBuilder = Request.Builder()
                        .url(endpoint)
                        .header("Content-Type", "application/json")
                        .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    if (apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
                    }
                    val cacheDir = File(appContext.cacheDir, "tts").apply { if (!exists()) mkdirs() }
                    val outFile = File(cacheDir, "tts_${messageId.take(8)}_${System.currentTimeMillis()}.mp3")
                    AiApiClient.httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val err = resp.body?.string().orEmpty()
                            error(AiApiClient.formatHttpError(resp.code, err))
                        }
                        val stream = resp.body?.byteStream() ?: error("语音接口返回空音频")
                        FileOutputStream(outFile).use { out -> stream.copyTo(out) }
                    }
                    outFile
                }
            }
            result.fold(
                onSuccess = { file ->
                    playAudioFile(messageId, file, "正在播放开源神经语音...")
                },
                onFailure = { err ->
                    resetIdleState()
                    onError("开源语音合成失败：${err.message ?: "请检查地址与 Key"}")
                }
            )
        }
    }

    private fun speakWithAndroidTts(
        messageId: String,
        segments: List<SpeechTextCleaner.SpeechSegment>,
        speechRate: Float,
        pitch: Float,
        voiceName: String
    ) {
        val runTask = {
            val tts = androidTts
            if (tts == null) {
                onError("系统语音引擎初始化失败")
            } else {
                val sampleText = segments.first().text
                val hasChinese = sampleText.any { it.code in 0x4E00..0x9FFF }
                val targetLang = if (hasChinese) Locale.SIMPLIFIED_CHINESE else Locale.US
                tts.language = targetLang

                val chosenVoice = pickBestVoice(tts, voiceName, hasChinese)
                if (chosenVoice != null) {
                    runCatching { tts.voice = chosenVoice }
                }

                tts.setSpeechRate(speechRate.coerceIn(0.6f, 1.6f))
                tts.setPitch(pitch.coerceIn(0.75f, 1.25f))

                totalUtterances = segments.size
                completedUtterances = 0
                _state.update {
                    it.copy(
                        isSpeaking = true,
                        isSynthesizing = false,
                        activeMessageId = messageId,
                        currentStatusText = "正在本机自然朗读..."
                    )
                }

                segments.forEachIndexed { idx, seg ->
                    val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    val params = Bundle().apply {
                        putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "msg_${messageId}_$idx")
                    }
                    tts.speak(seg.text, mode, params, "msg_${messageId}_$idx")
                    if (idx < segments.lastIndex && seg.pauseAfterMs > 0L) {
                        tts.playSilentUtterance(
                            seg.pauseAfterMs,
                            TextToSpeech.QUEUE_ADD,
                            "silence_${messageId}_$idx"
                        )
                    }
                }
            }
        }

        if (_state.value.engineReady) {
            runTask()
        } else {
            pendingAndroidTask = runTask
            _state.update {
                it.copy(
                    isSynthesizing = true,
                    activeMessageId = messageId,
                    currentStatusText = "正在准备语音引擎..."
                )
            }
        }
    }

    private fun pickBestVoice(tts: TextToSpeech, preferredName: String, hasChinese: Boolean): Voice? {
        val voices = runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (voices.isEmpty()) return null
        if (preferredName.isNotBlank()) {
            voices.firstOrNull { it.name == preferredName }?.let { return it }
        }
        val langPrefix = if (hasChinese) "zh" else "en"
        return voices
            .filter { it.locale.language.equals(langPrefix, true) }
            .sortedWith(
                compareByDescending<Voice> { it.quality }
                    .thenByDescending { isLikelyNaturalVoice(it) }
                    .thenBy { it.isNetworkConnectionRequired }
            )
            .firstOrNull()
    }

    private fun playAudioFile(messageId: String, file: File, statusText: String) {
        runCatching {
            releasePlayer()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnPreparedListener { mp ->
                    _state.update {
                        it.copy(
                            isSpeaking = true,
                            isSynthesizing = false,
                            activeMessageId = messageId,
                            currentStatusText = statusText
                        )
                    }
                    mp.start()
                }
                setOnCompletionListener {
                    file.delete()
                    releasePlayer()
                    resetIdleState()
                }
                setOnErrorListener { _, _, _ ->
                    file.delete()
                    releasePlayer()
                    resetIdleState()
                    onError("音频播放失败")
                    true
                }
                prepareAsync()
            }
        }.onFailure {
            onError("无法播放合成音频：${it.message}")
            stop()
        }
    }

    private fun resetIdleState() {
        _state.update {
            it.copy(
                isSpeaking = false,
                isSynthesizing = false,
                activeMessageId = null,
                currentStatusText = ""
            )
        }
    }

    fun stop() {
        synthJob?.cancel()
        synthJob = null
        pendingAndroidTask = null
        runCatching { androidTts?.stop() }
        releasePlayer()
        resetIdleState()
    }

    private fun releasePlayer() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.reset()
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    fun release() {
        stop()
        runCatching { androidTts?.shutdown() }
        androidTts = null
        scope.cancel()
    }
}
