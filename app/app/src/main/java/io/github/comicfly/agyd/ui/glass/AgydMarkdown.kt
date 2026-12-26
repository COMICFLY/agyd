package io.github.comicfly.agyd.ui.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class TaskItemStatus {
    DONE,
    IN_PROGRESS,
    PENDING,
    CANCELLED,
    FAILED
}

enum class CalloutKind {
    NOTE,
    TIP,
    IMPORTANT,
    WARNING,
    CAUTION
}

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Callout(val kind: CalloutKind, val body: String) : MarkdownBlock
    data class Blockquote(val text: String) : MarkdownBlock
    data class TaskList(val items: List<TaskEntry>) : MarkdownBlock
    data class DetailsBlock(val summary: String, val body: String) : MarkdownBlock
    data class BulletList(val items: List<ListEntry>) : MarkdownBlock
    data class OrderedList(val items: List<OrderedEntry>) : MarkdownBlock
    data object HorizontalRule : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock

    data class TaskEntry(val indent: Int, val status: TaskItemStatus, val text: String)
    data class ListEntry(val indent: Int, val text: String)
    data class OrderedEntry(val indent: Int, val marker: String, val text: String)
}

private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")
private val TASK_REGEX = Regex("""^(\s*)(?:[-*+]|\d+[.)])\s+\[([ xX/~!\->•·●*✓✔☑✗✘×])\]\s+(.*)$""")
private val CALLOUT_HEADER_REGEX = Regex("""^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
private val DETAILS_OPEN_REGEX = Regex("""^<details(?:\s+open)?>\s*$""", RegexOption.IGNORE_CASE)
private val SUMMARY_INLINE_REGEX = Regex("""<summary>(.*?)</summary>""", RegexOption.IGNORE_CASE)
private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(.*)$""")
private val ORDERED_REGEX = Regex("""^(\s*)(\d+[.)])\s+(.*)$""")
private val HR_REGEX = Regex("""^\s*(?:(?:-\s*){3,}|(?:\*\s*){3,}|(?:_\s*){3,})$""")
private val TABLE_SEP_REGEX = Regex("""^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$""")

/**
 * Pure Kotlin block-level Markdown parser designed to be resilient against
 * partial/streaming LLM output (e.g. unclosed code fences or incomplete tables).
 */
fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    if (markdown.isBlank()) return emptyList()
    val lines = markdown.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // 1. Fenced code block (``` or ~~~)
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            val fence = if (trimmed.startsWith("```")) "```" else "~~~"
            val lang = trimmed.removePrefix(fence).trim().takeIf { it.isNotEmpty() }
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size) {
                if (lines[i].trimStart().startsWith(fence)) {
                    i++
                    break
                }
                codeLines.add(lines[i])
                i++
            }
            blocks.add(MarkdownBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n")))
            continue
        }

        // 2. Horizontal rule
        if (HR_REGEX.matches(line)) {
            blocks.add(MarkdownBlock.HorizontalRule)
            i++
            continue
        }

        // 3. ATX Heading
        val headingMatch = HEADING_REGEX.matchEntire(trimmed)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length.coerceIn(1, 4)
            val text = headingMatch.groupValues[2].trimEnd('#').trim()
            blocks.add(MarkdownBlock.Heading(level, text))
            i++
            continue
        }

        // 4. Table (header row + separator row)
        if (line.contains('|') && i + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[i + 1])) {
            val headers = splitTableRow(line)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].contains('|') && lines[i].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[i]))
                i++
            }
            blocks.add(MarkdownBlock.Table(headers, rows))
            continue
        }

        // 4.5. Collapsible <details> block
        if (DETAILS_OPEN_REGEX.matches(trimmed)) {
            i++
            var summary = "展开详情"
            val bodyLines = mutableListOf<String>()
            while (i < lines.size) {
                val cur = lines[i]
                val curTrim = cur.trim()
                if (curTrim.equals("</details>", ignoreCase = true)) {
                    i++
                    break
                }
                val sumMatch = SUMMARY_INLINE_REGEX.find(curTrim)
                if (sumMatch != null && bodyLines.isEmpty()) {
                    summary = sumMatch.groupValues[1].trim().ifEmpty { summary }
                    val remainder = curTrim.replace(SUMMARY_INLINE_REGEX, "").trim()
                    if (remainder.isNotEmpty()) bodyLines.add(remainder)
                } else {
                    bodyLines.add(cur)
                }
                i++
            }
            blocks.add(MarkdownBlock.DetailsBlock(summary = summary, body = bodyLines.joinToString("\n").trim()))
            continue
        }

        // 5. Blockquote or GitHub/Antigravity Callout Alert (> [!NOTE], > [!WARNING], ...)
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                quoteLines.add(lines[i].trimStart().removePrefix(">").removePrefix(" "))
                i++
            }
            val firstLine = quoteLines.firstOrNull()?.trim().orEmpty()
            val calloutMatch = CALLOUT_HEADER_REGEX.matchEntire(firstLine)
            if (calloutMatch != null) {
                val kind = when (calloutMatch.groupValues[1].uppercase()) {
                    "TIP" -> CalloutKind.TIP
                    "IMPORTANT" -> CalloutKind.IMPORTANT
                    "WARNING" -> CalloutKind.WARNING
                    "CAUTION" -> CalloutKind.CAUTION
                    else -> CalloutKind.NOTE
                }
                val restFirst = calloutMatch.groupValues[2].trim()
                val bodyParts = buildList {
                    if (restFirst.isNotEmpty()) add(restFirst)
                    addAll(quoteLines.drop(1))
                }
                blocks.add(MarkdownBlock.Callout(kind = kind, body = bodyParts.joinToString("\n").trim()))
            } else {
                blocks.add(MarkdownBlock.Blockquote(quoteLines.joinToString("\n")))
            }
            continue
        }

        // 5.5. GFM Task list / Todolist (- [x], - [ ], - [/], - [-], - [!])
        if (TASK_REGEX.matches(line)) {
            val entries = mutableListOf<MarkdownBlock.TaskEntry>()
            while (i < lines.size) {
                val m = TASK_REGEX.matchEntire(lines[i]) ?: break
                val indent = (m.groupValues[1].length / 2).coerceIn(0, 3)
                val marker = m.groupValues[2]
                val status = when (marker) {
                    "x", "X", "✓", "✔", "☑" -> TaskItemStatus.DONE
                    "/", "~", ">", "•", "·", "●", "*" -> TaskItemStatus.IN_PROGRESS
                    "-" -> TaskItemStatus.CANCELLED
                    "!", "✗", "✘", "×" -> TaskItemStatus.FAILED
                    else -> TaskItemStatus.PENDING
                }
                entries.add(MarkdownBlock.TaskEntry(indent, status, m.groupValues[3].trim()))
                i++
            }
            blocks.add(MarkdownBlock.TaskList(entries))
            continue
        }

        // 6. Unordered list (stop if a GFM task item begins)
        if (BULLET_REGEX.matches(line)) {
            val entries = mutableListOf<MarkdownBlock.ListEntry>()
            while (i < lines.size) {
                if (TASK_REGEX.matches(lines[i])) break
                val m = BULLET_REGEX.matchEntire(lines[i]) ?: break
                val indent = (m.groupValues[1].length / 2).coerceIn(0, 3)
                entries.add(MarkdownBlock.ListEntry(indent, m.groupValues[2].trim()))
                i++
            }
            blocks.add(MarkdownBlock.BulletList(entries))
            continue
        }

        // 7. Ordered list (stop if a GFM task item begins)
        if (ORDERED_REGEX.matches(line)) {
            val entries = mutableListOf<MarkdownBlock.OrderedEntry>()
            while (i < lines.size) {
                if (TASK_REGEX.matches(lines[i])) break
                val m = ORDERED_REGEX.matchEntire(lines[i]) ?: break
                val indent = (m.groupValues[1].length / 2).coerceIn(0, 3)
                entries.add(MarkdownBlock.OrderedEntry(indent, m.groupValues[2], m.groupValues[3].trim()))
                i++
            }
            blocks.add(MarkdownBlock.OrderedList(entries))
            continue
        }

        // 8. Paragraph (accumulate contiguous plain lines until next block starter)
        val paraLines = mutableListOf<String>()
        while (i < lines.size) {
            val cur = lines[i]
            val curTrim = cur.trim()
            if (curTrim.isEmpty()) break
            if (curTrim.startsWith("```") || curTrim.startsWith("~~~")) break
            if (DETAILS_OPEN_REGEX.matches(curTrim)) break
            if (HEADING_REGEX.matches(curTrim) || HR_REGEX.matches(cur)) break
            if (curTrim.startsWith(">") || TASK_REGEX.matches(cur) || BULLET_REGEX.matches(cur) || ORDERED_REGEX.matches(cur)) break
            if (cur.contains('|') && i + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[i + 1])) break
            paraLines.add(cur)
            i++
        }
        if (paraLines.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paraLines.joinToString("\n")))
        } else {
            i++
        }
    }

    return blocks
}

