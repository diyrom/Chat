package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.WrapText
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.browser.WebFetchConfig
import com.example.ui.theme.CodeBgDark
import com.example.ui.theme.CodeHeaderDark
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxDefault
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxType
import kotlinx.coroutines.delay

sealed class MdBlock {
    data class TextBlock(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String, val title: String = "") : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class BulletItem(val marker: String, val text: String) : MdBlock()
    data class ToolStatus(val label: String) : MdBlock()
    data class CardGroup(val group: RichCardGroup) : MdBlock()
    data class CardLoading(val label: String = "正在生成推荐卡片…") : MdBlock()
}

private fun guessLanguageFromPath(path: String): String {
    return when (path.substringAfterLast('.', "").lowercase()) {
        "php" -> "php"
        "kt", "kts" -> "kotlin"
        "java" -> "java"
        "js", "mjs", "cjs" -> "javascript"
        "ts" -> "typescript"
        "tsx" -> "tsx"
        "jsx" -> "jsx"
        "py" -> "python"
        "html", "htm" -> "html"
        "css", "scss" -> "css"
        "json" -> "json"
        "xml" -> "xml"
        "sql" -> "sql"
        "sh", "bash" -> "bash"
        "yaml", "yml" -> "yaml"
        "md" -> "markdown"
        "go" -> "go"
        "rs" -> "rust"
        else -> "code"
    }
}

private fun stripOuterCodeFence(raw: String): Pair<String, String> {
    val lines = raw.trimEnd().lines()
    if (lines.size >= 2 && lines.first().trimStart().startsWith("```") && lines.last().trimStart().startsWith("```")) {
        val lang = lines.first().trimStart().removePrefix("```").trim()
        return lang to lines.subList(1, lines.lastIndex).joinToString("\n")
    }
    return "" to raw.trimEnd()
}

fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val lines = markdown.lines()
    var i = 0
    val textBuf = StringBuilder()

    fun flushText() {
        val t = textBuf.toString().trimEnd()
        if (t.isNotBlank()) blocks.add(MdBlock.TextBlock(t))
        textBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()

        // 1) <<<FILE:path>>> ... <<<END_FILE>>> (even without triple backticks!)
        if (trimmed.startsWith("<<<FILE:") && trimmed.contains(">>>")) {
            flushText()
            val path = trimmed.substringAfter("<<<FILE:").substringBefore(">>>").trim()
            val buf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].contains("<<<END_FILE>>>")) {
                if (buf.isNotEmpty()) buf.append("\n")
                buf.append(lines[i])
                i++
            }
            val (fenceLang, body) = stripOuterCodeFence(buf.toString())
            val lang = fenceLang.ifBlank { guessLanguageFromPath(path) }
            blocks.add(MdBlock.CodeBlock(language = lang, code = body, title = path))
            i++
            continue
        }

        // 2) <<<PATCH:path>>> ... <<<END_PATCH>>>
        if (trimmed.startsWith("<<<PATCH:") && trimmed.contains(">>>")) {
            flushText()
            val path = trimmed.substringAfter("<<<PATCH:").substringBefore(">>>").trim()
            val buf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].contains("<<<END_PATCH>>>")) {
                if (buf.isNotEmpty()) buf.append("\n")
                buf.append(lines[i])
                i++
            }
            blocks.add(
                MdBlock.CodeBlock(
                    language = guessLanguageFromPath(path),
                    code = buf.toString().trimEnd(),
                    title = "补丁 · $path"
                )
            )
            i++
            continue
        }

        // 3) Raw <tool_call>...</tool_call> -> compact status chip instead of ugly XML wall
        if (trimmed.startsWith("<tool_call>", ignoreCase = true)) {
            flushText()
            val xmlBuf = StringBuilder(line)
            i++
            while (i < lines.size && !xmlBuf.toString().contains("</tool_call>", ignoreCase = true)) {
                xmlBuf.append("\n").append(lines[i])
                i++
            }
            if (i < lines.size && !line.contains("</tool_call>", ignoreCase = true)) {
                // include closing line if not already added
                if (!xmlBuf.toString().contains("</tool_call>", ignoreCase = true)) {
                    xmlBuf.append("\n").append(lines[i])
                }
            }
            val pathHint = Regex("<parameter=path>\\s*([^<\\r\\n]+)\\s*</parameter>", RegexOption.IGNORE_CASE)
                .find(xmlBuf.toString())?.groupValues?.getOrNull(1)?.trim()
            val label = if (!pathHint.isNullOrBlank()) "本地工具读取：$pathHint" else "已调用本地项目工具"
            blocks.add(MdBlock.ToolStatus(label))
            i++
            continue
        }

        // 4) Compact workspace tool markers
        if (trimmed.startsWith("<<<READ_FILE:") || trimmed.startsWith("<<<SEARCH:") || trimmed.startsWith("<<<LIST_FILES>>>")) {
            flushText()
            val label = when {
                trimmed.startsWith("<<<READ_FILE:") ->
                    "读取项目文件：${trimmed.substringAfter("<<<READ_FILE:").substringBefore(">>>").trim()}"
                trimmed.startsWith("<<<SEARCH:") ->
                    "搜索代码：${trimmed.substringAfter("<<<SEARCH:").substringBefore(">>>").trim()}"
                else -> "查看项目目录清单"
            }
            blocks.add(MdBlock.ToolStatus(label))
            i++
            continue
        }

        if (trimmed.startsWith("```")) {
            flushText()
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            i++
            var closed = false
            while (i < lines.size) {
                if (lines[i].trimStart().startsWith("```")) {
                    closed = true
                    break
                }
                if (codeBuf.isNotEmpty()) codeBuf.append("\n")
                codeBuf.append(lines[i])
                i++
            }
            val langLower = lang.lowercase()
            if (langLower == "omnicard" || langLower == "card") {
                val parsed = if (closed) parseRichCardGroup(codeBuf.toString()) else null
                when {
                    parsed != null -> blocks.add(MdBlock.CardGroup(parsed))
                    !closed -> blocks.add(MdBlock.CardLoading("正在生成推荐卡片…"))
                    else -> {
                        val fallback = codeBuf.toString().trim()
                        if (fallback.isNotBlank()) {
                            blocks.add(MdBlock.CodeBlock(lang, fallback, title = "推荐卡片数据"))
                        }
                    }
                }
            } else {
                blocks.add(MdBlock.CodeBlock(lang, codeBuf.toString()))
            }
            i++
            continue
        }
        when {
            trimmed.startsWith("### ") -> {
                flushText()
                blocks.add(MdBlock.Heading(3, trimmed.removePrefix("### ")))
            }
            trimmed.startsWith("## ") -> {
                flushText()
                blocks.add(MdBlock.Heading(2, trimmed.removePrefix("## ")))
            }
            trimmed.startsWith("# ") -> {
                flushText()
                blocks.add(MdBlock.Heading(1, trimmed.removePrefix("# ")))
            }
            trimmed.startsWith("> ") -> {
                flushText()
                blocks.add(MdBlock.Quote(trimmed.removePrefix("> ")))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushText()
                blocks.add(MdBlock.BulletItem("•", trimmed.drop(2)))
            }
            Regex("^\\d+\\.\\s+.*").matches(trimmed) -> {
                flushText()
                val num = trimmed.substringBefore(".") + "."
                val rest = trimmed.substringAfter(". ").trimStart()
                blocks.add(MdBlock.BulletItem(num, rest))
            }
            trimmed.isEmpty() -> {
                if (textBuf.isNotEmpty()) {
                    flushText()
                }
            }
            else -> {
                if (textBuf.isNotEmpty()) textBuf.append("\n")
                textBuf.append(line)
            }
        }
        i++
    }
    flushText()
    return blocks
}

