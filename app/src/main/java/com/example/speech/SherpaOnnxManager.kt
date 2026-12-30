package com.example.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class SherpaOnnxManager(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val modelRootDir: File
        get() = File(appContext.filesDir, "sherpa_models/sensevoice")

    private val manifestFile: File
        get() = File(modelRootDir, "manifest.json")

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _state = MutableStateFlow(SherpaModelUiState())
    val state: StateFlow<SherpaModelUiState> = _state.asStateFlow()

    private val recognizerLock = Any()
    @Volatile
    private var recognizer: OfflineRecognizer? = null
    @Volatile
    private var loadedLanguageMode: VoiceLanguageMode? = null
    private var downloadJob: Job? = null

    init {
        scope.launch { refreshLocalStatus() }
    }

    fun isModelReady(): Boolean {
        val modelFile = File(modelRootDir, "model.int8.onnx")
        val tokensFile = File(modelRootDir, "tokens.txt")
        return modelFile.exists() && modelFile.length() > 1_000_000L &&
            tokensFile.exists() && tokensFile.length() > 100L
    }

    fun refreshLocalStatus() {
        val ready = isModelReady()
        val manifest = readManifest()
        val installedVer = manifest?.optString("version").orEmpty()
            .ifBlank { if (ready) SherpaModelCatalog.LATEST_VERSION else "" }
        val sizeBytes = runCatching {
            if (modelRootDir.exists()) {
                modelRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } else 0L
        }.getOrDefault(0L)
        val hasUpdate = ready && installedVer.isNotBlank() && installedVer != SherpaModelCatalog.LATEST_VERSION

        _state.update {
            it.copy(
                isInstalled = ready,
                installedVersion = installedVer,
                hasUpdate = hasUpdate,
                modelSizeBytes = sizeBytes,
                statusText = when {
                    it.isDownloading -> it.statusText
                    ready && hasUpdate -> "发现离线模型更新 v${SherpaModelCatalog.LATEST_VERSION}"
                    ready -> "离线模型就绪（v$installedVer）"
                    else -> "尚未下载离线模型包"
                }
            )
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.update {
            it.copy(
                isDownloading = false,
                progress = 0f,
                statusText = "已取消下载"
            )
        }
        refreshLocalStatus()
    }

    fun deleteModel() {
        cancelDownload()
        releaseRecognizer()
        runCatching {
            if (modelRootDir.exists()) {
                modelRootDir.deleteRecursively()
            }
        }
        _state.update {
            SherpaModelUiState(
                statusText = "已清除本地离线模型包"
            )
        }
    }

    fun checkForUpdate(source: SherpaDownloadSource, customUrl: String) {
        if (_state.value.isDownloading || _state.value.isCheckingUpdate) return
        scope.launch {
            _state.update { it.copy(isCheckingUpdate = true, errorMessage = null, statusText = "正在检测最新版本...") }
            val ready = isModelReady()
            val localManifest = readManifest()
            val localVer = localManifest?.optString("version").orEmpty()
            val localEtag = localManifest?.optString("etag").orEmpty()

            val probeUrl = resolveCheckUrl(source, customUrl)
            var remoteEtag = ""
            var remoteLen = 0L
            var probeOk = false

            if (probeUrl.isNotBlank()) {
                runCatching {
                    val req = Request.Builder().url(probeUrl).head().build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            probeOk = true
                            remoteEtag = resp.header("ETag").orEmpty().trim('"')
                            remoteLen = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                        }
                    }
                }
            }

            val versionDiffers = ready && localVer != SherpaModelCatalog.LATEST_VERSION
            val etagDiffers = ready && localEtag.isNotBlank() && remoteEtag.isNotBlank() && localEtag != remoteEtag
            val updateAvailable = versionDiffers || etagDiffers

            _state.update {
                it.copy(
                    isCheckingUpdate = false,
                    hasUpdate = updateAvailable,
                    statusText = when {
                        !ready -> "本地尚未安装，建议下载最新 v${SherpaModelCatalog.LATEST_VERSION}"
                        updateAvailable -> "检测到新版离线模型，可点击立即更新"
                        probeOk -> "已是最新版（v${localVer.ifBlank { SherpaModelCatalog.LATEST_VERSION }}" +
                            if (remoteLen > 0L) " · 远端 ${remoteLen / (1024 * 1024)}MB）" else "）"
                        else -> "本地版本 v${localVer.ifBlank { SherpaModelCatalog.LATEST_VERSION }}（当前内置目录最新）"
                    }
                )
            }
        }
    }

    fun downloadOrUpdateModel(
        source: SherpaDownloadSource,
        customUrl: String,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        if (_state.value.isDownloading) return
        downloadJob = scope.launch {
            _state.update {
                it.copy(
                    isDownloading = true,
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    errorMessage = null,
                    statusText = "正在连接镜像源..."
                )
            }
            val stageDir = File(appContext.cacheDir, "sherpa_stage_${System.currentTimeMillis()}")
            stageDir.mkdirs()

            try {
                val plans = buildDownloadPlans(source, customUrl)
                if (plans.isEmpty()) {
                    throw IllegalStateException("请先填写有效的自定义离线包下载地址（https://...）")
                }

                var succeededPlan: DownloadPlan? = null
                var remoteEtag = ""
                val errors = mutableListOf<String>()

                for (plan in plans) {
                    _state.update {
                        it.copy(
                            activeSourceLabel = plan.label,
                            progress = 0f,
                            statusText = "正在通过「${plan.label}」下载离线模型..."
                        )
                    }
                    stageDir.listFiles()?.forEach { it.deleteRecursively() }

                    val outcome = runCatching {
                        when (plan) {
                            is DownloadPlan.TwoFiles -> {
                                val etag = downloadFileWithProgress(
                                    url = plan.modelUrl,
                                    dest = File(stageDir, "model.int8.onnx"),
                                    progressBase = 0f,
                                    progressSpan = 0.96f,
                                    label = plan.label
                                )
                                downloadFileWithProgress(
                                    url = plan.tokensUrl,
                                    dest = File(stageDir, "tokens.txt"),
                                    progressBase = 0.96f,
                                    progressSpan = 0.04f,
                                    label = plan.label
                                )
                                etag
                            }
                            is DownloadPlan.TarBz2Archive -> {
                                val archiveFile = File(stageDir, "pack.tar.bz2")
                                val etag = downloadFileWithProgress(
                                    url = plan.archiveUrl,
                                    dest = archiveFile,
                                    progressBase = 0f,
                                    progressSpan = 0.85f,
                                    label = plan.label
                                )
                                _state.update { it.copy(progress = 0.88f, statusText = "正在解压 SenseVoice 模型文件...") }
                                extractModelFilesFromTarBz2(archiveFile, stageDir)
                                archiveFile.delete()
                                etag
                            }
                        }
                    }

                    if (outcome.isSuccess) {
                        val mFile = File(stageDir, "model.int8.onnx")
                        val tFile = File(stageDir, "tokens.txt")
                        if (mFile.exists() && mFile.length() > 1_000_000L && tFile.exists() && tFile.length() > 100L) {
                            succeededPlan = plan
                            remoteEtag = outcome.getOrNull().orEmpty()
                            break
                        } else {
                            errors.add("${plan.label}: 文件校验不完整")
                        }
                    } else {
                        val err = outcome.exceptionOrNull()
                        if (err is CancellationException) throw err
                        errors.add("${plan.label}: ${err?.message ?: "下载失败"}")
                    }
                }

                if (succeededPlan == null) {
                    throw IllegalStateException(errors.joinToString(" | ").ifBlank { "全部镜像源下载失败" })
                }

                _state.update { it.copy(progress = 0.98f, statusText = "正在校验并切换离线模型...") }
                releaseRecognizer()

                modelRootDir.mkdirs()
                val stagedModel = File(stageDir, "model.int8.onnx")
                val stagedTokens = File(stageDir, "tokens.txt")
                stagedModel.copyTo(File(modelRootDir, "model.int8.onnx"), overwrite = true)
                stagedTokens.copyTo(File(modelRootDir, "tokens.txt"), overwrite = true)

                val manifest = JSONObject().apply {
                    put("packId", SherpaModelCatalog.PACK_ID)
                    put("version", SherpaModelCatalog.LATEST_VERSION)
                    put("source", succeededPlan.label)
                    put("etag", remoteEtag)
                    put("updatedAt", System.currentTimeMillis())
                }
                manifestFile.writeText(manifest.toString())

                _state.update { it.copy(isDownloading = false, progress = 1f, errorMessage = null) }
                refreshLocalStatus()
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "本地开源 SenseVoice 模型已就绪（${succeededPlan.label}）")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "下载离线模型失败"
                _state.update {
                    it.copy(
                        isDownloading = false,
                        progress = 0f,
                        errorMessage = msg,
                        statusText = "离线包下载失败：$msg"
                    )
                }
                refreshLocalStatus()
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(false, msg)
                }
            } finally {
                runCatching { stageDir.deleteRecursively() }
            }
        }
    }

    suspend fun transcribe(
        samples: FloatArray,
        sampleRate: Int = 16000,
        languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO_ZH_EN
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isModelReady()) {
            return@withContext Result.failure(IllegalStateException("本地 Sherpa-ONNX 离线包尚未下载"))
        }
        if (samples.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("录音音频为空"))
        }
        runCatching {
            synchronized(recognizerLock) {
                val rec = getOrInitRecognizer(languageMode)
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(samples, sampleRate)
                    rec.decode(stream)
                    val raw = rec.getResult(stream).text
                    SttAudioUtils.cleanTranscript(raw)
                } finally {
                    runCatching { stream.release() }
                }
            }
        }
    }

    fun releaseRecognizer() {
        synchronized(recognizerLock) {
            runCatching { recognizer?.release() }
            recognizer = null
            loadedLanguageMode = null
        }
    }

    private fun getOrInitRecognizer(languageMode: VoiceLanguageMode): OfflineRecognizer {
        synchronized(recognizerLock) {
            val existing = recognizer
            if (existing != null && loadedLanguageMode == languageMode) {
                return existing
            }
            // Recreate recognizer when user switches language mode (e.g. AUTO <-> EN_US / ZH_CN)
            if (existing != null) {
                runCatching { existing.release() }
                recognizer = null
                loadedLanguageMode = null
            }

            val modelPath = File(modelRootDir, "model.int8.onnx").absolutePath
            val tokensPath = File(modelRootDir, "tokens.txt").absolutePath
            val lang = when (languageMode) {
                VoiceLanguageMode.AUTO_ZH_EN -> "auto"
                VoiceLanguageMode.ZH_CN -> "zh"
                VoiceLanguageMode.EN_US -> "en"
            }

            val senseVoice = OfflineSenseVoiceModelConfig(
                model = modelPath,
                language = lang,
                useInverseTextNormalization = true
            )
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val modelConfig = OfflineModelConfig(
                senseVoice = senseVoice,
                tokens = tokensPath,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val featConfig = FeatureConfig(
                sampleRate = 16000,
                featureDim = 80
            )
            val config = OfflineRecognizerConfig(
                featConfig = featConfig,
                modelConfig = modelConfig,
                decodingMethod = "greedy_search"
            )
            val created = OfflineRecognizer(assetManager = null, config = config)
            recognizer = created
            loadedLanguageMode = languageMode
            return created
        }
    }

    private fun readManifest(): JSONObject? {
        if (!manifestFile.exists()) return null
        return runCatching { JSONObject(manifestFile.readText()) }.getOrNull()
    }

    private fun resolveCheckUrl(source: SherpaDownloadSource, customUrl: String): String {
        val custom = customUrl.trim().trimEnd('/')
        return when (source) {
            SherpaDownloadSource.CUSTOM_URL -> when {
                custom.isBlank() -> ""
                custom.endsWith(".tar.bz2", ignoreCase = true) -> custom
                else -> "$custom/model.int8.onnx"
            }
            SherpaDownloadSource.GITHUB_OFFICIAL -> SherpaModelCatalog.GITHUB_ARCHIVE_URL
            SherpaDownloadSource.HUGGINGFACE_OFFICIAL -> "${SherpaModelCatalog.HUGGINGFACE_BASE}/model.int8.onnx"
            SherpaDownloadSource.HF_MIRROR,
            SherpaDownloadSource.AUTO_RACE -> "${SherpaModelCatalog.HF_MIRROR_BASE}/model.int8.onnx"
        }
    }

    private sealed class DownloadPlan(val label: String) {
        class TwoFiles(label: String, val modelUrl: String, val tokensUrl: String) : DownloadPlan(label)
        class TarBz2Archive(label: String, val archiveUrl: String) : DownloadPlan(label)
    }

    private fun buildDownloadPlans(source: SherpaDownloadSource, customUrl: String): List<DownloadPlan> {
        val custom = customUrl.trim().trimEnd('/')
        return when (source) {
            SherpaDownloadSource.AUTO_RACE -> listOf(
                DownloadPlan.TwoFiles(
                    label = "HF-Mirror 国内直连",
                    modelUrl = "${SherpaModelCatalog.HF_MIRROR_BASE}/model.int8.onnx",
                    tokensUrl = "${SherpaModelCatalog.HF_MIRROR_BASE}/tokens.txt"
                ),
                DownloadPlan.TarBz2Archive(
                    label = "GitHub 国内加速通道",
                    archiveUrl = SherpaModelCatalog.GHPROXY_ARCHIVE_URL
                ),
                DownloadPlan.TarBz2Archive(
                    label = "GitHub 官方源",
                    archiveUrl = SherpaModelCatalog.GITHUB_ARCHIVE_URL
                ),
                DownloadPlan.TwoFiles(
                    label = "HuggingFace 官方源",
                    modelUrl = "${SherpaModelCatalog.HUGGINGFACE_BASE}/model.int8.onnx",
                    tokensUrl = "${SherpaModelCatalog.HUGGINGFACE_BASE}/tokens.txt"
                )
            )
            SherpaDownloadSource.HF_MIRROR -> listOf(
                DownloadPlan.TwoFiles(
                    label = "HF-Mirror 国内直连",
                    modelUrl = "${SherpaModelCatalog.HF_MIRROR_BASE}/model.int8.onnx",
                    tokensUrl = "${SherpaModelCatalog.HF_MIRROR_BASE}/tokens.txt"
                )
            )
            SherpaDownloadSource.GITHUB_OFFICIAL -> listOf(
                DownloadPlan.TarBz2Archive(
                    label = "GitHub 官方包",
                    archiveUrl = SherpaModelCatalog.GITHUB_ARCHIVE_URL
                )
            )
            SherpaDownloadSource.HUGGINGFACE_OFFICIAL -> listOf(
                DownloadPlan.TwoFiles(
                    label = "HuggingFace 官方",
                    modelUrl = "${SherpaModelCatalog.HUGGINGFACE_BASE}/model.int8.onnx",
                    tokensUrl = "${SherpaModelCatalog.HUGGINGFACE_BASE}/tokens.txt"
                )
            )
            SherpaDownloadSource.CUSTOM_URL -> {
                if (!custom.startsWith("http://", true) && !custom.startsWith("https://", true)) {
                    emptyList()
                } else if (custom.endsWith(".tar.bz2", ignoreCase = true) || custom.endsWith(".bz2", ignoreCase = true)) {
                    listOf(DownloadPlan.TarBz2Archive("自定义离线包", custom))
                } else {
                    listOf(
                        DownloadPlan.TwoFiles(
                            label = "自定义直连目录",
                            modelUrl = "$custom/model.int8.onnx",
                            tokensUrl = "$custom/tokens.txt"
                        )
                    )
                }
            }
        }
    }

    private fun downloadFileWithProgress(
        url: String,
        dest: File,
        progressBase: Float,
        progressSpan: Float,
        label: String
    ): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "OmniChat-Android/1.2.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IllegalStateException("响应为空")
            val total = body.contentLength()
            val etag = resp.header("ETag").orEmpty().trim('"')
            val tmp = File(dest.parentFile, "${dest.name}.part")
            var copied = 0L

            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var lastEmit = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 180L) {
                            lastEmit = now
                            val frac = if (total > 0L) (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.35f
                            val mb = copied / (1024f * 1024f)
                            val totalMb = if (total > 0L) total / (1024f * 1024f) else 0f
                            val sizeLabel = if (totalMb > 0f) {
                                String.format("%.1f / %.1f MB", mb, totalMb)
                            } else {
                                String.format("%.1f MB", mb)
                            }
                            _state.update {
                                it.copy(
                                    progress = (progressBase + frac * progressSpan).coerceIn(0f, 0.99f),
                                    downloadedBytes = copied,
                                    totalBytes = total.coerceAtLeast(0L),
                                    statusText = "正在通过「$label」下载：$sizeLabel"
                                )
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return etag
        }
    }

    private fun extractModelFilesFromTarBz2(archiveFile: File, targetDir: File) {
        BufferedInputStream(FileInputStream(archiveFile)).use { fi ->
            BZip2CompressorInputStream(fi).use { bi ->
                TarArchiveInputStream(bi).use { tais ->
                    while (true) {
                        val entry = tais.nextEntry ?: break
                        if (!tais.canReadEntryData(entry) || entry.isDirectory) continue
                        val fileName = File(entry.name).name
                        if (fileName != "model.int8.onnx" && fileName != "tokens.txt") continue
                        val outFile = File(targetDir, fileName)
                        if (!outFile.canonicalPath.startsWith(targetDir.canonicalPath)) continue
                        FileOutputStream(outFile).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val read = tais.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                            }
                        }
                    }
                }
            }
        }
    }
}
