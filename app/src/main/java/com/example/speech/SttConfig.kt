package com.example.speech

import com.example.tts.TtsAudioUtils

enum class SttMode(val label: String, val shortLabel: String, val description: String) {
    SHERPA_LOCAL(
        label = "本地 Sherpa-ONNX",
        shortLabel = "本地离线",
        description = "100% 离线运行 SenseVoice 多语种开源模型，响应最快、永久免费无次数限制"
    ),
    SYSTEM_NATIVE(
        label = "本机系统语音",
        shortLabel = "系统语音",
        description = "调用手机自带系统语音识别服务（如讯飞、系统内置语音包）"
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
        val db = 20.0 * kotlin.math.log10(rms / 32768.0)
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

    fun cleanTranscript(raw: String): String {
        var s = raw.trim()
        s = s.replace(Regex("""<\|[^|>]+\|>"""), " ")
        s = s.replace(Regex("""\s+"""), " ").trim()
        if ((s.startsWith("“") && s.endsWith("”")) || (s.startsWith("\"") && s.endsWith("\""))) {
            if (s.length >= 2) s = s.substring(1, s.length - 1).trim()
        }
        return runCatching {
            SpeechTechNormalizer.normalize(ChineseNumberItn.normalize(s))
        }.getOrDefault(s)
    }
}
