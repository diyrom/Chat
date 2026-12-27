package com.example.tts

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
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

enum class SherpaTtsDownloadSource(
    val id: String,
    val label: String,
    val description: String,
    val urlHint: String
) {
    AUTO_RACE(
        id = "AUTO_RACE",
        label = "自动优选通道",
        description = "依次尝试国内加速镜像与 GitHub 官方源自动下载",
        urlHint = "自动选择最快可用镜像"
    ),
    GH_PROXY(
        id = "GH_PROXY",
        label = "GH-Proxy 加速",
        description = "通过 gh-proxy.com 镜像加速下载 Kokoro 离线包",
        urlHint = SherpaTtsModelCatalog.GH_PROXY_ARCHIVE_URL
    ),
    GHPROXY_NET(
        id = "GHPROXY_NET",
        label = "GHProxy.net 备用",
        description = "备用 GitHub 镜像加速节点",
        urlHint = SherpaTtsModelCatalog.GHPROXY_NET_ARCHIVE_URL
    ),
    GITHUB_OFFICIAL(
        id = "GITHUB_OFFICIAL",
        label = "GitHub 官方包",
        description = "直连 k2-fsa/sherpa-onnx Releases 拉取官方压缩包",
        urlHint = SherpaTtsModelCatalog.GITHUB_ARCHIVE_URL
    ),
    CUSTOM_URL(
        id = "CUSTOM_URL",
        label = "自定义直连地址",
        description = "填写自建服务器或内网托管的 kokoro-int8-multi-lang-v1_0.tar.bz2 地址",
        urlHint = "https://你的服务器/kokoro-int8-multi-lang-v1_0.tar.bz2"
    );

    companion object {
        fun fromId(id: String): SherpaTtsDownloadSource =
            entries.firstOrNull { it.name.equals(id, ignoreCase = true) || it.id.equals(id, ignoreCase = true) }
                ?: AUTO_RACE
    }
}

data class SherpaTtsSpeaker(
    val id: Int,
    val code: String,
    val label: String,
    val isChinese: Boolean = true
)

object SherpaTtsModelCatalog {
    const val PACK_ID = "kokoro-int8-multi-lang-v1_0"
    const val LATEST_VERSION = "v1.0-int8"
    const val DISPLAY_NAME = "Kokoro-82M 多语种自然语音 (INT8)"
    const val SIZE_HINT = "约 126 MB · 内置 8 位自然中文人声，100% 离线免费"
    const val ARCHIVE_NAME = "kokoro-int8-multi-lang-v1_0.tar.bz2"
    const val DEFAULT_SPEAKER_ID = 45

    const val GITHUB_ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$ARCHIVE_NAME"
    const val GH_PROXY_ARCHIVE_URL =
        "https://gh-proxy.com/$GITHUB_ARCHIVE_URL"
    const val GHPROXY_NET_ARCHIVE_URL =
        "https://ghproxy.net/$GITHUB_ARCHIVE_URL"

    // Exact speaker IDs from k2-fsa/sherpa-onnx scripts/kokoro/v1.0/generate_voices_bin.py
    val SPEAKERS = listOf(
        SherpaTtsSpeaker(45, "zf_xiaobei", "晓北 · 自然女声"),
        SherpaTtsSpeaker(46, "zf_xiaoni", "晓妮 · 温柔女声"),
        SherpaTtsSpeaker(47, "zf_xiaoxiao", "晓晓 · 亲切女声"),
        SherpaTtsSpeaker(48, "zf_xiaoyi", "晓伊 · 清脆女声"),
        SherpaTtsSpeaker(49, "zm_yunjian", "云健 · 沉稳男声"),
        SherpaTtsSpeaker(50, "zm_yunxi", "云希 · 阳光男声"),
        SherpaTtsSpeaker(51, "zm_yunxia", "云夏 · 少年男声"),
        SherpaTtsSpeaker(52, "zm_yunyang", "云扬 · 播音男声"),
        SherpaTtsSpeaker(3, "af_heart", "Heart · 英文自然女声", isChinese = false),
        SherpaTtsSpeaker(16, "am_michael", "Michael · 英文沉稳男声", isChinese = false)
    )

