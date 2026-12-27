package com.example.speech

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SttRuntimeStatus(
    val activeEngineLabel: String = "",
    val lastResultSource: String = "",
    val lastDiagnostic: String = ""
)

sealed class SttTranscribeResult {
    data class Success(
        val text: String,
        val sourceLabel: String,
        val notice: String? = null
    ) : SttTranscribeResult()

    data class Failure(
        val message: String,
        val suggestDownloadSherpa: Boolean = false,
        val suggestSystemFallback: Boolean = false
    ) : SttTranscribeResult()
}

/**
 * Local-only speech-to-text coordinator:
 * 1. Sherpa-ONNX (SenseVoice offline model) - preferred, fastest, unlimited & free
 * 2. Android System SpeechRecognizer fallback (used by VoiceInputController when selected or pack missing)
 */
class SttEngineCoordinator(
    context: Context,
    val sherpaManager: SherpaOnnxManager = SherpaOnnxManager(context)
) {
    private val _status = MutableStateFlow(SttRuntimeStatus())
    val status: StateFlow<SttRuntimeStatus> = _status.asStateFlow()

    fun recordSystemSpeechSuccess() {
        _status.update {
            it.copy(
                activeEngineLabel = "本机系统语音",
                lastResultSource = "本机系统语音",
                lastDiagnostic = ""
            )
        }
    }

    suspend fun transcribeAudio(
        pcmShorts: ShortArray,
        mode: SttMode,
        languageMode: VoiceLanguageMode,
        onStatus: ((String) -> Unit)? = null
    ): SttTranscribeResult {
        val trimmed = SttAudioUtils.trimSilence(pcmShorts)
        if (trimmed.size < 2400) { // < 0.15s
            return SttTranscribeResult.Failure("说话时间太短，未捕获到有效语音")
        }

        val floatSamples = SttAudioUtils.pcm16ToFloatArray(trimmed)
        return when (mode) {
            SttMode.SHERPA_LOCAL -> {
                onStatus?.invoke("正在通过本地开源 Sherpa-ONNX 极速识别...")
                transcribeWithSherpa(floatSamples, languageMode)
            }
            SttMode.SYSTEM_NATIVE -> {
                if (sherpaManager.isModelReady()) {
                    onStatus?.invoke("正在使用本地 Sherpa-ONNX 识别...")
                    transcribeWithSherpa(floatSamples, languageMode)
                } else {
                    SttTranscribeResult.Failure(
                        message = "当前为「本机系统语音」模式，请在语音栏点「系统语音」或下载 Sherpa-ONNX 离线包",
                        suggestDownloadSherpa = true,
                        suggestSystemFallback = true
                    )
                }
            }
        }
    }

    private suspend fun transcribeWithSherpa(
        samples: FloatArray,
        languageMode: VoiceLanguageMode
    ): SttTranscribeResult {
        if (!sherpaManager.isModelReady()) {
            return SttTranscribeResult.Failure(
                message = "本地开源 Sherpa-ONNX 离线包尚未下载，可先用「本机系统语音」或前往「偏好设置」一键下载",
                suggestDownloadSherpa = true,
                suggestSystemFallback = true
            )
        }
        val res = sherpaManager.transcribe(samples, sampleRate = 16000, languageMode = languageMode)
        return res.fold(
            onSuccess = { text ->
                if (text.isBlank()) {
                    SttTranscribeResult.Failure("未识别到清晰人声，请靠近麦克风重试")
                } else {
                    _status.update {
                        it.copy(
                            activeEngineLabel = "本地 Sherpa-ONNX",
                            lastResultSource = "本地开源 Sherpa-ONNX (SenseVoice)",
                            lastDiagnostic = ""
                        )
                    }
                    SttTranscribeResult.Success(
                        text = text,
                        sourceLabel = "本地开源 Sherpa-ONNX"
                    )
                }
            },
            onFailure = { e ->
                val err = e.message ?: "离线模型推理失败"
                _status.update { it.copy(lastDiagnostic = err) }
                SttTranscribeResult.Failure(
                    message = "本地 Sherpa-ONNX 识别失败：$err",
                    suggestSystemFallback = true
                )
            }
        )
    }
}