private fun splitTableRow(row: String): List<String> {
    return row.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split("|")
        .map { it.trim() }
}

/**
 * Inline Markdown parser supporting bold, italic, bold-italic, strikethrough,
 * inline code, and clickable links.
 */
fun parseInlineMarkdown(
    text: String,
    primaryColor: Color,
    codeBgColor: Color,
    codeFgColor: Color,
    onFileLinkClick: ((path: String, name: String) -> Unit)? = null
): AnnotatedString = buildAnnotatedString {
    var i = 0
    val len = text.length
    while (i < len) {
        // Inline code: `...`
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        background = codeBgColor,
                        color = codeFgColor
                    )
                ) {
                    append(" ${text.substring(i + 1, end)} ")
                }
                i = end + 1
                continue
            }
        }

        // Link: [label](url) (supports http/https clickable links and file:// / conversation:// styled pills)
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < len && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = primaryColor,
                                        textDecoration = TextDecoration.Underline,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            )
                        ) {
                            append(label)
                        }
                        i = closeParen + 1
                        continue
                    } else if (url.startsWith("file://") || url.startsWith("conversation://")) {
                        val pillStyle = SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            background = primaryColor.copy(alpha = 0.10f),
                            color = primaryColor,
                            fontWeight = FontWeight.Medium
                        )
                        if (url.startsWith("file://") && onFileLinkClick != null) {
                            val decodedRaw = runCatching {
                                java.net.URLDecoder.decode(url, "UTF-8")
                            }.getOrDefault(url).substringBefore('#')
                            val decodedPath = when {
                                decodedRaw.startsWith("file:///") -> {
                                    val rest = decodedRaw.removePrefix("file:///")
                                    if (rest.length >= 2 && rest[1] == ':') rest else "/$rest"
                                }
                                else -> decodedRaw.removePrefix("file://")
                            }
                            val fileName = label.trim().ifBlank {
                                decodedPath.replace('\\', '/').substringAfterLast('/').ifBlank { decodedPath }
                            }
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = "file_link",
                                    styles = TextLinkStyles(style = pillStyle),
                                    linkInteractionListener = {
                                        onFileLinkClick(decodedPath, fileName)
                                    }
                                )
                            ) {
                                append(" $label ")
                            }
                        } else {
                            withStyle(pillStyle) {
                                append(" $label ")
                            }
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        // Highlight: ==...==
        if (text.startsWith("==", i)) {
            val end = text.indexOf("==", i + 2)
            if (end > i + 2) {
                withStyle(
                    SpanStyle(
                        background = primaryColor.copy(alpha = 0.16f),
                        fontWeight = FontWeight.Medium
                    )
                ) {
                    append(text.substring(i + 2, end))
                }
                i = end + 2
                continue
            }
        }

        // Bold + Italic: ***...***
        if (text.startsWith("***", i)) {
            val end = text.indexOf("***", i + 3)
            if (end > i + 3) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                    append(text.substring(i + 3, end))
                }
                i = end + 3
                continue
            }
        }

        // Bold: **...** or __...__
        if (text.startsWith("**", i) || text.startsWith("__", i)) {
            val marker = text.substring(i, i + 2)
            val end = text.indexOf(marker, i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(
                        parseInlineMarkdown(
                            text.substring(i + 2, end),
                            primaryColor,
                            codeBgColor,
                            codeFgColor,
                            onFileLinkClick
                        )
                    )
                }
                i = end + 2
                continue
            }
        }

        // Strikethrough: ~~...~~
        if (text.startsWith("~~", i)) {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    append(text.substring(i + 2, end))
                }
                i = end + 2
                continue
            }
        }

        // Italic: *...* (single asterisk, not followed by space)
        if (text[i] == '*' && i + 1 < len && text[i + 1] != ' ' && text[i + 1] != '*') {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1 && text[end - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(text.substring(i + 1, end))
                }
                i = end + 1
                continue
            }
        }

        append(text[i])
        i++
    }
}

