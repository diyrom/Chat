package com.example.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class WorkspaceItem(
    val id: String,
    val name: String,
    val kind: WorkspaceItemKind,
    val path: String,
    val sizeBytes: Long,
    val fileCount: Int = 1,
    val versionTag: String = "",
    val modifiedAt: Long,
    val changedFiles: List<String> = emptyList(),
    val parentProjectId: String = ""
)

enum class WorkspaceItemKind(val label: String) {
    PROJECT("解压项目"),
    EXPORT_ZIP("修复打包"),
    ATTACHMENT("对话附件"),
    VIDEO("生成视频"),
    CACHE("语音缓存")
}

data class StorageSummary(
    val totalBytes: Long = 0L,
    val workspaceBytes: Long = 0L,
    val exportZipBytes: Long = 0L,
    val attachmentBytes: Long = 0L,
    val videoBytes: Long = 0L,
    val cacheBytes: Long = 0L,
    val projects: List<WorkspaceItem> = emptyList(),
    val exports: List<WorkspaceItem> = emptyList(),
    val attachments: List<WorkspaceItem> = emptyList(),
    val videos: List<WorkspaceItem> = emptyList()
)

data class ZipExtractResult(
    val projectId: String,
    val projectName: String,
    val projectDirPath: String,
    val fileCount: Int,
    val totalBytes: Long,
    val summaryForAi: String
)

data class ParsedFilePatch(
    val relativePath: String,
    val content: String
)

data class RepackResult(
    val exportId: String,
    val zipFileName: String,
    val zipPath: String,
    val sizeBytes: Long,
    val changedFiles: List<String>,
    val versionTag: String,
    val projectId: String
)

object WorkspaceManager {
    private const val MAX_ENTRY_COUNT = 800
    private const val MAX_SINGLE_FILE_BYTES = 8L * 1024 * 1024 // 8 MB
    private const val MAX_TOTAL_EXTRACT_BYTES = 60L * 1024 * 1024 // 60 MB
    private const val MAX_AI_CONTEXT_CHARS = 180_000
    private const val MAX_SINGLE_AI_FILE_CHARS = 40_000
    private const val MAX_SINGLE_AI_FILE_BYTES = 250_000L

    private val IGNORED_DIR_PARTS = setOf(
        "__MACOSX", ".git", "node_modules", ".gradle", "build", "dist", ".idea", "__pycache__"
    )

    private val IGNORED_FILE_NAMES = setOf(".ds_store", "thumbs.db")

    private val READABLE_EXTENSIONS = setOf(
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "go", "rs",
        "c", "h", "cpp", "hpp", "cs", "swift", "rb", "php", "sql", "sh",
        "html", "htm", "css", "scss", "xml", "json", "yaml", "yml", "toml",
        "gradle", "properties", "md", "txt", "csv", "vue", "svelte", "dart", "lua"
    )

    private val FILE_PATCH_REGEX = Regex(
        "<<<FILE:([^>\\r\\n]+)>>>\\s*(?:```[a-zA-Z0-9_+#.-]*\\r?\\n([\\s\\S]*?)```|([\\s\\S]*?))\\s*<<<END_FILE>>>"
    )

    fun workspaceRoot(context: Context): File =
        File(context.filesDir, "workspace").apply { if (!exists()) mkdirs() }

    fun projectsDir(context: Context): File =
        File(workspaceRoot(context), "projects").apply { if (!exists()) mkdirs() }

    fun exportsDir(context: Context): File =
        File(workspaceRoot(context), "exports").apply { if (!exists()) mkdirs() }

    fun attachmentsDir(context: Context): File =
        File(context.filesDir, "attachments").apply { if (!exists()) mkdirs() }

    fun videosDir(context: Context): File =
        File(context.filesDir, "videos").apply { if (!exists()) mkdirs() }

    fun ttsCacheDir(context: Context): File =
        File(context.cacheDir, "tts").apply { if (!exists()) mkdirs() }

