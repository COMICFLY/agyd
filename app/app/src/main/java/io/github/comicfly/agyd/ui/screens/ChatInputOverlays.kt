package io.github.comicfly.agyd.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.data.protocol.SlashCommandInfo
import io.github.comicfly.agyd.data.runtime.LocalSkillInfo
import io.github.comicfly.agyd.data.runtime.WorkspaceMentionEntry
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

sealed interface ComposerTrigger {
    val startIndex: Int
    val query: String

    data class Slash(
        override val startIndex: Int,
        override val query: String
    ) : ComposerTrigger

    data class Mention(
        override val startIndex: Int,
        override val query: String
    ) : ComposerTrigger
}

/**
 * Detects an active official-style `/` slash command or `@` file mention token at the tail
 * of the chat input draft.
 */
fun detectComposerTrigger(draft: String): ComposerTrigger? {
    if (draft.isEmpty()) return null
    val lastWhitespaceIdx = draft.indexOfLast { it.isWhitespace() }
    val tokenStart = lastWhitespaceIdx + 1
    if (tokenStart >= draft.length) return null
    val token = draft.substring(tokenStart)
    if (token.startsWith("/")) {
        // Slash commands trigger at start of draft or start of a new line
        val isLineStart = tokenStart == 0 || draft[tokenStart - 1] == '\n'
        if (!isLineStart) return null
        val query = token.substring(1)
        if (query.contains('/')) return null
        return ComposerTrigger.Slash(startIndex = tokenStart, query = query)
    }
    if (token.startsWith("@")) {
        val query = token.substring(1)
        return ComposerTrigger.Mention(startIndex = tokenStart, query = query)
    }
    return null
}

/**
 * Replaces the active `/` or `@` trigger token at the end of [draft] with [replacement] + trailing space.
 */
fun applyComposerSuggestion(
    draft: String,
    trigger: ComposerTrigger,
    replacement: String
): String {
    val prefix = draft.substring(0, trigger.startIndex.coerceIn(0, draft.length))
    val token = when (trigger) {
        is ComposerTrigger.Slash -> "/${replacement.removePrefix("/")}"
        is ComposerTrigger.Mention -> "@${replacement.removePrefix("@")}"
    }
    return "$prefix$token "
}

