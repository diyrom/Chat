package com.example.speech

import android.util.Base64
import com.example.data.model.ApiProtocol
import com.example.tts.TtsAudioUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed class CloudSttOutcome {
    data class Success(
        val text: String,
        val candidate: GeminiSttCandidate,
        val protocolLabel: String,
        val failoverNotice: String? = null
    ) : CloudSttOutcome()

    data class AllFailed(
        val allQuotaExhausted: Boolean,
        val diagnostic: String
    ) : CloudSttOutcome()
}

object CloudSttClient {
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val WAV_MEDIA = "audio/wav".toMediaType()

    suspend fun transcribeAcrossCandidates(
        wavBytes: ByteArray,
        candidates: List<GeminiSttCandidate>,
        languageMode: VoiceLanguageMode,
        quotaTracker: SttQuotaTracker
    ): CloudSttOutcome = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) {
            return@withContext CloudSttOutcome.AllFailed(
                allQuotaExhausted = false,
                diagnostic = "接口管理中暂无可用的 Gemini 代理或兼容节点"
            )
        }

        val diagnostics = mutableListOf<String>()
        var quotaFailCount = 0
        var failoverFromName: String? = null

        val activeList = candidates.filterNot { quotaTracker.isCoolingDown(it.providerId) }
        val coolingCount = candidates.size - activeList.size

        if (activeList.isEmpty()) {
            val anyUnavailable = candidates.any {
                quotaTracker.getSlotStatus(it.providerId)?.state == SttProxyHealthState.UNAVAILABLE
            }
            return@withContext CloudSttOutcome.AllFailed(
                allQuotaExhausted = !anyUnavailable,
                diagnostic = if (anyUnavailable) {
                    "已跳过此前验证不可用的 ${candidates.size} 个云端代理节点"
                } else {
                    "所有 ${candidates.size} 个 Gemini 代理免费额度均处于冷却耗尽状态"
                }
            )
        }

        for ((index, candidate) in activeList.withIndex()) {
            val attempt = tryCandidateCascade(wavBytes, candidate, languageMode)
            when (attempt) {
                is CandidateAttempt.Ok -> {
                    quotaTracker.markReady(candidate.providerId, candidate.providerName)
                    val notice = if (failoverFromName != null) {
                        "「$failoverFromName」额度或接口受限，已自动切换到「${candidate.providerName}」"
                    } else if (coolingCount > 0 && index == 0) {
                        "已自动跳过不可用节点，当前使用「${candidate.providerName}」"
                    } else null
                    return@withContext CloudSttOutcome.Success(
                        text = attempt.text,
                        candidate = candidate,
                        protocolLabel = attempt.protocolLabel,
                        failoverNotice = notice
                    )
                }
                is CandidateAttempt.QuotaExhausted -> {
                    quotaFailCount++
                    failoverFromName = failoverFromName ?: candidate.providerName
                    quotaTracker.markQuotaExhausted(
                        providerId = candidate.providerId,
                        providerName = candidate.providerName,
                        reason = attempt.reason
                    )
                    diagnostics.add("${candidate.providerName}(额度用完: ${attempt.reason})")
                }
                is CandidateAttempt.Failed -> {
                    failoverFromName = failoverFromName ?: candidate.providerName
                    quotaTracker.markUnavailable(
                        providerId = candidate.providerId,
                        providerName = candidate.providerName,
                        reason = attempt.reason
                    )
                    diagnostics.add("${candidate.providerName}(不可用已跳过: ${attempt.reason})")
                }
            }
        }

        val allQuota = quotaFailCount == activeList.size && activeList.isNotEmpty() && coolingCount == 0
        CloudSttOutcome.AllFailed(
            allQuotaExhausted = allQuota,
            diagnostic = diagnostics.joinToString("；")
        )
    }

    private sealed class CandidateAttempt {
        data class Ok(val text: String, val protocolLabel: String) : CandidateAttempt()
        data class QuotaExhausted(val reason: String) : CandidateAttempt()
        data class Failed(val reason: String) : CandidateAttempt()
    }

    private fun tryCandidateCascade(
        wavBytes: ByteArray,
        candidate: GeminiSttCandidate,
        languageMode: VoiceLanguageMode
    ): CandidateAttempt {
        val stepErrors = mutableListOf<String>()
        val methods: List<() -> MethodResult> = if (candidate.protocol == ApiProtocol.GEMINI_NATIVE) {
            listOf(
                { tryNativeGeminiStt(wavBytes, candidate, languageMode) },
                { tryOpenAiAudioChatStt(wavBytes, candidate, languageMode) },
                { tryOpenAiTranscriptions(wavBytes, candidate, languageMode) }
            )
        } else {
            listOf(
                { tryOpenAiTranscriptions(wavBytes, candidate, languageMode) },
                { tryNativeGeminiStt(wavBytes, candidate, languageMode) },
                { tryOpenAiAudioChatStt(wavBytes, candidate, languageMode) }
            )
        }

        var quotaMessage: String? = null
        for (method in methods) {
            when (val res = method()) {
                is MethodResult.Success -> return CandidateAttempt.Ok(res.text, res.label)
                is MethodResult.QuotaHit -> {
                    quotaMessage = res.reason
                    stepErrors.add(res.reason)
                    // Continue trying remaining protocols/models on this proxy because different Gemini Flash models
                    // (e.g. 2.5-flash vs 2.5-flash-lite vs 2.0-flash) may still have separate free quota
                }
                is MethodResult.Failed -> stepErrors.add(res.reason)
            }
        }

        return if (quotaMessage != null) {
            CandidateAttempt.QuotaExhausted(quotaMessage)
        } else {
            CandidateAttempt.Failed(stepErrors.joinToString(" | "))
        }
    }

    private sealed class MethodResult {
        data class Success(val text: String, val label: String) : MethodResult()
        data class QuotaHit(val reason: String) : MethodResult()
        data class Failed(val reason: String) : MethodResult()
    }

    private fun buildSttInstruction(languageMode: VoiceLanguageMode): String = when (languageMode) {
        VoiceLanguageMode.AUTO_ZH_EN ->
            "请精准把这段语音转写成文字（支持简体中文、英文混合及常见方言），保留自然标点。只输出转写文本本身，不要添加解释、前缀或引号。"
        VoiceLanguageMode.ZH_CN ->
            "请把这段语音精准转写成简体中文文本并添加合适标点。只输出转写结果，不要添加任何说明。"
        VoiceLanguageMode.EN_US ->
            "Transcribe this audio accurately into English text with proper punctuation. Output ONLY the transcript text."
    }

    private fun tryOpenAiTranscriptions(
        wavBytes: ByteArray,
        candidate: GeminiSttCandidate,
        languageMode: VoiceLanguageMode
    ): MethodResult {
        val url = SttAudioUtils.buildOpenAiTranscriptionsUrl(candidate.baseUrl)
        val langCode = when (languageMode) {
            VoiceLanguageMode.ZH_CN -> "zh"
            VoiceLanguageMode.EN_US -> "en"
            VoiceLanguageMode.AUTO_ZH_EN -> ""
        }
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "speech.wav", wavBytes.toRequestBody(WAV_MEDIA))
            .addFormDataPart("model", candidate.sttModel)
            .addFormDataPart("prompt", buildSttInstruction(languageMode))
        if (langCode.isNotEmpty()) {
            bodyBuilder.addFormDataPart("language", langCode)
        }

        val req = Request.Builder()
            .url(url)
            .apply {
                if (candidate.apiKey.isNotBlank()) {
                    header("Authorization", "Bearer ${candidate.apiKey}")
                }
            }
            .post(bodyBuilder.build())
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val text = SttAudioUtils.parseOpenAiTranscript(raw)
                    if (text.isNotBlank()) MethodResult.Success(text, "/audio/transcriptions")
                    else MethodResult.Failed("Speech转写返回空")
                } else if (SttQuotaTracker.isQuotaOrRateLimitError(resp.code, raw)) {
                    MethodResult.QuotaHit("HTTP ${resp.code}(${TtsAudioUtils.extractErrorMessage(raw, 80)})")
                } else {
                    MethodResult.Failed("Speech HTTP ${resp.code}${TtsAudioUtils.extractErrorMessage(raw, 70)}")
                }
            }
        }.getOrElse { e ->
            MethodResult.Failed("Speech异常(${e.javaClass.simpleName})")
        }
    }

    private fun tryNativeGeminiStt(
        wavBytes: ByteArray,
        candidate: GeminiSttCandidate,
        languageMode: VoiceLanguageMode
    ): MethodResult {
        val b64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", buildSttInstruction(languageMode)))
                    put(JSONObject().put("inlineData", JSONObject().apply {
                        put("mimeType", "audio/wav")
                        put("data", b64Audio)
                    }))
                })
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.0)
            })
        }

        val root = TtsAudioUtils.extractProxyRoot(candidate.baseUrl)
        val modelsToTry = (
            listOf(candidate.sttModel) +
                candidate.sttFallbackModels +
                listOf("gemini-3.8-flash", "gemini-2.5-flash")
            )
            .map { it.trim().removePrefix("models/") }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)

        val authModes = when {
            candidate.apiKey.isBlank() -> listOf("none")
            candidate.apiKey.startsWith("AIza", ignoreCase = true) -> listOf("x-goog", "none")
            candidate.protocol == ApiProtocol.GEMINI_NATIVE -> listOf("x-goog", "none")
            else -> listOf("none", "x-goog")
        }

        var lastQuota: MethodResult.QuotaHit? = null
        var lastFail = "原生转写失败"
        for (modelName in modelsToTry) {
            val urls = listOf(
                "$root/v1beta/models/$modelName:generateContent",
                "$root/gemini/v1beta/models/$modelName:generateContent"
            )
            var tryNextModel = false
            for (url in urls) {
                for (auth in authModes) {
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("Content-Type", "application/json")
                        .post(payload.toString().toRequestBody(JSON_MEDIA))
                    if (auth == "x-goog" && candidate.apiKey.isNotBlank()) {
                        reqBuilder.header("x-goog-api-key", candidate.apiKey)
                    }
                    val result = runCatching {
                        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            val raw = resp.body?.string().orEmpty()
                            if (resp.isSuccessful) {
                                val text = SttAudioUtils.parseGeminiTranscript(raw)
                                if (text.isNotBlank()) MethodResult.Success(text, "Gemini($modelName)")
                                else MethodResult.Failed("原生音频未返回文字")
                            } else if (SttQuotaTracker.isQuotaOrRateLimitError(resp.code, raw)) {
                                MethodResult.QuotaHit("HTTP ${resp.code}(${TtsAudioUtils.extractErrorMessage(raw, 80)})")
                            } else {
                                MethodResult.Failed("原生HTTP ${resp.code}(${TtsAudioUtils.extractErrorMessage(raw, 70)})")
                            }
                        }
                    }.getOrElse { e ->
                        MethodResult.Failed("原生异常(${e.javaClass.simpleName})")
                    }

                    when (result) {
                        is MethodResult.Success -> return result
                        is MethodResult.QuotaHit -> {
                            lastQuota = result
                            tryNextModel = true
                            break
                        }
                        is MethodResult.Failed -> {
                            lastFail = result.reason
                            if (result.reason.contains("400")) {
                                tryNextModel = true
                                break
                            }
                            if (!result.reason.contains("401") && !result.reason.contains("403") && !result.reason.contains("404")) {
                                return result
                            }
                        }
                    }
                }
                if (tryNextModel) break
            }
        }
        return lastQuota ?: MethodResult.Failed(lastFail)
    }

    private fun tryOpenAiAudioChatStt(
        wavBytes: ByteArray,
        candidate: GeminiSttCandidate,
        languageMode: VoiceLanguageMode
    ): MethodResult {
        val url = SttAudioUtils.buildOpenAiChatUrl(candidate.baseUrl)
        val b64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("model", candidate.sttModel)
            put("stream", false)
            put("temperature", 0.0)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "text")
                        put("text", buildSttInstruction(languageMode))
                    })
                    put(JSONObject().apply {
                        put("type", "input_audio")
                        put("input_audio", JSONObject().apply {
                            put("data", b64Audio)
                            put("format", "wav")
                        })
                    })
                })
            }))
        }

        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .apply {
                if (candidate.apiKey.isNotBlank()) {
                    header("Authorization", "Bearer ${candidate.apiKey}")
                }
            }
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val text = SttAudioUtils.parseOpenAiTranscript(raw)
                    if (text.isNotBlank()) MethodResult.Success(text, "OpenAI音频对话")
                    else MethodResult.Failed("音频对话返回空")
                } else if (SttQuotaTracker.isQuotaOrRateLimitError(resp.code, raw)) {
                    MethodResult.QuotaHit("HTTP ${resp.code}(${TtsAudioUtils.extractErrorMessage(raw, 80)})")
                } else {
                    MethodResult.Failed("对话音频HTTP ${resp.code}(${TtsAudioUtils.extractErrorMessage(raw, 70)})")
                }
            }
        }.getOrElse { e ->
            MethodResult.Failed("对话音频异常(${e.javaClass.simpleName})")
        }
    }
}
