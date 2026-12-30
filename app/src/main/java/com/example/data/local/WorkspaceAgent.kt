package com.example.data.local

import java.io.File

sealed class WorkspaceToolCall {
    data class ReadFile(
        val path: String,
        val startLine: Int = 1,
        val endLine: Int? = null
    ) : WorkspaceToolCall()

    data class SearchCode(val query: String) : WorkspaceToolCall()
    data object ListFiles : WorkspaceToolCall()

    fun summaryLabel(): String = when (this) {
        is ReadFile -> {
            val range = if (endLine != null) " (${startLine}-${endLine}行)" else if (startLine > 1) " (从${startLine}行起)" else ""
            "读取 $path$range"
        }
        is SearchCode -> "搜索 \"${if (query.length > 36) query.take(36) + "…" else query}\""
        ListFiles -> "查看目录清单"
    }
}

data class WorkspaceToolResult(
    val call: WorkspaceToolCall,
    val output: String,
    val isError: Boolean = false
)

/**
 * Real local tool executor for extracted ZIP projects inside OmniChat's app sandbox.
 * Supports reading slices of very large files (e.g. 4,000+ lines), searching across files,
 * and listing project structure without sending the entire 800KB archive on every turn.
 */
object WorkspaceAgent {
    const val MAX_AGENT_ROUNDS = 30
    const val DEFAULT_READ_LINES = 1200
    const val MAX_READ_LINES = 1800
    private const val MAX_TOOL_OUTPUT_CHARS = 64_000
    private const val MAX_SEARCH_HITS = 60
    private const val MAX_SEARCH_QUERY_LEN = 80
    private const val MAX_SINGLE_FILE_READ_BYTES = 2L * 1024 * 1024 // 2 MB

    /**
     * Rejects degenerate model-loop search queries like "10000000000000000000..."
     */
    fun isDegenerateQuery(raw: String): Boolean {
        val q = raw.trim()
        if (q.isEmpty() || q.length > MAX_SEARCH_QUERY_LEN) return true
        if (Regex("(.)\\1{9,}").containsMatchIn(q)) return true
        if (q.length >= 16 && q.all { it.isDigit() }) return true
        return false
    }

    /**
     * Fast detector for LLM runaway token-repetition loops (e.g. "00000000..." or repeating the same sentence).
     */
    fun detectRunawayRepetition(text: String): Boolean {
        if (text.length < 60) return false
        // Check tail window for long identical character run (>= 45 same char in a row, excluding whitespace/separators)
        val tail = if (text.length > 1600) text.takeLast(1600) else text
        var runChar = '\u0000'
        var runCount = 0
        for (ch in tail) {
            if (ch == runChar && !ch.isWhitespace() && ch != '-' && ch != '=' && ch != '_' && ch != '*') {
                runCount++
                if (runCount >= 45) return true
            } else {
                runChar = ch
                runCount = 1
            }
        }
        // Check if the same 28+ char phrase appears 3+ times in the tail
        if (tail.length >= 140) {
            val probeLen = 28
            val endSlice = tail.takeLast(probeLen)
            if (endSlice.any { it.isLetterOrDigit() } && !endSlice.all { it == endSlice[0] }) {
                var idx = 0
                var hits = 0
                while (true) {
                    val found = tail.indexOf(endSlice, idx)
                    if (found < 0) break
                    hits++
                    if (hits >= 4) return true
                    idx = found + probeLen
                }
            }
        }
        return false
    }

    private val SEARCHABLE_EXTENSIONS = setOf(
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "go", "rs",
        "c", "h", "cpp", "hpp", "cs", "swift", "rb", "php", "sql", "sh",
        "html", "htm", "css", "scss", "xml", "json", "yaml", "yml", "toml",
        "gradle", "properties", "md", "txt", "csv", "vue", "svelte", "dart", "lua"
    )

