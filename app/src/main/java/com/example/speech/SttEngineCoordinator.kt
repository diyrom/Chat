package com.example.speech

import android.content.Context
import com.example.data.model.ProviderConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SttRuntimeStatus(
    val activeEngineLabel: String = "",
    val lastResultSource: String = "",
    val lastDiagnostic: String = "",
    val coolingProvidersCount: Int = 0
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

class SttEngineCoordinator(
    context: Context,
    val sherpaManager: SherpaOnnxManager = SherpaOnnxManager(context)
) {
    val quotaTracker = SttQuotaTracker()

    private val _status = MutableStateFlow(SttRuntimeStatus())
    val status: StateFlow<SttRuntimeStatus> = _status.asStateFlow()

    fun refreshQuotaSummary() {
        _status.update {
            it.copy(coolingProvidersCount = quotaTracker.allActiveCooldowns().size)
        }
    }

    fun resetQuotas() {
        quotaTracker.resetAll()
        _status.update {
            it.copy(
                coolingProvidersCount = 0,
                lastDiagnostic = ""
            )
        }
    }

    suspend fun transcribeAudio(
        pcmShorts: ShortArray,
        mode: SttMode,
        languageMode: VoiceLanguageMode,
        providers: List<ProviderConfig>,
        activeProviderId: String?,
        preferredSttProviderId: String?,
        onStatus: ((String) -> Unit)? = null
    ): SttTranscribeResult {
        val trimmed = SttAudioUtils.trimSilence(pcmShorts)
        if (trimmed.size < 2400) { // < 0.15s
            return SttTranscribeResult.Failure("说话时间太短，未捕获到有效语音")
        }

        val candidates = GeminiSttResolver.rankCandidates(
            providers = providers,
            activeProviderId = activeProviderId,
            preferredProviderId = preferredSttProviderId,
            quotaTracker = quotaTracker
        )
        val wavBytes = SttAudioUtils.pcm16ToWav(trimmed, sampleRate = 16000)
        val floatSamples = SttAudioUtils.pcm16ToFloatArray(trimmed)

        return when (mode) {
            SttMode.SHERPA_LOCAL -> {
                onStatus?.invoke("正在通过本地开源 Sherpa-ONNX 离线识别...")
                transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = null)
            }

            SttMode.GEMINI_PROXY_ONLY -> {
                if (candidates.isEmpty()) {
                    return SttTranscribeResult.Failure("接口管理中暂无可用的 Gemini 代理节点")
                }
                onStatus?.invoke("正在连接 Gemini 代理「${candidates.first().providerName}」识别...")
                when (val cloud = CloudSttClient.transcribeAcrossCandidates(wavBytes, candidates, languageMode, quotaTracker)) {
                    is CloudSttOutcome.Success -> {
                        recordSuccess("Gemini 代理 · ${cloud.candidate.providerName}", "")
                        SttTranscribeResult.Success(
                            text = cloud.text,
                            sourceLabel = "${cloud.candidate.providerName} (${cloud.protocolLabel})",
                            notice = cloud.failoverNotice
                        )
                    }
                    is CloudSttOutcome.AllFailed -> {
                        recordFailure(cloud.diagnostic)
                        SttTranscribeResult.Failure(
                            message = if (cloud.allQuotaExhausted) {
                                "所有 Gemini 代理免费额度均已用完，可手动切至「本地 Sherpa-ONNX」或「智能接力」"
                            } else {
                                "Gemini 代理语音识别失败：${cloud.diagnostic}"
                            },
                            suggestDownloadSherpa = !sherpaManager.isModelReady()
                        )
                    }
                }
            }

            SttMode.AUTO_CASCADE,
            SttMode.SYSTEM_NATIVE -> {
                if (candidates.isNotEmpty()) {
                    onStatus?.invoke("正在通过 Gemini 代理「${candidates.first().providerName}」识别...")
                    when (val cloud = CloudSttClient.transcribeAcrossCandidates(wavBytes, candidates, languageMode, quotaTracker)) {
                        is CloudSttOutcome.Success -> {
                            recordSuccess("Gemini 代理 · ${cloud.candidate.providerName}", "")
                            return SttTranscribeResult.Success(
                                text = cloud.text,
                                sourceLabel = "${cloud.candidate.providerName} (${cloud.protocolLabel})",
                                notice = cloud.failoverNotice
                            )
                        }
                        is CloudSttOutcome.AllFailed -> {
                            recordFailure(cloud.diagnostic)
                            val switchNotice = if (cloud.allQuotaExhausted) {
                                "所有 Gemini 代理免费额度已用完，已自动切换至本地开源 Sherpa-ONNX"
                            } else {
                                "云端代理暂不可用，已自动切换至本地开源 Sherpa-ONNX"
                            }
                            if (sherpaManager.isModelReady()) {
                                onStatus?.invoke("云端代理已切换为本地开源 Sherpa-ONNX...")
                                return transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = switchNotice)
                            }
                            return SttTranscribeResult.Failure(
                                message = if (cloud.allQuotaExhausted) {
                                    "Gemini 代理免费额度已用完，且本地 Sherpa-ONNX 离线包尚未下载（可点下方下载离线包或使用系统语音）"
                                } else {
                                    "Gemini 代理不可用（${cloud.diagnostic}），且本地 Sherpa-ONNX 离线包尚未下载"
                                },
                                suggestDownloadSherpa = true,
                                suggestSystemFallback = true
                            )
                        }
                    }
                } else {
                    if (sherpaManager.isModelReady()) {
                        onStatus?.invoke("正在使用本地开源 Sherpa-ONNX 离线识别...")
                        transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = null)
                    } else {
                        SttTranscribeResult.Failure(
                            message = "暂未配置 Gemini 代理，且本地 Sherpa-ONNX 离线包尚未下载",
                            suggestDownloadSherpa = true,
                            suggestSystemFallback = true
                        )
                    }
                }
            }
        }
    }

    private suspend fun transcribeWithSherpa(
        samples: FloatArray,
        languageMode: VoiceLanguageMode,
        fallbackNotice: String?
    ): SttTranscribeResult {
        if (!sherpaManager.isModelReady()) {
            return SttTranscribeResult.Failure(
                message = "本地开源 Sherpa-ONNX 离线包尚未下载，请前往「偏好设置 → 语音识别」一键下载",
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
                    recordSuccess("本地 Sherpa-ONNX (SenseVoice)", _status.value.lastDiagnostic)
                    SttTranscribeResult.Success(
                        text = text,
                        sourceLabel = "本地开源 Sherpa-ONNX",
                        notice = fallbackNotice
                    )
                }
            },
            onFailure = { e ->
                val err = e.message ?: "离线模型推理失败"
                recordFailure(err)
                SttTranscribeResult.Failure("本地 Sherpa-ONNX 识别失败：$err", suggestSystemFallback = true)
            }
        )
    }

    private fun recordSuccess(source: String, diagnostic: String) {
        _status.update {
            it.copy(
                lastResultSource = source,
                lastDiagnostic = diagnostic,
                coolingProvidersCount = quotaTracker.allActiveCooldowns().size
            )
        }
    }

    private fun recordFailure(diagnostic: String) {
        _status.update {
            it.copy(
                lastDiagnostic = diagnostic,
                coolingProvidersCount = quotaTracker.allActiveCooldowns().size
            )
        }
    }
}
