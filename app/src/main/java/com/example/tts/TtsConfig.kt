package com.example.tts

import com.example.data.model.ApiProtocol
import com.example.data.model.ProviderConfig
import com.example.data.remote.UrlResolver
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class TtsEngineType(val displayName: String, val subtitle: String) {
    GEMINI_TTS("Gemini 真人语音", "自动跟随接口管理的 Gemini / 中转代理 · 失败时优先回退离线神经语音"),
    SHERPA_LOCAL_TTS("离线神经语音 (Kokoro)", "100% 离线开源 · 自然中文人声 · 永久免费无网络限制"),
    OPENAI_COMPATIBLE("云端开源语音", "支持 CosyVoice2、Kokoro-FastAPI、Fish Speech、OpenAI"),
    ANDROID_ENHANCED("本机系统语音", "免下载离线 · 音质取决于手机自带语音包")
}

enum class TtsToneStyle(
    val id: String,
    val label: String,
    val geminiInstruction: String,
    val openaiInstruction: String
) {
    NATURAL(
        id = "NATURAL",
        label = "自然聊天",
        geminiInstruction = "请用温暖、自然、像真人朋友日常聊天一样的语气和呼吸停顿来朗读下面这段话，不要念出任何标点或指令：",
        openaiInstruction = "用温暖、自然、像朋友日常聊天一样的语气朗读，带自然的呼吸停顿，不要有机械播音腔。"
    ),
    WARM(
        id = "WARM",
        label = "温柔舒缓",
        geminiInstruction = "请用柔和、亲切、略带笑意且舒缓的语气轻声朗读下面这段话，不要念出任何标点或指令：",
        openaiInstruction = "用柔和亲切、舒缓治愈、带微笑感的语气朗读，节奏从容。"
    ),
    NEWS(
        id = "NEWS",
        label = "清晰专业",
        geminiInstruction = "请用清晰、稳重、专业但亲切不僵硬的语气朗读下面这段话，吐字清楚流畅，不要念出任何标点或指令：",
        openaiInstruction = "用清晰稳重、专业但自然流畅的语气朗读，避免僵硬生硬。"
    ),
    LIVELY(
        id = "LIVELY",
        label = "活泼生动",
        geminiInstruction = "请用轻松活泼、富有感情起伏和表现力的语气朗读下面这段话，不要念出任何标点或指令：",
        openaiInstruction = "用轻松活泼、富有情绪起伏和表现力的真人语气朗读。"
    );

    companion object {
        fun fromId(id: String): TtsToneStyle =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NATURAL
    }
}

data class NamedVoice(
    val id: String,
    val label: String
)

object GeminiTtsVoices {
    const val DEFAULT_MODEL = "gemini-2.5-flash-preview-tts"
    val ALL = listOf(
        NamedVoice("Aoede", "Aoede · 温柔自然女声"),
        NamedVoice("Kore", "Kore · 知性清晰女声"),
        NamedVoice("Zephyr", "Zephyr · 轻快活泼女声"),
        NamedVoice("Leda", "Leda · 年轻亲切女声"),
        NamedVoice("Puck", "Puck · 阳光活力男声"),
        NamedVoice("Charon", "Charon · 沉稳男声"),
        NamedVoice("Fenrir", "Fenrir · 低沉磁性男声"),
        NamedVoice("Orus", "Orus · 成熟稳重男声")
    )
}

data class TtsPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val model: String,
    val voice: String,
    val hint: String,
    val voiceOptions: List<NamedVoice> = emptyList()
)

