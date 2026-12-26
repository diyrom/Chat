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
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class BulletItem(val marker: String, val text: String) : MdBlock()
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
        if (trimmed.startsWith("```")) {
            flushText()
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append("\n")
                codeBuf.append(lines[i])
                i++
            }
            blocks.add(MdBlock.CodeBlock(lang, codeBuf.toString()))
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
    modifier: Modifier = Modifier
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
                    code = block.code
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

@Composable
fun CodeBlockCard(
    language: String,
    code: String,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    var softWrap by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val highlighted = remember(code) { highlightCode(code) }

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
                text = language.lowercase(),
                fontFamily = JetBrainsMono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = SyntaxType,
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