@Composable
internal fun ChatComposerSuggestionOverlay(
    trigger: ComposerTrigger?,
    availableCommands: List<SlashCommandInfo>,
    localSkills: List<LocalSkillInfo>,
    mentionEntries: List<WorkspaceMentionEntry>,
    isLoadingMentions: Boolean,
    workDir: String,
    onSelectSlashCommand: (SlashCommandInfo) -> Unit,
    onSelectMention: (String) -> Unit,
    onRefreshMentions: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val cardBg = if (isDark) Color(0xFF1A1C23).copy(alpha = 0.97f) else Color(0xFFFAFBFD).copy(alpha = 0.98f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary

    val mergedCommands = remember(availableCommands, localSkills) {
        val byName = LinkedHashMap<String, SlashCommandInfo>()
        availableCommands.forEach { cmd ->
            byName[cmd.name.lowercase()] = cmd
        }
        localSkills.forEach { skill ->
            val key = skill.name.lowercase()
            if (key !in byName) {
                byName[key] = SlashCommandInfo(
                    name = skill.name,
                    description = skill.description,
                    source = "skill"
                )
            }
        }
        byName.values.toList()
    }

    val filteredCommands = remember(trigger, mergedCommands) {
        val slash = trigger as? ComposerTrigger.Slash ?: return@remember emptyList()
        val q = slash.query.trim().lowercase()
        if (q.isEmpty()) {
            mergedCommands
        } else {
            mergedCommands
                .filter { it.name.lowercase().contains(q) || it.description.lowercase().contains(q) }
                .sortedWith(
                    compareByDescending<SlashCommandInfo> { it.name.lowercase().startsWith(q) }
                        .thenBy { it.name.lowercase() }
                )
        }
    }

    val filteredMentions = remember(trigger, mentionEntries) {
        val mention = trigger as? ComposerTrigger.Mention ?: return@remember emptyList()
        val q = mention.query.trim().lowercase()
        if (q.isEmpty()) {
            mentionEntries.take(40)
        } else {
            mentionEntries
                .filter {
                    it.relativePath.lowercase().contains(q) || it.name.lowercase().contains(q)
                }
                .sortedWith(
                    compareByDescending<WorkspaceMentionEntry> { it.name.lowercase().startsWith(q) }
                        .thenByDescending { it.isDirectory }
                        .thenBy { it.relativePath.lowercase() }
                )
                .take(40)
        }
    }

    val shouldShow = when (trigger) {
        is ComposerTrigger.Slash -> filteredCommands.isNotEmpty()
        is ComposerTrigger.Mention -> true
        null -> false
    }

    AnimatedVisibility(
        visible = shouldShow,
        enter = fadeIn(tween(130)) + expandVertically(
            animationSpec = tween(170, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Bottom
        ),
        exit = fadeOut(tween(100)) + shrinkVertically(
            animationSpec = tween(130, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Bottom
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (isDark) 18.dp else 12.dp,
                    shape = RoundedCornerShape(18.dp),
                    ambientColor = Color.Black.copy(alpha = 0.42f),
                    spotColor = Color.Black.copy(alpha = 0.42f)
                )
                .clip(RoundedCornerShape(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (trigger) {
                is ComposerTrigger.Slash -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "斜杠命令 · agy",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = muted
                        )
                        Text(
                            text = "${filteredCommands.size} 项",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = muted.copy(alpha = 0.8f)
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 210.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(items = filteredCommands, key = { "cmd-${it.name}" }) { cmd ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .clickable { onSelectSlashCommand(cmd) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "/${cmd.name}",
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primary,
                                    maxLines = 1
                                )
                                Text(
                                    text = cmd.description.ifBlank { "执行 /${cmd.name} 命令" },
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.80f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (cmd.source == "skill") {
                                    Text(
                                        text = "技能",
                                        fontSize = 10.sp,
                                        color = primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(primary.copy(alpha = 0.12f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                is ComposerTrigger.Mention -> {
                    val workDirShort = workDir.trimEnd('/').substringAfterLast('/').ifBlank { workDir }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "引用工作区文件 · $workDirShort",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (isLoadingMentions) "扫描中…" else "刷新",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !isLoadingMentions, onClick = onRefreshMentions)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    if (filteredMentions.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectMention(workDir) }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ComposerFolderGlyph(color = primary)
                            Text(
                                text = if (isLoadingMentions) {
                                    "正在扫描当前工作区文件…"
                                } else if (trigger.query.isBlank()) {
                                    "当前工作区为空 · 点击引用根目录 @$workDirShort"
                                } else {
                                    "未找到匹配 \"${trigger.query}\" 的文件"
                                },
                                fontSize = 12.sp,
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 210.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(items = filteredMentions, key = { "m-${it.absolutePath}" }) { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(11.dp))
                                        .clickable { onSelectMention(entry.relativePath) }
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    if (entry.isDirectory) {
                                        ComposerFolderGlyph(color = primary)
                                    } else {
                                        ComposerFileGlyph(color = muted)
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MiuixTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (entry.relativePath != entry.name) {
                                            Text(
                                                text = entry.relativePath,
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = muted.copy(alpha = 0.85f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (entry.isDirectory) "目录" else formatCompactBytes(entry.sizeBytes),
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = muted.copy(alpha = 0.78f)
                                    )
                                }
                            }
                        }
                    }
                }

                null -> Unit
            }
        }
    }
}

private fun formatCompactBytes(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format("%.1f MB", bytes / 1_048_576.0)
    bytes >= 1_024L -> String.format("%.1f KB", bytes / 1_024.0)
    else -> "${bytes} B"
}

@Composable
internal fun ComposerFolderGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(15.dp)) {
        val sw = 1.35.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.12f, h * 0.24f)
            lineTo(w * 0.42f, h * 0.24f)
            lineTo(w * 0.52f, h * 0.36f)
            lineTo(w * 0.88f, h * 0.36f)
            lineTo(w * 0.88f, h * 0.80f)
            lineTo(w * 0.12f, h * 0.80f)
            close()
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
internal fun ComposerFileGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(15.dp)) {
        val sw = 1.35.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.20f, h * 0.14f),
            size = Size(w * 0.60f, h * 0.72f),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(w * 0.34f, h * 0.42f),
            end = Offset(w * 0.66f, h * 0.42f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.34f, h * 0.60f),
            end = Offset(w * 0.58f, h * 0.60f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}
