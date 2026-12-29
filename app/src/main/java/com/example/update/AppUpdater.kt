package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

enum class UpdateSourceKind(val label: String) {
    CUSTOM_SERVER("自定义服务器"),
    GITHUB_RELEASES("GitHub Releases")
}

data class ResolvedUpdateTarget(
    val kind: UpdateSourceKind,
    val checkUrl: String,
    val displayUrl: String
)

data class AppReleaseInfo(
    val versionName: String,
    val versionCode: Int?,
    val apkUrl: String,
    val changelog: String,
    val forceUpdate: Boolean = false,
    val sourceKind: UpdateSourceKind
)

data class AppUpdateUiState(
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val availableUpdate: AppReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val lastCheckedAt: Long = 0L,
    val needsInstallPermission: Boolean = false
)

/**
 * In-app updater supporting:
 * 1) Custom static server hosting `version.json` (default: https://update.9900.fun/omnichat/)
 * 2) GitHub Releases (`owner/repo` or `https://github.com/owner/repo`) via official REST API
 */
object AppUpdater {
    const val DEFAULT_UPDATE_URL = "https://update.9900.fun/omnichat/"
    const val AUTO_CHECK_INTERVAL_MS = 12L * 3600_000L

    private val GITHUB_REPO_URL_REGEX = Regex(
        """^https?://github\.com/([A-Za-z0-9_.\-]+)/([A-Za-z0-9_.\-]+?)(?:\.git|/.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val GITHUB_SHORT_REPO_REGEX = Regex("""^([A-Za-z0-9_.\-]+)/([A-Za-z0-9_.\-]+)$""")
    private val VERSION_CODE_HINT_REGEX = Regex("""(?:versionCode|build|vc)\s*[:=#]?\s*(\d+)""", RegexOption.IGNORE_CASE)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun resolveCheckTarget(rawUrl: String): ResolvedUpdateTarget {
        val trimmed = rawUrl.trim().ifBlank { DEFAULT_UPDATE_URL }
        GITHUB_REPO_URL_REGEX.find(trimmed)?.let { m ->
            val owner = m.groupValues[1]
            val repo = m.groupValues[2]
            return ResolvedUpdateTarget(
                kind = UpdateSourceKind.GITHUB_RELEASES,
                checkUrl = "https://api.github.com/repos/$owner/$repo/releases/latest",
                displayUrl = "https://github.com/$owner/$repo"
            )
        }
        if (!trimmed.contains("://") && GITHUB_SHORT_REPO_REGEX.matches(trimmed)) {
            val m = GITHUB_SHORT_REPO_REGEX.find(trimmed)!!
            val owner = m.groupValues[1]
            val repo = m.groupValues[2]
            return ResolvedUpdateTarget(
                kind = UpdateSourceKind.GITHUB_RELEASES,
                checkUrl = "https://api.github.com/repos/$owner/$repo/releases/latest",
                displayUrl = "https://github.com/$owner/$repo"
            )
        }
        val normalized = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val jsonUrl = when {
            normalized.substringBefore('?').endsWith(".json", ignoreCase = true) -> normalized
            normalized.endsWith("/") -> "${normalized}version.json"
            else -> "$normalized/version.json"
        }
        return ResolvedUpdateTarget(
            kind = UpdateSourceKind.CUSTOM_SERVER,
            checkUrl = jsonUrl,
            displayUrl = normalized
        )
    }

    fun parseCustomManifest(rawJson: String, baseCheckUrl: String): AppReleaseInfo? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val versionName = obj.optString("versionName").ifBlank { obj.optString("version") }.trim()
        val versionCode = obj.optInt("versionCode", -1).takeIf { it > 0 }
        val rawApkUrl = obj.optString("apkUrl").ifBlank { obj.optString("url") }.trim()
        if (rawApkUrl.isBlank() || (versionName.isBlank() && versionCode == null)) return null
        val resolvedApkUrl = resolveRelativeUrl(baseCheckUrl, rawApkUrl)
        return AppReleaseInfo(
            versionName = versionName.ifBlank { versionCode?.toString().orEmpty() },
            versionCode = versionCode,
            apkUrl = resolvedApkUrl,
            changelog = obj.optString("changelog").ifBlank { obj.optString("notes") }.trim(),
            forceUpdate = obj.optBoolean("forceUpdate", false),
            sourceKind = UpdateSourceKind.CUSTOM_SERVER
        )
    }

