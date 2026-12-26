package com.example.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.example.data.model.AttachmentType
import com.example.data.model.ChatAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object AttachmentHelper {
    private const val MAX_IMAGE_DIM = 1280
    private const val MAX_TEXT_CHARS = 120_000
    private const val MAX_BINARY_BYTES = 8 * 1024 * 1024L // 8 MB inline safety guard

    private val CODE_EXTENSIONS = mapOf(
        "kt" to "kotlin", "kts" to "kotlin", "java" to "java",
        "py" to "python", "js" to "javascript", "jsx" to "jsx",
        "ts" to "typescript", "tsx" to "tsx", "go" to "go",
        "rs" to "rust", "c" to "c", "h" to "c",
        "cpp" to "cpp", "hpp" to "cpp", "cc" to "cpp",
        "cs" to "csharp", "swift" to "swift", "rb" to "ruby",
        "php" to "php", "sql" to "sql", "sh" to "bash",
        "bash" to "bash", "zsh" to "bash", "html" to "html",
        "htm" to "html", "css" to "css", "scss" to "scss",
        "xml" to "xml", "json" to "json", "yaml" to "yaml",
        "yml" to "yaml", "toml" to "toml", "gradle" to "groovy",
        "dart" to "dart", "vue" to "vue", "svelte" to "svelte",
        "lua" to "lua", "r" to "r", "dockerfile" to "dockerfile"
    )

    private val TEXT_DOC_EXTENSIONS = setOf("txt", "md", "markdown", "csv", "tsv", "log", "ini", "conf", "env")

    private fun attachmentDir(context: Context): File {
        return File(context.filesDir, "attachments").apply { if (!exists()) mkdirs() }
    }

    fun detectLanguage(fileName: String): String {
        val lower = fileName.lowercase()
        if (lower == "dockerfile") return "dockerfile"
        val ext = lower.substringAfterLast('.', "")
        return CODE_EXTENSIONS[ext] ?: ""
    }

    fun isCodeFile(fileName: String): Boolean = detectLanguage(fileName).isNotEmpty()

    suspend fun importUri(
        context: Context,
        uri: Uri,
        forceType: AttachmentType? = null
    ): Result<ChatAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val displayName = queryFileName(context, uri) ?: "attachment_${System.currentTimeMillis()}"
            val mimeType = resolver.getType(uri) ?: guessMimeFromName(displayName)
            val ext = displayName.substringAfterLast('.', "").lowercase()
            val detectedType = when {
                ext == "zip" || mimeType == "application/zip" || mimeType == "application/x-zip-compressed" ->
                    AttachmentType.ARCHIVE
                forceType != null -> forceType
                mimeType.startsWith("image/") -> AttachmentType.IMAGE
                isCodeFile(displayName) -> AttachmentType.CODE
                else -> AttachmentType.DOCUMENT
            }

            val id = UUID.randomUUID().toString()
            val safeFileName = "${id.take(8)}_${displayName.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")}"
            val outFile = File(attachmentDir(context), safeFileName)

            when (detectedType) {
                AttachmentType.IMAGE -> {
                    val bytes = compressImage(context, uri)
                    FileOutputStream(outFile).use { it.write(bytes) }
                    ChatAttachment(
                        id = id,
                        name = displayName,
                        mimeType = "image/jpeg",
                        type = AttachmentType.IMAGE,
                        sizeBytes = bytes.size.toLong(),
                        localPath = outFile.absolutePath
                    )
                }

                AttachmentType.ARCHIVE -> {
                    val rawBytes = resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > 25 * 1024 * 1024L) {
                                error("ZIP 文件超过 25 MB 限制")
                            }
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    } ?: error("无法读取 ZIP 文件")
                    FileOutputStream(outFile).use { it.write(rawBytes) }

                    val extract = WorkspaceManager.extractZipToWorkspace(context, outFile, displayName)
                        .getOrElse { throw it }

                    ChatAttachment(
                        id = id,
                        name = displayName,
                        mimeType = "application/zip",
                        type = AttachmentType.ARCHIVE,
                        sizeBytes = rawBytes.size.toLong(),
                        localPath = outFile.absolutePath,
                        language = extract.projectId,
                        lineCount = extract.fileCount,
                        textContent = extract.summaryForAi,
                        workspaceDirPath = extract.projectDirPath
                    )
                }

                AttachmentType.CODE, AttachmentType.DOCUMENT -> {
                    val isTextLike = detectedType == AttachmentType.CODE ||
                        mimeType.startsWith("text/") ||
                        mimeType.contains("json") ||
                        mimeType.contains("xml") ||
                        ext in TEXT_DOC_EXTENSIONS

                    val rawBytes = resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_BINARY_BYTES) {
                                error("文件超过 8 MB 限制，请拆分或压缩后重试")
                            }
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    } ?: error("无法读取选中的文件")

                    FileOutputStream(outFile).use { it.write(rawBytes) }

                    val textContent = if (isTextLike) {
                        val decoded = String(rawBytes, Charsets.UTF_8)
                        if (decoded.length > MAX_TEXT_CHARS) {
                            decoded.take(MAX_TEXT_CHARS) + "\n\n... [内容过长，已自动截取前 $MAX_TEXT_CHARS 字符]"
                        } else decoded
                    } else ""

                    val lineCount = if (textContent.isNotEmpty()) textContent.count { it == '\n' } + 1 else 0
                    val language = detectLanguage(displayName).ifEmpty { if (ext == "md") "markdown" else "" }

                    ChatAttachment(
                        id = id,
                        name = displayName,
                        mimeType = mimeType,
                        type = detectedType,
                        sizeBytes = rawBytes.size.toLong(),
                        localPath = outFile.absolutePath,
                        language = language,
                        lineCount = lineCount,
                        textContent = textContent
                    )
                }
            }
        }
    }

    suspend fun createPastedCodeAttachment(
        context: Context,
        fileName: String,
        language: String,
        code: String
    ): ChatAttachment = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val cleanName = fileName.trim().ifEmpty { "snippet.${extensionForLanguage(language)}" }
        val outFile = File(attachmentDir(context), "${id.take(8)}_$cleanName")
        val bytes = code.toByteArray(Charsets.UTF_8)
        outFile.writeBytes(bytes)
        ChatAttachment(
            id = id,
            name = cleanName,
            mimeType = "text/plain",
            type = AttachmentType.CODE,
            sizeBytes = bytes.size.toLong(),
            localPath = outFile.absolutePath,
            language = language,
            lineCount = code.count { it == '\n' } + 1,
            textContent = if (code.length > MAX_TEXT_CHARS) code.take(MAX_TEXT_CHARS) else code
        )
    }

    fun readFileAsBase64(localPath: String): String? {
        return runCatching {
            val file = File(localPath)
            if (!file.exists()) return null
            Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun compressImage(context: Context, uri: Uri): ByteArray {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_DIM || bounds.outHeight / sample > MAX_IMAGE_DIM) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: error("无法解析图片")

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun queryFileName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun guessMimeFromName(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "xml" -> "application/xml"
            else -> "text/plain"
        }
    }

    private fun extensionForLanguage(lang: String): String = when (lang.lowercase()) {
        "kotlin" -> "kt"
        "java" -> "java"
        "python" -> "py"
        "javascript" -> "js"
        "typescript" -> "ts"
        "go" -> "go"
        "rust" -> "rs"
        "cpp", "c++" -> "cpp"
        "c" -> "c"
        "csharp" -> "cs"
        "swift" -> "swift"
        "sql" -> "sql"
        "html" -> "html"
        "css" -> "css"
        "json" -> "json"
        "xml" -> "xml"
        "yaml" -> "yaml"
        "bash", "shell" -> "sh"
        else -> "txt"
    }
}
