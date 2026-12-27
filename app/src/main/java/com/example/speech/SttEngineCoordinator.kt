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
    val coolingProvidersCount: Int = 0,
    val isPinnedLocal: Boolean = false,
    val pinnedReason: String = "",
    val pinnedEngineType: String = "" // "sherpa" | "system" | ""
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

    @Volatile
    private var pinnedEngineType: String? = null // "sherpa" | "system"

    fun refreshQuotaSummary() {
        _status.update {
            it.copy(coolingProvidersCount = quotaTracker.allActiveCooldowns().size)
        }
    }

    fun shouldBypassCloudToSystem(mode: SttMode): Boolean {
        return mode == SttMode.AUTO_CASCADE &&
            pinnedEngineType == "system" &&
            !sherpaManager.isModelReady()
    }

    fun pinLocalSystemFallback(reason: String) {
        pinnedEngineType = "system"
        _status.update {
            it.copy(
                lastResultSource = "本机系统语音（已锁定直连）",
                isPinnedLocal = true,
                pinnedReason = reason,
                pinnedEngineType = "system",
                coolingProvidersCount = quotaTracker.allActiveCooldowns().size
            )
        }
    }

    fun clearPinnedLocal() {
        pinnedEngineType = null
        _status.update {
            it.copy(
                isPinnedLocal = false,
                pinnedReason = "",
                pinnedEngineType = ""
            )
        }
    }

    fun onProviderUpdated(providerId: String) {
        quotaTracker.resetProvider(providerId)
        clearPinnedLocal()
        refreshQuotaSummary()
    }

    fun resetQuotas() {
        quotaTracker.resetAll()
        pinnedEngineType = null
        _status.update {
            it.copy(
                coolingProvidersCount = 0,
                lastDiagnostic = "",
                isPinnedLocal = false,
                pinnedReason = "",
                pinnedEngineType = ""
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
                val activeCandidate = candidates.firstOrNull { !quotaTracker.isCoolingDown(it.providerId) }
                    ?: candidates.first()
                onStatus?.invoke("正在连接 Gemini 代理「${activeCandidate.providerName}」识别...")
                when (val cloud = CloudSttClient.transcribeAcrossCandidates(wavBytes, candidates, languageMode, quotaTracker)) {
                    is CloudSttOutcome.Success -> {
                        clearPinnedLocal()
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
                                "所有 Gemini 代理免费额度均已用完，可手动切至「本地 Sherpa-ONNX」或「本机系统语音」"
                            } else {
                                "Gemini 代理语音识别不可用：${cloud.diagnostic}"
                            },
                            suggestDownloadSherpa = !sherpaManager.isModelReady(),
                            suggestSystemFallback = true
                        )
                    }
                }
            }

            SttMode.AUTO_CASCADE,
            SttMode.SYSTEM_NATIVE -> {
                val activeCloudCandidates = candidates.filterNot { quotaTracker.isCoolingDown(it.providerId) }
                val sherpaReady = sherpaManager.isModelReady()

                // Fast path: if local Sherpa-ONNX is already pinned OR no healthy cloud candidate remains,
                // stay directly on local without probing failing cloud proxies again.
                if (sherpaReady && (pinnedEngineType == "sherpa" || activeCloudCandidates.isEmpty())) {
                    onStatus?.invoke("正在使用本地开源 Sherpa-ONNX 极速识别...")
                    return transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = null)
                }

                if (activeCloudCandidates.isNotEmpty()) {
                    onStatus?.invoke("正在通过 Gemini 代理「${activeCloudCandidates.first().providerName}」识别...")
                    when (val cloud = CloudSttClient.transcribeAcrossCandidates(wavBytes, candidates, languageMode, quotaTracker)) {
                        is CloudSttOutcome.Success -> {
                            clearPinnedLocal()
                            recordSuccess("Gemini 代理 · ${cloud.candidate.providerName}", "")
                            return SttTranscribeResult.Success(
                                text = cloud.text,
                                sourceLabel = "${cloud.candidate.providerName} (${cloud.protocolLabel})",
                                notice = cloud.failoverNotice
                            )
                        }
                        is CloudSttOutcome.AllFailed -> {
                            recordFailure(cloud.diagnostic)
                            val pinReason = if (cloud.allQuotaExhausted) {
                                "Gemini 代理免费额度耗尽，已锁定本地识别（不再重复等待云端）"
                            } else {
                                "远程代理暂不支持语音转写，已锁定本地识别（不再来回跳切）"
                            }
                            if (sherpaReady) {
                                onStatus?.invoke("云端不可用，已切到本地开源 Sherpa-ONNX...")
                                val localRes = transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = pinReason)
                                if (localRes is SttTranscribeResult.Success) {
                                    pinnedEngineType = "sherpa"
                                    _status.update {
                                        it.copy(
                                            isPinnedLocal = true,
                                            pinnedReason = pinReason,
                                            pinnedEngineType = "sherpa"
                                        )
                                    }
                                }
                                return localRes
                            }
                            return SttTranscribeResult.Failure(
                                message = if (cloud.allQuotaExhausted) {
                                    "Gemini 代理额度已用完，将使用本机语音或下载 Sherpa-ONNX 离线包"
                                } else {
                                    "远程代理不支持语音转写（${cloud.diagnostic.take(60)}），将切至本机可用语音"
                                },
                                suggestDownloadSherpa = true,
                                suggestSystemFallback = true
                            )
                        }
                    }
                } else {
                    if (sherpaReady) {
                        onStatus?.invoke("正在使用本地开源 Sherpa-ONNX 离线识别...")
                        transcribeWithSherpa(floatSamples, languageMode, fallbackNotice = null)
                    } else {
                        SttTranscribeResult.Failure(
                            message = if (candidates.isEmpty()) {
                                "暂未配置 Gemini 代理，且本地 Sherpa-ONNX 离线包尚未下载"
                            } else {
                                "已跳过不可用的云端代理，可使用本机系统语音或下载 Sherpa-ONNX"
                            },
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
