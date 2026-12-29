package io.github.comicfly.agyd.ui.screens

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.comicfly.agyd.R
import io.github.comicfly.agyd.data.prefs.RiskPolicyMode
import io.github.comicfly.agyd.data.protocol.AccountQuotaBucket
import io.github.comicfly.agyd.data.protocol.AccountQuotaState
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.ApprovalOption
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.protocol.CoordinateMapper
import io.github.comicfly.agyd.data.protocol.InputOverlayEvent
import io.github.comicfly.agyd.data.protocol.SessionConfigState
import io.github.comicfly.agyd.data.protocol.SessionUsage
import io.github.comicfly.agyd.data.protocol.TurnUsage
import io.github.comicfly.agyd.data.runtime.WorkspaceArtifactItem
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.state.ChatTimelineItem
import io.github.comicfly.agyd.state.ControlMode
import io.github.comicfly.agyd.state.DaemonConnectionState
import io.github.comicfly.agyd.state.DiffLineKind
import io.github.comicfly.agyd.state.FileDiffLine
import io.github.comicfly.agyd.state.ModelActivityPhase
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydDialogCard
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassIconButton
import io.github.comicfly.agyd.ui.glass.AgydForegroundGlassCapsule
import io.github.comicfly.agyd.ui.glass.AgydInputField
import io.github.comicfly.agyd.ui.glass.AgydMarkdownText
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.AttachIconGlyph
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.glass.TaskItemStatus
import io.github.comicfly.agyd.ui.glass.TaskStatusGlyph
import io.github.comicfly.agyd.ui.glass.MenuIconGlyph
import io.github.comicfly.agyd.ui.glass.ModelBrandIcon
import io.github.comicfly.agyd.ui.glass.SendArrowGlyph
import io.github.comicfly.agyd.ui.glass.SettingsIconGlyph
import io.github.comicfly.agyd.ui.glass.WorkspacePanelGlyph
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun isSubagentToolCard(card: ChatTimelineItem.ToolCard): Boolean {
    if (card.kind.equals("subagent", ignoreCase = true)) return true
    if (card.toolName.contains("subagent", ignoreCase = true) || card.title.contains("subagent", ignoreCase = true)) {
        return true
    }
    if (card.outputText.contains("Created the following subagent", ignoreCase = true)) return true
    if (card.inputText.contains("\"Role\"", ignoreCase = true) && card.inputText.contains("\"Prompt\"", ignoreCase = true)) {
        return true
    }
    return false
}

internal fun extractSubagentField(text: String, key: String): String? {
    if (text.isBlank()) return null
    val jsonRegex = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""", RegexOption.IGNORE_CASE)
    val jsonRaw = jsonRegex.find(text)?.groupValues?.getOrNull(1)
    if (jsonRaw != null) {
        return jsonRaw
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .trim()
            .removeSurrounding("\"")
            .takeIf { it.isNotBlank() }
    }
    val kvRegex = Regex("""\b${Regex.escape(key)}\s*[:=]\s*([^\s,}\]"']+)""", RegexOption.IGNORE_CASE)
    return kvRegex.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
}

internal fun extractSubagentConversationId(card: ChatTimelineItem.ToolCard): String? {
    val keys = listOf("conversationId", "conversation_id", "sessionId", "session_id")
    for (src in listOf(card.outputText, card.inputText)) {
        for (k in keys) {
            extractSubagentField(src, k)?.let { return it }
        }
    }
    return SubagentUuidRegex.find(card.outputText)?.value
        ?: SubagentUuidRegex.find(card.inputText)?.value
}

internal fun extractSubagentDisplayTitle(card: ChatTimelineItem.ToolCard): String {
    return extractSubagentField(card.inputText, "Role")
        ?: extractSubagentField(card.inputText, "role")
        ?: card.title.takeIf { it.isNotBlank() && !it.equals("other", ignoreCase = true) }
        ?: "Subagent"
}

