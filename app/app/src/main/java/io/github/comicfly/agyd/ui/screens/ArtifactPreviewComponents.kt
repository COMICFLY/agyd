package io.github.comicfly.agyd.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.comicfly.agyd.state.DiffLineKind
import io.github.comicfly.agyd.state.FileDiffLine
import io.github.comicfly.agyd.ui.glass.AgydDialogCard
import io.github.comicfly.agyd.ui.glass.AgydMarkdownText
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

internal enum class ArtifactPreviewKind {
    IMAGE,
    HTML,
    MARKDOWN,
    CODE,
    TEXT
}

private val IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "heic", "heif"
)

private val HTML_EXTENSIONS = setOf("html", "htm", "svg")

private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdx")

private val CODE_EXTENSIONS = setOf(
    "kt", "kts", "java", "rs", "py", "pyw", "pyi", "ipynb",
    "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue", "svelte",
    "json", "jsonc", "jsonl", "yaml", "yml", "toml", "xml",
    "css", "scss", "less", "sh", "bash", "zsh", "fish", "ps1", "bat", "cmd",
    "c", "h", "cpp", "cc", "cxx", "hpp", "cs", "go", "sql", "graphql", "proto",
    "gradle", "properties", "ini", "conf", "cfg", "env",
    "dart", "swift", "rb", "php", "lua", "r", "scala", "zig", "nix",
    "tf", "hcl", "cmake", "makefile", "dockerfile", "diff", "patch", "csv", "tsv"
)

private val PYTHON_EXTENSIONS = setOf("py", "pyw", "pyi")

internal fun isImageArtifactPath(pathOrName: String): Boolean {
    val ext = pathOrName.substringAfterLast('.', "").lowercase()
    return ext in IMAGE_EXTENSIONS
}

internal fun detectArtifactPreviewKind(pathOrName: String): ArtifactPreviewKind {
    val clean = pathOrName.substringBefore('#').replace(Regex(""":\d+(?::\d+)?$"""), "")
    val name = clean.replace('\\', '/').substringAfterLast('/').lowercase()
    val ext = name.substringAfterLast('.', "")
    return when {
        ext in IMAGE_EXTENSIONS -> ArtifactPreviewKind.IMAGE
        ext in HTML_EXTENSIONS -> ArtifactPreviewKind.HTML
        ext in MARKDOWN_EXTENSIONS -> ArtifactPreviewKind.MARKDOWN
        ext in CODE_EXTENSIONS || name == "dockerfile" || name == "makefile" || name == "justfile" ->
            ArtifactPreviewKind.CODE
        else -> ArtifactPreviewKind.TEXT
    }
}

internal fun artifactKindShortBadge(pathOrName: String): String {
    val clean = pathOrName.substringBefore('#').replace(Regex(""":\d+(?::\d+)?$"""), "")
    val name = clean.replace('\\', '/').substringAfterLast('/').lowercase()
    val ext = name.substringAfterLast('.', "")
    return when {
        ext in IMAGE_EXTENSIONS -> "IMG"
        ext in HTML_EXTENSIONS -> if (ext == "svg") "SVG" else "HTML"
        ext in MARKDOWN_EXTENSIONS -> "MD"
        ext in PYTHON_EXTENSIONS -> "PY"
        name == "dockerfile" -> "DOCKER"
        name == "makefile" -> "MAKE"
        name == "justfile" -> "JUST"
        ext.isNotEmpty() && ext.length <= 5 -> ext.uppercase()
        else -> "FILE"
    }
}

private data class SyntaxPalette(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val type: Color,
    val annotation: Color,
    val tag: Color,
    val builtin: Color,
    val plain: Color,
    val searchBg: Color
)

private fun syntaxPalette(isDark: Boolean): SyntaxPalette = if (isDark) {
    SyntaxPalette(
        keyword = Color(0xFFC678DD),
        string = Color(0xFF98C379),
        comment = Color(0xFF7F848E),
        number = Color(0xFFD19A66),
        type = Color(0xFFE5C07B),
        annotation = Color(0xFF61AFEF),
        tag = Color(0xFFE06C75),
        builtin = Color(0xFF56B6C2),
        plain = Color(0xFFABB2BF),
        searchBg = Color(0x55F59E0B)
    )
} else {
    SyntaxPalette(
        keyword = Color(0xFFA626A4),
        string = Color(0xFF50A14F),
        comment = Color(0xFF8C929C),
        number = Color(0xFF986801),
        type = Color(0xFFC18401),
        annotation = Color(0xFF4078F2),
        tag = Color(0xFFE45649),
        builtin = Color(0xFF0184BC),
        plain = Color(0xFF24292F),
        searchBg = Color(0x66FBBF24)
    )
}

private val COMMON_KEYWORDS = setOf(
    "abstract", "and", "as", "assert", "async", "await", "break", "case", "catch", "class",
    "companion", "const", "continue", "crate", "data", "def", "default", "defer", "del",
    "do", "dyn", "elif", "else", "enum", "except", "export", "extends", "extern", "False",
    "false", "final", "finally", "fn", "for", "from", "fun", "func", "function", "global",
    "go", "if", "impl", "implements", "import", "in", "init", "inline", "interface", "internal",
    "is", "lambda", "lateinit", "let", "loop", "match", "mod", "mut", "new", "nil", "None",
    "none", "nonlocal", "not", "null", "object", "open", "operator", "or", "override", "package",
    "pass", "private", "protected", "pub", "public", "raise", "ref", "return", "sealed",
    "select", "self", "Self", "static", "struct", "super", "suspend", "switch", "this",
    "throw", "throws", "trait", "True", "true", "try", "type", "typealias", "typeof", "unsafe",
    "use", "val", "var", "void", "when", "where", "while", "with", "yield",
    "SELECT", "FROM", "WHERE", "INSERT", "INTO", "UPDATE", "DELETE", "CREATE", "TABLE",
    "JOIN", "LEFT", "RIGHT", "ON", "GROUP", "BY", "ORDER", "LIMIT", "AND", "OR", "NOT",
    "NULL", "AS", "VALUES", "SET"
)

private val PYTHON_BUILTINS = setOf(
    "print", "len", "range", "enumerate", "zip", "map", "filter", "sorted", "reversed",
    "dict", "list", "set", "tuple", "str", "int", "float", "bool", "bytes", "bytearray",
    "open", "isinstance", "issubclass", "hasattr", "getattr", "setattr", "callable",
    "min", "max", "sum", "any", "all", "abs", "round", "format", "repr", "id", "hash",
    "cls", "Exception", "ValueError", "TypeError", "KeyError", "RuntimeError", "OSError"
)

private val HASH_COMMENT_EXTS = setOf(
    "py", "pyw", "pyi", "sh", "bash", "zsh", "fish", "yaml", "yml", "toml", "rb", "r",
    "properties", "ini", "conf", "cfg", "env", "dockerfile", "makefile", "justfile", "cmake", "nix"
)

private val MARKUP_EXTS = setOf("html", "htm", "xml", "svg", "vue", "svelte")

