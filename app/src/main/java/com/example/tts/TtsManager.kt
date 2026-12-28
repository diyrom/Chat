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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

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
    val availableVoices: List<VoiceOption> = emptyList(),
    val lastDiagnostic: String = ""
)

private data class ChannelAttemptResult(
    val file: File? = null,
    val diagnostic: String = ""
)

class TtsManager(
    context: Context,
    private val onError: (String) -> Unit,
    private val onNotice: (String) -> Unit = onError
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
    private var engineInitFailed = false
    private var activeAndroidFallback: (() -> Boolean)? = null

    // Dedicated fast client for TTS so stalled cloud relays never block playback for 60s+
    private val ttsHttpClient by lazy {
        AiApiClient.httpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
    }

    // Remembers winning channel per provider|baseUrl so subsequent reads skip dead endpoints
    private val stickyChannelByKey = ConcurrentHashMap<String, String>()
    // Short cooldown cache for failing/429/timed-out nodes keyed by providerId|baseUrl
    private val cooldownByKey = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun candidateCacheKey(candidate: GeminiTtsCandidate): String =
        "${candidate.providerId}|${candidate.baseUrl.trim()}"

    fun resetCooldowns() {
        cooldownByKey.clear()
        stickyChannelByKey.clear()
        _state.update { it.copy(lastDiagnostic = "") }
    }

    private fun isQuota429(diag: String): Boolean =
        diag.contains("HTTP 429") || diag.contains("quota", true) || diag.contains("RESOURCE_EXHAUSTED", true)

    private fun isDailyOrHardQuota(diag: String): Boolean {
        val lower = diag.lowercase()
        return lower.contains("per day") ||
            lower.contains("daily") ||
            lower.contains("limit: 0") ||
            lower.contains("billing") ||
            lower.contains("rpd")
    }

    init {
        initAndroidTts()
        // Automatically reclaim disk space if the removed Kokoro offline TTS pack was previously downloaded.
        scope.launch(Dispatchers.IO) {
            runCatching {
                val legacyTtsDir = File(appContext.filesDir, "sherpa_tts_models")
                if (legacyTtsDir.exists()) legacyTtsDir.deleteRecursively()
                val legacyCache = appContext.cacheDir.listFiles()
                    ?.filter { it.name.startsWith("sherpa_tts_stage_") }
                legacyCache?.forEach { it.deleteRecursively() }
            }
        }
    }

    private fun initAndroidTts() {
        engineInitFailed = false
        runCatching {
            androidTts?.shutdown()
        }
        runCatching {
            androidTts = TextToSpeech(appContext) { status ->
                scope.launch {
                    val ok = status == TextToSpeech.SUCCESS
                    if (ok) {
                        engineInitFailed = false
                        val voices = loadInstalledVoices()
                        _state.update { it.copy(engineReady = true, availableVoices = voices) }
                        val task = pendingAndroidTask
                        pendingAndroidTask = null
                        task?.invoke()
                    } else {
                        engineInitFailed = true
                        _state.update { it.copy(engineReady = false) }
                        val hadPending = pendingAndroidTask != null
                        pendingAndroidTask = null
                        if (hadPending) {
                            resetIdleState()
                            onError("本机系统语音引擎初始化失败，请检查系统设置中的文字转语音服务（如讯飞或 Google TTS）")
                        }
                    }
                }
            }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        scope.launch {
                            _state.update { it.copy(isSpeaking = true, isSynthesizing = false) }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != null && !utteranceId.startsWith("silence_")) {
                            scope.launch {
                                completedUtterances++
                                if (completedUtterances >= totalUtterances) {
                                    resetIdleState()
                                }
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        scope.launch {
                            val retry = activeAndroidFallback
                            activeAndroidFallback = null
                            if (retry?.invoke() == true) return@launch
                            resetIdleState()
                            onError("本机语音朗读失败，请检查系统语音包或切换音色")
                        }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        scope.launch {
                            val retry = activeAndroidFallback
                            activeAndroidFallback = null
                            if (retry?.invoke() == true) return@launch
                            resetIdleState()
                            onError("本机语音朗读失败 (错误码 $errorCode)，请检查系统语音引擎设置")
                        }
                    }
                })
            }
        }.onFailure { err ->
            engineInitFailed = true
            _state.update { it.copy(engineReady = false) }
            if (pendingAndroidTask != null) {
                pendingAndroidTask = null
                resetIdleState()
                onError("无法启动系统语音引擎：${err.message ?: "未知错误"}")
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
        toneStyle: TtsToneStyle = TtsToneStyle.NATURAL,
        geminiCandidates: List<GeminiTtsCandidate> = emptyList()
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
                val effectiveCandidates = geminiCandidates.ifEmpty {
                    if (UrlResolver.isValidHttpUrl(geminiBaseUrl)) {
                        listOf(
                            GeminiTtsCandidate(
                                providerId = "legacy",
                                providerName = "Gemini 接口",
                                baseUrl = geminiBaseUrl.trim(),
                                apiKey = geminiApiKey.trim(),
                                protocol = com.example.data.model.ApiProtocol.GEMINI_NATIVE,
                                availableModels = listOf(GeminiTtsVoices.DEFAULT_MODEL),
                                defaultModel = GeminiTtsVoices.DEFAULT_MODEL,
                                score = 50,
                                hostSummary = GeminiTtsResolver.extractHost(geminiBaseUrl)
                            )
                        )
                    } else emptyList()
                }

                if (effectiveCandidates.isEmpty()) {
                    _state.update {
                        it.copy(lastDiagnostic = "未在「接口管理」找到含 Gemini 模型或自定义中转的接口，请先配置。")
                    }
                    fallbackToAndroidTts(
                        messageId = messageId,
                        rawText = rawText,
                        skipCodeBlocks = skipCodeBlocks,
                        speechRate = speechRate,
                        pitch = pitch,
                        systemVoiceName = systemVoiceName,
                        notice = "未在「接口管理」发现 Gemini 或中转代理，已切换本机自然语音朗读"
                    )
                    return
                }
                speakWithGeminiCandidates(
                    messageId = messageId,
                    rawText = rawText,
                    naturalText = naturalText,
                    candidates = effectiveCandidates,
                    voiceName = geminiVoice,
                    toneStyle = toneStyle,
                    skipCodeBlocks = skipCodeBlocks,
                    speechRate = speechRate,
                    pitch = pitch,
                    systemVoiceName = systemVoiceName
                )
            }
            TtsEngineType.OPENAI_COMPATIBLE -> {
                if (!UrlResolver.isValidHttpUrl(apiBaseUrl)) {
                    fallbackToAndroidTts(
                        messageId = messageId,
                        rawText = rawText,
                        skipCodeBlocks = skipCodeBlocks,
                        speechRate = speechRate,
                        pitch = pitch,
                        systemVoiceName = systemVoiceName,
                        notice = "未配置有效开源语音地址，已自动切换本机自然语音朗读"
                    )
                    return
                }
                speakWithOpenAiCompatible(
                    messageId = messageId,
                    rawText = rawText,
                    naturalText = naturalText,
                    baseUrl = apiBaseUrl,
                    apiKey = apiKey,
                    model = apiModel,
                    voice = apiVoice,
                    speed = speechRate,
                    toneStyle = toneStyle,
                    skipCodeBlocks = skipCodeBlocks,
                    pitch = pitch,
                    systemVoiceName = systemVoiceName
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

    private fun fallbackToAndroidTts(
        messageId: String,
        rawText: String,
        skipCodeBlocks: Boolean,
        speechRate: Float,
        pitch: Float,
        systemVoiceName: String,
        notice: String
    ) {
        val segments = SpeechTextCleaner.toSentenceSegments(rawText, skipCodeBlocks)
        if (segments.isEmpty()) {
            resetIdleState()
            onError("没有可朗读的有效文字内容")
            return
        }
        onNotice(notice)
        speakWithAndroidTts(
            messageId = messageId,
            segments = segments,
            speechRate = speechRate,
            pitch = pitch,
            voiceName = systemVoiceName
        )
    }

    private fun speakWithGeminiCandidates(
        messageId: String,
        rawText: String,
        naturalText: String,
        candidates: List<GeminiTtsCandidate>,
        voiceName: String,
        toneStyle: TtsToneStyle,
        skipCodeBlocks: Boolean,
        speechRate: Float,
        pitch: Float,
        systemVoiceName: String
    ) {
        val now = System.currentTimeMillis()
        val activeCandidates = candidates.filter { c ->
            val cd = cooldownByKey[candidateCacheKey(c)]
            cd == null || now >= cd.first
        }
        if (activeCandidates.isEmpty()) {
            val cachedReason = candidates.firstNotNullOfOrNull { cooldownByKey[candidateCacheKey(it)]?.second }
                .orEmpty()
                .ifBlank { "云端语音代理暂不可用或额度已用完（冷却中）" }
            _state.update { it.copy(lastDiagnostic = cachedReason) }
            fallbackToAndroidTts(
                messageId = messageId,
                rawText = rawText,
                skipCodeBlocks = skipCodeBlocks,
                speechRate = speechRate,
                pitch = pitch,
                systemVoiceName = systemVoiceName,
                notice = "云端语音冷却中，已秒切本机自然语音朗读"
            )
            return
        }

        val primaryName = activeCandidates.first().providerName
        _state.update {
            it.copy(
                isSynthesizing = true,
                isSpeaking = false,
                activeMessageId = messageId,
                currentStatusText = "正在通过「$primaryName」合成 Gemini 语音...",
                lastDiagnostic = ""
            )
        }
        synthJob = scope.launch {
            val diagNotes = mutableListOf<String>()
            // Hard total budget so cloud retries never make the user wait ~60s
            val overallDeadlineMs = System.currentTimeMillis() + 16_000L
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    var matched: Pair<File, GeminiTtsCandidate>? = null
                    for (candidate in activeCandidates) {
                        if (System.currentTimeMillis() >= overallDeadlineMs) {
                            diagNotes.add("云端合成超时(已自动快速回退)")
                            break
                        }
                        val (file, diag) = try {
                            synthesizeViaCandidateCascade(
                                messageId = messageId,
                                naturalText = naturalText,
                                candidate = candidate,
                                voiceName = voiceName,
                                toneStyle = toneStyle,
                                speechRate = speechRate,
                                deadlineMs = overallDeadlineMs
                            )
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            ChannelAttemptResult(null, "${candidate.providerName}: ${t.message ?: "请求异常"}")
                        }
                        if (diag.isNotBlank()) diagNotes.add(diag)
                        if (file != null) {
                            cooldownByKey.remove(candidateCacheKey(candidate))
                            matched = file to candidate
                            break
                        } else if (diag.isNotBlank()) {
                            val cooldownMs = when {
                                isQuota429(diag) && isDailyOrHardQuota(diag) -> 5L * 60_000L
                                isQuota429(diag) -> 45_000L // RPM rate limits reset within ~1 minute
                                diag.contains("Timeout", true) || diag.contains("InterruptedIO", true) || diag.contains("超时") -> 90_000L
                                diag.contains("HTTP 404") || diag.contains("Invalid model", true) -> 3L * 60_000L
                                else -> 45_000L
                            }
                            cooldownByKey[candidateCacheKey(candidate)] = (System.currentTimeMillis() + cooldownMs) to diag
                        }
                    }
                    matched ?: error(diagNotes.joinToString("；").ifBlank { "代理未返回音频数据" })
                }
            }

            result.fold(
                onSuccess = { (file, candidate) ->
                    _state.update { it.copy(lastDiagnostic = "") }
                    playAudioFile(
                        messageId = messageId,
                        file = file,
                        statusText = "正在播放「${candidate.providerName}」真人语音...",
                        onPlaybackFallback = {
                            fallbackToAndroidTts(
                                messageId = messageId,
                                rawText = rawText,
                                skipCodeBlocks = skipCodeBlocks,
                                speechRate = speechRate,
                                pitch = pitch,
                                systemVoiceName = systemVoiceName,
                                notice = "云端音频播放失败，已自动切换本机自然语音朗读"
                            )
                        }
                    )
                },
                onFailure = { err ->
                    if (err is kotlinx.coroutines.CancellationException) return@fold
                    val diag = err.message.orEmpty().ifBlank { diagNotes.joinToString("；") }
                    _state.update { it.copy(lastDiagnostic = diag) }
                    val noticeMsg = if (isQuota429(diag)) {
                        "Gemini 语音模型触发免费额度限流 (429)，已秒切本机自然语音朗读"
                    } else {
                        "当前代理暂未返回语音（已切换本机自然语音，可在偏好设置查看原因）"
                    }
                    fallbackToAndroidTts(
                        messageId = messageId,
                        rawText = rawText,
                        skipCodeBlocks = skipCodeBlocks,
                        speechRate = speechRate,
                        pitch = pitch,
                        systemVoiceName = systemVoiceName,
                        notice = noticeMsg
                    )
                }
            )
        }
    }

    private fun synthesizeViaCandidateCascade(
        messageId: String,
        naturalText: String,
        candidate: GeminiTtsCandidate,
        voiceName: String,
        toneStyle: TtsToneStyle,
        speechRate: Float,
        deadlineMs: Long
    ): ChannelAttemptResult {
        val trace = mutableListOf<String>()
        val cacheKey = candidateCacheKey(candidate)
        val defaultOrder = if (candidate.protocol == com.example.data.model.ApiProtocol.OPENAI_COMPATIBLE) {
            listOf("oai_chat", "native", "speech_bridge")
        } else {
            listOf("native", "oai_chat", "speech_bridge")
        }
        val sticky = stickyChannelByKey[cacheKey]
        val channelOrder = if (sticky != null && sticky in defaultOrder) {
            listOf(sticky) + defaultOrder.filterNot { it == sticky }
        } else {
            defaultOrder
        }

        for (channel in channelOrder) {
            if (System.currentTimeMillis() >= deadlineMs) {
                trace.add("已达超时上限")
                break
            }
            val res = when (channel) {
                "oai_chat" -> tryOpenAiAudioChat(messageId, naturalText, candidate, voiceName, toneStyle, deadlineMs)
                "native" -> tryNativeGeminiTts(messageId, naturalText, candidate, voiceName, toneStyle, deadlineMs)
                else -> tryOpenAiSpeechBridge(messageId, naturalText, candidate, voiceName, speechRate, deadlineMs)
            }
            if (res.file != null) {
                stickyChannelByKey[cacheKey] = channel
                return res
            }
            if (res.diagnostic.isNotBlank()) trace.add(res.diagnostic)
            // Fail fast on quota exhaustion or network timeout: other paths on the same host share the same quota/link
            if (res.diagnostic.contains("HTTP 429") ||
                res.diagnostic.contains("quota", true) ||
                res.diagnostic.contains("Timeout", true) ||
                res.diagnostic.contains("InterruptedIO", true) ||
                res.diagnostic.contains("SocketTimeout", true)
            ) {
                break
            }
        }

        return ChannelAttemptResult(null, "「${candidate.providerName}」(${trace.joinToString(" | ")})")
    }

    private fun tryNativeGeminiTts(
        messageId: String,
        naturalText: String,
        candidate: GeminiTtsCandidate,
        voiceName: String,
        @Suppress("UNUSED_PARAMETER") toneStyle: TtsToneStyle,
        deadlineMs: Long
    ): ChannelAttemptResult {
        val ttsModels = buildList {
            candidate.availableModels
                .filter { it.contains("gemini", true) && it.contains("tts", true) }
                .sortedWith(compareByDescending<String> { it.contains("flash", true) }.thenByDescending { it })
                .forEach { add(it) }
            add(GeminiTtsVoices.DEFAULT_MODEL)
        }.distinct().take(2)

        val root = TtsAudioUtils.extractProxyRoot(candidate.baseUrl)
        // Send ONLY the clean speech text — Gemini TTS reads instructions verbatim if prepended!
        val promptText = naturalText.take(2800)
        val resolvedVoice = voiceName.ifBlank { "Aoede" }
        var lastReason = ""

        val pathTemplates = listOf(
            { m: String -> "$root/v1beta/models/${m.trim().removePrefix("models/")}:generateContent" },
            { m: String -> "$root/gemini/v1beta/models/${m.trim().removePrefix("models/")}:generateContent" }
        )

        // For OpenAI-compatible custom relays holding server keys, try no dummy auth header first so proxies
        // forwarding headers to generativelanguage.googleapis.com don't trigger OAuth2 Bearer 401 errors.
        val authStrategies: List<Pair<String, String>?> = if (candidate.protocol == com.example.data.model.ApiProtocol.OPENAI_COMPATIBLE) {
            buildList {
                add(null)
                if (candidate.apiKey.isNotBlank()) {
                    add("x-goog-api-key" to candidate.apiKey)
                    add("Authorization" to "Bearer ${candidate.apiKey}")
                }
            }
        } else {
            if (candidate.apiKey.isNotBlank()) listOf("x-goog-api-key" to candidate.apiKey)
            else listOf(null)
        }

        for (model in ttsModels) {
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
                                    JSONObject().put("voiceName", resolvedVoice)
                                )
                            )
                        )
                    }
                )
            }
            val payload = body.toString()

            for ((pathIdx, makeUrl) in pathTemplates.withIndex()) {
                val endpoint = makeUrl(model)
                var lastCode = -1

                for (authHeader in authStrategies) {
                    val reqBuilder = Request.Builder()
                        .url(endpoint)
                        .header("Content-Type", "application/json")
                        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    if (authHeader != null) {
                        reqBuilder.header(authHeader.first, authHeader.second)
                    }

                    val attempt = runCatching {
                        ttsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            val rawResp = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                return@use ChannelAttemptResult(
                                    null,
                                    "原生接口 HTTP ${resp.code}${extractShortReason(rawResp)}"
                                ) to resp.code
                            }
                            if (rawResp.isBlank()) {
                                return@use ChannelAttemptResult(null, "原生接口返回空响应") to resp.code
                            }
                            val json = JSONObject(rawResp)
                            val audioPair = TtsAudioUtils.extractFirstAudioPart(json.optJSONArray("candidates"))
                                ?: return@use ChannelAttemptResult(null, "原生接口返回无音频字段") to resp.code
                            val (b64, mime) = audioPair
                            val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                            if (rawBytes.size <= 128) {
                                return@use ChannelAttemptResult(null, "原生接口音频过短") to resp.code
                            }
                            val (outBytes, ext) = TtsAudioUtils.normalizeAudioBytes(rawBytes, mime)
                            val cacheDir = File(appContext.cacheDir, "tts").apply { if (!exists()) mkdirs() }
                            val outFile = File(cacheDir, "gemini_tts_${messageId.take(8)}_${System.currentTimeMillis()}.$ext")
                            FileOutputStream(outFile).use { it.write(outBytes) }
                            ChannelAttemptResult(outFile, "") to resp.code
                        }
                    }.getOrElse { err ->
                        ChannelAttemptResult(null, "原生接口异常(${err.javaClass.simpleName})") to -1
                    }

                    if (attempt.first.file != null) return attempt.first
                    lastReason = attempt.first.diagnostic
                    lastCode = attempt.second
                    if (lastCode == -1 || System.currentTimeMillis() >= deadlineMs) {
                        return ChannelAttemptResult(null, lastReason)
                    }
                    // On 429, break out of auth/path loop for THIS model so the outer loop can try the next TTS model (separate quota bucket)
                    if (lastCode == 429) break
                    if (lastCode != 401 && lastCode != 403) break
                }

                // Only try the /gemini/v1beta fallback mount if /v1beta returned 404
                if (pathIdx == 0 && lastCode != 404) break
                if (System.currentTimeMillis() >= deadlineMs) break
            }
            if (System.currentTimeMillis() >= deadlineMs) break
        }
        return ChannelAttemptResult(null, lastReason.ifBlank { "原生接口不支持" })
    }

    private fun tryOpenAiAudioChat(
        messageId: String,
        naturalText: String,
        candidate: GeminiTtsCandidate,
        voiceName: String,
        @Suppress("UNUSED_PARAMETER") toneStyle: TtsToneStyle,
        deadlineMs: Long
    ): ChannelAttemptResult {
        val chatModels = buildList {
            candidate.availableModels
                .filter { it.contains("gemini", true) && (it.contains("tts", true) || it.contains("audio", true)) }
                .sortedWith(compareByDescending<String> { it.contains("flash", true) }.thenByDescending { it })
                .forEach { add(it) }
            add(GeminiTtsVoices.DEFAULT_MODEL)
        }.distinct().take(2)

        val endpoint = UrlResolver.openAiChatUrl(candidate.baseUrl)
        // Send ONLY the clean speech text — Gemini TTS reads instructions verbatim if prepended!
        val promptText = naturalText.take(2800)
        // Google's OpenAI-compatible audio endpoint strictly requires lowercase voice IDs
        // and supports only "wav" format (not "pcm16").
        val geminiLowerVoice = voiceName.trim().lowercase().ifBlank { "aoede" }
        var lastReason = ""

        val payloadVariants = listOf(
            Triple(listOf("audio"), geminiLowerVoice, "wav"),
            Triple(listOf("text", "audio"), geminiLowerVoice, "wav")
        )

        for (model in chatModels) {
            if (System.currentTimeMillis() >= deadlineMs) break
            var abortRestOfVariants = false
            for ((modalitiesList, voiceArg, formatArg) in payloadVariants) {
                val body = JSONObject().apply {
                    put("model", model)
                    put(
                        "messages",
                        JSONArray().put(
                            JSONObject()
                                .put("role", "user")
                                .put("content", promptText)
                        )
                    )
                    put("modalities", JSONArray().apply { modalitiesList.forEach { put(it) } })
                    put(
                        "audio",
                        JSONObject()
                            .put("voice", voiceArg)
                            .put("format", formatArg)
                    )
                    put("stream", false)
                }
                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .header("Content-Type", "application/json")
                    .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (candidate.apiKey.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer ${candidate.apiKey}")
                }

                val attempt = runCatching {
                    ttsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val rawResp = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            return@use ChannelAttemptResult(
                                null,
                                "对话音频 HTTP ${resp.code}${extractShortReason(rawResp)}"
                            ) to resp.code
                        }
                        if (rawResp.isBlank()) {
                            return@use ChannelAttemptResult(null, "对话音频返回空响应") to resp.code
                        }
                        val json = JSONObject(rawResp)
                        val audioPair = TtsAudioUtils.extractOpenAiChatAudio(json)
                            ?: TtsAudioUtils.extractFirstAudioPart(json.optJSONArray("candidates"))
                            ?: return@use ChannelAttemptResult(null, "对话接口仅返回文本无音频") to resp.code
                        val (b64, mime) = audioPair
                        val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                        if (rawBytes.size <= 128) {
                            return@use ChannelAttemptResult(null, "对话音频过短") to resp.code
                        }
                        val (outBytes, ext) = TtsAudioUtils.normalizeAudioBytes(rawBytes, mime)
                        val cacheDir = File(appContext.cacheDir, "tts").apply { if (!exists()) mkdirs() }
                        val outFile = File(cacheDir, "gemini_oai_tts_${messageId.take(8)}_${System.currentTimeMillis()}.$ext")
                        FileOutputStream(outFile).use { it.write(outBytes) }
                        ChannelAttemptResult(outFile, "") to resp.code
                    }
                }.getOrElse { err ->
                    ChannelAttemptResult(null, "对话音频异常(${err.javaClass.simpleName})") to -1
                }

                if (attempt.first.file != null) return attempt.first
                lastReason = attempt.first.diagnostic
                val code = attempt.second
                if (code == -1 || System.currentTimeMillis() >= deadlineMs) {
                    return ChannelAttemptResult(null, lastReason)
                }
                // On 429, skip remaining variants of THIS model so we can try the next TTS model (separate quota bucket)
                if (code == 429) {
                    break
                }
                if (code == 404 || code == 401 || code == 403 ||
                    lastReason.contains("Invalid model", true) ||
                    (code == 400 && !lastReason.contains("modalit", true))
                ) {
                    abortRestOfVariants = true
                    break
                }
            }
            if (abortRestOfVariants) break
        }
        return ChannelAttemptResult(null, lastReason.ifBlank { "对话音频不支持" })
    }

    private fun tryOpenAiSpeechBridge(
        messageId: String,
        naturalText: String,
        candidate: GeminiTtsCandidate,
        voiceName: String,
        speechRate: Float,
        deadlineMs: Long
    ): ChannelAttemptResult {
        val endpoint = TtsAudioUtils.buildOpenAiSpeechEndpoint(candidate.baseUrl)
        val discoveredTtsModels = candidate.availableModels
            .filter { it.contains("tts", ignoreCase = true) }
            .sortedByDescending { it }
        // Never send bogus "tts-1" to Gemini proxies (triggers HTTP 404 models/tts-1 is not found).
        val modelsToTry = buildList {
            discoveredTtsModels.forEach { add(it) }
            add(GeminiTtsVoices.DEFAULT_MODEL)
        }.distinct().take(2)
        var lastReason = ""

        for (model in modelsToTry) {
            if (System.currentTimeMillis() >= deadlineMs) break
            val resolvedVoice = if (model.contains("gemini", ignoreCase = true)) {
                voiceName.ifBlank { "Aoede" }
            } else {
                "alloy"
            }
            val body = JSONObject().apply {
                put("model", model)
                put("input", naturalText.take(3500))
                put("voice", resolvedVoice)
                put("response_format", "wav")
                put("speed", speechRate.coerceIn(0.6f, 1.6f).toDouble())
            }
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (candidate.apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${candidate.apiKey}")
            }

            val attempt = runCatching {
                ttsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val rawErr = resp.body?.string().orEmpty()
                        return@use ChannelAttemptResult(
                            null,
                            "Speech接口 HTTP ${resp.code}${extractShortReason(rawErr)}"
                        ) to resp.code
                    }
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.contains("text/") || ct.contains("application/json")) {
                        return@use ChannelAttemptResult(null, "Speech接口未返回音频流") to resp.code
                    }
                    val bytes = resp.body?.bytes() ?: return@use ChannelAttemptResult(null, "Speech接口空字节") to resp.code
                    if (bytes.size <= 256) return@use ChannelAttemptResult(null, "Speech音频过短") to resp.code
                    val (outBytes, ext) = TtsAudioUtils.normalizeAudioBytes(bytes, ct)
                    val cacheDir = File(appContext.cacheDir, "tts").apply { if (!exists()) mkdirs() }
                    val outFile = File(cacheDir, "gemini_bridge_tts_${messageId.take(8)}_${System.currentTimeMillis()}.$ext")
                    FileOutputStream(outFile).use { it.write(outBytes) }
                    ChannelAttemptResult(outFile, "") to resp.code
                }
            }.getOrElse { err ->
                ChannelAttemptResult(null, "Speech异常(${err.javaClass.simpleName})") to -1
            }

            if (attempt.first.file != null) return attempt.first
            lastReason = attempt.first.diagnostic
            if (attempt.second in listOf(404, 401, 403, 429, -1)) break
        }
        return ChannelAttemptResult(null, lastReason.ifBlank { "Speech接口不支持" })
    }

    private fun extractShortReason(rawBody: String): String =
        TtsAudioUtils.extractErrorMessage(rawBody, maxChars = 160)

    private fun speakWithOpenAiCompatible(
        messageId: String,
        rawText: String,
        naturalText: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        voice: String,
        speed: Float,
        toneStyle: TtsToneStyle,
        skipCodeBlocks: Boolean,
        pitch: Float,
        systemVoiceName: String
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
                    val endpoint = TtsAudioUtils.buildOpenAiSpeechEndpoint(baseUrl)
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
                    ttsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val err = resp.body?.string().orEmpty()
                            error(AiApiClient.formatHttpError(resp.code, err))
                        }
                        val ct = resp.header("Content-Type").orEmpty().lowercase()
                        val bytes = resp.body?.bytes() ?: error("语音接口返回空音频")
                        if (ct.contains("text/html") || bytes.size <= 256) {
                            error("语音接口未返回有效音频流")
                        }
                        FileOutputStream(outFile).use { out -> out.write(bytes) }
                    }
                    outFile
                }
            }
            result.fold(
                onSuccess = { file ->
                    playAudioFile(
                        messageId = messageId,
                        file = file,
                        statusText = "正在播放开源神经语音...",
                        onPlaybackFallback = {
                            fallbackToAndroidTts(
                                messageId = messageId,
                                rawText = rawText,
                                skipCodeBlocks = skipCodeBlocks,
                                speechRate = speed,
                                pitch = pitch,
                                systemVoiceName = systemVoiceName,
                                notice = "云端音频播放失败，已自动切换本机自然语音朗读"
                            )
                        }
                    )
                },
                onFailure = { err ->
                    if (err is kotlinx.coroutines.CancellationException) return@fold
                    val reason = err.message ?: "请检查地址与 Key"
                    _state.update { it.copy(lastDiagnostic = "开源语音失败：$reason") }
                    fallbackToAndroidTts(
                        messageId = messageId,
                        rawText = rawText,
                        skipCodeBlocks = skipCodeBlocks,
                        speechRate = speed,
                        pitch = pitch,
                        systemVoiceName = systemVoiceName,
                        notice = "开源语音暂不可用，已自动切换本机自然语音朗读"
                    )
                }
            )
        }
    }

    private fun speakWithAndroidTts(
        messageId: String,
        segments: List<SpeechTextCleaner.SpeechSegment>,
        speechRate: Float,
        pitch: Float,
        voiceName: String,
        forceOffline: Boolean = false
    ) {
        val runTask = {
            val tts = androidTts
            if (tts == null) {
                activeAndroidFallback = null
                resetIdleState()
                onError("系统语音引擎初始化失败，请检查系统文字转语音服务")
            } else {
                val sampleText = segments.first().text
                val hasChinese = sampleText.any { it.code in 0x4E00..0x9FFF }
                val candidates = if (hasChinese) {
                    listOf(Locale.SIMPLIFIED_CHINESE, Locale.CHINA, Locale.CHINESE, Locale.getDefault())
                } else {
                    listOf(Locale.US, Locale.ENGLISH, Locale.getDefault())
                }
                var langOk = false
                for (loc in candidates) {
                    val code = runCatching { tts.setLanguage(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    if (code != TextToSpeech.LANG_MISSING_DATA && code != TextToSpeech.LANG_NOT_SUPPORTED) {
                        langOk = true
                        break
                    }
                }
                if (!langOk) {
                    activeAndroidFallback = null
                    resetIdleState()
                    onError("当前设备缺少对应语言语音包，请在系统设置→文字转语音中下载中文语音包")
                } else {
                    val chosenVoice = pickBestVoice(tts, voiceName, hasChinese, forceOffline)
                    if (chosenVoice != null) {
                        runCatching { tts.voice = chosenVoice }
                    }

                    // If selected voice requires network, prepare one automatic fallback to an offline voice
                    activeAndroidFallback = if (!forceOffline && chosenVoice?.isNetworkConnectionRequired == true) {
                        {
                            val offlineVoice = pickBestVoice(tts, "", hasChinese, forceOffline = true)
                            if (offlineVoice != null && !offlineVoice.isNetworkConnectionRequired) {
                                onNotice("在线音色暂不可用，已切换本机离线语音")
                                speakWithAndroidTts(
                                    messageId = messageId,
                                    segments = segments,
                                    speechRate = speechRate,
                                    pitch = pitch,
                                    voiceName = "",
                                    forceOffline = true
                                )
                                true
                            } else {
                                false
                            }
                        }
                    } else {
                        null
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
                            currentStatusText = if (forceOffline) "正在本机离线朗读..." else "正在本机自然朗读..."
                        )
                    }

                    var anyQueued = false
                    var speakFailed = false
                    segments.forEachIndexed { idx, seg ->
                        val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        val params = Bundle().apply {
                            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "msg_${messageId}_$idx")
                        }
                        val speakResult = runCatching {
                            tts.speak(seg.text, mode, params, "msg_${messageId}_$idx")
                        }.getOrDefault(TextToSpeech.ERROR)
                        if (speakResult == TextToSpeech.ERROR) {
                            speakFailed = true
                        } else {
                            anyQueued = true
                        }
                        if (!speakFailed && idx < segments.lastIndex && seg.pauseAfterMs > 0L) {
                            tts.playSilentUtterance(
                                seg.pauseAfterMs,
                                TextToSpeech.QUEUE_ADD,
                                "silence_${messageId}_$idx"
                            )
                        }
                    }
                    if (!anyQueued || speakFailed) {
                        val retry = activeAndroidFallback
                        activeAndroidFallback = null
                        if (retry?.invoke() != true) {
                            resetIdleState()
                            onError("本机语音引擎播放失败，请确认系统文字转语音服务可用（如讯飞或 Google TTS）")
                        }
                    }
                }
            }
        }

        if (_state.value.engineReady && androidTts != null) {
            runTask()
        } else {
            pendingAndroidTask = runTask
            _state.update {
                it.copy(
                    isSynthesizing = true,
                    activeMessageId = messageId,
                    currentStatusText = "正在准备本机语音引擎..."
                )
            }
            if (engineInitFailed || androidTts == null) {
                initAndroidTts()
            }
        }
    }

    private fun pickBestVoice(
        tts: TextToSpeech,
        preferredName: String,
        hasChinese: Boolean,
        forceOffline: Boolean = false
    ): Voice? {
        val voices = runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (voices.isEmpty()) return null
        val filteredVoices = if (forceOffline) {
            voices.filterNot { it.isNetworkConnectionRequired }.ifEmpty { voices }
        } else {
            voices
        }
        if (!forceOffline && preferredName.isNotBlank()) {
            filteredVoices.firstOrNull { it.name == preferredName }?.let { return it }
        }
        val langPrefix = if (hasChinese) "zh" else "en"
        return filteredVoices
            .filter { it.locale.language.equals(langPrefix, true) }
            .sortedWith(
                compareByDescending<Voice> { it.quality }
                    .thenByDescending { isLikelyNaturalVoice(it) }
                    .thenBy { it.isNetworkConnectionRequired }
            )
            .firstOrNull()
    }

    private fun playAudioFile(
        messageId: String,
        file: File,
        statusText: String,
        onPlaybackFallback: (() -> Unit)? = null
    ) {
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
                    if (onPlaybackFallback != null) {
                        onPlaybackFallback()
                    } else {
                        resetIdleState()
                        onError("音频播放失败")
                    }
                    true
                }
                prepareAsync()
            }
        }.onFailure {
            file.delete()
            releasePlayer()
            if (onPlaybackFallback != null) {
                onPlaybackFallback()
            } else {
                onError("无法播放合成音频：${it.message}")
                stop()
            }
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
        activeAndroidFallback = null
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