object TtsPresets {
    val ALL = listOf(
        TtsPreset(
            id = "siliconflow_cosyvoice",
            name = "硅基流动 CosyVoice2",
            baseUrl = "https://api.siliconflow.cn/v1",
            model = "FunAudioLLM/CosyVoice2-0.5B",
            voice = "FunAudioLLM/CosyVoice2-0.5B:anna",
            hint = "开源拟真中文人声，语气自然（注册硅基流动可获免费额度）",
            voiceOptions = listOf(
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:anna", "Anna · 温柔女声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:claire", "Claire · 知性女声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:bella", "Bella · 活泼女声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:diana", "Diana · 欢快女声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:alex", "Alex · 沉稳男声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:charles", "Charles · 磁性男声"),
                NamedVoice("FunAudioLLM/CosyVoice2-0.5B:benjamin", "Benjamin · 低沉男声")
            )
        ),
        TtsPreset(
            id = "kokoro_local",
            name = "Kokoro-FastAPI (开源)",
            baseUrl = "http://192.168.1.100:8880/v1",
            model = "kokoro",
            voice = "zf_xiaobei",
            hint = "Apache 2.0 免费开源，中英文极自然（需自建 Docker/电脑端）",
            voiceOptions = listOf(
                NamedVoice("zf_xiaobei", "晓北 · 自然女声"),
                NamedVoice("zf_xiaoni", "晓妮 · 温柔女声"),
                NamedVoice("zf_xiaoxiao", "晓晓 · 亲切女声"),
                NamedVoice("zf_xiaoyi", "晓伊 · 清脆女声"),
                NamedVoice("zm_yunjian", "云健 · 沉稳男声"),
                NamedVoice("zm_yunxi", "云希 · 阳光男声"),
                NamedVoice("zm_yunyang", "云扬 · 播音男声")
            )
        ),
        TtsPreset(
            id = "fish_speech_local",
            name = "Fish Speech / ChatTTS",
            baseUrl = "http://192.168.1.100:8080/v1",
            model = "fish-speech-1.5",
            voice = "default",
            hint = "超拟真开源克隆/对话语音，填局域网自建地址即可使用（可留空 Key）"
        ),
        TtsPreset(
            id = "openai_tts",
            name = "OpenAI gpt-4o-mini-tts",
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini-tts",
            voice = "coral",
            hint = "支持情感语气指令，自然度极高（使用 OpenAI Key）",
            voiceOptions = listOf(
                NamedVoice("coral", "Coral · 温暖自然"),
                NamedVoice("nova", "Nova · 亲切活力"),
                NamedVoice("sage", "Sage · 温柔知性"),
                NamedVoice("shimmer", "Shimmer · 柔和舒缓"),
                NamedVoice("ash", "Ash · 沉稳自然"),
                NamedVoice("onyx", "Onyx · 低沉磁性")
            )
        )
    )

    fun findMatchingPreset(baseUrl: String, model: String): TtsPreset? {
        val m = model.lowercase()
        val u = baseUrl.lowercase()
        return ALL.firstOrNull { preset ->
            (preset.model.isNotBlank() && m.contains(preset.model.lowercase().substringBefore("-"))) ||
                (preset.id == "siliconflow_cosyvoice" && u.contains("siliconflow")) ||
                (preset.id == "kokoro_local" && (u.contains(":8880") || m.contains("kokoro"))) ||
                (preset.id == "openai_tts" && u.contains("openai.com"))
        }
    }
}