private enum class MultilineLexerState {
    NONE,
    BLOCK_COMMENT,
    HTML_COMMENT,
    PY_TRIPLE_DOUBLE,
    PY_TRIPLE_SINGLE
}

/**
 * Multi-line-aware per-line syntax highlighter supporting Python triple-quoted strings,
 * f/r/b string prefixes, decorators, block comments, diff hunks, JSON keys, and search match highlights.
 * Produces one [AnnotatedString] per line so Compose can virtualize large files inside a [LazyColumn].
 */
internal fun highlightCodeLines(
    lines: List<String>,
    fileName: String,
    isDark: Boolean,
    searchQuery: String = ""
): List<AnnotatedString> {
    val palette = syntaxPalette(isDark)
    val cleanName = fileName.substringBefore('#').replace(Regex(""":\d+(?::\d+)?$"""), "")
    val ext = cleanName.substringAfterLast('.', "").lowercase()
    val isPython = ext in PYTHON_EXTENSIONS
    val supportsHashComment = ext in HASH_COMMENT_EXTS ||
        cleanName.equals("Dockerfile", ignoreCase = true) ||
        cleanName.equals("Makefile", ignoreCase = true) ||
        cleanName.equals("justfile", ignoreCase = true)
    val isMarkup = ext in MARKUP_EXTS
    val isJson = ext == "json" || ext == "jsonc" || ext == "jsonl"
    val isSql = ext == "sql"
    val isDiff = ext == "diff" || ext == "patch"
    val isMarkdown = ext in MARKDOWN_EXTENSIONS
    val query = searchQuery.trim()
    val maxHighlightLines = 3_000

    var state = MultilineLexerState.NONE
    val out = ArrayList<AnnotatedString>(lines.size)

    for (lineIdx in lines.indices) {
        val line = lines[lineIdx]
        if (lineIdx >= maxHighlightLines) {
            out += buildAnnotatedString {
                append(line)
                applySearchHighlights(line, query, palette.searchBg)
            }
            continue
        }

        val styled = buildAnnotatedString {
            append(line)
            val n = line.length

            if (isDiff) {
                when {
                    line.startsWith("@@") -> addStyle(SpanStyle(color = palette.annotation, fontWeight = FontWeight.SemiBold), 0, n)
                    line.startsWith("+") && !line.startsWith("+++") -> addStyle(SpanStyle(color = palette.string), 0, n)
                    line.startsWith("-") && !line.startsWith("---") -> addStyle(SpanStyle(color = palette.tag), 0, n)
                }
                applySearchHighlights(line, query, palette.searchBg)
                return@buildAnnotatedString
            }

            if (isMarkdown && line.startsWith("#")) {
                addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.Bold), 0, n)
                applySearchHighlights(line, query, palette.searchBg)
                return@buildAnnotatedString
            }

            var i = 0
            while (i < n) {
                // Resume multiline state from previous line
                when (state) {
                    MultilineLexerState.BLOCK_COMMENT -> {
                        val end = line.indexOf("*/", i)
                        if (end < 0) {
                            addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                            i = n
                        } else {
                            addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end + 2)
                            state = MultilineLexerState.NONE
                            i = end + 2
                        }
                        continue
                    }
                    MultilineLexerState.HTML_COMMENT -> {
                        val end = line.indexOf("-->", i)
                        if (end < 0) {
                            addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                            i = n
                        } else {
                            addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end + 3)
                            state = MultilineLexerState.NONE
                            i = end + 3
                        }
                        continue
                    }
                    MultilineLexerState.PY_TRIPLE_DOUBLE -> {
                        val end = line.indexOf("\"\"\"", i)
                        if (end < 0) {
                            addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, n)
                            i = n
                        } else {
                            addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, end + 3)
                            state = MultilineLexerState.NONE
                            i = end + 3
                        }
                        continue
                    }
                    MultilineLexerState.PY_TRIPLE_SINGLE -> {
                        val end = line.indexOf("'''", i)
                        if (end < 0) {
                            addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, n)
                            i = n
                        } else {
                            addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, end + 3)
                            state = MultilineLexerState.NONE
                            i = end + 3
                        }
                        continue
                    }
                    MultilineLexerState.NONE -> Unit
                }

                val c = line[i]

                // HTML/XML comment <!-- ... -->
                if (isMarkup && c == '<' && line.startsWith("<!--", i)) {
                    val end = line.indexOf("-->", i + 4)
                    if (end < 0) {
                        addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                        state = MultilineLexerState.HTML_COMMENT
                        i = n
                    } else {
                        addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end + 3)
                        i = end + 3
                    }
                    continue
                }

                // C-style block comment /* ... */
                if (!isMarkup && !isPython && c == '/' && i + 1 < n && line[i + 1] == '*') {
                    val end = line.indexOf("*/", i + 2)
                    if (end < 0) {
                        addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                        state = MultilineLexerState.BLOCK_COMMENT
                        i = n
                    } else {
                        addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, end + 2)
                        i = end + 2
                    }
                    continue
                }

                // Line comment // ...
                if (!isMarkup && !isPython && c == '/' && i + 1 < n && line[i + 1] == '/') {
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                    break
                }

                // SQL line comment -- ...
                if (isSql && c == '-' && i + 1 < n && line[i + 1] == '-') {
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                    break
                }

                // Hash comment # ...
                if (supportsHashComment && c == '#') {
                    addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), i, n)
                    break
                }

                // Python prefixed strings: f"...", r'...', b"""...""", fr"..."
                if (isPython && (c == 'f' || c == 'F' || c == 'r' || c == 'R' || c == 'b' || c == 'B' || c == 'u' || c == 'U')) {
                    val prevOk = i == 0 || (!line[i - 1].isLetterOrDigit() && line[i - 1] != '_')
                    if (prevOk) {
                        var p = i + 1
                        if (p < n && line[p] in "fFrRbBuU") p++
                        if (p < n && (line[p] == '"' || line[p] == '\'')) {
                            val qChar = line[p]
                            if (line.startsWith("\"\"\"", p) || line.startsWith("'''", p)) {
                                val delim = if (qChar == '"') "\"\"\"" else "'''"
                                val closeIdx = line.indexOf(delim, p + 3)
                                if (closeIdx < 0) {
                                    addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, n)
                                    state = if (qChar == '"') MultilineLexerState.PY_TRIPLE_DOUBLE else MultilineLexerState.PY_TRIPLE_SINGLE
                                    i = n
                                } else {
                                    addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, closeIdx + 3)
                                    i = closeIdx + 3
                                }
                                continue
                            } else {
                                var j = p + 1
                                while (j < n) {
                                    if (line[j] == '\\' && j + 1 < n) { j += 2; continue }
                                    if (line[j] == qChar) { j++; break }
                                    j++
                                }
                                addStyle(SpanStyle(color = palette.string), i, j)
                                i = j
                                continue
                            }
                        }
                    }
                }

                // Python triple-quoted strings """...""" or '''...'''
                if (isPython && (line.startsWith("\"\"\"", i) || line.startsWith("'''", i))) {
                    val isDouble = line[i] == '"'
                    val delim = if (isDouble) "\"\"\"" else "'''"
                    val closeIdx = line.indexOf(delim, i + 3)
                    if (closeIdx < 0) {
                        addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, n)
                        state = if (isDouble) MultilineLexerState.PY_TRIPLE_DOUBLE else MultilineLexerState.PY_TRIPLE_SINGLE
                        i = n
                    } else {
                        addStyle(SpanStyle(color = palette.string, fontStyle = FontStyle.Italic), i, closeIdx + 3)
                        i = closeIdx + 3
                    }
                    continue
                }

                // Single-line strings ("...", '...', `...`)
                if (c == '"' || c == '\'' || c == '`') {
                    val quote = c
                    var j = i + 1
                    while (j < n) {
                        val ch = line[j]
                        if (ch == '\\' && j + 1 < n) {
                            j += 2
                            continue
                        }
                        if (ch == quote) {
                            j++
                            break
                        }
                        j++
                    }
                    val isJsonKey = isJson && quote == '"' && run {
                        var k = j
                        while (k < n && (line[k] == ' ' || line[k] == '\t')) k++
                        k < n && line[k] == ':'
                    }
                    addStyle(SpanStyle(color = if (isJsonKey) palette.tag else palette.string), i, j)
                    i = j
                    continue
                }

                // Markup tags <tagName or </tagName
                if (isMarkup && c == '<' && i + 1 < n && (line[i + 1].isLetter() || line[i + 1] == '/')) {
                    var j = i + 1
                    if (j < n && line[j] == '/') j++
                    while (j < n && (line[j].isLetterOrDigit() || line[j] == '-' || line[j] == ':' || line[j] == '_')) {
                        j++
                    }
                    addStyle(SpanStyle(color = palette.tag, fontWeight = FontWeight.SemiBold), i, j)
                    i = j
                    continue
                }

                // Annotations / Python decorators @decorator
                if (c == '@' && i + 1 < n && (line[i + 1].isLetter() || line[i + 1] == '_')) {
                    var j = i + 1
                    while (j < n && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '.')) j++
                    addStyle(SpanStyle(color = palette.annotation), i, j)
                    i = j
                    continue
                }

                // Numbers (int, float, hex 0x..., binary 0b...)
                if (c.isDigit() && (i == 0 || (!line[i - 1].isLetterOrDigit() && line[i - 1] != '_'))) {
                    var j = i + 1
                    while (j < n && (line[j].isLetterOrDigit() || line[j] == '.' || line[j] == '_')) j++
                    addStyle(SpanStyle(color = palette.number), i, j)
                    i = j
                    continue
                }

                // Identifiers / Keywords / Builtins / Types
                if (c.isLetter() || c == '_') {
                    var j = i + 1
                    while (j < n && (line[j].isLetterOrDigit() || line[j] == '_')) j++
                    val word = line.substring(i, j)
                    when {
                        word in COMMON_KEYWORDS -> {
                            addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.Medium), i, j)
                        }
                        isPython && word in PYTHON_BUILTINS -> {
                            addStyle(SpanStyle(color = palette.builtin), i, j)
                        }
                        word.length >= 2 && word[0].isUpperCase() && word.any { it.isLowerCase() } -> {
                            addStyle(SpanStyle(color = palette.type), i, j)
                        }
                    }
                    i = j
                    continue
                }

                i++
            }
            applySearchHighlights(line, query, palette.searchBg)
        }
        out += styled
    }
    return out
}