    suspend fun extractZipToWorkspace(
        context: Context,
        zipFile: File,
        originalName: String
    ): Result<ZipExtractResult> = withContext(Dispatchers.IO) {
        extractZipToDir(
            zipFile = zipFile,
            projectsRoot = projectsDir(context),
            originalName = originalName
        )
    }

    /**
     * Pure JVM-testable ZIP extractor with strict Zip-Slip and Zip-Bomb guards.
     */
    fun extractZipToDir(
        zipFile: File,
        projectsRoot: File,
        originalName: String
    ): Result<ZipExtractResult> = runCatching {
        if (!zipFile.exists()) error("压缩包文件不存在")
        projectsRoot.mkdirs()

        val projectId = UUID.randomUUID().toString().take(8)
        val cleanBase = originalName
            .substringBeforeLast('.')
            .replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .ifBlank { "project" }
        val targetDir = File(projectsRoot, "${projectId}_${cleanBase}").apply { mkdirs() }
        val canonicalRoot = targetDir.canonicalPath + File.separator

        var entryCount = 0
        var totalBytes = 0L
        val extractedRelativePaths = mutableListOf<String>()

        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRY_COUNT) {
                    error("压缩包文件数超过 $MAX_ENTRY_COUNT 上限，请精简后上传")
                }

                val rawEntryName = entry.name.replace('\\', '/')
                if (shouldIgnoreEntry(rawEntryName)) {
                    zis.closeEntry()
                    continue
                }