object TtsAudioUtils {
    /**
     * Extracts sample rate from mimeType like "audio/L16;codec=pcm;rate=24000".
     */
    fun parseSampleRateFromMime(mimeType: String?, defaultRate: Int = 24000): Int {
        if (mimeType.isNullOrBlank()) return defaultRate
        val match = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE).find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 8000..96000 } ?: defaultRate
    }

    /**
     * Wraps raw little-endian PCM bytes in a standard 44-byte RIFF/WAVE header so Android
     * MediaPlayer plays Gemini Native TTS audio without needing any external decoder library.
     */
    fun pcmToWavBytes(
        pcmData: ByteArray,
        sampleRate: Int = 24000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM subchunk size
        header.putShort(1.toShort()) // AudioFormat = 1 (PCM)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)

        val out = ByteArray(44 + dataSize)
        System.arraycopy(header.array(), 0, out, 0, 44)
        System.arraycopy(pcmData, 0, out, 44, dataSize)
        return out
    }

    fun extractProxyRoot(baseUrl: String): String {
        var clean = baseUrl.trim().trimEnd('/')
        if (clean.isEmpty()) return "https://generativelanguage.googleapis.com"
        val lower = clean.lowercase()
        clean = when {
            lower.endsWith("/chat/completions") -> clean.dropLast("/chat/completions".length).trimEnd('/')
            lower.endsWith("/audio/speech") -> clean.dropLast("/audio/speech".length).trimEnd('/')
            lower.endsWith("/models") -> clean.dropLast("/models".length).trimEnd('/')
            else -> clean
        }
        if (clean.lowercase().endsWith("/openai")) {
            clean = clean.dropLast("/openai".length).trimEnd('/')
        }
        val after = clean.lowercase()
        clean = when {
            after.endsWith("/v1beta") -> clean.dropLast("/v1beta".length).trimEnd('/')
            after.endsWith("/v1") -> clean.dropLast("/v1".length).trimEnd('/')
            after.endsWith("/v4") -> clean.dropLast("/v4".length).trimEnd('/')
            after.endsWith("/v2") -> clean.dropLast("/v2".length).trimEnd('/')
            else -> clean
        }
        return clean.ifEmpty { "https://generativelanguage.googleapis.com" }
    }

    fun buildGeminiTtsEndpoint(baseUrl: String, model: String): String {
        val root = extractProxyRoot(baseUrl)
        val cleanModel = model.trim().removePrefix("models/").ifBlank { GeminiTtsVoices.DEFAULT_MODEL }
        return "$root/v1beta/models/$cleanModel:generateContent"
    }

    fun buildOpenAiSpeechEndpoint(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return when {
            clean.endsWith("/audio/speech", true) -> clean
            clean.endsWith("/chat/completions", true) ->
                clean.dropLast("/chat/completions".length).trimEnd('/') + "/audio/speech"
            clean.endsWith("/v1", true) -> "$clean/audio/speech"
            else -> "${extractProxyRoot(clean)}/v1/audio/speech"
        }
    }

    fun extractFirstAudioPart(candidatesJson: JSONArray?): Pair<String, String>? {
        if (candidatesJson == null || candidatesJson.length() == 0) return null
        val parts = candidatesJson.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                ?: parts.optJSONObject(i)?.optJSONObject("inline_data")
                ?: continue
            val data = inline.optString("data")
            if (data.isNotBlank()) {
                val mime = inline.optString("mimeType")
                    .ifBlank { inline.optString("mime_type", "audio/L16;rate=24000") }
                return data to mime
            }
        }
        return null
    }

    /**
     * Extracts base64-encoded audio returned via OpenAI-compatible audio chat completions
     * (`choices[0].message.audio.data`) when a reverse proxy translates Gemini audio responses.
     */
    fun extractOpenAiChatAudio(json: JSONObject): Pair<String, String>? {
        val msg = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: return null
        val audioObj = msg.optJSONObject("audio")
        if (audioObj != null) {
            val data = audioObj.optString("data")
            if (data.isNotBlank()) {
                val fmt = audioObj.optString("format", "wav").lowercase()
                val mime = when (fmt) {
                    "mp3" -> "audio/mpeg"
                    "pcm", "pcm16", "l16" -> "audio/L16;rate=24000"
                    else -> "audio/wav"
                }
                return data to mime
            }
        }
        val contentArr = msg.optJSONArray("content")
        if (contentArr != null) {
            for (i in 0 until contentArr.length()) {
                val item = contentArr.optJSONObject(i) ?: continue
                val inputAudio = item.optJSONObject("input_audio")
                    ?: item.optJSONObject("audio")
                    ?: item.optJSONObject("inlineData")
                    ?: item.optJSONObject("inline_data")
                val data = inputAudio?.optString("data").orEmpty()
                if (data.isNotBlank()) {
                    val fmt = inputAudio?.optString("format").orEmpty()
                        .ifBlank { inputAudio?.optString("mimeType").orEmpty() }
                        .ifBlank { inputAudio?.optString("mime_type").orEmpty() }
                        .lowercase()
                    val mime = when {
                        fmt.contains("mp3") || fmt.contains("mpeg") -> "audio/mpeg"
                        fmt.contains("pcm") || fmt.contains("l16") -> "audio/L16;rate=24000"
                        else -> "audio/wav"
                    }
                    return data to mime
                }
            }
        }
        return null
    }

    /**
     * Checks container magic bytes (RIFF/WAV, ID3/MPEG MP3, OggS, fLaC) so MediaPlayer never
     * fails on raw PCM labeled as audio/wav or double-wraps an existing WAV header.
     * Returns (playableBytes, fileExtension).
     */
    fun normalizeAudioBytes(rawBytes: ByteArray, mimeHint: String = ""): Pair<ByteArray, String> {
        val hasRiffWav = rawBytes.size >= 12 &&
            rawBytes[0] == 'R'.code.toByte() &&
            rawBytes[1] == 'I'.code.toByte() &&
            rawBytes[2] == 'F'.code.toByte() &&
            rawBytes[3] == 'F'.code.toByte() &&
            rawBytes[8] == 'W'.code.toByte() &&
            rawBytes[9] == 'A'.code.toByte() &&
            rawBytes[10] == 'V'.code.toByte() &&
            rawBytes[11] == 'E'.code.toByte()
        if (hasRiffWav) return rawBytes to "wav"

        val hasId3Mp3 = rawBytes.size >= 3 &&
            rawBytes[0] == 'I'.code.toByte() &&
            rawBytes[1] == 'D'.code.toByte() &&
            rawBytes[2] == '3'.code.toByte()
        val hasMp3Sync = rawBytes.size >= 2 &&
            (rawBytes[0].toInt() and 0xFF) == 0xFF &&
            (rawBytes[1].toInt() and 0xE0) == 0xE0
        if (hasId3Mp3 || hasMp3Sync || mimeHint.contains("mp3", true) || mimeHint.contains("mpeg", true)) {
            return rawBytes to "mp3"
        }

        val hasOgg = rawBytes.size >= 4 &&
            rawBytes[0] == 'O'.code.toByte() &&
            rawBytes[1] == 'g'.code.toByte() &&
            rawBytes[2] == 'g'.code.toByte() &&
            rawBytes[3] == 'S'.code.toByte()
        if (hasOgg) return rawBytes to "ogg"

        val sampleRate = parseSampleRateFromMime(mimeHint, 24000)
        return pcmToWavBytes(rawBytes, sampleRate = sampleRate) to "wav"
    }

    fun extractErrorMessage(rawBody: String, maxChars: Int = 160): String {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching {
            val obj = when {
                trimmed.startsWith("[") -> JSONArray(trimmed).optJSONObject(0)
                trimmed.startsWith("{") -> JSONObject(trimmed)
                else -> null
            }
            obj?.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { obj?.optString("message").orEmpty() }
                .ifBlank { obj?.optString("detail").orEmpty() }
        }.getOrDefault("")
        val clean = parsed.ifBlank { trimmed.replace(Regex("<[^>]+>"), " ") }
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxChars)
        return if (clean.isNotBlank()) "($clean)" else ""
    }
}