private fun AnnotatedString.Builder.applySearchHighlights(
    line: String,
    query: String,
    highlightBg: Color
) {
    if (query.isEmpty()) return
    var start = 0
    while (start < line.length) {
        val hit = line.indexOf(query, startIndex = start, ignoreCase = true)
        if (hit < 0) break
        addStyle(SpanStyle(background = highlightBg, fontWeight = FontWeight.Bold), hit, hit + query.length)
        start = hit + query.length
    }
}

/**
 * Compatibility single-string wrapper over [highlightCodeLines].
 */
internal fun highlightCode(
    code: String,
    fileName: String,
    isDark: Boolean
): AnnotatedString {
    val lines = code.split('\n')
    val highlighted = highlightCodeLines(lines, fileName, isDark)
    return buildAnnotatedString {
        highlighted.forEachIndexed { idx, line ->
            if (idx > 0) append('\n')
            append(line)
        }
    }
}

private data class WebConsoleEntry(
    val level: String, // "ERR" | "WARN" | "LOG"
    val message: String,
    val source: String
)

@Composable
internal fun EnhancedArtifactPreviewDialog(
    path: String,
    title: String,
    content: String?,
    imageBytes: ByteArray?,
    diffLines: List<FileDiffLine> = emptyList(),
    addedLines: Int = 0,
    removedLines: Int = 0,
    isLiveActive: Boolean = false,
    isLiveRefreshing: Boolean = false,
    lastUpdatedAtMs: Long? = null,
    onRefresh: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val clipboard = LocalClipboardManager.current

    val kind = remember(path, title) { detectArtifactPreviewKind(path.ifBlank { title }) }
    val badge = remember(path, title) { artifactKindShortBadge(path.ifBlank { title }) }
    val hasDiff = diffLines.isNotEmpty() && kind != ArtifactPreviewKind.IMAGE
    var viewTab by remember(path, hasDiff) { mutableIntStateOf(0) } // 0 = Diff (when hasDiff) or Preview/Source
    var isFullScreen by remember(path) { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }
    var nowMs by remember(lastUpdatedAtMs, isLiveActive) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isLiveActive, lastUpdatedAtMs) {
        if (!isLiveActive && lastUpdatedAtMs == null) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
            if (!isLiveActive) break
        }
    }
    val liveAgeSec = lastUpdatedAtMs?.let { ts -> ((nowMs - ts).coerceAtLeast(0L) / 1000L) }
    val addColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val delColor = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626)
    val effectiveAdded = remember(diffLines, addedLines) {
        if (addedLines > 0) addedLines else diffLines.count { it.kind == DiffLineKind.ADDED }
    }
    val effectiveRemoved = remember(diffLines, removedLines) {
        if (removedLines > 0) removedLines else diffLines.count { it.kind == DiffLineKind.REMOVED }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1_500L)
            copiedFeedback = false
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = !isFullScreen
        )
    ) {
        if (isFullScreen) {
            BackHandler { isFullScreen = false }
        }
        val bodyContent: @Composable () -> Unit = {
            Column(
                modifier = if (isFullScreen) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 280.dp, max = 660.dp)
                },
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(primary.copy(alpha = if (isDark) 0.22f else 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = badge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isLiveActive || isLiveRefreshing || lastUpdatedAtMs != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isLiveRefreshing) {
                                    AgydCompactSpinner(
                                        size = 9.5.dp,
                                        strokeWidth = 1.5.dp,
                                        color = primary
                                    )
                                } else if (isLiveActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF22C55E))
                                    )
                                }
                                val liveStatusText = when {
                                    isLiveRefreshing -> "正在实时刷新输出…"
                                    isLiveActive && (liveAgeSec == null || liveAgeSec <= 2L) -> "自动刷新中 · 刚刚更新"
                                    isLiveActive -> "自动刷新中 · ${liveAgeSec}s前更新"
                                    else -> "任务已结束 · 已加载最新输出"
                                }
                                Text(
                                    text = liveStatusText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isLiveRefreshing) primary else if (isLiveActive) Color(0xFF22C55E) else muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else if (path.isNotBlank()) {
                            Text(
                                text = path,
                                fontSize = 10.sp,
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (onRefresh != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(onSurface.copy(alpha = 0.08f))
                                .clickable(enabled = !isLiveRefreshing, onClick = onRefresh)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (isLiveRefreshing) "刷新中" else "刷新",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isLiveRefreshing) muted else primary
                            )
                        }
                    }
                    if (kind != ArtifactPreviewKind.IMAGE && (!content.isNullOrBlank() || hasDiff)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(onSurface.copy(alpha = 0.08f))
                                .clickable {
                                    val copyText = if (hasDiff && viewTab == 0) {
                                        diffLines.joinToString("\n") { line ->
                                            when (line.kind) {
                                                DiffLineKind.ADDED -> "+${line.text}"
                                                DiffLineKind.REMOVED -> "-${line.text}"
                                                DiffLineKind.HUNK -> line.text
                                                DiffLineKind.CONTEXT -> " ${line.text}"
                                            }
                                        }
                                    } else {
                                        content.orEmpty()
                                    }
                                    if (copyText.isNotEmpty()) {
                                        clipboard.setText(AnnotatedString(copyText))
                                        copiedFeedback = true
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (copiedFeedback) "已复制" else "复制",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (copiedFeedback) primary else onSurface
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(onSurface.copy(alpha = 0.08f))
                            .clickable { isFullScreen = !isFullScreen }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (isFullScreen) "收起" else "全屏",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = onSurface
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(onSurface.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "×", fontSize = 15.sp, color = onSurface)
                    }
                }

                // Mode switcher (Diff / Preview / Source)
                val tabs = remember(kind, hasDiff, effectiveAdded, effectiveRemoved) {
                    val diffLabel = buildString {
                        append("变更差异")
                        if (effectiveAdded > 0 || effectiveRemoved > 0) {
                            append(" ")
                            if (effectiveAdded > 0) append("+$effectiveAdded")
                            if (effectiveAdded > 0 && effectiveRemoved > 0) append(" ")
                            if (effectiveRemoved > 0) append("-$effectiveRemoved")
                        }
                    }
                    when {
                        hasDiff && kind == ArtifactPreviewKind.HTML -> listOf(diffLabel, "网页预览", "高亮源码")
                        hasDiff && kind == ArtifactPreviewKind.MARKDOWN -> listOf(diffLabel, "渲染预览", "高亮源码")
                        hasDiff -> listOf(diffLabel, "完整代码")
                        kind == ArtifactPreviewKind.HTML -> listOf("网页预览", "高亮源码")
                        kind == ArtifactPreviewKind.MARKDOWN -> listOf("渲染预览", "高亮源码")
                        else -> emptyList()
                    }
                }
                if (tabs.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(onSurface.copy(alpha = 0.06f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        tabs.forEachIndexed { idx, label ->
                            val selected = viewTab == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) MiuixTheme.colorScheme.surface else Color.Transparent
                                    )
                                    .clickable { viewTab = idx }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) primary else muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Body
                if (hasDiff && viewTab == 0) {
                    DiffLinesViewerBox(
                        diffLines = diffLines,
                        addedLines = effectiveAdded,
                        removedLines = effectiveRemoved,
                        fileName = title,
                        isDark = isDark,
                        addColor = addColor,
                        delColor = delColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    val contentTab = if (hasDiff) (viewTab - 1).coerceAtLeast(0) else viewTab
                    when (kind) {
                        ArtifactPreviewKind.IMAGE -> {
                            ZoomableArtifactImageBox(
                                imageBytes = imageBytes,
                                statusText = content,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        }

                        ArtifactPreviewKind.HTML -> {
                            if (contentTab == 0) {
                                val rawHtml = content.orEmpty()
                                val parentDir = remember(path) {
                                    File(path).parentFile?.absolutePath ?: "/"
                                }
                                val isSvg = title.endsWith(".svg", ignoreCase = true)
                                val htmlDoc = remember(rawHtml, isSvg, isDark) {
                                    if (isSvg) {
                                        "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'/>" +
                                            "<style>body{margin:0;display:flex;align-items:center;justify-content:center;min-height:100vh;background:${if (isDark) "#111318" else "#f8f9fb"};}svg{max-width:100%;height:auto;}</style>" +
                                            "</head><body>$rawHtml</body></html>"
                                    } else {
                                        rawHtml
                                    }
                                }
                                InlineHtmlPreviewBox(
                                    htmlContent = htmlDoc,
                                    baseUrl = "file://$parentDir/",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            } else {
                                CodeHighlightedBox(
                                    code = content.orEmpty(),
                                    fileName = title,
                                    isDark = isDark,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            }
                        }

                        ArtifactPreviewKind.MARKDOWN -> {
                            if (contentTab == 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.03f))
                                        .border(0.75.dp, onSurface.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                        .verticalScroll(rememberScrollState())
                                        .padding(14.dp)
                                ) {
                                    AgydMarkdownText(
                                        markdown = content.orEmpty(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else {
                                CodeHighlightedBox(
                                    code = content.orEmpty(),
                                    fileName = title,
                                    isDark = isDark,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            }
                        }

                        ArtifactPreviewKind.CODE,
                        ArtifactPreviewKind.TEXT -> {
                            CodeHighlightedBox(
                                code = content.orEmpty(),
                                fileName = title,
                                isDark = isDark,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        }
                    }
                }
            }
        }

        if (isFullScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MiuixTheme.colorScheme.background)
                    .padding(
                        top = statusBarTop + 8.dp,
                        bottom = navBarBottom + 8.dp,
                        start = 12.dp,
                        end = 12.dp
                    )
                    .imePadding()
            ) {
                bodyContent()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                AgydDialogCard(modifier = Modifier.fillMaxWidth()) {
                    bodyContent()
                }
            }
        }
    }
}

/**
 * Virtualized unified red/green diff viewer modeled after official Antigravity diff view:
 * renders full-width green (added) and red (removed) highlighted rows with left accent stripes,
 * hunk headers, filter (all vs changed-only), word-wrap toggle, and font size controls.
 */
@Composable
private fun DiffLinesViewerBox(
    diffLines: List<FileDiffLine>,
    addedLines: Int,
    removedLines: Int,
    fileName: String,
    isDark: Boolean,
    addColor: Color,
    delColor: Color,
    modifier: Modifier = Modifier
) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    var onlyChanges by remember(fileName) { mutableStateOf(false) }
    var wordWrap by remember(fileName) { mutableStateOf(true) }
    var fontSizeSp by remember { mutableFloatStateOf(11.5f) }

    val visibleLines = remember(diffLines, onlyChanges) {
        if (!onlyChanges) diffLines
        else diffLines.filter { it.kind != DiffLineKind.CONTEXT }
    }
    val codeBg = if (isDark) Color(0xFF12161E) else Color(0xFFF6F8FA)
    val toolbarBg = if (isDark) Color(0xFF1A202B) else Color(0xFFECEFF4)
    val addRowBg = if (isDark) Color(0xFF14532D).copy(alpha = 0.42f) else Color(0xFFDCFCE7)
    val delRowBg = if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.44f) else Color(0xFFFEE2E2)
    val hunkRowBg = primary.copy(alpha = if (isDark) 0.16f else 0.10f)
    val addTextColor = if (isDark) Color(0xFFBBF7D0) else Color(0xFF14532D)
    val delTextColor = if (isDark) Color(0xFFFECACA) else Color(0xFF7F1D1D)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(codeBg)
            .border(0.75.dp, onSurface.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(toolbarBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (addedLines > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(addColor.copy(alpha = if (isDark) 0.20f else 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "+$addedLines",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = addColor
                    )
                }
            }
            if (removedLines > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(delColor.copy(alpha = if (isDark) 0.22f else 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "-$removedLines",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = delColor
                    )
                }
            }
            Text(
                text = "${visibleLines.size} 行",
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = muted
            )
            Spacer(modifier = Modifier.weight(1f))
            ReaderPillButton(
                label = if (onlyChanges) "仅变更" else "全部",
                selected = onlyChanges,
                onClick = { onlyChanges = !onlyChanges }
            )
            ReaderPillButton(
                label = if (wordWrap) "换行" else "横滑",
                selected = wordWrap,
                onClick = { wordWrap = !wordWrap }
            )
            ReaderPillButton(
                label = "A-",
                selected = false,
                onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9.5f) }
            )
            ReaderPillButton(
                label = "A+",
                selected = false,
                onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) }
            )
        }

        val lineHeightSp = (fontSizeSp + 5.5f).sp
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 6.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!wordWrap) Modifier.horizontalScroll(hScroll) else Modifier)
            ) {
                itemsIndexed(
                    items = visibleLines,
                    key = { idx, _ -> idx }
                ) { _, line ->
                    val rowBg = when (line.kind) {
                        DiffLineKind.ADDED -> addRowBg
                        DiffLineKind.REMOVED -> delRowBg
                        DiffLineKind.HUNK -> hunkRowBg
                        DiffLineKind.CONTEXT -> Color.Transparent
                    }
                    val stripeColor = when (line.kind) {
                        DiffLineKind.ADDED -> addColor
                        DiffLineKind.REMOVED -> delColor
                        DiffLineKind.HUNK -> primary.copy(alpha = 0.65f)
                        DiffLineKind.CONTEXT -> Color.Transparent
                    }
                    val signText = when (line.kind) {
                        DiffLineKind.ADDED -> "+"
                        DiffLineKind.REMOVED -> "-"
                        DiffLineKind.HUNK -> "@"
                        DiffLineKind.CONTEXT -> " "
                    }
                    val signColor = when (line.kind) {
                        DiffLineKind.ADDED -> addColor
                        DiffLineKind.REMOVED -> delColor
                        DiffLineKind.HUNK -> primary
                        DiffLineKind.CONTEXT -> muted.copy(alpha = 0.45f)
                    }
                    val codeTextColor = when (line.kind) {
                        DiffLineKind.ADDED -> addTextColor
                        DiffLineKind.REMOVED -> delTextColor
                        DiffLineKind.HUNK -> primary
                        DiffLineKind.CONTEXT -> onSurface.copy(alpha = 0.78f)
                    }
                    Row(
                        modifier = Modifier
                            .then(if (wordWrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = 340.dp))
                            .height(IntrinsicSize.Min)
                            .background(rowBg)
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(stripeColor)
                        )
                        Text(
                            text = signText,
                            fontSize = fontSizeSp.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            lineHeight = lineHeightSp,
                            color = signColor,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .width(20.dp)
                                .padding(vertical = 1.5.dp)
                        )
                        Text(
                            text = line.text,
                            fontSize = fontSizeSp.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = lineHeightSp,
                            softWrap = wordWrap,
                            maxLines = if (wordWrap) Int.MAX_VALUE else 1,
                            color = codeTextColor,
                            modifier = (if (wordWrap) Modifier.weight(1f) else Modifier)
                                .padding(vertical = 1.5.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Virtualized line-by-line Code Reader inspired by official Antigravity Mobile `WorkspaceFileViewer`:
 * supports multi-line syntax highlighting (including Python docstrings & f-strings),
 * in-file search with match navigation, word-wrap toggle, and font size adjustment.
 */
@Composable
private fun CodeHighlightedBox(
    code: String,
    fileName: String,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    var wordWrap by remember(fileName) { mutableStateOf(false) }
    var fontSizeSp by remember { mutableFloatStateOf(11.5f) }
    var showSearch by remember(fileName) { mutableStateOf(false) }
    var searchQuery by remember(fileName) { mutableStateOf("") }
    var activeMatchIdx by remember(fileName, searchQuery) { mutableIntStateOf(0) }

    val rawLines = remember(code) { code.replace("\r\n", "\n").split('\n') }
    val highlightedLines = remember(rawLines, fileName, isDark, searchQuery) {
        highlightCodeLines(rawLines, fileName, isDark, searchQuery)
    }
    val matchedLineIndices = remember(rawLines, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else rawLines.mapIndexedNotNull { idx, line ->
            if (line.contains(q, ignoreCase = true)) idx else null
        }
    }
    val gutterDigits = remember(rawLines.size) { rawLines.size.toString().length.coerceAtLeast(2) }
    val gutterWidthDp = remember(gutterDigits, fontSizeSp) {
        ((gutterDigits * (fontSizeSp * 0.65f)) + 16f).dp
    }
    val codeBg = if (isDark) Color(0xFF12161E) else Color(0xFFF6F8FA)
    val toolbarBg = if (isDark) Color(0xFF1A202B) else Color(0xFFECEFF4)
    val activeMatchLine = matchedLineIndices.getOrNull(activeMatchIdx)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(codeBg)
            .border(
                0.75.dp,
                onSurface.copy(alpha = if (isDark) 0.14f else 0.10f),
                RoundedCornerShape(12.dp)
            )
    ) {
        // Reader toolbar (Line count · Search · Word Wrap · Font Size)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(toolbarBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "${rawLines.size} 行 · ${formatCompactChars(code.length)}",
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            ReaderPillButton(
                label = "搜索",
                selected = showSearch,
                onClick = {
                    showSearch = !showSearch
                    if (!showSearch) searchQuery = ""
                }
            )
            ReaderPillButton(
                label = if (wordWrap) "换行" else "横滑",
                selected = wordWrap,
                onClick = { wordWrap = !wordWrap }
            )
            ReaderPillButton(
                label = "A-",
                selected = false,
                onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9.5f) }
            )
            ReaderPillButton(
                label = "A+",
                selected = false,
                onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) }
            )
        }

        // Inline in-file search bar
        AnimatedVisibility(visible = showSearch) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(toolbarBg.copy(alpha = 0.85f))
                    .padding(start = 10.dp, end = 10.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(codeBg)
                        .border(0.75.dp, onSurface.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text("在当前文件中搜索…", fontSize = 11.5.sp, color = muted.copy(alpha = 0.65f))
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            activeMatchIdx = 0
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = onSurface,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        cursorBrush = SolidColor(primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val lineIdx = matchedLineIndices.getOrNull(activeMatchIdx)
                            if (lineIdx != null) {
                                scope.launch { listState.animateScrollToItem(lineIdx) }
                            }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotBlank()) {
                    Text(
                        text = if (matchedLineIndices.isEmpty()) "0/0" else "${activeMatchIdx + 1}/${matchedLineIndices.size}",
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = muted
                    )
                    ReaderPillButton(
                        label = "↑",
                        selected = false,
                        onClick = {
                            if (matchedLineIndices.isNotEmpty()) {
                                activeMatchIdx = (activeMatchIdx - 1 + matchedLineIndices.size) % matchedLineIndices.size
                                scope.launch { listState.animateScrollToItem(matchedLineIndices[activeMatchIdx]) }
                            }
                        }
                    )
                    ReaderPillButton(
                        label = "↓",
                        selected = false,
                        onClick = {
                            if (matchedLineIndices.isNotEmpty()) {
                                activeMatchIdx = (activeMatchIdx + 1) % matchedLineIndices.size
                                scope.launch { listState.animateScrollToItem(matchedLineIndices[activeMatchIdx]) }
                            }
                        }
                    )
                }
            }
        }

        // Virtualized line list (fast even for multi-thousand-line .py / .kt files)
        val lineHeightSp = (fontSizeSp + 5.5f).sp
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!wordWrap) Modifier.horizontalScroll(hScroll) else Modifier)
            ) {
                itemsIndexed(
                    items = highlightedLines,
                    key = { idx, _ -> idx }
                ) { idx, styledLine ->
                    val isCurrentMatch = activeMatchLine == idx
                    Row(
                        modifier = Modifier
                            .then(if (wordWrap) Modifier.fillMaxWidth() else Modifier)
                            .background(
                                if (isCurrentMatch) primary.copy(alpha = if (isDark) 0.16f else 0.12f)
                                else Color.Transparent
                            )
                            .padding(end = 12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${idx + 1}",
                            fontSize = (fontSizeSp - 0.5f).sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = lineHeightSp,
                            textAlign = TextAlign.End,
                            color = if (isCurrentMatch) primary else muted.copy(alpha = 0.52f),
                            modifier = Modifier
                                .width(gutterWidthDp)
                                .padding(start = 6.dp, end = 10.dp)
                        )
                        Text(
                            text = styledLine,
                            fontSize = fontSizeSp.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = lineHeightSp,
                            softWrap = wordWrap,
                            maxLines = if (wordWrap) Int.MAX_VALUE else 1,
                            color = onSurface.copy(alpha = 0.92f),
                            modifier = if (wordWrap) Modifier.weight(1f) else Modifier
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPillButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(
                if (selected) primary.copy(alpha = 0.18f)
                else onSurface.copy(alpha = 0.07f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) primary else onSurface.copy(alpha = 0.85f)
        )
    }
}

private fun formatCompactChars(len: Int): String = when {
    len >= 1024 * 1024 -> String.format("%.1fM 字", len / (1024.0 * 1024.0))
    len >= 1024 -> String.format("%.1fK 字", len / 1024.0)
    else -> "$len 字"
}

@Composable
private fun ZoomableArtifactImageBox(
    imageBytes: ByteArray?,
    statusText: String?,
    modifier: Modifier = Modifier
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary

    val decoded = remember(imageBytes) {
        if (imageBytes == null || imageBytes.isEmpty()) {
            null
        } else {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
                if (bmp != null) Triple(bmp.asImageBitmap(), bounds.outWidth, bounds.outHeight) else null
            }.getOrNull()
        }
    }

    var scale by remember(imageBytes) { mutableFloatStateOf(1f) }
    var offset by remember(imageBytes) { mutableStateOf(Offset.Zero) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(if (isDark) Color(0xFF101217) else Color(0xFFEFF2F6))
                .border(0.75.dp, onSurface.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                .pointerInput(imageBytes) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.4f
                            }
                        }
                    )
                }
                .pointerInput(imageBytes) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale <= 1.01f) Offset.Zero else offset + pan
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (decoded != null) {
                Image(
                    bitmap = decoded.first,
                    contentDescription = "图片预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            } else {
                Text(
                    text = statusText?.takeIf { it.isNotBlank() } ?: "正在解码图片…",
                    fontSize = 12.sp,
                    color = muted,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
        if (decoded != null && imageBytes != null) {
            val sizeKb = (imageBytes.size / 1024.0)
            val sizeLabel = if (sizeKb >= 1024) {
                String.format("%.2f MB", sizeKb / 1024.0)
            } else {
                String.format("%.1f KB", sizeKb)
            }
            Text(
                text = "${decoded.second} × ${decoded.third} · $sizeLabel · 双指缩放 / 双击复位",
                fontSize = 10.5.sp,
                color = muted
            )
        }
    }
}

private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InlineHtmlPreviewBox(
    htmlContent: String,
    baseUrl: String,
    modifier: Modifier = Modifier
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var desktopViewport by remember { mutableStateOf(false) }
    var showConsole by remember { mutableStateOf(false) }
    val consoleLogs = remember(htmlContent) { mutableStateListOf<WebConsoleEntry>() }
    val errorCount = consoleLogs.count { it.level == "ERR" }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .border(0.75.dp, onSurface.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
    ) {
        // Mini HTML preview toolbar: Reload · Mobile/Desktop viewport · Console inspector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isDark) Color(0xFF1A202B) else Color(0xFFECEFF4))
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (desktopViewport) "桌面视口" else "移动视口",
                fontSize = 10.5.sp,
                color = muted,
                modifier = Modifier.weight(1f)
            )
            ReaderPillButton(
                label = if (desktopViewport) "切移动" else "切桌面",
                selected = desktopViewport,
                onClick = {
                    desktopViewport = !desktopViewport
                    webViewRef?.let { wv ->
                        wv.settings.useWideViewPort = true
                        wv.settings.loadWithOverviewMode = desktopViewport
                        wv.settings.textZoom = if (desktopViewport) 85 else 100
                        wv.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                    }
                }
            )
            ReaderPillButton(
                label = if (errorCount > 0) "控制台($errorCount 错)" else if (consoleLogs.isNotEmpty()) "控制台(${consoleLogs.size})" else "控制台",
                selected = showConsole || errorCount > 0,
                onClick = { showConsole = !showConsole }
            )
            ReaderPillButton(
                label = "刷新",
                selected = false,
                onClick = {
                    consoleLogs.clear()
                    webViewRef?.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                }
            )
        }

        if (progress in 1..99) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(onSurface.copy(alpha = 0.08f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress / 100f)
                        .height(2.dp)
                        .background(primary)
                )
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                            return scheme !in setOf("http", "https", "file", "about", "blob", "data")
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (consoleLogs.size < 80) {
                                consoleLogs += WebConsoleEntry(
                                    level = "ERR",
                                    message = "${error?.errorCode}: ${error?.description}",
                                    source = request?.url?.lastPathSegment ?: "page"
                                )
                            }
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }

                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            if (consoleMessage != null && consoleLogs.size < 80) {
                                val lvl = when (consoleMessage.messageLevel()) {
                                    ConsoleMessage.MessageLevel.ERROR -> "ERR"
                                    ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                    else -> "LOG"
                                }
                                consoleLogs += WebConsoleEntry(
                                    level = lvl,
                                    message = consoleMessage.message().orEmpty(),
                                    source = "L${consoleMessage.lineNumber()}"
                                )
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }
                    }
                    tag = htmlContent.hashCode()
                    loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                    webViewRef = this
                }
            },
            update = { view ->
                if (view.tag != htmlContent.hashCode()) {
                    view.tag = htmlContent.hashCode()
                    view.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                }
            }
        )

        AnimatedVisibility(visible = showConsole) {
            WebConsoleDrawer(
                logs = consoleLogs,
                onClear = { consoleLogs.clear() }
            )
        }
    }
}