                val outFile = File(targetDir, rawEntryName)
                val canonicalDest = outFile.canonicalPath
                // Zip-Slip protection
                if (!canonicalDest.startsWith(canonicalRoot)) {
                    error("检测到不安全的压缩包路径：$rawEntryName")
                }

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    var entryBytes = 0L
                    FileOutputStream(outFile).use { fos ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            entryBytes += read
                            totalBytes += read
                            if (entryBytes > MAX_SINGLE_FILE_BYTES) {
                                error("压缩包内单文件超过 8 MB 限制：$rawEntryName")
                            }
                            if (totalBytes > MAX_TOTAL_EXTRACT_BYTES) {
                                error("压缩包解压后超过 60 MB 安全上限")
                            }
                            fos.write(buf, 0, read)
                        }
                    }
                    extractedRelativePaths.add(rawEntryName.trimStart('/'))
                }
                zis.closeEntry()
            }
        }

        if (extractedRelativePaths.isEmpty()) {
            targetDir.deleteRecursively()
            error("压缩包内没有可解压的文件")
        }

        val summary = buildAiContextFromProject(targetDir, cleanBase, extractedRelativePaths, projectId)
        val meta = JSONObject().apply {
            put("id", projectId)
            put("name", cleanBase)
            put("originalZip", originalName)
            put("fileCount", extractedRelativePaths.size)
            put("totalBytes", totalBytes)
            put("createdAt", System.currentTimeMillis())
        }
        File(targetDir, ".omnichat_meta.json").writeText(meta.toString(), Charsets.UTF_8)

        ZipExtractResult(
            projectId = projectId,
            projectName = cleanBase,
            projectDirPath = targetDir.absolutePath,
            fileCount = extractedRelativePaths.size,
            totalBytes = totalBytes,
            summaryForAi = summary
        )
    }

    private fun shouldIgnoreEntry(path: String): Boolean {
        val parts = path.split('/').filter { it.isNotBlank() }
        if (parts.any { it in IGNORED_DIR_PARTS }) return true
        val fileName = parts.lastOrNull()?.lowercase().orEmpty()
        return fileName in IGNORED_FILE_NAMES
    }

    private val LOW_PRIORITY_EXTENSIONS = setOf("css", "scss", "md", "txt", "csv", "yaml", "yml", "toml", "properties")
    private val SKIPPED_CONTEXT_FILE_NAMES = setOf(
        "license", "license.txt", "license.md", "notice", "changelog.md",
        "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "composer.lock", "cargo.lock"
    )

    private fun isNoisyContextFile(relPath: String): Boolean {
        val lower = relPath.lowercase()
        val fileName = lower.substringAfterLast('/')
        return fileName in SKIPPED_CONTEXT_FILE_NAMES ||
            fileName.endsWith(".min.js") ||
            fileName.endsWith(".min.css") ||
            fileName.endsWith(".map")
    }

    private fun contextPriority(relPath: String): Int {
        val ext = relPath.substringAfterLast('.', "").lowercase()
        return when {
            ext in LOW_PRIORITY_EXTENSIONS -> 1
            else -> 0
        }
    }

    internal fun buildAiContextFromProject(
        rootDir: File,
        projectName: String,
        relPaths: List<String>,
        projectId: String
    ): String {
        val sortedPaths = relPaths.sorted()
        val sb = StringBuilder()
        sb.append("【已由 App 自动解压 ZIP 项目：").append(projectName)
            .append(" · 工作区ID: ").append(projectId)
            .append(" · 共 ").append(sortedPaths.size).append(" 个文件】\n")
        sb.append("目录清单：\n")
        sortedPaths.take(150).forEach { sb.append("- ").append(it).append("\n") }
        if (sortedPaths.size > 150) {
            sb.append("- ...（其余 ").append(sortedPaths.size - 150).append(" 个文件已省略）\n")
        }
        sb.append("\n")

        val prioritizedPaths = sortedPaths.sortedWith(compareBy<String> { contextPriority(it) }.thenBy { it })
        var usedChars = sb.length
        var includedFiles = 0
        val truncatedFiles = mutableListOf<String>()
        val omittedCodeFiles = mutableListOf<String>()

        for (rel in prioritizedPaths) {
            val ext = rel.substringAfterLast('.', "").lowercase()
            if (ext !in READABLE_EXTENSIONS || isNoisyContextFile(rel)) continue
            val f = File(rootDir, rel)
            if (!f.exists() || f.length() > MAX_SINGLE_AI_FILE_BYTES) {
                omittedCodeFiles.add(rel)
                continue
            }
            if (usedChars >= MAX_AI_CONTEXT_CHARS) {
                omittedCodeFiles.add(rel)
                continue
            }
            val content = runCatching { f.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            val wasTruncated = content.length > MAX_SINGLE_AI_FILE_CHARS
            val trimmed = if (wasTruncated) {
                content.take(MAX_SINGLE_AI_FILE_CHARS) + "\n// ... [文件较长已截断]"
            } else content
            if (usedChars + trimmed.length + rel.length + 30 > MAX_AI_CONTEXT_CHARS) {
                omittedCodeFiles.add(rel)
                continue
            }
            sb.append("### ").append(rel).append("\n```").append(ext).append("\n")
            sb.append(trimmed)
            if (!trimmed.endsWith("\n")) sb.append("\n")
            sb.append("```\n\n")
            usedChars = sb.length
            includedFiles++
            if (wasTruncated) truncatedFiles.add(rel)
        }

        if (truncatedFiles.isNotEmpty()) {
            sb.append("【以下文件因较长被截断，未经用户补全请勿整文件覆盖】：")
                .append(truncatedFiles.take(30).joinToString("、"))
                .append("\n")
        }
        if (omittedCodeFiles.isNotEmpty()) {
            sb.append("【以下可读文件因超出上下文预算未附带全文】：")
                .append(omittedCodeFiles.take(40).joinToString("、"))
                .append(if (omittedCodeFiles.size > 40) " 等 ${omittedCodeFiles.size} 个文件" else "")
                .append("\n")
        }

        sb.append("\n【重要说明 — App 本地自动回写打包协议】：\n")
        sb.append("压缩包已由 OmniChat App 在手机本地完整解压并保存原文件；你不需要拥有文件系统、终端或 ZIP 打包权限。\n")
        sb.append("当用户要求“修复并重新打包”时，请不要拒绝说无法解压/打包；只需按下方格式输出你已看到完整内容、需要修改或新增的文件：\n")
        sb.append("<<<FILE:相对路径>>>\n```语言\n完整文件内容\n```\n<<<END_FILE>>>\n")
        sb.append("App 收到上述标记后，会自动把这些文件覆盖到原项目的副本上，保留其余未改动文件，并重新打包出可下载的新 ZIP。\n")
        sb.append("注意：对于上面标明被截断或未附带全文的文件，请不要凭空伪造整文件，可明确列出文件名请用户补充或提供修改建议；其他完整可见的文件可直接按协议输出。\n")
        if (includedFiles == 0) {
            sb.append("（注：未发现可读文本源代码文件，仅附加了目录清单）\n")
        }
        return sb.toString()
    }

    /**
     * Parses AI file patches formatted with <<<FILE:path>>> ... <<<END_FILE>>>.
     */
    fun parseFilePatches(aiResponse: String): List<ParsedFilePatch> {
        return FILE_PATCH_REGEX.findAll(aiResponse).mapNotNull { match ->
            val rawPath = match.groupValues[1].trim().replace('\\', '/').trimStart('/')
            if (rawPath.isBlank() || rawPath.contains("..")) return@mapNotNull null
            val code = (match.groupValues[2].ifEmpty { match.groupValues[3] }).trimEnd('\r', '\n')
            ParsedFilePatch(relativePath = rawPath, content = code)
        }.toList()
    }

    /**
     * Applies parsed file patches to a copy of the latest project directory (never corrupts original),
     * then repacks into a fresh timestamped/versioned .zip file under workspace/exports/.
     */
    suspend fun applyPatchesAndRepack(
        context: Context,
        projectDirPath: String?,
        projectId: String,
        projectName: String,
        patches: List<ParsedFilePatch>
    ): Result<RepackResult> = withContext(Dispatchers.IO) {
        applyPatchesAndRepackToDirs(
            sourceProjectDir = projectDirPath?.let { File(it) }?.takeIf { it.exists() },
            exportsRoot = exportsDir(context),
            projectId = projectId.ifBlank { UUID.randomUUID().toString().take(8) },
            projectName = projectName.ifBlank { "omnichat_fixed" },
            patches = patches
        )
    }

    fun applyPatchesAndRepackToDirs(
        sourceProjectDir: File?,
        exportsRoot: File,
        projectId: String,
        projectName: String,
        patches: List<ParsedFilePatch>
    ): Result<RepackResult> = runCatching {
        if (patches.isEmpty()) error("没有检测到可打包的文件修改")
        exportsRoot.mkdirs()

        val exportId = UUID.randomUUID().toString().take(8)
        val existingVersions = exportsRoot.listFiles()
            ?.count { it.name.endsWith(".zip") && it.name.startsWith("${projectName}_v") } ?: 0
        val versionNum = existingVersions + 1
        val versionTag = "v$versionNum"
        val cleanProjectName = projectName
            .replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .ifBlank { "project" }
        val stagingDir = File(exportsRoot, ".staging_$exportId").apply { mkdirs() }
        val canonicalStaging = stagingDir.canonicalPath + File.separator

        try {
            if (sourceProjectDir != null && sourceProjectDir.exists()) {
                sourceProjectDir.copyRecursively(stagingDir, overwrite = true)
                File(stagingDir, ".omnichat_meta.json").delete()
            }

            val changedFiles = mutableListOf<String>()
            patches.forEach { patch ->
                val outFile = File(stagingDir, patch.relativePath)
                if (!outFile.canonicalPath.startsWith(canonicalStaging)) {
                    error("拒绝写入非法路径：${patch.relativePath}")
                }
                outFile.parentFile?.mkdirs()
                outFile.writeText(patch.content + "\n", Charsets.UTF_8)
                changedFiles.add(patch.relativePath)
            }

            val zipName = "${cleanProjectName}_${versionTag}_${exportId.take(4)}.zip"
            val zipFile = File(exportsRoot, zipName)
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                stagingDir.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file ->
                        val rel = file.relativeTo(stagingDir).path.replace('\\', '/')
                        zos.putNextEntry(ZipEntry(rel))
                        FileInputStream(file).use { fis -> fis.copyTo(zos) }
                        zos.closeEntry()
                    }
            }

            val metaFile = File(exportsRoot, "$zipName.meta.json")
            metaFile.writeText(
                JSONObject().apply {
                    put("exportId", exportId)
                    put("projectId", projectId)
                    put("zipFileName", zipName)
                    put("versionTag", versionTag)
                    put("changedFiles", JSONArray(changedFiles))
                    put("sizeBytes", zipFile.length())
                    put("createdAt", System.currentTimeMillis())
                }.toString(),
                Charsets.UTF_8
            )

            RepackResult(
                exportId = exportId,
                zipFileName = zipName,
                zipPath = zipFile.absolutePath,
                sizeBytes = zipFile.length(),
                changedFiles = changedFiles,
                versionTag = versionTag,
                projectId = projectId
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    suspend fun inspectStorage(context: Context): StorageSummary = withContext(Dispatchers.IO) {
        val projects = projectsDir(context).listFiles()
            ?.filter { it.isDirectory }
            ?.map { dir ->
                val meta = readJsonFile(File(dir, ".omnichat_meta.json"))
                val files = dir.walkTopDown().filter { it.isFile && it.name != ".omnichat_meta.json" }.toList()
                WorkspaceItem(
                    id = meta?.optString("id")?.ifBlank { dir.name } ?: dir.name,
                    name = meta?.optString("name")?.ifBlank { dir.name } ?: dir.name,
                    kind = WorkspaceItemKind.PROJECT,
                    path = dir.absolutePath,
                    sizeBytes = files.sumOf { it.length() },
                    fileCount = files.size,
                    modifiedAt = dir.lastModified()
                )
            }
            ?.sortedByDescending { it.modifiedAt }
            .orEmpty()

        val exports = exportsDir(context).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".zip") }
            ?.map { zip ->
                val meta = readJsonFile(File(zip.parentFile, "${zip.name}.meta.json"))
                val changed = meta?.optJSONArray("changedFiles")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                }.orEmpty()
                WorkspaceItem(
                    id = meta?.optString("exportId")?.ifBlank { zip.name } ?: zip.name,
                    name = zip.name,
                    kind = WorkspaceItemKind.EXPORT_ZIP,
                    path = zip.absolutePath,
                    sizeBytes = zip.length(),
                    fileCount = changed.size,
                    versionTag = meta?.optString("versionTag").orEmpty(),
                    modifiedAt = zip.lastModified(),
                    changedFiles = changed,
                    parentProjectId = meta?.optString("projectId").orEmpty()
                )
            }
            ?.sortedByDescending { it.modifiedAt }
            .orEmpty()

        val attachments = attachmentsDir(context).listFiles()
            ?.filter { it.isFile }
            ?.map { f ->
                WorkspaceItem(
                    id = f.name,
                    name = f.name.substringAfter('_', f.name),
                    kind = WorkspaceItemKind.ATTACHMENT,
                    path = f.absolutePath,
                    sizeBytes = f.length(),
                    modifiedAt = f.lastModified()
                )
            }
            ?.sortedByDescending { it.modifiedAt }
            .orEmpty()

        val videos = videosDir(context).listFiles()
            ?.filter { it.isFile }
            ?.map { f ->
                WorkspaceItem(
                    id = f.name,
                    name = f.name,
                    kind = WorkspaceItemKind.VIDEO,
                    path = f.absolutePath,
                    sizeBytes = f.length(),
                    modifiedAt = f.lastModified()
                )
            }
            ?.sortedByDescending { it.modifiedAt }
            .orEmpty()

        val cacheBytes = ttsCacheDir(context).walkTopDown().filter { it.isFile }.sumOf { it.length() }

        val workspaceBytes = projects.sumOf { it.sizeBytes }
        val exportZipBytes = exports.sumOf { it.sizeBytes }
        val attachmentBytes = attachments.sumOf { it.sizeBytes }
        val videoBytes = videos.sumOf { it.sizeBytes }

        StorageSummary(
            totalBytes = workspaceBytes + exportZipBytes + attachmentBytes + videoBytes + cacheBytes,
            workspaceBytes = workspaceBytes,
            exportZipBytes = exportZipBytes,
            attachmentBytes = attachmentBytes,
            videoBytes = videoBytes,
            cacheBytes = cacheBytes,
            projects = projects,
            exports = exports,
            attachments = attachments,
            videos = videos
        )
    }

    suspend fun deleteItem(path: String): Long = withContext(Dispatchers.IO) {
        val f = File(path)
        if (!f.exists()) return@withContext 0L
        val freed = if (f.isDirectory) {
            f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else f.length()
        if (f.isDirectory) f.deleteRecursively() else f.delete()
        val metaFile = File(f.parentFile, "${f.name}.meta.json")
        if (metaFile.exists()) metaFile.delete()
        freed
    }

    suspend fun pruneKeepLatest(
        context: Context,
        keepLatestExports: Int = 1,
        keepLatestProjects: Int = 1,
        keepLatestAttachments: Int = 2,
        clearTtsCache: Boolean = true
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val summary = inspectStorage(context)
        var count = 0
        var freed = 0L

        summary.exports.drop(keepLatestExports.coerceAtLeast(0)).forEach {
            freed += deleteItem(it.path)
            count++
        }
        summary.projects.drop(keepLatestProjects.coerceAtLeast(0)).forEach {
            freed += deleteItem(it.path)
            count++
        }
        summary.attachments.drop(keepLatestAttachments.coerceAtLeast(0)).forEach {
            freed += deleteItem(it.path)
            count++
        }
        if (clearTtsCache) {
            ttsCacheDir(context).listFiles()?.forEach { f ->
                freed += f.length()
                if (f.delete()) count++
            }
        }
        count to freed
    }

    suspend fun clearTtsCache(context: Context): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        ttsCacheDir(context).listFiles()?.forEach { f ->
            freed += f.length()
            f.delete()
        }
        freed
    }

    suspend fun clearCategory(context: Context, kind: WorkspaceItemKind): Long = withContext(Dispatchers.IO) {
        val summary = inspectStorage(context)
        var freed = 0L
        val targets = when (kind) {
            WorkspaceItemKind.PROJECT -> summary.projects
            WorkspaceItemKind.EXPORT_ZIP -> summary.exports
            WorkspaceItemKind.ATTACHMENT -> summary.attachments
            WorkspaceItemKind.VIDEO -> summary.videos
            WorkspaceItemKind.CACHE -> {
                return@withContext clearTtsCache(context)
            }
        }
        targets.forEach { freed += deleteItem(it.path) }
        freed
    }

    /**
     * Deletes all local attachments, extracted ZIP folders, exported repacked ZIPs, and video files
     * exclusively referenced by [deletedMessages] / [deletedVideoPaths], while preserving anything
     * still referenced by [remainingMessages] or [protectedPaths].
     */
    suspend fun deleteConversationFiles(
        context: Context,
        deletedMessages: List<MessageEntity>,
        remainingMessages: List<MessageEntity>,
        deletedVideoPaths: List<String> = emptyList(),
        protectedPaths: Set<String> = emptySet()
    ): Pair<Int, Long> = withContext(Dispatchers.IO) {
        deleteFilesForMessages(
            deletedMessages = deletedMessages,
            remainingMessages = remainingMessages,
            exportsRoot = exportsDir(context),
            deletedVideoPaths = deletedVideoPaths,
            protectedPaths = protectedPaths
        )
    }

    /**
     * Pure JVM-testable helper to remove files belonging exclusively to deleted messages.
     */
    fun deleteFilesForMessages(
        deletedMessages: List<MessageEntity>,
        remainingMessages: List<MessageEntity>,
        exportsRoot: File,
        deletedVideoPaths: List<String> = emptyList(),
        protectedPaths: Set<String> = emptySet()
    ): Pair<Int, Long> {
        val deletedAttachments = deletedMessages.flatMap {
            com.example.data.model.ChatAttachment.listFromJson(it.attachmentsJson)
        }
        val keptAttachments = remainingMessages.flatMap {
            com.example.data.model.ChatAttachment.listFromJson(it.attachmentsJson)
        }

        val keptPaths = buildSet {
            addAll(protectedPaths)
            keptAttachments.forEach { att ->
                if (att.localPath.isNotBlank()) add(att.localPath)
                if (att.workspaceDirPath.isNotBlank()) add(att.workspaceDirPath)
            }
        }
        val keptProjectIds = keptAttachments
            .filter { it.type == com.example.data.model.AttachmentType.ARCHIVE && it.language.isNotBlank() }
            .map { it.language }
            .toSet()

        val candidatePaths = linkedSetOf<String>()
        val candidateProjectIds = mutableSetOf<String>()
        deletedAttachments.forEach { att ->
            if (att.localPath.isNotBlank() && att.localPath !in keptPaths) {
                candidatePaths.add(att.localPath)
            }
            if (att.workspaceDirPath.isNotBlank() && att.workspaceDirPath !in keptPaths) {
                candidatePaths.add(att.workspaceDirPath)
            }
            if (att.type == com.example.data.model.AttachmentType.ARCHIVE &&
                att.language.isNotBlank() &&
                att.language !in keptProjectIds
            ) {
                candidateProjectIds.add(att.language)
            }
        }
        deletedVideoPaths.forEach { vp ->
            if (vp.isNotBlank() && vp !in keptPaths) {
                candidatePaths.add(vp)
            }
        }

        var deletedCount = 0
        var freedBytes = 0L

        candidatePaths.forEach { path ->
            val f = File(path)
            if (f.exists()) {
                val size = if (f.isDirectory) {
                    f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                } else f.length()
                val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                if (ok) {
                    deletedCount++
                    freedBytes += size
                }
                val metaFile = File(f.parentFile, "${f.name}.meta.json")
                if (metaFile.exists()) metaFile.delete()
            }
        }

        // Remove repacked export ZIPs belonging exclusively to deleted archive projects
        if (candidateProjectIds.isNotEmpty() && exportsRoot.exists()) {
            exportsRoot.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".zip") }
                ?.forEach { zip ->
                    val metaFile = File(zip.parentFile, "${zip.name}.meta.json")
                    val meta = readJsonFile(metaFile)
                    val projectId = meta?.optString("projectId").orEmpty()
                    if (projectId in candidateProjectIds && zip.absolutePath !in keptPaths) {
                        val size = zip.length()
                        if (zip.delete()) {
                            deletedCount++
                            freedBytes += size
                        }
                        if (metaFile.exists()) metaFile.delete()
                    }
                }
        }

        return deletedCount to freedBytes
    }

    suspend fun clearAllUserFiles(context: Context): Pair<Int, Long> = withContext(Dispatchers.IO) {
        pruneKeepLatest(
            context = context,
            keepLatestExports = 0,
            keepLatestProjects = 0,
            keepLatestAttachments = 0,
            clearTtsCache = true
        ).let { (c, f) ->
            val videosFreed = clearCategory(context, WorkspaceItemKind.VIDEO)
            c to (f + videosFreed)
        }
    }

    private fun readJsonFile(file: File): JSONObject? {
        if (!file.exists()) return null
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull()
    }
}