@Composable
internal fun WorkspaceInspectorDialog(
    timeline: List<ChatTimelineItem>,
    artifacts: List<WorkspaceArtifactItem>,
    isLoadingArtifacts: Boolean,
    workDir: String,
    onRefreshArtifacts: () -> Unit,
    onOpenArtifact: (WorkspaceArtifactItem) -> Unit,
    onInspectSubagent: (ChatTimelineItem.ToolCard) -> Unit,
    onDismiss: () -> Unit
) {
    val sortedArtifacts = remember(artifacts) {
        artifacts.sortedWith(
            compareByDescending<WorkspaceArtifactItem> { it.modifiedSec }.thenBy { it.name.lowercase() }
        )
    }
    val allTools = remember(timeline) {
        timeline
            .filterIsInstance<ChatTimelineItem.ToolCard>()
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<ChatTimelineItem.ToolCard>> {
                    it.value.finishedAtMs ?: it.value.startedAtMs
                }.thenByDescending { it.index }
            )
            .map { it.value }
    }
    val subagents = remember(allTools) { allTools.filter { isSubagentToolCard(it) } }
    val terminalTools = remember(allTools) { allTools.filterNot { isSubagentToolCard(it) } }

    var selectedTab by remember {
        mutableStateOf(
            when {
                artifacts.isNotEmpty() || isLoadingArtifacts -> 0
                subagents.isNotEmpty() -> 2
                terminalTools.isNotEmpty() -> 3
                else -> 0
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 48.dp),
            contentAlignment = Alignment.Center
        ) {
            AgydDialogCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(540.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    io.github.comicfly.agyd.ui.glass.AgydSectionDialogHeader(
                        title = "工作台 · 产物与工具",
                        subtitle = workDir,
                        monospaceSubtitle = true,
                        trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(io.github.comicfly.agyd.ui.glass.AgydSpacing.sm)) {
                                Box(
                                    modifier = Modifier
                                        .size(io.github.comicfly.agyd.ui.glass.AgydTouchTarget.compact)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                        .clickable(onClick = onRefreshArtifacts),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "↻",
                                        fontSize = 15.sp,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(io.github.comicfly.agyd.ui.glass.AgydTouchTarget.compact)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                        .clickable(onClick = onDismiss),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "×",
                                        fontSize = 16.sp,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    )

                    // 4-tab segmented selector (Files / Web Browser / Subagent / Terminal)
                    io.github.comicfly.agyd.ui.glass.AgydSegmentedTabBar(
                        labels = listOf(
                            "文件 (${sortedArtifacts.size})",
                            "网页",
                            "Agent (${subagents.size})",
                            "终端 (${terminalTools.size})"
                        ),
                        selectedIndex = selectedTab,
                        onSelect = { selectedTab = it }
                    )

                    if (selectedTab == 1) {
                        MiniWebBrowserPane(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (selectedTab) {
                                0 -> {
                                if (isLoadingArtifacts) {
                                    io.github.comicfly.agyd.ui.glass.AgydEmptyStateCard(
                                        message = "正在扫描工作区文件产物…"
                                    )
                                } else if (sortedArtifacts.isEmpty()) {
                                    io.github.comicfly.agyd.ui.glass.AgydEmptyStateCard(
                                        message = "当前工作区暂无生成的文件产物。"
                                    )
                                } else {
                                    sortedArtifacts.forEach { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.6f))
                                                .border(
                                                    0.75.dp,
                                                    MiuixTheme.colorScheme.outline.copy(alpha = 0.25f),
                                                    RoundedCornerShape(14.dp)
                                                )
                                                .clickable(enabled = !item.isDirectory) { onOpenArtifact(item) }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            val fileKind = detectArtifactPreviewKind(item.name)
                                            val kindBadge = if (item.isDirectory) "DIR" else artifactKindShortBadge(item.name)
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(
                                                        when {
                                                            item.isDirectory -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                                                            fileKind == ArtifactPreviewKind.IMAGE -> Color(0xFF10B981).copy(alpha = 0.16f)
                                                            fileKind == ArtifactPreviewKind.HTML -> Color(0xFFF59E0B).copy(alpha = 0.16f)
                                                            fileKind == ArtifactPreviewKind.MARKDOWN -> Color(0xFF8B5CF6).copy(alpha = 0.16f)
                                                            fileKind == ArtifactPreviewKind.CODE -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                                                            else -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                                                        }
                                                    )
                                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = kindBadge,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = when {
                                                        item.isDirectory -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                        fileKind == ArtifactPreviewKind.IMAGE -> Color(0xFF10B981)
                                                        fileKind == ArtifactPreviewKind.HTML -> Color(0xFFD97706)
                                                        fileKind == ArtifactPreviewKind.MARKDOWN -> Color(0xFF8B5CF6)
                                                        fileKind == ArtifactPreviewKind.CODE -> MiuixTheme.colorScheme.primary
                                                        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    }
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.name,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MiuixTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = item.path,
                                                    fontSize = 10.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!item.isDirectory) {
                                                Text(
                                                    text = formatFileSize(item.sizeBytes),
                                                    fontSize = 11.sp,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            2 -> {
                                if (subagents.isEmpty()) {
                                    Text(
                                        text = "当前会话暂无 Subagent 调用记录。",
                                        fontSize = 13.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.padding(vertical = 18.dp)
                                    )
                                } else {
                                    subagents.forEach { card ->
                                        InspectorSubagentRow(
                                            card = card,
                                            onInspectOutput = { onInspectSubagent(card) }
                                        )
                                    }
                                }
                            }

                            else -> {
                                if (terminalTools.isEmpty()) {
                                    Text(
                                        text = "当前会话暂无终端或工具调用记录。",
                                        fontSize = 13.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.padding(vertical = 18.dp)
                                    )
                                } else {
                                    terminalTools.forEach { card ->
                                        InspectorTerminalToolRow(card = card)
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorSubagentRow(
    card: ChatTimelineItem.ToolCard,
    onInspectOutput: () -> Unit
) {
    val role = remember(card.inputText, card.title) {
        extractSubagentDisplayTitle(card)
    }
    val model = remember(card.inputText) {
        extractSubagentField(card.inputText, "Model")
            ?: extractSubagentField(card.inputText, "model")
    }
    val prompt = remember(card.inputText) {
        extractSubagentField(card.inputText, "Prompt")
            ?: extractSubagentField(card.inputText, "prompt")
    }
    val convId = remember(card.outputText, card.inputText) {
        extractSubagentConversationId(card)
    }
    val stageLower = card.stage.lowercase()
    val isDone = stageLower in setOf("completed", "done", "succeeded")
    val isFailed = stageLower in setOf("failed", "error", "denied", "cancelled")
    val statusColor = when {
        isFailed -> AgydColors.RiskCritical
        isDone -> AgydColors.StatusConnected
        else -> AgydColors.StatusConnecting
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.6f))
            .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable(onClick = onInspectOutput)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = "🤖", fontSize = 14.sp)
            Text(
                text = role,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!model.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = model,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.primary
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(statusColor.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (isFailed) "失败" else if (isDone) "完成" else "运行中",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor
                )
            }
        }
        if (!prompt.isNullOrBlank()) {
            Text(
                text = prompt,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (!convId.isNullOrBlank()) "会话 ${convId.take(12)}…" else "调用 ${card.callId.take(16)}…",
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.75f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.14f))
                    .clickable(onClick = onInspectOutput)
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "查看完整输出 ›",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun SubagentOutputDialog(
    title: String,
    conversationId: String?,
    prompt: String?,
    rawOutput: String?,
    timeline: List<ChatTimelineItem>,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    var showPrompt by remember(conversationId, title) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            AgydDialogCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 640.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "🤖 $title",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!conversationId.isNullOrBlank()) {
                                Text(
                                    text = "Subagent 会话 · ${conversationId.take(16)}…",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!conversationId.isNullOrBlank()) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                        .clickable(onClick = onRefresh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "↻",
                                        fontSize = 14.sp,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                    .clickable(onClick = onDismiss),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "×",
                                    fontSize = 15.sp,
                                    color = MiuixTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (!prompt.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.07f))
                                .border(
                                    0.6.dp,
                                    MiuixTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { showPrompt = !showPrompt }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "分派任务",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (showPrompt) "收起" else "展开",
                                    fontSize = 10.5.sp,
                                    color = MiuixTheme.colorScheme.primary
                                )
                            }
                            Text(
                                text = prompt,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = if (showPrompt) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isLoading && timeline.isEmpty()) {
                            Text(
                                text = "正在加载任务输出…",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(vertical = 20.dp)
                            )
                        } else if (timeline.isNotEmpty()) {
                            timeline.forEach { item ->
                                when (item) {
                                    is ChatTimelineItem.AssistantParagraph -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.7f))
                                                .border(
                                                    0.6.dp,
                                                    MiuixTheme.colorScheme.outline.copy(alpha = 0.35f),
                                                    RoundedCornerShape(14.dp)
                                                )
                                                .padding(12.dp)
                                        ) {
                                            AgydMarkdownText(
                                                markdown = item.text,
                                                isStreaming = item.isStreaming,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                    is ChatTimelineItem.ThinkingBlock -> {
                                        var thinkExpanded by remember(item.id) { mutableStateOf(false) }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.055f))
                                                .clickable { thinkExpanded = !thinkExpanded }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "✦ 思考过程",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MiuixTheme.colorScheme.primary
                                                )
                                                Text(
                                                    text = if (thinkExpanded) "收起" else "展开",
                                                    fontSize = 11.sp,
                                                    color = MiuixTheme.colorScheme.primary
                                                )
                                            }
                                            if (thinkExpanded) {
                                                Text(
                                                    text = item.text.trim(),
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 17.sp,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                )
                                            }
                                        }
                                    }
                                    is ChatTimelineItem.ToolCard -> {
                                        InspectorTerminalToolRow(card = item)
                                    }
                                    is ChatTimelineItem.UserParagraph -> {
                                        if (prompt.isNullOrBlank() || item.text.trim() != prompt.trim()) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                                                    .padding(10.dp)
                                            ) {
                                                Text(
                                                    text = item.text.trim(),
                                                    fontSize = 12.sp,
                                                    lineHeight = 17.sp,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                )
                                            }
                                        }
                                    }
                                    is ChatTimelineItem.SystemNotice -> {
                                        SystemNoticeRow(
                                            id = "sub-${item.id}",
                                            notices = listOf(item),
                                            isError = item.isError
                                        )
                                    }
                                    is ChatTimelineItem.TodoChecklistCard -> TodoChecklistCardRow(item)
                                    is ChatTimelineItem.CompactionNotice -> Unit
                                }
                            }
                        } else {
                            Text(
                                text = if (!conversationId.isNullOrBlank()) {
                                    "任务暂无文本输出，可能仍在运行中，可点击右上角刷新。"
                                } else {
                                    "以下为工具返回的原始输出："
                                },
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                            if (!rawOutput.isNullOrBlank()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = rawOutput.trim(),
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 16.sp,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorTerminalToolRow(card: ChatTimelineItem.ToolCard) {
    var expanded by remember(card.id) { mutableStateOf(false) }
    val stageLower = card.stage.lowercase()
    val isDone = stageLower in setOf("completed", "done", "succeeded")
    val isFailed = stageLower in setOf("failed", "error", "denied", "cancelled")
    val statusColor = when {
        isFailed -> AgydColors.RiskCritical
        isDone -> AgydColors.StatusConnected
        else -> AgydColors.StatusConnecting
    }
    val icon = when (card.kind?.lowercase()) {
        "execute", "command", "shell" -> "⌘"
        "read" -> "📄"
        "edit", "write" -> "✏️"
        "search" -> "🔍"
        else -> if (card.toolName == "root_shell") "⌘" else "🔧"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.6f))
            .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable { expanded = !expanded }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = icon, fontSize = 13.5.sp)
            Text(
                text = card.title.ifBlank { card.toolName },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(statusColor.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = if (isFailed) "失败" else if (isDone) "完成" else "执行中",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = statusColor
                )
            }
        }
        if (expanded) {
            if (card.inputText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                        .padding(8.dp)
                ) {
                    Text(
                        text = card.inputText.trim(),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
            if (card.outputText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                        .padding(8.dp)
                ) {
                    Text(
                        text = card.outputText.trim(),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtifactPreviewDialog(
    title: String,
    content: String,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 56.dp),
            contentAlignment = Alignment.Center
        ) {
            AgydDialogCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 560.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "×", fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    ) {
                        Text(
                            text = content,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp,
                            color = MiuixTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