@Composable
fun AgydMarkdownText(
    markdown: String,
    isStreaming: Boolean = false,
    modifier: Modifier = Modifier,
    onFileLinkClick: ((path: String, name: String) -> Unit)? = null
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val codeBg = onSurface.copy(alpha = 0.08f)
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = 0.45f)

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val (size, weight) = when (block.level) {
                            1 -> 19.sp to FontWeight.Bold
                            2 -> 17.sp to FontWeight.Bold
                            3 -> 15.5.sp to FontWeight.SemiBold
                            else -> 14.5.sp to FontWeight.SemiBold
                        }
                        val annotated = remember(block.text, primary, codeBg, onSurface, onFileLinkClick) {
                            parseInlineMarkdown(block.text, primary, codeBg, onSurface, onFileLinkClick)
                        }
                        Text(
                            text = annotated,
                            fontSize = size,
                            lineHeight = (size.value + 7f).sp,
                            fontWeight = weight,
                            color = onSurface,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }

                    is MarkdownBlock.CodeBlock -> {
                        MarkdownCodeBlockCard(
                            language = block.language,
                            code = block.code
                        )
                    }

                    is MarkdownBlock.Table -> {
                        MarkdownTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            primary = primary,
                            onSurface = onSurface,
                            codeBg = codeBg,
                            outline = outline
                        )
                    }

                    is MarkdownBlock.Callout -> {
                        MarkdownCalloutCard(
                            kind = block.kind,
                            body = block.body,
                            primary = primary,
                            onSurface = onSurface,
                            codeBg = codeBg
                        )
                    }

                    is MarkdownBlock.TaskList -> {
                        MarkdownTaskListCard(
                            items = block.items,
                            primary = primary,
                            onSurface = onSurface,
                            muted = muted,
                            codeBg = codeBg,
                            outline = outline,
                            onFileLinkClick = onFileLinkClick
                        )
                    }

                    is MarkdownBlock.DetailsBlock -> {
                        MarkdownDetailsCard(
                            summary = block.summary,
                            body = block.body,
                            onSurface = onSurface,
                            muted = muted,
                            outline = outline
                        )
                    }

                    is MarkdownBlock.Blockquote -> {
                        val annotated = remember(block.text, primary, codeBg, onSurface, onFileLinkClick) {
                            parseInlineMarkdown(block.text, primary, codeBg, onSurface, onFileLinkClick)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(10.dp))
                                .background(primary.copy(alpha = 0.06f))
                                .padding(vertical = 8.dp, horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(primary.copy(alpha = 0.65f))
                            )
                            Text(
                                text = annotated,
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = muted
                            )
                        }
                    }

                    is MarkdownBlock.BulletList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            block.items.forEach { entry ->
                                val annotated = remember(entry.text, primary, codeBg, onSurface, onFileLinkClick) {
                                    parseInlineMarkdown(entry.text, primary, codeBg, onSurface, onFileLinkClick)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (entry.indent * 14).dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = if (entry.indent == 0) "•" else "◦",
                                        fontSize = 14.5.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = primary
                                    )
                                    Text(
                                        text = annotated,
                                        fontSize = 14.5.sp,
                                        lineHeight = 22.sp,
                                        color = onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    is MarkdownBlock.OrderedList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            block.items.forEach { entry ->
                                val annotated = remember(entry.text, primary, codeBg, onSurface, onFileLinkClick) {
                                    parseInlineMarkdown(entry.text, primary, codeBg, onSurface, onFileLinkClick)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (entry.indent * 14).dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = entry.marker,
                                        fontSize = 14.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = primary
                                    )
                                    Text(
                                        text = annotated,
                                        fontSize = 14.5.sp,
                                        lineHeight = 22.sp,
                                        color = onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    MarkdownBlock.HorizontalRule -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .height(1.dp)
                                .background(outline)
                        )
                    }

                    is MarkdownBlock.Paragraph -> {
                        val annotated = remember(block.text, primary, codeBg, onSurface, onFileLinkClick) {
                            parseInlineMarkdown(block.text, primary, codeBg, onSurface, onFileLinkClick)
                        }
                        Text(
                            text = annotated,
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                            color = onSurface
                        )
                    }
                }
            }

            if (isStreaming) {
                Text(
                    text = "▍",
                    fontSize = 12.sp,
                    color = primary
                )
            }
        }
    }
}