@Composable
fun MarkdownMessageBody(
    content: String,
    modifier: Modifier = Modifier,
    onOpenUrl: (String) -> Unit = {},
    imageFetchConfig: WebFetchConfig = WebFetchConfig()
) {
    val blocks = remember(content) { parseMarkdownBlocks(content) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    text = parseInlineMarkdown(block.text),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                    },
                    color = MaterialTheme.colorScheme.onSurface
                )
                is MdBlock.TextBlock -> Text(
                    text = parseInlineMarkdown(block.text),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                is MdBlock.Quote -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(24.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = parseInlineMarkdown(block.text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                is MdBlock.BulletItem -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = block.marker,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = parseInlineMarkdown(block.text),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
                is MdBlock.CodeBlock -> CodeBlockCard(
                    language = block.language.ifBlank { "code" },
                    code = block.code,
                    title = block.title
                )
                is MdBlock.ToolStatus -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = block.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
                is MdBlock.CardGroup -> RichCardStrip(
                    group = block.group,
                    onOpenUrl = onOpenUrl,
                    imageFetchConfig = imageFetchConfig
                )
                is MdBlock.CardLoading -> RichCardLoadingPlaceholder(
                    label = block.label
                )
            }
        }
    }
}

@Composable
private fun parseInlineMarkdown(text: String): AnnotatedString {
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val inlineCodeFg = MaterialTheme.colorScheme.primary
    return remember(text, inlineCodeBg, inlineCodeFg) {
        buildAnnotatedString {
            var i = 0
            while (i < text.length) {
                when {
                    text.startsWith("**", i) -> {
                        val end = text.indexOf("**", i + 2)
                        if (end != -1) {
                            val inner = text.substring(i + 2, end)
                            val startIdx = length
                            append(inner)
                            addStyle(SpanStyle(fontWeight = FontWeight.Bold), startIdx, length)
                            i = end + 2
                        } else {
                            append(text[i]); i++
                        }
                    }
                    text[i] == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end != -1) {
                            val inner = text.substring(i + 1, end)
                            val startIdx = length
                            append(" $inner ")
                            addStyle(
                                SpanStyle(
                                    fontFamily = JetBrainsMono,
                                    fontSize = 13.sp,
                                    color = inlineCodeFg,
                                    background = inlineCodeBg
                                ),
                                startIdx,
                                length
                            )
                            i = end + 1
                        } else {
                            append(text[i]); i++
                        }
                    }
                    text[i] == '*' && i + 1 < text.length && text[i + 1] != ' ' -> {
                        val end = text.indexOf('*', i + 1)
                        if (end != -1 && end > i + 1) {
                            val inner = text.substring(i + 1, end)
                            val startIdx = length
                            append(inner)
                            addStyle(SpanStyle(fontStyle = FontStyle.Italic), startIdx, length)
                            i = end + 1
                        } else {
                            append(text[i]); i++
                        }
                    }
                    else -> {
                        append(text[i]); i++
                    }
                }
            }
        }
    }
}

private const val MAX_HIGHLIGHT_CHARS = 14_000
private const val MAX_HIGHLIGHT_LINES = 350
private const val COLLAPSE_THRESHOLD_LINES = 120
private const val COLLAPSE_PREVIEW_LINES = 80
private const val MAX_RENDER_LINES_EXPANDED = 800