data class GeminiTtsCandidate(
    val providerId: String,
    val providerName: String,
    val baseUrl: String,
    val apiKey: String,
    val protocol: ApiProtocol,
    val availableModels: List<String>,
    val defaultModel: String,
    val score: Int,
    val hostSummary: String
)

object GeminiTtsResolver {
    private val OFFICIAL_CLOUD_HOSTS = setOf(
        "generativelanguage.googleapis.com",
        "api.openai.com",
        "api.anthropic.com",
        "api.deepseek.com",
        "api.siliconflow.cn",
        "dashscope.aliyuncs.com",
        "api.moonshot.cn",
        "open.bigmodel.cn",
        "api.groq.com"
    )

    fun extractHost(baseUrl: String): String = runCatching {
        URI(baseUrl.trim()).host?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: baseUrl.trim().removePrefix("https://").removePrefix("http://").substringBefore("/")

    fun isOfficialCloudHost(baseUrl: String): Boolean {
        val host = extractHost(baseUrl).lowercase()
        return OFFICIAL_CLOUD_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun isGeminiCapableProvider(p: ProviderConfig): Boolean {
        if (!UrlResolver.isValidHttpUrl(p.baseUrl)) return false
        return p.protocol == ApiProtocol.GEMINI_NATIVE ||
            p.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true) ||
            p.baseUrl.contains("gemini", ignoreCase = true) ||
            p.name.contains("gemini", ignoreCase = true) ||
            p.defaultModel.contains("gemini", ignoreCase = true) ||
            p.availableModels.any { it.contains("gemini", ignoreCase = true) }
    }

    /**
     * Dynamically resolves Gemini-capable providers and OpenAI-compatible reverse proxies
     * from「接口管理」, supporting server-managed remote Keys (arbitrary/blank local Key)
     * and zero hardcoded URLs so any proxy change applies immediately.
     */
    fun rankGeminiTtsCandidates(
        providers: List<ProviderConfig>,
        activeProviderId: String? = null
    ): List<GeminiTtsCandidate> {
        val candidates = mutableListOf<GeminiTtsCandidate>()

        for (p in providers) {
            if (!UrlResolver.isValidHttpUrl(p.baseUrl)) continue
            val isOfficial = isOfficialCloudHost(p.baseUrl)
            // Unconfigured official templates without a key cannot work; custom relays hold keys remotely
            if (isOfficial && p.apiKey.isBlank()) continue

            val hasGeminiModels = p.defaultModel.contains("gemini", ignoreCase = true) ||
                p.availableModels.any { it.contains("gemini", ignoreCase = true) }
            val isGemini = isGeminiCapableProvider(p)
            val isCustomProxy = !isOfficial && p.protocol == ApiProtocol.OPENAI_COMPATIBLE

            if (!isGemini && !isCustomProxy) continue

            var score = 0
            if (hasGeminiModels) score += 50
            if (p.protocol == ApiProtocol.GEMINI_NATIVE) score += 35
            if (p.name.contains("gemini", ignoreCase = true) || p.baseUrl.contains("gemini", ignoreCase = true)) {
                score += 20
            }
            if (isCustomProxy && !isGemini) score += 5 // fallback relay not yet fetched models
            if (p.id == activeProviderId) score += 25
            if (p.isActive) score += 10
            if (p.apiKey.isNotBlank()) score += 10

            candidates.add(
                GeminiTtsCandidate(
                    providerId = p.id,
                    providerName = p.name,
                    baseUrl = p.baseUrl.trim(),
                    apiKey = p.apiKey.trim(),
                    protocol = p.protocol,
                    availableModels = p.availableModels,
                    defaultModel = p.defaultModel.trim(),
                    score = score,
                    hostSummary = extractHost(p.baseUrl)
                )
            )
        }

        return candidates.sortedByDescending { it.score }
    }
}