    fun speakerById(id: Int): SherpaTtsSpeaker =
        SPEAKERS.firstOrNull { it.id == id } ?: SPEAKERS.first()

    fun buildDownloadUrls(source: SherpaTtsDownloadSource, customUrl: String): List<Pair<String, String>> {
        val custom = customUrl.trim()
        return when (source) {
            SherpaTtsDownloadSource.AUTO_RACE -> listOf(
                "GH-Proxy 加速通道" to GH_PROXY_ARCHIVE_URL,
                "GHProxy.net 备用通道" to GHPROXY_NET_ARCHIVE_URL,
                "GitHub 官方源" to GITHUB_ARCHIVE_URL
            )
            SherpaTtsDownloadSource.GH_PROXY -> listOf("GH-Proxy 加速" to GH_PROXY_ARCHIVE_URL)
            SherpaTtsDownloadSource.GHPROXY_NET -> listOf("GHProxy.net 备用" to GHPROXY_NET_ARCHIVE_URL)
            SherpaTtsDownloadSource.GITHUB_OFFICIAL -> listOf("GitHub 官方包" to GITHUB_ARCHIVE_URL)
            SherpaTtsDownloadSource.CUSTOM_URL -> {
                if (custom.startsWith("http://", true) || custom.startsWith("https://", true)) {
                    listOf("自定义直连地址" to custom)
                } else {
                    emptyList()
                }
            }
        }
    }
}

data class SherpaTtsUiState(
    val isInstalled: Boolean = false,
    val installedVersion: String = "",
    val modelSizeBytes: Long = 0L,
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val activeSourceLabel: String = "",
    val statusText: String = "",
    val errorMessage: String? = null
)

object SherpaTtsAudioUtils {
    fun floatSamplesToWavBytes(samples: FloatArray, sampleRate: Int): ByteArray {
        val safeRate = sampleRate.coerceIn(8000, 96000)
        val pcmBytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1.0f, 1.0f)
            val s = (clamped * 32767.0f).toInt().coerceIn(-32768, 32767)
            pcmBytes[i * 2] = (s and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return TtsAudioUtils.pcmToWavBytes(pcmBytes, sampleRate = safeRate, channels = 1, bitsPerSample = 16)
    }
}