@Composable
fun TaskStatusGlyph(
    status: TaskItemStatus,
    primaryColor: Color,
    mutedColor: Color,
    modifier: Modifier = Modifier
) {
    val doneColor = Color(0xFF22C55E)
    val failedColor = Color(0xFFEF4444)
    Canvas(modifier = modifier.size(17.dp)) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(w * 0.28f, h * 0.28f)
        when (status) {
            TaskItemStatus.DONE -> {
                drawRoundRect(color = doneColor, cornerRadius = radius)
                val check = Path().apply {
                    moveTo(w * 0.26f, h * 0.52f)
                    lineTo(w * 0.44f, h * 0.70f)
                    lineTo(w * 0.76f, h * 0.32f)
                }
                drawPath(
                    path = check,
                    color = Color.White,
                    style = Stroke(width = w * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            TaskItemStatus.IN_PROGRESS -> {
                drawRoundRect(
                    color = primaryColor.copy(alpha = 0.16f),
                    cornerRadius = radius
                )
                drawRoundRect(
                    color = primaryColor,
                    cornerRadius = radius,
                    style = Stroke(width = w * 0.11f)
                )
                drawCircle(
                    color = primaryColor,
                    radius = w * 0.20f,
                    center = Offset(w / 2f, h / 2f)
                )
            }
            TaskItemStatus.PENDING -> {
                drawRoundRect(
                    color = mutedColor.copy(alpha = 0.55f),
                    topLeft = Offset(w * 0.06f, h * 0.06f),
                    size = Size(w * 0.88f, h * 0.88f),
                    cornerRadius = radius,
                    style = Stroke(width = w * 0.10f)
                )
            }
            TaskItemStatus.CANCELLED -> {
                drawRoundRect(
                    color = mutedColor.copy(alpha = 0.16f),
                    cornerRadius = radius
                )
                drawLine(
                    color = mutedColor,
                    start = Offset(w * 0.28f, h * 0.50f),
                    end = Offset(w * 0.72f, h * 0.50f),
                    strokeWidth = w * 0.12f,
                    cap = StrokeCap.Round
                )
            }
            TaskItemStatus.FAILED -> {
                drawRoundRect(color = failedColor, cornerRadius = radius)
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.50f, h * 0.25f),
                    end = Offset(w * 0.50f, h * 0.56f),
                    strokeWidth = w * 0.14f,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = Color.White,
                    radius = w * 0.08f,
                    center = Offset(w * 0.50f, h * 0.74f)
                )
            }
        }
    }
}