    private val XML_TOOL_CALL_REGEX = Regex(
        "<tool_call>\\s*([\\s\\S]*?)\\s*</tool_call>",
        RegexOption.IGNORE_CASE
    )
    private val XML_FUNC_REGEX = Regex(
        "<function=([^>\\r\\n]+)>([\\s\\S]*?)</function>",
        RegexOption.IGNORE_CASE
    )
    private val XML_PARAM_REGEX = Regex(
        "<parameter=([^>\\r\\n]+)>([\\s\\S]*?)</parameter>",
        RegexOption.IGNORE_CASE
    )
    private val COMPACT_READ_REGEX = Regex(
        "<<<READ_FILE:([^>\\r\\n]+)>>>",
        RegexOption.IGNORE_CASE
    )
    private val COMPACT_SEARCH_REGEX = Regex(
        "<<<SEARCH:([^>\\r\\n]+)>>>",
        RegexOption.IGNORE_CASE
    )
    private val COMPACT_LIST_REGEX = Regex(
        "<<<LIST_FILES>>>",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses both Qwen/OpenAI-style XML `<tool_call>` blocks and OmniChat's compact `<<<READ_FILE:...>>>` tags.
     */
    fun parseToolCalls(text: String): List<WorkspaceToolCall> {
        if (text.isBlank()) return emptyList()
        val calls = mutableListOf<WorkspaceToolCall>()

        XML_TOOL_CALL_REGEX.findAll(text).forEach { block ->
            val body = block.groupValues[1]
            val fnMatch = XML_FUNC_REGEX.find(body)
            if (fnMatch != null) {
                val fnName = fnMatch.groupValues[1].trim().lowercase()
                val params = mutableMapOf<String, String>()
                XML_PARAM_REGEX.findAll(fnMatch.groupValues[2]).forEach { pm ->
                    params[pm.groupValues[1].trim().lowercase()] = pm.groupValues[2].trim()
                }
                toToolCall(fnName, params)?.let(calls::add)
            } else {
                // Fallback JSON-style inside <tool_call>{"name":"readCode","arguments":{"path":"..."}}</tool_call>
                val jsonName = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1)?.lowercase()
                val jsonPath = Regex("\"(?:path|file|file_path|filepath)\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1)
                val jsonQuery = Regex("\"(?:query|keyword|pattern|q)\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1)
                val startLine = Regex("\"(?:start_line|startline|from)\"\\s*:\\s*(\\d+)").find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val endLine = Regex("\"(?:end_line|endline|to)\"\\s*:\\s*(\\d+)").find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (jsonName != null) {
                    val params = buildMap {
                        if (jsonPath != null) put("path", jsonPath)
                        if (jsonQuery != null) put("query", jsonQuery)
                        if (startLine != null) put("startline", startLine.toString())
                        if (endLine != null) put("endline", endLine.toString())
                    }
                    toToolCall(jsonName, params)?.let(calls::add)
                }
            }
        }

        COMPACT_READ_REGEX.findAll(text).forEach { m ->
            val raw = m.groupValues[1].trim()
            val rangeMatch = Regex("^(.+):(\\d+)-(\\d+)$").find(raw)
            if (rangeMatch != null) {
                val p = rangeMatch.groupValues[1].trim()
                val s = rangeMatch.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1
                val e = rangeMatch.groupValues[3].toIntOrNull()?.coerceAtLeast(s)
                if (p.isNotBlank()) calls.add(WorkspaceToolCall.ReadFile(p, s, e))
            } else if (raw.isNotBlank()) {
                calls.add(WorkspaceToolCall.ReadFile(raw))
            }
        }

        COMPACT_SEARCH_REGEX.findAll(text).forEach { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank() && !isDegenerateQuery(q)) calls.add(WorkspaceToolCall.SearchCode(q))
        }

        if (COMPACT_LIST_REGEX.containsMatchIn(text)) {
            calls.add(WorkspaceToolCall.ListFiles)
        }

        return calls.distinct().take(6)
    }

    private fun toToolCall(fnName: String, params: Map<String, String>): WorkspaceToolCall? {
        return when {
            fnName.contains("read") || fnName.contains("open") || fnName.contains("view") || fnName.contains("cat") -> {
                val path = params["path"] ?: params["file"] ?: params["file_path"] ?: params["filepath"] ?: params["filename"]
                if (path.isNullOrBlank()) return null
                val start = (params["start_line"] ?: params["startline"] ?: params["offset"] ?: params["from"])
                    ?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val end = (params["end_line"] ?: params["endline"] ?: params["to"])
                    ?.toIntOrNull()?.coerceAtLeast(start)
                val limit = (params["limit"] ?: params["lines"] ?: params["max_lines"])?.toIntOrNull()
                val resolvedEnd = end ?: limit?.let { (start + it - 1).coerceAtLeast(start) }
                WorkspaceToolCall.ReadFile(path.trim(), start, resolvedEnd)
            }
            fnName.contains("search") || fnName.contains("grep") || fnName.contains("find") -> {
                val q = params["query"] ?: params["keyword"] ?: params["pattern"] ?: params["q"] ?: params["text"]
                if (q.isNullOrBlank() || isDegenerateQuery(q)) return null
                WorkspaceToolCall.SearchCode(q.trim())
            }
            fnName.contains("list") || fnName.contains("tree") || fnName.contains("dir") -> {
                WorkspaceToolCall.ListFiles
            }
            else -> null
        }
    }

    fun stripToolCallMarkup(text: String): String {
        return text
            .replace(XML_TOOL_CALL_REGEX, "")
            .replace(COMPACT_READ_REGEX, "")
            .replace(COMPACT_SEARCH_REGEX, "")
            .replace(COMPACT_LIST_REGEX, "")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    fun executeToolCall(projectDir: File, call: WorkspaceToolCall): WorkspaceToolResult {
        if (!projectDir.exists() || !projectDir.isDirectory) {
            return WorkspaceToolResult(call, "本地解压工作区不存在或已被清理。", isError = true)
        }
        return when (call) {
            is WorkspaceToolCall.ReadFile -> executeReadFile(projectDir, call)
            is WorkspaceToolCall.SearchCode -> executeSearchCode(projectDir, call.query)
            WorkspaceToolCall.ListFiles -> executeListFiles(projectDir)
        }
    }

    private fun executeReadFile(projectDir: File, call: WorkspaceToolCall.ReadFile): WorkspaceToolResult {
        val cleanRel = call.path.replace('\\', '/').trim().trimStart('/')
        if (cleanRel.isBlank() || cleanRel.contains("..")) {
            return WorkspaceToolResult(call, "非法路径：$cleanRel", isError = true)
        }
        val rootCanonical = projectDir.canonicalPath + File.separator
        val candidate = File(projectDir, cleanRel)
        val target = when {
            candidate.exists() && candidate.isFile && candidate.canonicalPath.startsWith(rootCanonical) -> candidate
            else -> findFileBySuffix(projectDir, cleanRel, rootCanonical)
        } ?: return WorkspaceToolResult(
            call,
            "未找到文件：$cleanRel（请确认相对路径，或先调用 <<<LIST_FILES>>> 查看清单）",
            isError = true
        )

        val actualRel = target.relativeTo(projectDir).path.replace('\\', '/')
        if (target.length() > MAX_SINGLE_FILE_READ_BYTES) {
            return WorkspaceToolResult(call, "文件过大（超过 2 MB），暂不支持整文件读取：$actualRel", isError = true)
        }

        val allLines = runCatching { target.readLines(Charsets.UTF_8) }.getOrElse {
            return WorkspaceToolResult(call, "无法按 UTF-8 文本读取：$actualRel", isError = true)
        }
        val totalLines = allLines.size
        if (totalLines == 0) {
            return WorkspaceToolResult(call, "文件 `$actualRel` 为空（0 行）。")
        }

        val start = call.startLine.coerceIn(1, totalLines)
        val requestedEnd = call.endLine ?: (start + DEFAULT_READ_LINES - 1)
        val end = requestedEnd.coerceIn(start, (start + MAX_READ_LINES - 1).coerceAtMost(totalLines))

        val sb = StringBuilder()
        sb.append("【文件：$actualRel · 第 $start-$end 行 / 共 $totalLines 行】\n")
        for (lineNum in start..end) {
            val line = allLines[lineNum - 1]
            if (sb.length + line.length + 16 > MAX_TOOL_OUTPUT_CHARS) {
                sb.append("...（本段字符数已达上限，请从第 $lineNum 行继续读取）\n")
                return WorkspaceToolResult(call, sb.toString())
            }
            sb.append(lineNum).append("| ").append(line).append("\n")
        }
        if (end < totalLines) {
            val nextEnd = (end + DEFAULT_READ_LINES).coerceAtMost(totalLines)
            sb.append("【提示：该文件共 $totalLines 行，如需查看后续内容请调用 <<<READ_FILE:$actualRel:${end + 1}-$nextEnd>>>】\n")
        } else {
            sb.append("【已读完文件末尾】\n")
        }
        return WorkspaceToolResult(call, sb.toString())
    }

    private fun findFileBySuffix(root: File, rel: String, rootCanonical: String): File? {
        val targetSuffix = "/${rel.lowercase()}"
        val fileNameLower = rel.substringAfterLast('/').lowercase()
        val files = root.walkTopDown()
            .filter { it.isFile && it.name != ".omnichat_meta.json" && it.canonicalPath.startsWith(rootCanonical) }
            .toList()
        return files.firstOrNull {
            val r = it.relativeTo(root).path.replace('\\', '/').lowercase()
            r == rel.lowercase() || "/$r".endsWith(targetSuffix)
        } ?: files.firstOrNull { it.name.lowercase() == fileNameLower }
    }

    private fun executeSearchCode(projectDir: File, query: String): WorkspaceToolResult {
        val q = query.trim()
        if (q.isEmpty()) return WorkspaceToolResult(WorkspaceToolCall.SearchCode(query), "搜索关键词不能为空", isError = true)
        if (isDegenerateQuery(q)) {
            return WorkspaceToolResult(
                WorkspaceToolCall.SearchCode(q.take(24) + "…"),
                "搜索关键词无效（过长或疑似重复字符），请改用具体的函数名或文件名。",
                isError = true
            )
        }
        val qLower = q.lowercase()
        val hits = mutableListOf<String>()
        val files = projectDir.walkTopDown()
            .filter { it.isFile && it.name != ".omnichat_meta.json" && it.length() <= MAX_SINGLE_FILE_READ_BYTES }
            .sortedBy { it.relativeTo(projectDir).path }

        for (file in files) {
            val ext = file.extension.lowercase()
            if (ext !in SEARCHABLE_EXTENSIONS) continue
            val rel = file.relativeTo(projectDir).path.replace('\\', '/')
            val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrNull() ?: continue
            for (idx in lines.indices) {
                if (lines[idx].lowercase().contains(qLower)) {
                    val snippet = lines[idx].trim().take(160)
                    hits.add("$rel:${idx + 1}: $snippet")
                    if (hits.size >= MAX_SEARCH_HITS) break
                }
            }
            if (hits.size >= MAX_SEARCH_HITS) break
        }
        val text = if (hits.isEmpty()) {
            "在项目文件中未搜到 \"$q\"。"
        } else {
            buildString {
                append("【搜索 \"$q\" 命中 ${hits.size} 条】\n")
                hits.forEach { append(it).append("\n") }
            }
        }
        return WorkspaceToolResult(WorkspaceToolCall.SearchCode(query), text)
    }

    private fun executeListFiles(projectDir: File): WorkspaceToolResult {
        val files = projectDir.walkTopDown()
            .filter { it.isFile && it.name != ".omnichat_meta.json" }
            .sortedBy { it.relativeTo(projectDir).path }
            .toList()
        val sb = StringBuilder()
        sb.append("【项目文件清单 · 共 ${files.size} 个文件】\n")
        files.take(200).forEach { f ->
            val rel = f.relativeTo(projectDir).path.replace('\\', '/')
            val lineInfo = if (f.extension.lowercase() in SEARCHABLE_EXTENSIONS && f.length() <= MAX_SINGLE_FILE_READ_BYTES) {
                val count = runCatching { f.useLines { it.count() } }.getOrDefault(0)
                "${count}行"
            } else "二进制"
            sb.append("- ").append(rel).append(" (").append(formatBytesCompact(f.length())).append(", ").append(lineInfo).append(")\n")
        }
        if (files.size > 200) sb.append("- ...（其余 ${files.size - 200} 个文件已省略）\n")
        return WorkspaceToolResult(WorkspaceToolCall.ListFiles, sb.toString())
    }

    const val FORCE_FINALIZE_PROMPT =
        "【已停止继续读取工具 — 请立刻收尾并输出完整最终结果】\n" +
            "你已经读取了足够多的项目代码，现在不要再调用任何 <<<READ_FILE:...>>> / <<<SEARCH:...>>> / <tool_call> 工具，也不要只停留在思考过程里。\n" +
            "请立刻基于上面已经真实读取到的文件内容，按用户原始要求完整输出：\n" +
            "• 若用户要求的是**安全审计 / 代码分析 / 报告**（未要求改代码）：请直接输出结构清晰的完整中文报告（包含风险等级、具体文件路径与行号、证据片段、整改建议及未读完文件说明），切勿留空。\n" +
            "• 若用户要求的是**修复代码 / 新增功能**：请简明列出问题，并直接用下方协议输出实际修改，让 App 自动重打包新 ZIP：\n" +
            "   • 精准局部补丁（推荐大文件）：\n" +
            "     <<<PATCH:相对路径>>>\n<<<SEARCH>>>\n原有代码片段（须与文件原文完全一致）\n<<<REPLACE>>>\n修改后代码片段\n<<<END_PATCH>>>\n" +
            "   • 整文件替换/新增（适合小文件）：\n" +
            "     <<<FILE:相对路径>>>\n```语言\n完整文件内容\n```\n<<<END_FILE>>>\n"

    fun formatResultsForNextTurn(
        results: List<WorkspaceToolResult>,
        forceFinalize: Boolean = false
    ): String = buildString {
        append("【OmniChat App 本地工作区工具返回结果】\n")
        results.forEach { r ->
            append("\n--- 工具：").append(r.call.summaryLabel()).append(" ---\n")
            append(r.output.trimEnd()).append("\n")
        }
        if (forceFinalize) {
            append("\n").append(FORCE_FINALIZE_PROMPT)
        } else {
            append("\n请基于以上真实文件内容继续：\n")
            append("1) 如仍需查看其他关键文件，可继续调用 <<<READ_FILE:相对路径:起始行-结束行>>> 或 <<<SEARCH:关键词>>>；\n")
            append("2) 如已定位问题并准备修复，请直接用下方精准补丁或整文件协议输出修改，App 会自动应用并重新打包新 ZIP：\n")
            append("   • 精准局部补丁（推荐用于几百~4000行大文件，避免超时与截断）：\n")
            append("     <<<PATCH:相对路径>>>\n<<<SEARCH>>>\n原有代码片段（须与文件原文完全一致）\n<<<REPLACE>>>\n修改后代码片段\n<<<END_PATCH>>>\n")
            append("   • 整文件替换/新增（适合小文件或新文件）：\n")
            append("     <<<FILE:相对路径>>>\n```语言\n完整文件内容\n```\n<<<END_FILE>>>\n")
        }
    }

    fun formatBytesCompact(bytes: Long): String = when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format("%.1fKB", bytes / 1024.0)
        else -> String.format("%.2fMB", bytes / (1024.0 * 1024.0))
    }
}