class SherpaTtsManager(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val modelRootDir: File
        get() = File(appContext.filesDir, "sherpa_tts_models/kokoro_v1_0")

    private val manifestFile: File
        get() = File(modelRootDir, "manifest.json")

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _state = MutableStateFlow(SherpaTtsUiState())
    val state: StateFlow<SherpaTtsUiState> = _state.asStateFlow()

    private val ttsLock = Any()
    @Volatile
    private var offlineTts: OfflineTts? = null
    private var downloadJob: Job? = null

    init {
        scope.launch { refreshLocalStatus() }
    }

    fun isModelReady(): Boolean {
        val modelFile = File(modelRootDir, "model.int8.onnx")
        val voicesFile = File(modelRootDir, "voices.bin")
        val tokensFile = File(modelRootDir, "tokens.txt")
        val espeakDir = File(modelRootDir, "espeak-ng-data")
        return modelFile.exists() && modelFile.length() > 30_000_000L &&
            voicesFile.exists() && voicesFile.length() > 1_000_000L &&
            tokensFile.exists() && tokensFile.length() > 50L &&
            espeakDir.isDirectory
    }

    fun refreshLocalStatus() {
        val ready = isModelReady()
        val manifest = readManifest()
        val installedVer = manifest?.optString("version").orEmpty()
            .ifBlank { if (ready) SherpaTtsModelCatalog.LATEST_VERSION else "" }
        val sizeBytes = if (modelRootDir.exists()) {
            modelRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else 0L

        _state.update {
            it.copy(
                isInstalled = ready,
                installedVersion = installedVer,
                modelSizeBytes = sizeBytes,
                statusText = when {
                    it.isDownloading -> it.statusText
                    ready -> "Kokoro 离线神经语音已就绪（$installedVer）"
                    else -> "尚未下载 Kokoro 离线神经语音包"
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
        releaseTts()
        runCatching {
            if (modelRootDir.exists()) modelRootDir.deleteRecursively()
        }
        _state.update {
            SherpaTtsUiState(statusText = "已清除 Kokoro 离线神经语音包")
        }
    }

    fun downloadOrUpdateModel(
        source: SherpaTtsDownloadSource,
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
                    statusText = "正在连接 Kokoro 语音模型镜像..."
                )
            }
            val stageDir = File(appContext.cacheDir, "sherpa_tts_stage_${System.currentTimeMillis()}")
            val extractDir = File(stageDir, "extracted")
            stageDir.mkdirs()

            try {
                val urls = SherpaTtsModelCatalog.buildDownloadUrls(source, customUrl)
                if (urls.isEmpty()) {
                    throw IllegalStateException("请先填写有效的自定义压缩包下载地址（https://...）")
                }

                var succeededLabel: String? = null
                val errors = mutableListOf<String>()

                for ((label, url) in urls) {
                    _state.update {
                        it.copy(
                            activeSourceLabel = label,
                            progress = 0f,
                            statusText = "正在通过「$label」下载 Kokoro 离线语音..."
                        )
                    }
                    stageDir.listFiles()?.forEach { f -> f.deleteRecursively() }
                    extractDir.mkdirs()

                    val outcome = runCatching {
                        val archiveFile = File(stageDir, "kokoro.tar.bz2")
                        downloadFileWithProgress(url, archiveFile, label)
                        _state.update { it.copy(progress = 0.86f, statusText = "正在解压 Kokoro 神经语音模型...") }
                        extractArchiveStrippingRoot(archiveFile, extractDir)
                        archiveFile.delete()
                    }

                    if (outcome.isSuccess) {
                        val hasModel = File(extractDir, "model.int8.onnx").let { it.exists() && it.length() > 30_000_000L }
                        val hasVoices = File(extractDir, "voices.bin").let { it.exists() && it.length() > 1_000_000L }
                        val hasTokens = File(extractDir, "tokens.txt").let { it.exists() && it.length() > 50L }
                        val hasEspeak = File(extractDir, "espeak-ng-data").isDirectory
                        if (hasModel && hasVoices && hasTokens && hasEspeak) {
                            succeededLabel = label
                            break
                        } else {
                            errors.add("$label: 解压文件不完整")
                        }
                    } else {
                        val err = outcome.exceptionOrNull()
                        if (err is CancellationException) throw err
                        errors.add("$label: ${err?.message ?: "下载失败"}")
                    }
                }

                if (succeededLabel == null) {
                    throw IllegalStateException(errors.joinToString(" | ").ifBlank { "全部镜像源下载失败" })
                }

                _state.update { it.copy(progress = 0.96f, statusText = "正在校验并启用 Kokoro 离线语音...") }
                releaseTts()

                val parentDir = modelRootDir.parentFile?.apply { mkdirs() }
                val backupDir = File(parentDir, "kokoro_v1_0_bak_${System.currentTimeMillis()}")
                if (modelRootDir.exists()) {
                    if (!modelRootDir.renameTo(backupDir)) {
                        modelRootDir.deleteRecursively()
                    }
                }
                modelRootDir.mkdirs()
                extractDir.copyRecursively(modelRootDir, overwrite = true)
                runCatching { if (backupDir.exists()) backupDir.deleteRecursively() }

                val manifest = JSONObject().apply {
                    put("packId", SherpaTtsModelCatalog.PACK_ID)
                    put("version", SherpaTtsModelCatalog.LATEST_VERSION)
                    put("source", succeededLabel)
                    put("updatedAt", System.currentTimeMillis())
                }
                manifestFile.writeText(manifest.toString())

                _state.update { it.copy(isDownloading = false, progress = 1f, errorMessage = null) }
                refreshLocalStatus()
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "Kokoro 离线神经语音已就绪（$succeededLabel）")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "下载 Kokoro 离线语音失败"
                _state.update {
                    it.copy(
                        isDownloading = false,
                        progress = 0f,
                        errorMessage = msg,
                        statusText = "离线语音包下载失败：$msg"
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

    suspend fun synthesizeToWavFile(
        text: String,
        speakerId: Int = SherpaTtsModelCatalog.DEFAULT_SPEAKER_ID,
        speed: Float = 1.0f,
        outputFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isModelReady()) {
            return@withContext Result.failure(IllegalStateException("Kokoro 离线神经语音包尚未下载"))
        }
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("没有可朗读的文字"))
        }
        runCatching {
            val engine = getOrInitTts()
            val maxSid = (engine.numSpeakers() - 1).coerceAtLeast(0)
            val safeSid = speakerId.coerceIn(0, maxSid)
            val safeSpeed = speed.coerceIn(0.6f, 1.6f)
            val audio = synchronized(ttsLock) {
                engine.generate(cleanText, safeSid, safeSpeed)
            }
            if (audio.samples.isEmpty()) {
                error("离线神经语音未生成有效音频")
            }
            val wavBytes = SherpaTtsAudioUtils.floatSamplesToWavBytes(audio.samples, audio.sampleRate)
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { it.write(wavBytes) }
            outputFile
        }
    }

    fun releaseTts() {
        synchronized(ttsLock) {
            runCatching { offlineTts?.release() }
            offlineTts = null
        }
    }

    private fun getOrInitTts(): OfflineTts {
        synchronized(ttsLock) {
            offlineTts?.let { return it }

            val modelPath = File(modelRootDir, "model.int8.onnx").absolutePath
            val voicesPath = File(modelRootDir, "voices.bin").absolutePath
            val tokensPath = File(modelRootDir, "tokens.txt").absolutePath
            val dataDir = File(modelRootDir, "espeak-ng-data").absolutePath
            val dictDir = File(modelRootDir, "dict").takeIf { it.isDirectory }?.absolutePath.orEmpty()
            val lexicon = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                .map { File(modelRootDir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }
            val ruleFsts = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
                .map { File(modelRootDir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }

            val kokoroConfig = OfflineTtsKokoroModelConfig(
                model = modelPath,
                voices = voicesPath,
                tokens = tokensPath,
                dataDir = dataDir,
                lexicon = lexicon,
                dictDir = dictDir
            )
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val modelConfig = OfflineTtsModelConfig(
                kokoro = kokoroConfig,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineTtsConfig(
                model = modelConfig,
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
                silenceScale = 0.25f
            )
            val created = OfflineTts(assetManager = null, config = config)
            offlineTts = created
            return created
        }
    }

    private fun readManifest(): JSONObject? {
        if (!manifestFile.exists()) return null
        return runCatching { JSONObject(manifestFile.readText()) }.getOrNull()
    }

    private fun downloadFileWithProgress(url: String, dest: File, label: String) {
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
                                    progress = (frac * 0.84f).coerceIn(0f, 0.84f),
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
        }
    }

    private fun extractArchiveStrippingRoot(archiveFile: File, targetDir: File) {
        val targetCanonical = targetDir.canonicalPath
        BufferedInputStream(FileInputStream(archiveFile)).use { fi ->
            BZip2CompressorInputStream(fi).use { bi ->
                TarArchiveInputStream(bi).use { tais ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val entry = tais.nextEntry ?: break
                        if (!tais.canReadEntryData(entry)) continue
                        val normalized = entry.name.replace('\\', '/').trimStart('/')
                        val stripped = normalized.substringAfter('/', "").trimStart('/')
                        if (stripped.isEmpty()) continue
                        val outFile = File(targetDir, stripped)
                        if (!outFile.canonicalPath.startsWith(targetCanonical + File.separator)) continue
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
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
}
