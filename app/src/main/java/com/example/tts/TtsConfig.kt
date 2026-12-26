package com.example.tts

import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class TtsEngineType(val displayName: String, val subtitle: String) {
    GEMINI_TTS("Gemini 真人语音", "超拟真情感语气 · 直接复用已配置 Gemini Key"),
    OPENAI_COMPATIBLE("开源神经语音", "支持 CosyVoice2、Kokoro、Fish Speech、ChatTTS、OpenAI"),
    ANDROID_ENHANCED("本机系统语音", "免费离线 · 音质取决于手机已安装的语音包")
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

    fun buildGeminiTtsEndpoint(baseUrl: String, model: String): String {
        val trimmed = baseUrl.trim().trimEnd('/').ifBlank {
            "https://generativelanguage.googleapis.com"
        }
        val cleanModel = model.trim().removePrefix("models/").ifBlank { GeminiTtsVoices.DEFAULT_MODEL }
        return when {
            trimmed.contains("/v1beta", ignoreCase = true) -> {
                val root = trimmed.substringBefore("/v1beta")
                "$root/v1beta/models/$cleanModel:generateContent"
            }
            trimmed.contains("/v1", ignoreCase = true) -> {
                val root = trimmed.substringBefore("/v1")
                "$root/v1beta/models/$cleanModel:generateContent"
            }
            else -> "$trimmed/v1beta/models/$cleanModel:generateContent"
        }
    }

    fun extractFirstAudioPart(candidatesJson: JSONArray?): Pair<String, String>? {
        if (candidatesJson == null || candidatesJson.length() == 0) return null
        val parts = candidatesJson.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
            val data = inline.optString("data")
            if (data.isNotBlank()) {
                return data to inline.optString("mimeType", "audio/L16;rate=24000")
            }
        }
        return null
    }
}