@Composable
private fun WebConsoleDrawer(
    logs: List<WebConsoleEntry>,
    onClear: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 150.dp)
            .background(if (isDark) Color(0xFF0E1117) else Color(0xFFF3F5F8))
            .border(0.5.dp, onSurface.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "控制台日志 (${logs.size})",
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = muted
            )
            if (logs.isNotEmpty()) {
                Text(
                    text = "清空",
                    fontSize = 10.5.sp,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onClear)
                )
            }
        }
        if (logs.isEmpty()) {
            Text(
                text = "暂无 console 输出或脚本错误",
                fontSize = 11.sp,
                color = muted.copy(alpha = 0.75f)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                logs.forEach { entry ->
                    val color = when (entry.level) {
                        "ERR" -> AgydColors.RiskCritical
                        "WARN" -> Color(0xFFF59E0B)
                        else -> onSurface.copy(alpha = 0.85f)
                    }
                    Text(
                        text = "[${entry.level} ${entry.source}] ${entry.message}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 14.5.sp,
                        color = color
                    )
                }
            }
        }
    }
}

/**
 * Upgraded built-in web browser reader inside the Workspace Inspector:
 * supports Mobile/Desktop UA switcher, page title strip, JS/network console drawer,
 * copy URL / open in external browser, custom-scheme blocking, target=_blank, and full-screen mode.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MiniWebBrowserPane(
    initialUrl: String = "http://127.0.0.1:8080",
    modifier: Modifier = Modifier
) {
    var urlInput by remember { mutableStateOf(initialUrl) }
    var activeUrl by remember { mutableStateOf("") }
    var isFullScreen by remember { mutableStateOf(false) }

    if (isFullScreen) {
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Dialog(
            onDismissRequest = { isFullScreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MiuixTheme.colorScheme.background)
                    .padding(top = statusBarTop, bottom = navBarBottom)
                    .imePadding()
            ) {
                MiniWebBrowserCore(
                    urlInput = urlInput,
                    onUrlInputChange = { urlInput = it },
                    activeUrl = activeUrl,
                    onActiveUrlChange = { activeUrl = it },
                    isFullScreen = true,
                    onToggleFullScreen = { isFullScreen = false },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    } else {
        MiniWebBrowserCore(
            urlInput = urlInput,
            onUrlInputChange = { urlInput = it },
            activeUrl = activeUrl,
            onActiveUrlChange = { activeUrl = it },
            isFullScreen = false,
            onToggleFullScreen = { isFullScreen = true },
            modifier = modifier
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MiniWebBrowserCore(
    urlInput: String,
    onUrlInputChange: (String) -> Unit,
    activeUrl: String,
    onActiveUrlChange: (String) -> Unit,
    isFullScreen: Boolean,
    onToggleFullScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var progress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var desktopMode by remember { mutableStateOf(false) }
    var showConsole by remember { mutableStateOf(false) }
    var copiedUrl by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var defaultMobileUa by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val consoleLogs = remember { mutableStateListOf<WebConsoleEntry>() }
    val errorCount = consoleLogs.count { it.level == "ERR" }

    LaunchedEffect(copiedUrl) {
        if (copiedUrl) {
            delay(1_400L)
            copiedUrl = false
        }
    }

    fun applyUserAgentMode(wv: WebView, desktop: Boolean) {
        val mobileUa = defaultMobileUa.ifBlank {
            wv.settings.userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
        }
        wv.settings.userAgentString = if (desktop) DESKTOP_CHROME_UA else mobileUa
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.textZoom = if (desktop) 88 else 100
    }

    fun navigateTo(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        val normalized = if (
            trimmed.startsWith("http://") ||
            trimmed.startsWith("https://") ||
            trimmed.startsWith("file://")
        ) {
            trimmed
        } else if (trimmed.startsWith("127.0.0.1") || trimmed.startsWith("localhost")) {
            "http://$trimmed"
        } else {
            "https://$trimmed"
        }
        loadError = null
        consoleLogs.clear()
        onUrlInputChange(normalized)
        onActiveUrlChange(normalized)
        webViewRef?.loadUrl(normalized)
    }

    if (isFullScreen) {
        BackHandler {
            val wv = webViewRef
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            } else {
                onToggleFullScreen()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (isFullScreen) 4.dp else 7.dp)
    ) {
        // Primary URL & navigation bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isFullScreen) 8.dp else 0.dp, vertical = if (isFullScreen) 4.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(onSurface.copy(alpha = if (canGoBack) 0.09f else 0.03f))
                    .clickable(enabled = canGoBack) { webViewRef?.goBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", fontSize = 15.sp, color = if (canGoBack) onSurface else muted.copy(alpha = 0.4f))
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(onSurface.copy(alpha = if (canGoForward) 0.09f else 0.03f))
                    .clickable(enabled = canGoForward) { webViewRef?.goForward() },
                contentAlignment = Alignment.Center
            ) {
                Text("›", fontSize = 15.sp, color = if (canGoForward) onSurface else muted.copy(alpha = 0.4f))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(onSurface.copy(alpha = 0.06f))
                    .border(0.75.dp, onSurface.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            ) {
                BasicTextField(
                    value = urlInput,
                    onValueChange = onUrlInputChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = onSurface,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { navigateTo(urlInput) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(primary.copy(alpha = if (isDark) 0.25f else 0.14f))
                    .clickable {
                        if (progress in 1..99) {
                            webViewRef?.stopLoading()
                        } else if (activeUrl.isNotBlank() && urlInput.trim() == activeUrl) {
                            loadError = null
                            webViewRef?.reload()
                        } else {
                            navigateTo(urlInput)
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text(
                    text = when {
                        progress in 1..99 -> "停止"
                        activeUrl.isNotBlank() && urlInput.trim() == activeUrl -> "刷新"
                        else -> "访问"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primary
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(onSurface.copy(alpha = 0.08f))
                    .clickable(onClick = onToggleFullScreen)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isFullScreen) "收起" else "全屏",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = onSurface
                )
            }
        }

        // Secondary web reader controls (Page Title / Mobile-Desktop UA / Console / Copy / Open External)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isFullScreen) 8.dp else 0.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (activeUrl.isBlank()) {
                listOf(
                    "127.0.0.1:3000" to "http://127.0.0.1:3000",
                    "127.0.0.1:5173" to "http://127.0.0.1:5173",
                    "127.0.0.1:8080" to "http://127.0.0.1:8080"
                ).forEach { (label, target) ->
                    ReaderPillButton(
                        label = label,
                        selected = false,
                        onClick = { navigateTo(target) }
                    )
                }
            } else {
                if (pageTitle.isNotBlank()) {
                    Text(
                        text = pageTitle.take(22),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 130.dp)
                    )
                }
                ReaderPillButton(
                    label = if (desktopMode) "桌面版" else "手机版",
                    selected = desktopMode,
                    onClick = {
                        desktopMode = !desktopMode
                        webViewRef?.let { wv ->
                            applyUserAgentMode(wv, desktopMode)
                            wv.reload()
                        }
                    }
                )
                ReaderPillButton(
                    label = if (errorCount > 0) "控制台($errorCount 错)" else if (consoleLogs.isNotEmpty()) "控制台(${consoleLogs.size})" else "控制台",
                    selected = showConsole || errorCount > 0,
                    onClick = { showConsole = !showConsole }
                )
                ReaderPillButton(
                    label = if (copiedUrl) "已复制" else "复制链接",
                    selected = copiedUrl,
                    onClick = {
                        clipboard.setText(AnnotatedString(activeUrl))
                        copiedUrl = true
                    }
                )
                ReaderPillButton(
                    label = "外部打开",
                    selected = false,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(activeUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }
                    }
                )
            }
        }

        if (progress in 1..99) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(onSurface.copy(alpha = 0.08f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress / 100f)
                        .height(2.dp)
                        .background(primary)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(
                    if (isFullScreen) {
                        Modifier
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(0.75.dp, onSurface.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (activeUrl.isBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = "内置网页阅读器",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = onSurface
                    )
                    Text(
                        text = "支持预览网页与本地页面，可切换移动/桌面视图或全屏查看。",
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp,
                        color = muted
                    )
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            isFocusable = true
                            isFocusableInTouchMode = true
                            requestFocus(View.FOCUS_DOWN)
                            setOnTouchListener { v, event ->
                                if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_UP) {
                                    if (!v.hasFocus()) {
                                        v.requestFocus()
                                    }
                                }
                                false
                            }
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                            settings.textZoom = 100
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.setSupportMultipleWindows(true)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                settings.isAlgorithmicDarkeningAllowed = isDark
                            }

                            defaultMobileUa = settings.userAgentString
                                .replace("; wv", "")
                                .replace("Version/4.0 ", "")
                            applyUserAgentMode(this, desktopMode)

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    if (request?.isForMainFrame == false) return false
                                    val uri = request?.url ?: return false
                                    val scheme = uri.scheme?.lowercase().orEmpty()
                                    if (scheme in setOf("http", "https", "file", "about", "blob", "data")) {
                                        loadError = null
                                        return false
                                    }
                                    if (scheme == "intent") {
                                        val fallback = runCatching {
                                            Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                                                .getStringExtra("browser_fallback_url")
                                        }.getOrNull()
                                        if (!fallback.isNullOrBlank()) {
                                            view?.loadUrl(fallback)
                                        }
                                    }
                                    return true
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: android.graphics.Bitmap?
                                ) {
                                    loadError = null
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (!url.isNullOrBlank()) {
                                        onActiveUrlChange(url)
                                        onUrlInputChange(url)
                                    }
                                    pageTitle = view?.title?.trim().orEmpty()
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    runCatching { CookieManager.getInstance().flush() }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        loadError = "${error?.errorCode ?: -1}: ${error?.description}"
                                    }
                                    if (consoleLogs.size < 80) {
                                        consoleLogs += WebConsoleEntry(
                                            level = "ERR",
                                            message = "${error?.errorCode}: ${error?.description}",
                                            source = request?.url?.lastPathSegment ?: "net"
                                        )
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    if (consoleLogs.size < 80) {
                                        consoleLogs += WebConsoleEntry(
                                            level = "ERR",
                                            message = "HTTP ${errorResponse?.statusCode} ${errorResponse?.reasonPhrase.orEmpty()}".trim(),
                                            source = request?.url?.lastPathSegment ?: "http"
                                        )
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) {
                                        pageTitle = title.trim()
                                    }
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    if (consoleMessage != null && consoleLogs.size < 80) {
                                        val lvl = when (consoleMessage.messageLevel()) {
                                            ConsoleMessage.MessageLevel.ERROR -> "ERR"
                                            ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                            else -> "LOG"
                                        }
                                        consoleLogs += WebConsoleEntry(
                                            level = lvl,
                                            message = consoleMessage.message().orEmpty(),
                                            source = "L${consoleMessage.lineNumber()}"
                                        )
                                    }
                                    return super.onConsoleMessage(consoleMessage)
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?
                                ): Boolean {
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val hostView = view ?: return false
                                    val tempPopup = WebView(hostView.context).apply {
                                        settings.javaScriptEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                popupView: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val popupUrl = request?.url?.toString().orEmpty()
                                                if (popupUrl.startsWith("http://") || popupUrl.startsWith("https://")) {
                                                    hostView.loadUrl(popupUrl)
                                                }
                                                popupView?.destroy()
                                                return true
                                            }
                                        }
                                    }
                                    transport.webView = tempPopup
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }

                            loadUrl(activeUrl)
                            webViewRef = this
                        }
                    }
                )

                val err = loadError
                if (err != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MiuixTheme.colorScheme.background.copy(alpha = 0.94f))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "无法打开网页预览",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = onSurface
                            )
                            Text(
                                text = err,
                                fontSize = 11.5.sp,
                                color = muted
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(primary.copy(alpha = if (isDark) 0.25f else 0.14f))
                                        .clickable {
                                            loadError = null
                                            webViewRef?.reload()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text("重试", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primary)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(onSurface.copy(alpha = 0.08f))
                                        .clickable { showConsole = true }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text("查看控制台", fontSize = 12.sp, color = onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = showConsole && activeUrl.isNotBlank()) {
            WebConsoleDrawer(
                logs = consoleLogs,
                onClear = { consoleLogs.clear() }
            )
        }
    }
}
