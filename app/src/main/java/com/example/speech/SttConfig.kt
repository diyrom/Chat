package com.example.speech

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.data.remote.UrlResolver
import com.example.tts.GeminiTtsResolver
import com.example.tts.TtsAudioUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

enum class SttMode(val label: String, val shortLabel: String, val description: String) {
    AUTO_CASCADE(
        label = "智能接力（代理→开源）",
        shortLabel = "智能接力",
        description = "优先调用 Gemini 代理转写；免费额度用完自动切换下一个代理，全部耗尽自动切换本地开源 Sherpa-ONNX"
    ),
    GEMINI_PROXY_ONLY(
        label = "仅 Gemini 代理",
        shortLabel = "Gemini代理",
        description = "自动轮转「接口管理」中所有 Gemini 代理，不触发本地模型"
    ),
    SHERPA_LOCAL(
        label = "本地 Sherpa-ONNX",
        shortLabel = "本地开源",
        description = "100% 离线运行 SenseVoice 中文开源模型，永久免费无次数限制"
    ),
    SYSTEM_NATIVE(
        label = "本机系统语音",
        shortLabel = "系统语音",
        description = "调用手机自带系统语音识别服务"
    )
}

enum class SherpaDownloadSource(
    val id: String,
    val label: String,
    val description: String,
    val urlHint: String
) {
    AUTO_RACE(
        id = "AUTO_RACE",
        label = "自动优选通道",
        description = "依次尝试 HF-Mirror 国内直连、GitHub 加速与官方源",
        urlHint = "自动选择最快可用镜像"
    ),
    HF_MIRROR(
        id = "HF_MIRROR",
        label = "HF-Mirror 国内直连",
        description = "国内免代理直接下载模型单文件，速度通常较快",
        urlHint = "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    ),
    GITHUB_OFFICIAL(
        id = "GITHUB_OFFICIAL",
        label = "GitHub 官方包",
        description = "从 k2-fsa/sherpa-onnx Releases 拉取官方压缩包",
        urlHint = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2"
    ),
    HUGGINGFACE_OFFICIAL(
        id = "HUGGINGFACE_OFFICIAL",
        label = "HuggingFace 官方",
        description = "海外直连 HuggingFace 官方仓库模型文件",
        urlHint = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    ),
    CUSTOM_URL(
        id = "CUSTOM_URL",
        label = "自定义直连地址",
        description = "填写自建服务器或代理托管的模型目录 / .tar.bz2 地址",
        urlHint = "https://你的服务器/sherpa-sensevoice.tar.bz2"
    )
}

object SherpaModelCatalog {
    const val PACK_ID = "sensevoice-zh-en-ja-ko-yue-int8"
    const val LATEST_VERSION = "2025-09-09"
    const val DISPLAY_NAME = "SenseVoice 多语种高精度 (INT8)"
    const val SIZE_HINT = "约 160 MB · 支持中文/英文/粤语及自动标点"
    const val ARCHIVE_NAME = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2"

    const val HF_MIRROR_BASE =
        "https://hf-mirror.com/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    const val HUGGINGFACE_BASE =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09/resolve/main"
    const val GITHUB_ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$ARCHIVE_NAME"
    const val GHPROXY_ARCHIVE_URL =
        "https://ghfast.top/$GITHUB_ARCHIVE_URL"

    val REQUIRED_FILES = listOf("model.int8.onnx", "tokens.txt")
}

data class SherpaModelUiState(
    val isInstalled: Boolean = false,
    val installedVersion: String = "",
    val latestVersion: String = SherpaModelCatalog.LATEST_VERSION,
    val hasUpdate: Boolean = false,
    val modelSizeBytes: Long = 0L,
    val isDownloading: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val activeSourceLabel: String = "",
    val statusText: String = "",
    val errorMessage: String? = null
)

data class GeminiSttCandidate(
    val providerId: String,
    val providerName: String,
    val baseUrl: String,
    val apiKey: String,
    val protocol: ApiProtocol,
    val sttModel: String,
    val hostSummary: String,
    val score: Int,
    val sttFallbackModels: List<String> = emptyList()
)

enum class SttProxyHealthState {
    READY,
    QUOTA_EXHAUSTED,
    UNAVAILABLE
}

data class SttProxySlotStatus(
    val providerId: String,
    val providerName: String,
    val state: SttProxyHealthState,
    val reason: String = "",
    val cooldownUntilMs: Long = 0L
)

class SttQuotaTracker(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val defaultCooldownMs: Long = 30L * 60L * 1000L,
    private val defaultUnavailableCooldownMs: Long = DEFAULT_UNAVAILABLE_COOLDOWN_MS
) {
    private val slots = ConcurrentHashMap<String, SttProxySlotStatus>()

    fun markQuotaExhausted(
        providerId: String,
        providerName: String,
        reason: String,
        cooldownMs: Long = defaultCooldownMs
    ) {
        slots[providerId] = SttProxySlotStatus(
            providerId = providerId,
            providerName = providerName,
            state = SttProxyHealthState.QUOTA_EXHAUSTED,
            reason = reason.take(120),
            cooldownUntilMs = nowMs() + cooldownMs
        )
    }

    fun markUnavailable(
        providerId: String,
        providerName: String,
        reason: String,
        cooldownMs: Long = defaultUnavailableCooldownMs
    ) {
        slots[providerId] = SttProxySlotStatus(
            providerId = providerId,
            providerName = providerName,
            state = SttProxyHealthState.UNAVAILABLE,
            reason = reason.take(120),
            cooldownUntilMs = nowMs() + cooldownMs
        )
    }

    fun markReady(providerId: String, providerName: String) {
        slots[providerId] = SttProxySlotStatus(
            providerId = providerId,
            providerName = providerName,
            state = SttProxyHealthState.READY
        )
    }

    fun isCoolingDown(providerId: String): Boolean {
        val status = slots[providerId] ?: return false
        if (status.state == SttProxyHealthState.READY) return false
        if (nowMs() >= status.cooldownUntilMs) {
            slots.remove(providerId)
            return false
        }
        return true
    }

    fun getSlotStatus(providerId: String): SttProxySlotStatus? {
        isCoolingDown(providerId)
        return slots[providerId]
    }

    fun allActiveCooldowns(): List<SttProxySlotStatus> {
        val t = nowMs()
        return slots.values.filter {
            it.state != SttProxyHealthState.READY && t < it.cooldownUntilMs
        }
    }

    fun resetAll() {
        slots.clear()
    }

    fun resetProvider(providerId: String) {
        slots.remove(providerId)
    }

    companion object {
        const val DEFAULT_UNAVAILABLE_COOLDOWN_MS = 6L * 60L * 60L * 1000L

        fun isQuotaOrRateLimitError(httpCode: Int, rawBody: String): Boolean {
            if (httpCode == 429 || httpCode == 402) return true
            val lower = rawBody.lowercase()
            val hasQuotaSignal = lower.contains("resource_exhausted") ||
                lower.contains("quota") ||
                lower.contains("rate limit") ||
                lower.contains("rate_limit") ||
                lower.contains("too many requests") ||
                lower.contains("exceeded your current quota") ||
                lower.contains("insufficient_quota") ||
                lower.contains("insufficient balance") ||
                lower.contains("credit") && lower.contains("exhausted") ||
                rawBody.contains("额度") ||
                rawBody.contains("配额") ||
                rawBody.contains("限流") ||
                rawBody.contains("余额不足")
            return hasQuotaSignal && (httpCode in listOf(400, 403, 429, 500, 503) || httpCode <= 0)
        }
    }
}

object GeminiSttResolver {
    private val VERSION_REGEX = Regex("""gemini-(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val EXCLUDED_KEYWORDS = listOf(
        "tts", "image", "veo", "imagen", "embedding", "embed", "aqa",
        "lyria", "robotics", "computer-use", "deep-research", "nano-banana",
        "live", "native-audio", "transcribe"
    )
    private val DEFAULT_FALLBACK_MODELS = listOf(
        "gemini-3.8-flash",
        "gemini-3.5-flash",
        "gemini-2.5-flash"
    )

    private fun isEligibleSttModel(modelId: String): Boolean {
        val m = modelId.trim().removePrefix("models/").lowercase()
        if (!m.contains("gemini")) return false
        return EXCLUDED_KEYWORDS.none { m.contains(it) }
    }

    private fun scoreSttModel(modelId: String): Int {
        val m = modelId.trim().removePrefix("models/").lowercase()
        val version = VERSION_REGEX.find(m)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 1.0
        var score = (version * 100).toInt()
        if (m.contains("flash")) score += 80
        if (m.contains("flash-lite") || m.contains("lite")) score -= 5
        if (m.contains("pro")) score += 20
        if (m.contains("preview") || m.contains("exp")) score -= 12
        if (m.contains("latest")) score += 15
        if (m.contains("-2.0-") || m.startsWith("gemini-2.0")) score -= 250
        if (m.contains("-1.5-") || m.startsWith("gemini-1.5")) score -= 300
        return score
    }

    fun pickSttModels(p: ProviderConfig): List<String> {
        val discovered = (listOf(p.defaultModel) + p.availableModels)
            .map { it.trim().removePrefix("models/") }
            .filter { it.isNotBlank() && isEligibleSttModel(it) }
            .distinct()
            .sortedByDescending { scoreSttModel(it) }

        return (discovered + DEFAULT_FALLBACK_MODELS)
            .distinct()
            .take(5)
    }

    fun pickSttModel(p: ProviderConfig): String = pickSttModels(p).first()

    fun rankCandidates(
        providers: List<ProviderConfig>,
        activeProviderId: String? = null,
        preferredProviderId: String? = null,
        quotaTracker: SttQuotaTracker? = null
    ): List<GeminiSttCandidate> {
        val ttsRanked = GeminiTtsResolver.rankGeminiTtsCandidates(providers, activeProviderId)
        val byId = providers.associateBy { it.id }

        val mapped = ttsRanked.mapNotNull { c ->
            val p = byId[c.providerId] ?: return@mapNotNull null
            if (!UrlResolver.isValidHttpUrl(p.baseUrl)) return@mapNotNull null
            val cooling = quotaTracker?.isCoolingDown(p.id) == true
            val boost = if (!preferredProviderId.isNullOrBlank() && p.id == preferredProviderId) 120 else 0
            val penalty = if (cooling) -1000 else 0
            val models = pickSttModels(p)
            GeminiSttCandidate(
                providerId = p.id,
                providerName = p.name,
                baseUrl = p.baseUrl.trim(),
                apiKey = p.apiKey.trim(),
                protocol = p.protocol,
                sttModel = models.first(),
                hostSummary = c.hostSummary,
                score = c.score + boost + penalty,
                sttFallbackModels = models.drop(1)
            )
        }
        return mapped.sortedByDescending { it.score }
    }
}

object SttAudioUtils {
    fun pcm16ToFloatArray(pcmShorts: ShortArray, count: Int = pcmShorts.size): FloatArray {
        val n = count.coerceIn(0, pcmShorts.size)
        val out = FloatArray(n)
        for (i in 0 until n) {
            out[i] = pcmShorts[i] / 32768.0f
        }
        return out
    }

    fun pcm16ToWav(pcmShorts: ShortArray, count: Int = pcmShorts.size, sampleRate: Int = 16000): ByteArray {
        val n = count.coerceIn(0, pcmShorts.size)
        val pcmBytes = ByteArray(n * 2)
        for (i in 0 until n) {
            val s = pcmShorts[i].toInt()
            pcmBytes[i * 2] = (s and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return TtsAudioUtils.pcmToWavBytes(pcmBytes, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
    }

    fun combineChunks(chunks: List<ShortArray>): ShortArray {
        val total = chunks.sumOf { it.size }
        val out = ShortArray(total)
        var offset = 0
        for (c in chunks) {
            c.copyInto(out, destinationOffset = offset)
            offset += c.size
        }
        return out
    }

    fun computeRmsDb(pcmShorts: ShortArray, length: Int = pcmShorts.size): Float {
        if (length <= 0) return 0f
        var sumSq = 0.0
        val n = length.coerceAtMost(pcmShorts.size)
        for (i in 0 until n) {
            val v = pcmShorts[i].toDouble()
            sumSq += v * v
        }
        val rms = kotlin.math.sqrt(sumSq / n)
        if (rms < 1.0) return 0f
        // Map typical speech RMS (50..12000) into 0f..14f range friendly for UI pulse
        val db = 20.0 * kotlin.math.log10(rms / 32768.0) // roughly -65..0
        return ((db + 55.0) / 4.0).toFloat().coerceIn(0f, 14f)
    }

    fun trimSilence(samples: ShortArray, threshold: Int = 350, padSamples: Int = 2400): ShortArray {
        if (samples.isEmpty()) return samples
        var first = -1
        var last = -1
        for (i in samples.indices) {
            if (kotlin.math.abs(samples[i].toInt()) >= threshold) {
                if (first == -1) first = i
                last = i
            }
        }
        if (first == -1 || last < first) return samples
        val start = (first - padSamples).coerceAtLeast(0)
        val end = (last + padSamples).coerceAtMost(samples.lastIndex)
        return samples.copyOfRange(start, end + 1)
    }

    fun parseGeminiTranscript(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return ""
        val parts = root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            val t = p.optString("text")
            if (t.isNotBlank()) sb.append(t)
        }
        return cleanTranscript(sb.toString())
    }

    fun parseOpenAiTranscript(rawBody: String): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                val directText = obj.optString("text")
                if (directText.isNotBlank()) return cleanTranscript(directText)

                val chatContent = obj.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                if (!chatContent.isNullOrBlank()) return cleanTranscript(chatContent)
            }
            return ""
        }
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull()
            val text = arr?.optJSONObject(0)?.optString("text")
            if (!text.isNullOrBlank()) return cleanTranscript(text)
            return ""
        }
        return cleanTranscript(trimmed)
    }

    fun cleanTranscript(raw: String): String {
        var s = raw.trim()
        // Strip accidental quotes or SenseVoice / whisper tags if any remain
        s = s.replace(Regex("""<\|[^|>]+\|>"""), " ")
        s = s.replace(Regex("""\s+"""), " ").trim()
        if ((s.startsWith("“") && s.endsWith("”")) || (s.startsWith("\"") && s.endsWith("\""))) {
            if (s.length >= 2) s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    fun buildOpenAiTranscriptionsUrl(baseUrl: String): String {
        val root = TtsAudioUtils.extractProxyRoot(baseUrl)
        return "$root/v1/audio/transcriptions"
    }

    fun buildOpenAiChatUrl(baseUrl: String): String = UrlResolver.openAiChatUrl(baseUrl)

    fun buildGeminiGenerateUrl(baseUrl: String, model: String): String {
        val root = TtsAudioUtils.extractProxyRoot(baseUrl)
        val cleanModel = model.trim().removePrefix("models/").ifBlank { "gemini-3.8-flash" }
        return "$root/v1beta/models/$cleanModel:generateContent"
    }
}