    fun parseGitHubRelease(rawJson: String): AppReleaseInfo? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val tagName = obj.optString("tag_name").trim().removePrefix("v").removePrefix("V")
        val body = obj.optString("body").trim()
        val assets = obj.optJSONArray("assets") ?: return null
        var apkUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").lowercase()
            if (name.endsWith(".apk")) {
                apkUrl = asset.optString("browser_download_url").trim()
                if (name.contains("release")) break
            }
        }
        if (apkUrl.isBlank() || tagName.isBlank()) return null
        val hintedCode = VERSION_CODE_HINT_REGEX.find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return AppReleaseInfo(
            versionName = tagName,
            versionCode = hintedCode,
            apkUrl = apkUrl,
            changelog = body,
            forceUpdate = false,
            sourceKind = UpdateSourceKind.GITHUB_RELEASES
        )
    }

    fun isNewerRelease(
        remote: AppReleaseInfo,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): Boolean {
        if (remote.versionCode != null && remote.versionCode > 0) {
            return remote.versionCode > currentVersionCode
        }
        return compareSemver(remote.versionName, currentVersionName) > 0
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.')
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun resolveRelativeUrl(baseUrl: String, target: String): String {
        if (target.startsWith("http://", true) || target.startsWith("https://", true)) return target
        return runCatching { URI(baseUrl).resolve(target).toString() }.getOrDefault(target)
    }

    suspend fun checkForUpdate(rawUrl: String): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        val target = resolveCheckTarget(rawUrl)
        val reqBuilder = Request.Builder()
            .url(target.checkUrl)
            .header("User-Agent", "OmniChat/${BuildConfig.VERSION_NAME} Android")
        if (target.kind == UpdateSourceKind.GITHUB_RELEASES) {
            reqBuilder.header("Accept", "application/vnd.github+json")
        }
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val hint = when (resp.code) {
                        404 -> "未找到更新清单（请确认已放置 version.json 或已发布 GitHub Release）"
                        403 -> "更新源拒绝访问或触发限流 (403)"
                        else -> "更新源返回异常 (HTTP ${resp.code})"
                    }
                    throw IllegalStateException(hint)
                }
                val body = resp.body?.string().orEmpty()
                val parsed = if (target.kind == UpdateSourceKind.GITHUB_RELEASES) {
                    parseGitHubRelease(body)
                } else {
                    parseCustomManifest(body, target.checkUrl)
                } ?: throw IllegalStateException("更新信息格式无效，请检查 version.json 或 Release 中的 APK 附件")
                if (isNewerRelease(parsed)) parsed else null
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.endsWith(".apk")) old.delete()
            }
            val safeVer = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = File(dir, "omnichat_$safeVer.apk")
            val temp = File(dir, "omnichat_$safeVer.apk.part")

            val req = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "OmniChat/${BuildConfig.VERSION_NAME} Android")
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("下载安装包失败 (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IllegalStateException("安装包响应为空")
                val total = body.contentLength()
                var downloaded = 0L
                body.byteStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                        output.flush()
                    }
                }
            }

            if (!temp.exists() || temp.length() < 1024L) {
                temp.delete()
                throw IllegalStateException("下载的文件无效或过小")
            }
            val magic = ByteArray(2)
            temp.inputStream().use { it.read(magic) }
            if (magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) {
                temp.delete()
                throw IllegalStateException("下载的内容不是有效 APK 安装包（可能跳转到了网页）")
            }
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            dest
        }
    }

    /**
     * Returns true if install intent was launched, false if user must first allow unknown-source installs.
     */
    fun launchInstallApk(context: Context, apkFile: File): Result<Boolean> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return@runCatching false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        true
    }
}

class AppUpdateController(private val context: Context) {
    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    suspend fun check(rawUrl: String, silentIfUpToDate: Boolean = false): AppReleaseInfo? {
        if (_state.value.isChecking || _state.value.isDownloading) return null
        _state.update {
            it.copy(
                isChecking = true,
                errorMessage = null,
                statusMessage = "正在检测新版本…"
            )
        }
        val now = System.currentTimeMillis()
        val result = AppUpdater.checkForUpdate(rawUrl)
        return result.fold(
            onSuccess = { release ->
                if (release != null) {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = release,
                            downloadedApkPath = null,
                            lastCheckedAt = now,
                            statusMessage = "发现新版本 v${release.versionName}",
                            errorMessage = null
                        )
                    }
                    release
                } else {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = null,
                            lastCheckedAt = now,
                            statusMessage = if (silentIfUpToDate) "" else "当前已是最新版本 v${BuildConfig.VERSION_NAME}",
                            errorMessage = null
                        )
                    }
                    null
                }
            },
            onFailure = { err ->
                _state.update {
                    it.copy(
                        isChecking = false,
                        lastCheckedAt = now,
                        statusMessage = "",
                        errorMessage = if (silentIfUpToDate) null else (err.message ?: "检查更新失败")
                    )
                }
                null
            }
        )
    }

    suspend fun downloadAndInstall(release: AppReleaseInfo): String {
        if (_state.value.isDownloading) return "正在下载更新包…"
        val cached = _state.value.downloadedApkPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 1024L }
        val apkFile = if (cached != null) {
            cached
        } else {
            _state.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    errorMessage = null,
                    statusMessage = "正在下载 v${release.versionName}…"
                )
            }
            val dl = AppUpdater.downloadApk(context, release) { done, total ->
                val p = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                _state.update {
                    it.copy(
                        downloadProgress = p,
                        downloadedBytes = done,
                        totalBytes = total
                    )
                }
            }
            val file = dl.getOrElse { err ->
                _state.update {
                    it.copy(
                        isDownloading = false,
                        statusMessage = "",
                        errorMessage = err.message ?: "下载失败"
                    )
                }
                return err.message ?: "下载失败"
            }
            _state.update {
                it.copy(
                    isDownloading = false,
                    downloadProgress = 1f,
                    downloadedApkPath = file.absolutePath,
                    statusMessage = "下载完成，正在调起安装…"
                )
            }
            file
        }

        val installRes = AppUpdater.launchInstallApk(context, apkFile)
        return installRes.fold(
            onSuccess = { launched ->
                if (launched) {
                    _state.update {
                        it.copy(
                            needsInstallPermission = false,
                            statusMessage = "已调起系统安装器（如提示签名不同，请确认更新包使用同一签名）"
                        )
                    }
                    "已调起系统安装器"
                } else {
                    _state.update {
                        it.copy(
                            needsInstallPermission = true,
                            statusMessage = "请先开启「安装未知应用」权限，返回后再点一次「立即安装」"
                        )
                    }
                    "请先允许安装未知应用"
                }
            },
            onFailure = { err ->
                _state.update {
                    it.copy(errorMessage = err.message ?: "调起安装器失败")
                }
                err.message ?: "调起安装器失败"
            }
        )
    }
}