@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    modifier: Modifier = Modifier,
    title: String = ""
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    var softWrap by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val allLines = remember(code) { code.lines() }
    val lineCount = allLines.size
    val isVeryLong = lineCount > COLLAPSE_THRESHOLD_LINES
    val displayCode = remember(code, expanded) {
        when {
            !isVeryLong -> code
            !expanded -> allLines.take(COLLAPSE_PREVIEW_LINES).joinToString("\n")
            lineCount > MAX_RENDER_LINES_EXPANDED ->
                allLines.take(MAX_RENDER_LINES_EXPANDED).joinToString("\n") +
                    "\n\n// ...（共 $lineCount 行，为防止页面卡顿仅展示前 $MAX_RENDER_LINES_EXPANDED 行，点右上角复制可获取全部代码）"
            else -> code
        }
    }
    val shouldHighlight = displayCode.length <= MAX_HIGHLIGHT_CHARS &&
        (if (!expanded && isVeryLong) COLLAPSE_PREVIEW_LINES else lineCount) <= MAX_HIGHLIGHT_LINES
    val highlighted = remember(displayCode, shouldHighlight) {
        if (shouldHighlight) highlightCode(displayCode) else AnnotatedString(displayCode)
    }
    val headerLabel = remember(language, title, lineCount) {
        val base = if (title.isNotBlank()) "$title · ${language.lowercase()}" else language.lowercase()
        if (lineCount > 20) "$base ($lineCount 行)" else base
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .background(CodeBgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeHeaderDark)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = headerLabel,
                fontFamily = JetBrainsMono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = SyntaxType,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { softWrap = !softWrap }
            ) {
                Icon(
                    imageVector = Icons.Rounded.WrapText,
                    contentDescription = "切换自动换行",
                    tint = if (softWrap) SyntaxType else SyntaxComment,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(code))
                    copied = true
                }
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = "复制代码",
                    tint = if (copied) SyntaxString else SyntaxDefault,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        val scrollModifier = if (softWrap) Modifier else Modifier.horizontalScroll(rememberScrollState())
        Text(
            text = highlighted,
            fontFamily = JetBrainsMono,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            color = SyntaxDefault,
            modifier = Modifier
                .fillMaxWidth()
                .then(scrollModifier)
                .padding(14.dp)
        )
        if (isVeryLong) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CodeHeaderDark)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起代码" else "展开代码",
                    tint = SyntaxType,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (expanded) {
                        "收起代码"
                    } else if (lineCount > MAX_RENDER_LINES_EXPANDED) {
                        "展开预览（前 $MAX_RENDER_LINES_EXPANDED / 共 $lineCount 行）"
                    } else {
                        "展开全部 $lineCount 行"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = SyntaxType
                )
            }
        }
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "override",
    "private", "public", "protected", "internal", "return", "if", "else", "when", "for", "while",
    "do", "try", "catch", "finally", "import", "package", "suspend", "async", "await", "def",
    "function", "const", "let", "export", "from", "true", "false", "null", "None", "True",
    "False", "struct", "fn", "pub", "impl", "match", "SELECT", "FROM", "WHERE", "INSERT", "UPDATE"
)

private fun highlightCode(code: String): AnnotatedString = buildAnnotatedString {
    val lines = code.lines()
    lines.forEachIndexed { lineIdx, line ->
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("//") || trimmed.startsWith("# ") || trimmed.startsWith("-- ") -> {
                val start = length
                append(line)
                addStyle(SpanStyle(color = SyntaxComment, fontStyle = FontStyle.Italic), start, length)
            }
            else -> {
                var i = 0
                while (i < line.length) {
                    val ch = line[i]
                    when {
                        ch == '"' || ch == '\'' -> {
                            val start = length
                            val quote = ch
                            append(ch); i++
                            while (i < line.length) {
                                append(line[i])
                                if (line[i] == '\\' && i + 1 < line.length) {
                                    i++; append(line[i])
                                } else if (line[i] == quote) {
                                    i++; break
                                }
                                i++
                            }
                            addStyle(SpanStyle(color = SyntaxString), start, length)
                        }
                        ch.isDigit() -> {
                            val start = length
                            while (i < line.length && (line[i].isDigit() || line[i] == '.')) {
                                append(line[i]); i++
                            }
                            addStyle(SpanStyle(color = SyntaxNumber), start, length)
                        }
                        ch.isLetter() || ch == '_' -> {
                            val start = length
                            val wStart = i
                            while (i < line.length && (line[i].isLetterOrDigit() || line[i] == '_')) i++
                            val word = line.substring(wStart, i)
                            append(word)
                            when {
                                word in CODE_KEYWORDS -> addStyle(SpanStyle(color = SyntaxKeyword, fontWeight = FontWeight.Medium), start, length)
                                word.first().isUpperCase() -> addStyle(SpanStyle(color = SyntaxType), start, length)
                            }
                        }
                        else -> {
                            append(ch); i++
                        }
                    }
                }
            }
        }
        if (lineIdx < lines.lastIndex) append("\n")
    }
}

@Composable
fun ReasoningAccordion(
    reasoning: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        tonalElevation = 1.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Psychology,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isStreaming) "正在深度思考..." else "深度思考过程",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起思考" else "展开思考",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = reasoning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                )
            }
        }
    }
}