@Composable
private fun MarkdownTaskListCard(
    items: List<MarkdownBlock.TaskEntry>,
    primary: Color,
    onSurface: Color,
    muted: Color,
    codeBg: Color,
    outline: Color,
    onFileLinkClick: ((path: String, label: String) -> Unit)? = null
) {
    val total = items.size
    val doneCount = items.count { it.status == TaskItemStatus.DONE }
    val inProgressCount = items.count { it.status == TaskItemStatus.IN_PROGRESS }
    val failedCount = items.count { it.status == TaskItemStatus.FAILED }
    val progressFrac = if (total > 0) (doneCount.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val doneGreen = Color(0xFF22C55E)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(onSurface.copy(alpha = 0.04f))
            .border(0.75.dp, outline.copy(alpha = 0.50f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "待办清单",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onSurface
                )
                if (total > 0 && doneCount == total) {
                    Text(
                        text = "全部完成",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = doneGreen,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(doneGreen.copy(alpha = 0.13f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (failedCount > 0) {
                    val failRed = Color(0xFFEF4444)
                    Text(
                        text = "$failedCount 失败",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = failRed,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(failRed.copy(alpha = 0.13f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (inProgressCount > 0) {
                    Text(
                        text = "$inProgressCount 进行中",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(primary.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Text(
                text = "$doneCount / $total",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (doneCount == total && total > 0) doneGreen else muted
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(onSurface.copy(alpha = 0.09f))
        ) {
            if (progressFrac > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFrac)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (doneCount == total) doneGreen else primary)
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items.forEach { entry ->
                val annotated = remember(entry.text, primary, codeBg, onSurface, onFileLinkClick) {
                    parseInlineMarkdown(entry.text, primary, codeBg, onSurface, onFileLinkClick)
                }
                val isDoneOrCancelled = entry.status == TaskItemStatus.DONE || entry.status == TaskItemStatus.CANCELLED
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = (entry.indent * 14).dp),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(modifier = Modifier.padding(top = 2.dp)) {
                        TaskStatusGlyph(
                            status = entry.status,
                            primaryColor = primary,
                            mutedColor = muted
                        )
                    }
                    Text(
                        text = annotated,
                        fontSize = 14.sp,
                        lineHeight = 20.5.sp,
                        fontWeight = if (entry.status == TaskItemStatus.IN_PROGRESS) FontWeight.Medium else FontWeight.Normal,
                        textDecoration = if (entry.status == TaskItemStatus.CANCELLED) TextDecoration.LineThrough else null,
                        color = if (isDoneOrCancelled) muted else onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownCalloutCard(
    kind: CalloutKind,
    body: String,
    primary: Color,
    onSurface: Color,
    codeBg: Color
) {
    val (accent, badgeLabel) = when (kind) {
        CalloutKind.NOTE -> primary to "提示"
        CalloutKind.TIP -> Color(0xFF10B981) to "技巧"
        CalloutKind.IMPORTANT -> Color(0xFF8B5CF6) to "重要"
        CalloutKind.WARNING -> Color(0xFFF59E0B) to "警告"
        CalloutKind.CAUTION -> Color(0xFFEF4444) to "注意"
    }
    val annotated = remember(body, primary, codeBg, onSurface) {
        parseInlineMarkdown(body, primary, codeBg, onSurface)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.09f))
            .border(0.75.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .padding(vertical = 9.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(accent)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = badgeLabel,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            if (body.isNotEmpty()) {
                Text(
                    text = annotated,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    color = onSurface
                )
            }
        }
    }
}

@Composable
private fun MarkdownDetailsCard(
    summary: String,
    body: String,
    onSurface: Color,
    muted: Color,
    outline: Color
) {
    var expanded by remember(summary, body) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(onSurface.copy(alpha = 0.04f))
            .border(0.75.dp, outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = summary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (expanded) "收起 ▴" else "展开 ▾",
                fontSize = 11.5.sp,
                color = muted
            )
        }
        if (expanded && body.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
            ) {
                AgydMarkdownText(markdown = body)
            }
        }
    }
}

private const val CODE_BLOCK_CLIP_THRESHOLD = 18
private const val CODE_BLOCK_CLIP_PREVIEW_LINES = 14

@Composable
private fun MarkdownCodeBlockCard(
    language: String?,
    code: String
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }
    val allLines = remember(code) { code.lines() }
    val isClippable = allLines.size > CODE_BLOCK_CLIP_THRESHOLD
    var expanded by remember(code) { mutableStateOf(false) }
    val displayedCode = remember(code, allLines, isClippable, expanded) {
        if (isClippable && !expanded) {
            allLines.take(CODE_BLOCK_CLIP_PREVIEW_LINES).joinToString("\n")
        } else {
            code
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600L)
            copied = false
        }
    }

    val containerBg = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.055f)
    val headerBg = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.075f)
    val borderColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.40f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerBg)
            .border(0.75.dp, borderColor, RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = buildString {
                    append(language?.lowercase() ?: "code")
                    if (isClippable) {
                        append(" · ")
                        append(allLines.size)
                        append(" 行")
                    }
                },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isClippable) {
                    Text(
                        text = if (expanded) "收起" else "展开",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = if (copied) "已复制" else "复制",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = displayedCode,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 18.5.sp,
                color = MiuixTheme.colorScheme.onSurface
            )
        }
        if (isClippable) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg.copy(alpha = 0.72f))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (expanded) {
                        "收起代码块 ▴"
                    } else {
                        "已折叠其余 ${allLines.size - CODE_BLOCK_CLIP_PREVIEW_LINES} 行 · 点击展开 ▾"
                    },
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun estimateTableCellWidthDp(raw: String): Float {
    val plain = raw
        .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
        .replace("**", "")
        .replace("`", "")
        .replace("~~", "")
        .trim()
    var width = 24f
    for (ch in plain) {
        width += if (ch.code >= 0x2E80) 13.5f else 7.4f
    }
    return width.coerceIn(72f, 210f)
}

private const val TABLE_CLIP_THRESHOLD = 8
private const val TABLE_CLIP_PREVIEW_ROWS = 6

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    primary: Color,
    onSurface: Color,
    codeBg: Color,
    outline: Color
) {
    val isClippable = rows.size > TABLE_CLIP_THRESHOLD
    var expanded by remember(headers, rows.size) { mutableStateOf(false) }
    val visibleRows = remember(rows, isClippable, expanded) {
        if (isClippable && !expanded) rows.take(TABLE_CLIP_PREVIEW_ROWS) else rows
    }
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val naturalColWidths = remember(headers, rows, colCount) {
        List(colCount) { c ->
            var maxW = estimateTableCellWidthDp(headers.getOrElse(c) { "" })
            for (row in rows) {
                val w = estimateTableCellWidthDp(row.getOrElse(c) { "" })
                if (w > maxW) maxW = w
            }
            maxW
        }
    }

    val headerBg = primary.copy(alpha = 0.10f)
    val oddRowBg = onSurface.copy(alpha = 0.04f)
    val cardBg = onSurface.copy(alpha = 0.015f)
    val borderColor = outline.copy(alpha = 0.48f)
    val headerDividerColor = outline.copy(alpha = 0.55f)
    val rowDividerColor = outline.copy(alpha = 0.28f)
    val colDividerColor = outline.copy(alpha = 0.16f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cardBg)
            .border(0.75.dp, borderColor, RoundedCornerShape(12.dp))
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val dividerTotalDp = (colCount - 1).coerceAtLeast(0) * 0.5f
            val availableWidthDp = (maxWidth.value - dividerTotalDp).coerceAtLeast(1f)
            val naturalTotalDp = naturalColWidths.sum().coerceAtLeast(1f)
            val colWidths = remember(naturalColWidths, availableWidthDp) {
                if (naturalTotalDp < availableWidthDp) {
                    val scale = availableWidthDp / naturalTotalDp
                    naturalColWidths.map { (it * scale).dp }
                } else {
                    naturalColWidths.map { it.dp }
                }
            }
            val tableWidth = remember(colWidths, dividerTotalDp) {
                colWidths.fold(0.dp) { acc, w -> acc + w } + dividerTotalDp.dp
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                Column(modifier = Modifier.width(tableWidth)) {
                    // Header row
                    Row(
                        modifier = Modifier
                            .width(tableWidth)
                            .height(IntrinsicSize.Min)
                            .background(headerBg)
                    ) {
                        for (c in 0 until colCount) {
                            if (c > 0) {
                                Box(
                                    modifier = Modifier
                                        .width(0.5.dp)
                                        .fillMaxHeight()
                                        .background(colDividerColor)
                                )
                            }
                            val cellText = headers.getOrElse(c) { "" }
                            val annotated = remember(cellText, primary, codeBg, onSurface) {
                                parseInlineMarkdown(cellText, primary, codeBg, onSurface)
                            }
                            Box(
                                modifier = Modifier
                                    .width(colWidths[c])
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = annotated,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = onSurface
                                )
                            }
                        }
                    }

                    // Data rows
                    visibleRows.forEachIndexed { rowIdx, row ->
                        Box(
                            modifier = Modifier
                                .width(tableWidth)
                                .height(if (rowIdx == 0) 1.dp else 0.5.dp)
                                .background(if (rowIdx == 0) headerDividerColor else rowDividerColor)
                        )
                        Row(
                            modifier = Modifier
                                .width(tableWidth)
                                .height(IntrinsicSize.Min)
                                .background(if (rowIdx % 2 == 1) oddRowBg else Color.Transparent)
                        ) {
                            for (c in 0 until colCount) {
                                if (c > 0) {
                                    Box(
                                        modifier = Modifier
                                            .width(0.5.dp)
                                            .fillMaxHeight()
                                            .background(colDividerColor)
                                    )
                                }
                                val cellText = row.getOrElse(c) { "" }
                                val annotated = remember(cellText, primary, codeBg, onSurface) {
                                    parseInlineMarkdown(cellText, primary, codeBg, onSurface)
                                }
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[c])
                                        .padding(horizontal = 10.dp, vertical = 7.5.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        text = annotated,
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        color = onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (isClippable) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(rowDividerColor)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg.copy(alpha = 0.55f))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (expanded) {
                        "收起表格 ▴"
                    } else {
                        "已折叠其余 ${rows.size - TABLE_CLIP_PREVIEW_ROWS} 行（共 ${rows.size} 行）· 点击展开 ▾"
                    },
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = primary
                )
            }
        }
    }
}
