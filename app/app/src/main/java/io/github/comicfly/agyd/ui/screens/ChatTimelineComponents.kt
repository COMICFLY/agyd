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


@Composable
internal fun UserMessageRow(
    text: String,
    deliveryState: io.github.comicfly.agyd.state.UserMessageDeliveryState =
        io.github.comicfly.agyd.state.UserMessageDeliveryState.SENT,
    deliveryError: String? = null,
    actionsExpanded: Boolean = false,
    isLatestUserMessage: Boolean = false,
    onToggleActions: () -> Unit = {},
    onCopy: () -> Unit = {},
    onEdit: () -> Unit = {},
    onRecall: () -> Unit = {},
    onRetryFailed: () -> Unit = {},
    onEditFailed: () -> Unit = {},
    onDismissFailed: () -> Unit = {}
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val primary = MiuixTheme.colorScheme.primary
    val isSending = deliveryState == io.github.comicfly.agyd.state.UserMessageDeliveryState.SENDING
    val isFailed = deliveryState == io.github.comicfly.agyd.state.UserMessageDeliveryState.FAILED
    var copiedFeedback by remember(text) { mutableStateOf(false) }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            kotlinx.coroutines.delay(1_400L)
            copiedFeedback = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        val bubbleShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
        Box(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(bubbleShape)
                .background(
                    when {
                        isFailed -> primary.copy(alpha = if (isDark) 0.56f else 0.72f)
                        isSending -> primary.copy(alpha = 0.84f)
                        else -> primary
                    }
                )
                .then(
                    if (isFailed) {
                        Modifier.border(1.dp, AgydColors.RiskCritical.copy(alpha = 0.78f), bubbleShape)
                    } else {
                        Modifier
                    }
                )
                .pointerInput(text, isFailed) {
                    detectTapGestures(
                        onTap = { if (!isFailed) onToggleActions() },
                        onLongPress = { onToggleActions() }
                    )
                }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = text,
                color = MiuixTheme.colorScheme.onPrimary,
                fontSize = 14.5.sp,
                lineHeight = 21.sp
            )
        }

        if (isSending) {
            Text(
                text = "发送中…",
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.80f),
                modifier = Modifier.padding(end = 4.dp)
            )
        } else if (isFailed) {
            Row(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .padding(end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(AgydColors.RiskCritical)
                )
                Text(
                    text = deliveryError?.takeIf { it.isNotBlank() }?.let { "发送失败 · $it" } ?: "发送失败",
                    fontSize = 11.sp,
                    color = AgydColors.RiskCritical,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(primary.copy(alpha = if (isDark) 0.22f else 0.14f))
                        .clickable(onClick = onRetryFailed)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "重发",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(onSurface.copy(alpha = if (isDark) 0.10f else 0.07f))
                        .clickable(onClick = onEditFailed)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "编辑",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = onSurface.copy(alpha = 0.86f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(AgydColors.RiskCritical.copy(alpha = if (isDark) 0.16f else 0.10f))
                        .clickable(onClick = onDismissFailed)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "删除",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = AgydColors.RiskCritical,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = actionsExpanded,
            enter = expandVertically(animationSpec = tween(160)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(140)) + fadeOut(animationSpec = tween(120))
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surface.copy(alpha = if (isDark) 0.88f else 0.94f))
                    .border(
                        0.75.dp,
                        MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.36f else 0.45f),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onCopy()
                            copiedFeedback = true
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (copiedFeedback) "已复制" else "复制",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (copiedFeedback) AgydColors.StatusConnected else onSurface.copy(alpha = 0.88f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isLatestUserMessage) "修改" else "编辑重发",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (isLatestUserMessage) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onRecall)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "撤回",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = AgydColors.RiskCritical,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditUserMessageDialog(
    initialText: String,
    isLatestUserMessage: Boolean,
    onFillInputOnly: (String) -> Unit,
    onConfirmResend: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val cleanInitial = remember(initialText) {
        val trimmed = initialText.trim()
        if (trimmed.startsWith("📎 ")) {
            val sep = trimmed.indexOf("\n\n")
            if (sep >= 0) trimmed.substring(sep + 2).trim() else trimmed
        } else {
            trimmed
        }
    }
    var draft by remember(cleanInitial) { mutableStateOf(cleanInitial) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AgydDialogCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isLatestUserMessage) "修改消息" else "编辑并重新发送",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "×", fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurface)
                    }
                }

                AgydInputField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = "输入修改后的内容…",
                    singleLine = false,
                    maxLines = 8
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgydSecondaryButton(
                        text = "填入输入框",
                        enabled = draft.trim().isNotEmpty(),
                        onClick = { onFillInputOnly(draft.trim()) },
                        modifier = Modifier.weight(1f)
                    )
                    AgydPrimaryButton(
                        text = "保存并重发",
                        enabled = draft.trim().isNotEmpty(),
                        onClick = { onConfirmResend(draft.trim()) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun AssistantParagraphRow(
    text: String,
    isStreaming: Boolean,
    isIntermediateCommentary: Boolean = false,
    onFileLinkClick: ((path: String, name: String) -> Unit)? = null
) {
    val isDark = LocalAgydDarkTheme.current
    if (isIntermediateCommentary) {
        val railColor = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.34f else 0.42f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 1.dp)
                .drawBehind {
                    val x = 2.dp.toPx()
                    drawLine(
                        color = railColor,
                        start = Offset(x, 3.dp.toPx()),
                        end = Offset(x, (size.height - 3.dp.toPx()).coerceAtLeast(3.dp.toPx())),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                .padding(start = 12.dp, top = 2.dp, bottom = 2.dp, end = 4.dp)
        ) {
            AgydMarkdownText(
                markdown = text,
                isStreaming = isStreaming,
                modifier = Modifier.fillMaxWidth(),
                onFileLinkClick = onFileLinkClick
            )
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MiuixTheme.colorScheme.surface)
                .border(
                    0.5.dp,
                    MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.30f else 0.42f),
                    RoundedCornerShape(18.dp)
                )
                .padding(14.dp)
        ) {
            AgydMarkdownText(
                markdown = text,
                isStreaming = isStreaming,
                modifier = Modifier.fillMaxWidth(),
                onFileLinkClick = onFileLinkClick
            )
        }
    }
}

@Composable
internal fun LoadEarlierRemoteBanner(
    remainingOlderSteps: Int,
    isLoading: Boolean,
    errorMessage: String?,
    onLoadOlder: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.30f else 0.36f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (errorMessage != null) AgydColors.RiskCritical.copy(alpha = 0.10f)
                    else onSurface.copy(alpha = if (isDark) 0.055f else 0.04f)
                )
                .border(
                    width = 0.75.dp,
                    color = if (errorMessage != null) AgydColors.RiskCritical.copy(alpha = 0.35f) else outline,
                    shape = RoundedCornerShape(14.dp)
                )
                .clickable(enabled = !isLoading, onClick = onLoadOlder)
                .padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = when {
                    isLoading -> "正在加载更早消息…"
                    errorMessage != null -> "加载失败，点击重试（还有 $remainingOlderSteps 步）"
                    else -> "↑ 加载更早消息（前 $remainingOlderSteps 步）"
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = when {
                    isLoading -> muted
                    errorMessage != null -> AgydColors.RiskCritical
                    else -> primary
                }
            )
        }
    }
}

@Composable
internal fun ThinkingBlockCard(
    block: ChatTimelineItem.ThinkingBlock,
    onToggle: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val pulse = rememberInfiniteTransition(label = "think_pulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "think_dot"
    )
    val accent = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val outline = MiuixTheme.colorScheme.outline
    val headerLabel = if (block.isThinking) {
        "正在思考…"
    } else {
        val dur = block.durationMs?.takeIf { it >= 500L }?.let { formatDurationMs(it) }
        if (dur != null) "已思考 $dur" else "已思考"
    }

    val isCompactCollapsed = !block.isThinking && !block.expanded
    val cardShape = RoundedCornerShape(if (isCompactCollapsed) 14.dp else 16.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(
                when {
                    block.isThinking -> accent.copy(alpha = if (isDark) 0.09f else 0.06f)
                    isCompactCollapsed -> onSurface.copy(alpha = if (isDark) 0.035f else 0.025f)
                    else -> accent.copy(alpha = 0.055f)
                }
            )
            .border(
                0.75.dp,
                when {
                    block.isThinking -> accent.copy(alpha = 0.35f)
                    isCompactCollapsed -> outline.copy(alpha = if (isDark) 0.28f else 0.34f)
                    else -> accent.copy(alpha = 0.22f)
                },
                cardShape
            )
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = if (isCompactCollapsed) 8.dp else 10.dp
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (block.isThinking) accent.copy(alpha = dotAlpha)
                                else muted.copy(alpha = 0.72f)
                            )
                    )
                    Text(
                        text = if (block.isThinking) "✦ $headerLabel" else headerLabel,
                        fontSize = 12.5.sp,
                        fontWeight = if (block.isThinking) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (block.isThinking) accent else onSurface.copy(alpha = 0.84f)
                    )
                }
                GroupChevronGlyph(
                    expanded = block.expanded,
                    color = if (block.isThinking) accent else muted
                )
            }

            if (block.isThinking && !block.expanded && block.text.isNotBlank()) {
                val preview = block.text.trim()
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toList()
                    .takeLast(4)
                    .joinToString("\n")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(42.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(accent.copy(alpha = 0.40f))
                    )
                    Text(
                        text = preview,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.86f),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            AnimatedVisibility(
                visible = block.expanded && block.text.isNotBlank(),
                enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(140))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.65f))
                        .padding(10.dp)
                ) {
                    Text(
                        text = block.text.trim(),
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompactionNoticeCard(item: ChatTimelineItem.CompactionNotice) {
    val isRunning = item.phase.lowercase() in setOf("started", "starting", "in_progress", "running")
    val tone = if (isRunning) AgydColors.StatusConnecting else MiuixTheme.colorScheme.primary
    val tokenDelta = if (item.beforeTokens != null && item.afterTokens != null) {
        "${formatTokenCount(item.beforeTokens)} → ${formatTokenCount(item.afterTokens)}"
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tone.copy(alpha = 0.08f))
            .border(0.75.dp, tone.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isRunning) "🗜️ 正在压缩上下文…" else "🗜️ 上下文已压缩",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tone
                )
                if (tokenDelta != null) {
                    Text(
                        text = tokenDelta,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
            if (!item.summary.isNullOrBlank()) {
                Text(
                    text = item.summary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
}

@Composable
internal fun InlineTurnStatusFooter(
    phase: ModelActivityPhase,
    activeToolTitle: String?,
    waitingApprovalTitle: String? = null,
    backgroundTaskLabel: String? = null,
    isRemoteWaiting: Boolean = false,
    startedAtMs: Long? = null,
    isRemoteMode: Boolean = false,
    isRemoteSyncing: Boolean = false,
    remoteLastSyncedAtMs: Long? = null,
    remoteSyncRetrying: Boolean = false,
    onManualRefreshRemote: (() -> Unit)? = null,
    onInspectBackgroundOutput: (() -> Unit)? = null
) {
    val isDark = LocalAgydDarkTheme.current
    val pulse = rememberInfiniteTransition(label = "phase_pulse")
    val alpha by pulse.animateFloat(
        initialValue = 0.30f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "phase_dot"
    )
    var nowMs by remember(startedAtMs, remoteLastSyncedAtMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMs, isRemoteMode, remoteLastSyncedAtMs) {
        if (startedAtMs == null && !isRemoteMode) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(500L)
        }
    }
    val elapsedLabel = startedAtMs?.let { s ->
        val diff = (nowMs - s).coerceAtLeast(0L)
        if (diff >= 500L) formatDurationMs(diff) else null
    }
    val syncAgeSec = remoteLastSyncedAtMs?.let { ts -> ((nowMs - ts).coerceAtLeast(0L) / 1000L) }
    val (label, dotColor) = when {
        !waitingApprovalTitle.isNullOrBlank() ->
            "等待人工审批 · ${waitingApprovalTitle.take(26)}" to MiuixTheme.colorScheme.primary
        isRemoteWaiting ->
            "等待远程审批或确认…" to MiuixTheme.colorScheme.primary
        !backgroundTaskLabel.isNullOrBlank() ->
            backgroundTaskLabel to AgydColors.StatusConnecting
        phase == ModelActivityPhase.THINKING ->
            "正在思考…" to MiuixTheme.colorScheme.primary
        phase == ModelActivityPhase.TOOL_CALLING -> {
            val t = activeToolTitle?.take(32)?.takeIf { it.isNotBlank() }
            when {
                t != null && t.startsWith("新建 ") -> "正在$t…" to AgydColors.StatusConnected
                t != null && t.startsWith("编辑 ") -> "正在$t…" to MiuixTheme.colorScheme.primary
                t != null -> "正在执行 · $t" to AgydColors.StatusConnecting
                else -> "正在调用工具…" to AgydColors.StatusConnecting
            }
        }
        phase == ModelActivityPhase.COMPACTING ->
            "正在压缩上下文…" to AgydColors.StatusConnecting
        phase == ModelActivityPhase.RESPONDING ->
            "正在生成回复…" to AgydColors.StatusConnected
        else ->
            "等待任务完成…" to MiuixTheme.colorScheme.primary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (isDark) dotColor.copy(alpha = 0.12f)
                    else dotColor.copy(alpha = 0.09f)
                )
                .border(
                    width = 0.75.dp,
                    color = dotColor.copy(alpha = if (isDark) 0.30f else 0.24f),
                    shape = RoundedCornerShape(14.dp)
                )
                .then(
                    if (onInspectBackgroundOutput != null) {
                        Modifier.clickable(onClick = onInspectBackgroundOutput)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isRemoteMode && isRemoteSyncing) {
                AgydCompactSpinner(
                    size = 10.dp,
                    strokeWidth = 1.6.dp,
                    color = dotColor
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.5.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = alpha))
                )
            }
            Text(
                text = if (elapsedLabel != null) "$label · $elapsedLabel" else label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (onInspectBackgroundOutput != null) {
                Text(
                    text = "查看输出 ›",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        if (isRemoteMode && onManualRefreshRemote != null) {
            val syncText = when {
                remoteSyncRetrying -> "重试同步"
                isRemoteSyncing -> "同步中"
                syncAgeSec != null && syncAgeSec <= 2L -> "已同步"
                syncAgeSec != null -> "${syncAgeSec}s前"
                else -> "刷新"
            }
            val syncTint = when {
                remoteSyncRetrying -> AgydColors.StatusConnecting
                isRemoteSyncing -> MiuixTheme.colorScheme.primary
                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (remoteSyncRetrying) AgydColors.StatusConnecting.copy(alpha = 0.14f)
                        else MiuixTheme.colorScheme.surface.copy(alpha = if (isDark) 0.56f else 0.72f)
                    )
                    .border(
                        0.75.dp,
                        if (remoteSyncRetrying) AgydColors.StatusConnecting.copy(alpha = 0.42f)
                        else MiuixTheme.colorScheme.outline.copy(alpha = 0.30f),
                        RoundedCornerShape(12.dp)
                    )
                    .clickable(onClick = onManualRefreshRemote)
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isRemoteSyncing) {
                    AgydCompactSpinner(
                        size = 9.5.dp,
                        strokeWidth = 1.5.dp,
                        color = syncTint
                    )
                }
                Text(
                    text = syncText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = syncTint,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

internal data class TurnChangedFileSummary(
    val path: String,
    val fileName: String,
    val parentDir: String?,
    val isCreate: Boolean,
    val addedLines: Int,
    val removedLines: Int,
    val editCount: Int = 1,
    val isCumulative: Boolean = false,
    val lastCardId: String? = null
)

internal sealed interface DisplayTimelineEntry {
    val key: String

    data class Single(
        val item: ChatTimelineItem,
        val isIntermediateCommentary: Boolean = false
    ) : DisplayTimelineEntry {
        override val key: String = item.id
    }

    data class ProcessGroup(
        val id: String,
        val items: List<ChatTimelineItem>,
        val isActiveGroup: Boolean = false
    ) : DisplayTimelineEntry {
        override val key: String = id
    }

    data class SystemNoticeGroup(
        val id: String,
        val items: List<ChatTimelineItem.SystemNotice>,
        val isError: Boolean
    ) : DisplayTimelineEntry {
        override val key: String = id
    }

    data class InteractiveQuestionForm(
        val id: String,
        val callId: String,
        val questions: List<InteractiveQuestionItem>,
        val isAnswered: Boolean
    ) : DisplayTimelineEntry {
        override val key: String = id
    }

    data class TurnFileChangesSummary(
        val id: String,
        val turnNumber: Int,
        val files: List<TurnChangedFileSummary>
    ) : DisplayTimelineEntry {
        override val key: String = id
    }

    data class TurnUsageFooter(
        val id: String,
        val turnNumber: Int,
        val usage: TurnUsage
    ) : DisplayTimelineEntry {
        override val key: String = id
    }
}

private fun isCollapsibleProcessItem(item: ChatTimelineItem): Boolean {
    return when (item) {
        is ChatTimelineItem.ThinkingBlock -> true
        is ChatTimelineItem.ToolCard ->
            !(item.toolName == "screen_capture" && !item.imageBase64.isNullOrBlank()) &&
                item.fileEditPath.isNullOrBlank()
        else -> false
    }
}

internal fun buildDisplayTimelineEntries(
    timeline: List<ChatTimelineItem>,
    sessionUsage: SessionUsage? = null,
    latestTurnUsage: TurnUsage? = null,
    isTurnActive: Boolean = false
): List<DisplayTimelineEntry> {
    if (timeline.isEmpty()) return emptyList()
    val result = mutableListOf<DisplayTimelineEntry>()
    val processBuffer = mutableListOf<ChatTimelineItem>()
    val sessionTurns = sessionUsage?.turns.orEmpty()
    val timelineUserCount = timeline.count { it is ChatTimelineItem.UserParagraph }

    fun resolveTurnUsage(userTurnIdx: Int, isLastTurn: Boolean): TurnUsage? {
        if (userTurnIdx < 0) {
            if (!isLastTurn) return null
            return sessionTurns.lastOrNull { it.hasAnyMetric }
                ?: latestTurnUsage?.takeIf { it.hasAnyMetric }
        }
        val mappedIdx = if (sessionTurns.size >= timelineUserCount && timelineUserCount > 0) {
            userTurnIdx + (sessionTurns.size - timelineUserCount)
        } else {
            userTurnIdx
        }
        val fromSession = sessionTurns.getOrNull(mappedIdx)?.takeIf { it.hasAnyMetric }
        if (fromSession != null) return fromSession
        if (isLastTurn && latestTurnUsage?.hasAnyMetric == true) {
            return latestTurnUsage
        }
        return null
    }

    fun flushProcessBuffer(isTrailingTail: Boolean = false) {
        if (processBuffer.isEmpty()) return
        if (processBuffer.size == 1 && processBuffer.first() is ChatTimelineItem.ThinkingBlock) {
            result.add(DisplayTimelineEntry.Single(processBuffer.first()))
        } else {
            val active = isTrailingTail && isTurnActive
            result.add(
                DisplayTimelineEntry.ProcessGroup(
                    id = "proc-${processBuffer.first().id}",
                    items = processBuffer.toList(),
                    isActiveGroup = active
                )
            )
        }
        processBuffer.clear()
    }

    var currentUserTurnIdx = -1
    var hasReplyInCurrentTurn = false
    val currentTurnFileChanges = LinkedHashMap<String, TurnChangedFileSummary>()
    var pendingQuestionCard: Pair<ChatTimelineItem.ToolCard, List<InteractiveQuestionItem>>? = null
    var pendingTurnTodoCard: ChatTimelineItem.TodoChecklistCard? = null

    fun flushPendingTodoCard() {
        val todo = pendingTurnTodoCard ?: return
        pendingTurnTodoCard = null
        result.add(DisplayTimelineEntry.Single(todo))
    }

    fun flushPendingQuestionForm(isAnswered: Boolean) {
        val pair = pendingQuestionCard ?: return
        pendingQuestionCard = null
        result.add(
            DisplayTimelineEntry.InteractiveQuestionForm(
                id = "askq-${pair.first.id}",
                callId = pair.first.callId,
                questions = pair.second,
                isAnswered = isAnswered
            )
        )
    }

    fun recordTurnFileChange(card: ChatTimelineItem.ToolCard) {
        val rawPath = card.fileEditPath?.trim()?.takeIf { it.isNotBlank() } ?: return
        val decoded = io.github.comicfly.agyd.data.remote.AntigravityRemoteClient.decodeFileUriToPath(rawPath)
        val normalized = decoded.replace('\\', '/')
        val mapKey = io.github.comicfly.agyd.data.remote.AntigravityRemoteClient.normalizePathForMatch(decoded)
        val fileName = normalized.substringAfterLast('/').ifBlank { card.title.ifBlank { decoded } }
        val parentDir = normalized.substringBeforeLast('/', "").takeIf { it.isNotBlank() && it != normalized }
        val existing = currentTurnFileChanges[mapKey]
        if (existing != null) {
            val useMaxInsteadOfSum = existing.isCumulative || card.fileEditDiffIsCumulative
            val nextAdded = if (useMaxInsteadOfSum) {
                maxOf(existing.addedLines, card.fileEditAddedLines)
            } else {
                existing.addedLines + card.fileEditAddedLines
            }
            val nextRemoved = if (useMaxInsteadOfSum) {
                maxOf(existing.removedLines, card.fileEditRemovedLines)
            } else {
                existing.removedLines + card.fileEditRemovedLines
            }
            currentTurnFileChanges[mapKey] = existing.copy(
                isCreate = existing.isCreate || card.fileEditIsCreate,
                addedLines = nextAdded,
                removedLines = nextRemoved,
                editCount = existing.editCount + 1,
                isCumulative = useMaxInsteadOfSum,
                lastCardId = if (card.fileEditDiffLines.isNotEmpty() || existing.lastCardId == null) card.id else existing.lastCardId
            )
        } else {
            currentTurnFileChanges[mapKey] = TurnChangedFileSummary(
                path = decoded,
                fileName = fileName,
                parentDir = parentDir,
                isCreate = card.fileEditIsCreate,
                addedLines = card.fileEditAddedLines,
                removedLines = card.fileEditRemovedLines,
                editCount = 1,
                isCumulative = card.fileEditDiffIsCumulative,
                lastCardId = card.id
            )
        }
    }

    fun appendTurnFooterIfReady(isLastTurn: Boolean) {
        if (!hasReplyInCurrentTurn) return
        if (currentUserTurnIdx < 0 && !isLastTurn) return
        if (isLastTurn && isTurnActive) return
        val usage = resolveTurnUsage(currentUserTurnIdx, isLastTurn)
        val turnNo = usage?.turnIndex?.toInt()
            ?: if (currentUserTurnIdx >= 0) currentUserTurnIdx + 1
            else sessionUsage?.turnCount?.toInt()?.coerceAtLeast(1) ?: 1

        if (currentTurnFileChanges.isNotEmpty()) {
            val filesId = if (currentUserTurnIdx >= 0) "turn-files-$currentUserTurnIdx" else "turn-files-tail"
            result.add(
                DisplayTimelineEntry.TurnFileChangesSummary(
                    id = filesId,
                    turnNumber = turnNo,
                    files = currentTurnFileChanges.values.toList()
                )
            )
        }

        if (usage != null) {
            val footerId = if (currentUserTurnIdx >= 0) "turn-usage-$currentUserTurnIdx" else "turn-usage-tail"
            result.add(
                DisplayTimelineEntry.TurnUsageFooter(
                    id = footerId,
                    turnNumber = turnNo,
                    usage = usage
                )
            )
        }
    }

    var idx = 0
    while (idx < timeline.size) {
        val current = timeline[idx]
        when {
            current is ChatTimelineItem.UserParagraph -> {
                flushProcessBuffer()
                flushPendingTodoCard()
                flushPendingQuestionForm(isAnswered = true)
                appendTurnFooterIfReady(isLastTurn = false)
                currentTurnFileChanges.clear()
                currentUserTurnIdx++
                hasReplyInCurrentTurn = false
                result.add(DisplayTimelineEntry.Single(current))
            }

            current is ChatTimelineItem.AssistantParagraph -> {
                flushProcessBuffer()
                flushPendingTodoCard()
                val parts = mutableListOf<String>()
                var isStreaming = current.isStreaming
                val firstId = current.id
                if (current.text.isNotBlank()) {
                    parts.add(current.text)
                }
                var nextIdx = idx + 1
                while (nextIdx < timeline.size && timeline[nextIdx] is ChatTimelineItem.AssistantParagraph) {
                    val next = timeline[nextIdx] as ChatTimelineItem.AssistantParagraph
                    val trimmedNext = next.text.trim()
                    if (trimmedNext.isNotEmpty() && parts.lastOrNull()?.trim() != trimmedNext) {
                        parts.add(next.text)
                    }
                    if (next.isStreaming) {
                        isStreaming = true
                    }
                    nextIdx++
                }
                val mergedText = parts.joinToString("\n\n").trimStart('\r', '\n')
                if (mergedText.isNotBlank() || isStreaming) {
                    hasReplyInCurrentTurn = true
                    recordAssistantMentionedFileChanges(mergedText, currentTurnFileChanges)
                    result.add(
                        DisplayTimelineEntry.Single(
                            ChatTimelineItem.AssistantParagraph(
                                id = firstId,
                                text = mergedText,
                                isStreaming = isStreaming
                            )
                        )
                    )
                }
                idx = nextIdx
                continue
            }

            current is ChatTimelineItem.SystemNotice -> {
                flushProcessBuffer()
                val grouped = mutableListOf(current)
                var nextIdx = idx + 1
                while (nextIdx < timeline.size) {
                    val next = timeline[nextIdx]
                    if (next is ChatTimelineItem.SystemNotice && next.isError == current.isError) {
                        grouped.add(next)
                        nextIdx++
                    } else {
                        break
                    }
                }
                if (grouped.size == 1) {
                    result.add(DisplayTimelineEntry.Single(current))
                } else {
                    result.add(
                        DisplayTimelineEntry.SystemNoticeGroup(
                            id = "sysgrp-${current.id}",
                            items = grouped,
                            isError = current.isError
                        )
                    )
                }
                idx = nextIdx
                continue
            }

            isCollapsibleProcessItem(current) -> {
                hasReplyInCurrentTurn = true
                if (current is ChatTimelineItem.ToolCard && isAskQuestionToolCard(current)) {
                    parseAskQuestionItems(current.inputText)?.let { qs ->
                        pendingQuestionCard = current to qs
                    }
                }
                processBuffer.add(current)
            }

            current is ChatTimelineItem.TodoChecklistCard -> {
                // Defer emitting the turn's checklist until the surrounding ProcessGroup flushes
                // (before final reply / turn end) so update_steps never fragments tool groups in half.
                hasReplyInCurrentTurn = true
                pendingTurnTodoCard = current
            }

            else -> {
                flushProcessBuffer()
                if (current is ChatTimelineItem.ToolCard) {
                    hasReplyInCurrentTurn = true
                    recordTurnFileChange(current)
                }
                result.add(DisplayTimelineEntry.Single(current))
            }
        }
        idx++
    }
    flushProcessBuffer(isTrailingTail = true)
    flushPendingTodoCard()
    flushPendingQuestionForm(isAnswered = false)
    appendTurnFooterIfReady(isLastTurn = true)
    return markIntermediateCommentaryEntries(result)
}

/**
 * Distinguishes mid-turn progress commentary (followed by further tool/process steps
 * or a later reply within the same user turn) from the turn's final answer so the UI
 * can render commentary as a lightweight timeline note rather than a heavy card.
 */
private fun markIntermediateCommentaryEntries(
    entries: List<DisplayTimelineEntry>
): List<DisplayTimelineEntry> {
    if (entries.size < 2) return entries
    val out = entries.toMutableList()
    var turnStart = 0
    while (turnStart < out.size) {
        var turnEnd = turnStart + 1
        while (turnEnd < out.size) {
            val e = out[turnEnd]
            if (e is DisplayTimelineEntry.Single && e.item is ChatTimelineItem.UserParagraph) {
                break
            }
            turnEnd++
        }
        var seenLaterWorkOrReply = false
        for (i in (turnEnd - 1) downTo turnStart) {
            when (val e = out[i]) {
                is DisplayTimelineEntry.Single -> when (val item = e.item) {
                    is ChatTimelineItem.AssistantParagraph -> {
                        if (seenLaterWorkOrReply) {
                            out[i] = e.copy(isIntermediateCommentary = true)
                        }
                        seenLaterWorkOrReply = true
                    }
                    is ChatTimelineItem.ToolCard,
                    is ChatTimelineItem.ThinkingBlock -> {
                        seenLaterWorkOrReply = true
                    }
                    else -> Unit
                }
                is DisplayTimelineEntry.ProcessGroup -> {
                    seenLaterWorkOrReply = true
                }
                else -> Unit
            }
        }
        turnStart = turnEnd
    }
    return out
}

private val ASSISTANT_FILE_LINK_REGEX = Regex("""\[([^\]]+)\]\((file://[^)\s]+)\)""")

private fun recordAssistantMentionedFileChanges(
    assistantText: String,
    targetMap: LinkedHashMap<String, TurnChangedFileSummary>
) {
    if (assistantText.isBlank() || !assistantText.contains("file://")) return
    // Only scan individual lines that both reference a file:// link AND describe creating/modifying it,
    // so read-only file citations never generate spurious 0-diff entries.
    assistantText.lineSequence().forEach { line ->
        if (!line.contains("file://")) return@forEach
        val low = line.lowercase()
        val lineCreate = line.contains("已创建") ||
            line.contains("已新建") ||
            line.contains("新建了") ||
            line.contains("创建了") ||
            low.contains("created file")
        val lineEdit = line.contains("已修改") ||
            line.contains("修改了") ||
            line.contains("已更新") ||
            line.contains("更新了") ||
            line.contains("已编辑") ||
            line.contains("已写入") ||
            line.contains("已生成") ||
            low.contains("modified ") ||
            low.contains("updated ") ||
            low.contains("edited ") ||
            low.contains("wrote ")
        if (!lineCreate && !lineEdit) return@forEach

        ASSISTANT_FILE_LINK_REGEX.findAll(line).forEach { match ->
            val label = match.groupValues[1].trim()
            val rawUri = match.groupValues[2].trim()
            val cleanPath = io.github.comicfly.agyd.data.remote.AntigravityRemoteClient.decodeFileUriToPath(rawUri)
            if (cleanPath.isBlank()) return@forEach
            val pathNorm = io.github.comicfly.agyd.data.remote.AntigravityRemoteClient.normalizePathForMatch(cleanPath)
            if (pathNorm.contains("/.system_generated/") ||
                pathNorm.startsWith("/tmp/") ||
                pathNorm.startsWith("/var/tmp/") ||
                pathNorm.startsWith("/dev/") ||
                pathNorm.startsWith("/proc/") ||
                pathNorm.startsWith("/sys/") ||
                pathNorm.endsWith(".tmp") ||
                pathNorm.endsWith(".bak") ||
                pathNorm.endsWith(".log") ||
                (cleanPath.startsWith("/") && cleanPath.count { it == '/' } < 2)
            ) {
                return@forEach
            }
            val alreadyPresent = targetMap.keys.any { k ->
                k == pathNorm || k.endsWith("/$pathNorm") || pathNorm.endsWith("/$k")
            }
            if (alreadyPresent) return@forEach
            val normalized = cleanPath.replace('\\', '/')
            val fileName = label.ifBlank { normalized.substringAfterLast('/').ifBlank { normalized } }
            val parentDir = normalized.substringBeforeLast('/', "").takeIf { it.isNotBlank() && it != normalized }
            targetMap[pathNorm] = TurnChangedFileSummary(
                path = cleanPath,
                fileName = fileName,
                parentDir = parentDir,
                isCreate = lineCreate && !lineEdit,
                addedLines = 0,
                removedLines = 0,
                editCount = 1
            )
        }
    }
}

@Composable
internal fun TodoChecklistCardRow(
    card: ChatTimelineItem.TodoChecklistCard,
    isActiveTurn: Boolean = false
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.40f else 0.50f)
    val doneGreen = Color(0xFF22C55E)

    val parsedSteps = remember(card.steps) {
        card.steps.map { step ->
            val low = step.status.trim().lowercase()
            val status = when {
                low.contains("done") || low.contains("complet") || low.contains("finish") -> TaskItemStatus.DONE
                low.contains("progress") || low.contains("running") || low.contains("active") -> TaskItemStatus.IN_PROGRESS
                low.contains("skip") || low.contains("cancel") -> TaskItemStatus.CANCELLED
                low.contains("fail") || low.contains("error") -> TaskItemStatus.FAILED
                else -> TaskItemStatus.PENDING
            }
            step.title to status
        }
    }
    val total = parsedSteps.size
    val doneCount = parsedSteps.count { it.second == TaskItemStatus.DONE }
    val inProgressCount = parsedSteps.count { it.second == TaskItemStatus.IN_PROGRESS }
    val failedCount = parsedSteps.count { it.second == TaskItemStatus.FAILED }
    val progressFrac = if (total > 0) (doneCount.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    var userCollapsed by remember(card.id) { mutableStateOf<Boolean?>(null) }
    val expanded = userCollapsed ?: (isActiveTurn || total <= 6 || doneCount < total)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = if (isDark) 0.88f else 0.94f))
            .border(0.75.dp, outline, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { userCollapsed = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                val headerTitle = remember(card.title, card.steps) {
                    val raw = card.title.trim()
                    if (raw.isBlank() || card.steps.any { it.title.trim().equals(raw, ignoreCase = true) }) {
                        "任务清单"
                    } else {
                        raw
                    }
                }
                Text(
                    text = headerTitle,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (total > 0 && doneCount == total) {
                    Text(
                        text = "全部完成",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = doneGreen,
                        maxLines = 1,
                        softWrap = false,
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
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(failRed.copy(alpha = 0.13f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                } else if (inProgressCount > 0) {
                    val badgeColor = if (isActiveTurn) primary else primary.copy(alpha = 0.82f)
                    Text(
                        text = "$inProgressCount 进行中",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(primary.copy(alpha = if (isActiveTurn) 0.14f else 0.10f))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "$doneCount / $total",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (doneCount == total && total > 0) doneGreen else muted,
                    maxLines = 1,
                    softWrap = false
                )
                GroupChevronGlyph(expanded = expanded, color = muted)
            }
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

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(120))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                parsedSteps.forEach { (stepTitle, status) ->
                    val isDoneOrCancelled = status == TaskItemStatus.DONE || status == TaskItemStatus.CANCELLED
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.padding(top = 2.dp)) {
                            TaskStatusGlyph(
                                status = status,
                                primaryColor = primary,
                                mutedColor = muted
                            )
                        }
                        Text(
                            text = stepTitle,
                            fontSize = 13.5.sp,
                            lineHeight = 19.5.sp,
                            fontWeight = if (status == TaskItemStatus.IN_PROGRESS) FontWeight.Medium else FontWeight.Normal,
                            textDecoration = if (status == TaskItemStatus.CANCELLED) TextDecoration.LineThrough else null,
                            color = if (isDoneOrCancelled) muted else onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TurnFileChangesSummaryCard(
    summary: DisplayTimelineEntry.TurnFileChangesSummary,
    onOpenFilePreview: (path: String, name: String, sourceCardId: String?) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val addColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
    val delColor = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626)
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.30f else 0.36f)
    val bg = if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.028f)

    val createdCount = remember(summary.files) { summary.files.count { it.isCreate } }
    val editedCount = remember(summary.files) { summary.files.count { !it.isCreate } }
    val totalAdded = remember(summary.files) { summary.files.sumOf { it.addedLines } }
    val totalRemoved = remember(summary.files) { summary.files.sumOf { it.removedLines } }
    var expanded by remember(summary.id) { mutableStateOf(summary.files.size <= 5) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(0.75.dp, outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (createdCount > 0) addColor else primary)
            )
            Text(
                text = "本轮文件变更",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = onSurface.copy(alpha = 0.90f)
            )
            if (createdCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(addColor.copy(alpha = 0.15f))
                        .padding(horizontal = 5.5.dp, vertical = 1.5.dp)
                ) {
                    Text(
                        text = "新建 $createdCount",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = addColor
                    )
                }
            }
            if (editedCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(primary.copy(alpha = 0.14f))
                        .padding(horizontal = 5.5.dp, vertical = 1.5.dp)
                ) {
                    Text(
                        text = "编辑 $editedCount",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = primary
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            if (totalAdded > 0 || totalRemoved > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (totalAdded > 0) {
                        Text(
                            text = "+$totalAdded",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = addColor
                        )
                    }
                    if (totalRemoved > 0) {
                        Text(
                            text = "-$totalRemoved",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = delColor
                        )
                    }
                }
            }
            GroupChevronGlyph(
                expanded = expanded,
                color = muted
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(120))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                summary.files.forEach { file ->
                    val badgeBg = if (file.isCreate) addColor.copy(alpha = 0.16f) else primary.copy(alpha = 0.14f)
                    val badgeText = if (file.isCreate) addColor else primary
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.032f))
                            .clickable { onOpenFilePreview(file.path, file.fileName, file.lastCardId) }
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(badgeBg)
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = if (file.isCreate) "新建" else "编辑",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeText
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = file.fileName,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (file.editCount > 1) {
                                    Text(
                                        text = "×${file.editCount}",
                                        fontSize = 9.5.sp,
                                        color = muted
                                    )
                                }
                            }
                            if (!file.parentDir.isNullOrBlank()) {
                                val compactParent = if (file.parentDir.length > 44) {
                                    "…/${file.parentDir.takeLast(40).substringAfter('/', file.parentDir.takeLast(40))}"
                                } else {
                                    file.parentDir
                                }
                                Text(
                                    text = compactParent,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.5.sp,
                                    color = muted.copy(alpha = 0.80f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (file.addedLines > 0) {
                            Text(
                                text = "+${file.addedLines}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = addColor
                            )
                        }
                        if (file.removedLines > 0) {
                            Text(
                                text = "-${file.removedLines}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = delColor
                            )
                        }
                        Text(
                            text = "查看 ›",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TurnUsageFooterRow(
    turnNumber: Int,
    usage: TurnUsage
) {
    val isDark = LocalAgydDarkTheme.current
    val bg = if (isDark) Color.White.copy(alpha = 0.045f) else Color.Black.copy(alpha = 0.032f)
    val border = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.22f else 0.28f)
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary

    val totalLabel = usage.reportedTotalTokens?.let { formatTokenCount(it) } ?: "—"
    val inLabel = usage.uncachedInputTokens?.let { formatTokenCount(it) } ?: "—"
    val outLabel = usage.outputTokens?.let { formatTokenCount(it) } ?: "—"
    val cacheReadLabel = usage.cacheReadTokens?.let { formatTokenCount(it) } ?: "—"
    val cacheHitPct = usage.cacheHitRatio?.let { "${(it * 100.0).roundToInt()}%" }
    val cacheReadText = if (cacheHitPct != null && usage.cacheReadTokens != null) {
        "缓存 $cacheReadLabel ($cacheHitPct)"
    } else {
        "缓存 $cacheReadLabel"
    }
    val stepLabel = usage.stepCount?.let { "$it 步" } ?: "— 步"
    val durationText = usage.durationMs?.takeIf { it > 0L }?.let { "耗时 ${formatDurationMs(it)}" }
    val modelShort = usage.model?.trim()?.takeIf { it.isNotEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(0.5.dp, border, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val headerText = buildString {
                append("第 $turnNumber 轮")
                if (durationText != null) {
                    append(" · ")
                    append(durationText)
                }
                append(" · 用量 $totalLabel · $stepLabel")
            }
            Text(
                text = headerText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.84f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (modelShort != null) {
                Text(
                    text = modelShort,
                    fontSize = 10.sp,
                    color = muted.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }

        val breakdown = buildString {
            append("↑ ")
            append(inLabel)
            append(" · ↓ ")
            append(outLabel)
            usage.thinkingTokens?.let { t ->
                append(" (思 ")
                append(formatTokenCount(t))
                append(")")
            }
            append(" · ")
            append(cacheReadText)
            usage.cacheWriteTokens?.let { cw ->
                append(" · 写 ")
                append(formatTokenCount(cw))
            }
        }
        Text(
            text = breakdown,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            color = muted
        )
    }
}

internal enum class ToolWorkFamily(val label: String, val icon: String) {
    FILE_READ("读取文件", "📄"),
    FILE_EDIT("编辑文件", "✏️"),
    SEARCH("搜索", "🔍"),
    COMMAND("执行命令", "⌘"),
    QUESTION("交互提问", "❓"),
    MCP("MCP 工具", "🔌"),
    SUBAGENT("子代理", "🤖"),
    GENERIC("工具调用", "🔧")
}

internal fun classifyToolWorkFamily(card: ChatTimelineItem.ToolCard): ToolWorkFamily {
    if (isSubagentToolCard(card)) return ToolWorkFamily.SUBAGENT
    if (isAskQuestionToolCard(card)) return ToolWorkFamily.QUESTION
    val kindLow = card.kind?.lowercase().orEmpty()
    val nameLow = (card.toolName + " " + card.title).lowercase()
    return when {
        !card.fileEditPath.isNullOrBlank() ||
            kindLow in setOf("edit", "write", "create", "patch", "delete") ||
            nameLow.contains("edit_file") ||
            nameLow.contains("write_file") ||
            nameLow.contains("write_to_file") -> ToolWorkFamily.FILE_EDIT
        kindLow == "read" ||
            nameLow.contains("read_file") ||
            nameLow.contains("view_file") ||
            nameLow.contains("查看文件") ||
            nameLow.contains("list_dir") -> ToolWorkFamily.FILE_READ
        kindLow in setOf("search", "fetch", "web") ||
            nameLow.contains("grep") ||
            nameLow.contains("find_by_name") ||
            nameLow.contains("search_web") ||
            nameLow.contains("search") -> ToolWorkFamily.SEARCH
        kindLow in setOf("execute", "command", "shell") ||
            nameLow.contains("run_command") ||
            nameLow.contains("root_shell") ||
            nameLow.contains("终端命令") -> ToolWorkFamily.COMMAND
        kindLow == "mcp" ||
            nameLow.contains("mcp:") ||
            nameLow.contains("screen_capture") ||
            nameLow.contains("input_action") ||
            nameLow.contains("ui_tree") ||
            nameLow.contains("app_control") -> ToolWorkFamily.MCP
        else -> ToolWorkFamily.GENERIC
    }
}

private val GENERIC_TOOL_TITLES = setOf(
    "终端命令",
    "远程终端命令",
    "执行命令",
    "run_command",
    "root_shell",
    "shell",
    "bash",
    "读取文件",
    "查看文件",
    "read_file",
    "view_file",
    "list_dir",
    "编辑文件",
    "edit_file",
    "write_file",
    "write_to_file",
    "搜索",
    "工具调用"
)

private val JSON_COMMAND_FIELD_REGEX = Regex(
    """(?i)"(?:commandline|command|cmd)"\s*:\s*"((?:[^"\\]|\\.)+)""""
)

internal fun extractConciseToolDetail(
    card: ChatTimelineItem.ToolCard,
    family: ToolWorkFamily = classifyToolWorkFamily(card),
    maxLen: Int = 34
): String {
    if (isSubagentToolCard(card)) {
        return extractSubagentDisplayTitle(card).take(maxLen)
    }
    val rawTitle = card.title.trim()
    val rawName = card.toolName.trim()
    val titleIsGeneric = rawTitle.isBlank() ||
        rawTitle.lowercase() in GENERIC_TOOL_TITLES ||
        rawTitle.equals(family.label, ignoreCase = true)

    if (!titleIsGeneric) {
        return rawTitle.replace(Regex("\\s+"), " ").take(maxLen)
    }

    if (family == ToolWorkFamily.COMMAND && card.inputText.isNotBlank()) {
        val jsonMatch = JSON_COMMAND_FIELD_REGEX.find(card.inputText)?.groupValues?.getOrNull(1)
        val candidate = (jsonMatch
            ?.replace("\\n", " ")
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            ?: card.inputText.lineSequence()
                .map { it.trim().removePrefix("$").trim() }
                .firstOrNull { line ->
                    line.isNotBlank() &&
                        !line.startsWith("{") &&
                        !line.startsWith("}") &&
                        !line.startsWith("#")
                }
            ?: "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (candidate.isNotBlank() && candidate.lowercase() !in GENERIC_TOOL_TITLES) {
            return candidate.take(maxLen)
        }
    }

    if (family == ToolWorkFamily.FILE_READ || family == ToolWorkFamily.FILE_EDIT) {
        val loc = card.fileEditPath?.takeIf { it.isNotBlank() }
            ?: card.locations.firstOrNull()?.takeIf { it.isNotBlank() }
        if (loc != null) {
            val shortName = loc.replace('\\', '/').substringAfterLast('/').ifBlank { loc }
            return shortName.take(maxLen)
        }
    }

    val fallback = rawTitle.ifBlank { rawName }
    return if (fallback.lowercase() in GENERIC_TOOL_TITLES || fallback.equals(family.label, ignoreCase = true)) {
        ""
    } else {
        fallback.take(maxLen)
    }
}

internal fun formatProcessGroupSummary(
    thinkingBlocks: List<ChatTimelineItem.ThinkingBlock>,
    toolCards: List<ChatTimelineItem.ToolCard>,
    runningThinking: ChatTimelineItem.ThinkingBlock?,
    runningTool: ChatTimelineItem.ToolCard?,
    hasFailedTool: Boolean,
    hasWaitingTool: Boolean,
    totalDurationMs: Long,
    totalStepCount: Int
): String {
    if (runningTool != null) {
        val fam = classifyToolWorkFamily(runningTool)
        val detail = extractConciseToolDetail(runningTool, fam, maxLen = 28)
        return if (detail.isNotBlank()) {
            "正在${fam.label} · $detail ($totalStepCount 步)"
        } else {
            "正在${fam.label} ($totalStepCount 步)"
        }
    }
    if (runningThinking != null) {
        return "正在思考… ($totalStepCount 步)"
    }
    val durSuffix = if (totalDurationMs >= 1000L) " · ${formatDurationMs(totalDurationMs)}" else ""
    val statusSuffix = when {
        hasFailedTool -> " · 含失败"
        hasWaitingTool -> " · 等待中"
        else -> ""
    }
    if (toolCards.isEmpty()) {
        val base = when {
            thinkingBlocks.size > 1 -> "思考（${thinkingBlocks.size} 步）"
            totalDurationMs >= 500L -> "已思考 ${formatDurationMs(totalDurationMs)}"
            else -> "已思考"
        }
        val extraDur = if (thinkingBlocks.size > 1) durSuffix else ""
        return base + extraDur + statusSuffix
    }
    // Official Antigravity Mobile 7-family summary grammar (SingleFamilyMore / UsedTwo / UsedTwoMore)
    val familyCounts = LinkedHashMap<ToolWorkFamily, Int>()
    for (card in toolCards) {
        val fam = classifyToolWorkFamily(card)
        familyCounts[fam] = (familyCounts[fam] ?: 0) + 1
    }
    val orderedFamilies = familyCounts.entries.sortedByDescending { it.value }.map { it.key }
    val core = when (orderedFamilies.size) {
        1 -> {
            val fam = orderedFamilies[0]
            if (toolCards.size == 1) {
                val single = toolCards[0]
                val detail = extractConciseToolDetail(single, fam, maxLen = 30)
                if (detail.isNotBlank() && !detail.equals(fam.label, ignoreCase = true)) {
                    "${fam.label} · $detail"
                } else {
                    fam.label
                }
            } else {
                "${fam.label}等 ${toolCards.size} 项"
            }
        }
        2 -> {
            val f1 = orderedFamilies[0].label
            val f2 = orderedFamilies[1].label
            if (toolCards.size > 2) "$f1、$f2（${toolCards.size} 步）" else "$f1、$f2"
        }
        else -> {
            val f1 = orderedFamilies[0].label
            val f2 = orderedFamilies[1].label
            val moreCount = (toolCards.size - (familyCounts[orderedFamilies[0]] ?: 0) - (familyCounts[orderedFamilies[1]] ?: 0))
                .coerceAtLeast(orderedFamilies.size - 2)
            "$f1、$f2 及其他 $moreCount 项"
        }
    }
    return core + durSuffix + statusSuffix
}

private sealed interface ProcessTimelineRow {
    data class SingleItem(val item: ChatTimelineItem) : ProcessTimelineRow
    data class MergedReadOnlyBatch(
        val id: String,
        val family: ToolWorkFamily,
        val cards: List<ChatTimelineItem.ToolCard>
    ) : ProcessTimelineRow
}

private fun collapseConsecutiveReadOnlyTools(items: List<ChatTimelineItem>): List<ProcessTimelineRow> {
    val out = mutableListOf<ProcessTimelineRow>()
    var i = 0
    while (i < items.size) {
        val item = items[i]
        if (item is ChatTimelineItem.ToolCard) {
            val fam = classifyToolWorkFamily(item)
            val isCompletedReadOnly = (fam == ToolWorkFamily.FILE_READ || fam == ToolWorkFamily.SEARCH) &&
                item.stage.lowercase() in setOf("completed", "done", "succeeded") &&
                !item.expanded
            if (isCompletedReadOnly) {
                val batch = mutableListOf(item)
                var j = i + 1
                while (j < items.size) {
                    val next = items[j]
                    if (next is ChatTimelineItem.ToolCard &&
                        classifyToolWorkFamily(next) == fam &&
                        next.stage.lowercase() in setOf("completed", "done", "succeeded") &&
                        !next.expanded
                    ) {
                        batch += next
                        j++
                    } else {
                        break
                    }
                }
                if (batch.size >= 2) {
                    out += ProcessTimelineRow.MergedReadOnlyBatch(
                        id = "batch-${batch.first().id}",
                        family = fam,
                        cards = batch
                    )
                    i = j
                    continue
                }
            }
        }
        out += ProcessTimelineRow.SingleItem(item)
        i++
    }
    return out
}

@Composable
internal fun CollapsibleProcessGroupCard(
    group: DisplayTimelineEntry.ProcessGroup,
    onToggleThinking: (String) -> Unit,
    onToggleTool: (String) -> Unit,
    onOpenImage: (ChatTimelineItem.ToolCard) -> Unit,
    onOpenTaskLog: (ChatTimelineItem.ToolCard, String?) -> Unit = { _, _ -> },
    onInspectSubagent: (ChatTimelineItem.ToolCard) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val outline = MiuixTheme.colorScheme.outline

    val thinkingBlocks = remember(group.items) {
        group.items.filterIsInstance<ChatTimelineItem.ThinkingBlock>()
    }
    val toolCards = remember(group.items) {
        group.items.filterIsInstance<ChatTimelineItem.ToolCard>()
    }

    val runningThinking = if (group.isActiveGroup) thinkingBlocks.lastOrNull { it.isThinking } else null
    val runningTool = if (group.isActiveGroup) {
        toolCards.lastOrNull { card ->
            val s = card.stage.lowercase()
            s !in setOf("completed", "done", "succeeded", "failed", "error", "denied", "cancelled")
        }
    } else {
        null
    }
    val hasFailedTool = toolCards.any { card ->
        card.stage.lowercase() in setOf("failed", "error", "denied", "cancelled")
    }
    val hasWaitingTool = group.isActiveGroup && toolCards.any { card ->
        card.stage.lowercase().contains("waiting")
    }
    val isRunning = group.isActiveGroup || runningThinking != null || runningTool != null

    // Official ActionTimelineExpansionState pattern:
    // Decouple auto-expansion (active/running) from user manual toggle so polling refreshes never override user intent.
    var userExpandOverride by remember(group.id) { mutableStateOf<Boolean?>(null) }
    val expanded = userExpandOverride ?: isRunning

    val totalDurationMs = remember(thinkingBlocks, toolCards) {
        val thinkSum = thinkingBlocks.sumOf { (it.durationMs ?: 0L).coerceAtLeast(0L) }
        val toolSum = toolCards.sumOf { c ->
            (c.durationMs ?: c.finishedAtMs?.let { (it - c.startedAtMs).coerceAtLeast(0L) } ?: 0L)
        }
        thinkSum + toolSum
    }

    val summaryText = remember(
        thinkingBlocks,
        toolCards,
        runningThinking,
        runningTool,
        hasFailedTool,
        hasWaitingTool,
        totalDurationMs,
        group.items.size
    ) {
        formatProcessGroupSummary(
            thinkingBlocks = thinkingBlocks,
            toolCards = toolCards,
            runningThinking = runningThinking,
            runningTool = runningTool,
            hasFailedTool = hasFailedTool,
            hasWaitingTool = hasWaitingTool,
            totalDurationMs = totalDurationMs,
            totalStepCount = group.items.size
        )
    }

    val timelineRows = remember(group.items) {
        collapseConsecutiveReadOnlyTools(group.items)
    }

    val pulse = rememberInfiniteTransition(label = "proc_group_pulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "proc_group_dot"
    )

    val accent = when {
        hasFailedTool && !isRunning -> AgydColors.RiskCritical
        isRunning -> primary
        else -> muted
    }

    val leadGlyph = remember(toolCards, thinkingBlocks) {
        when {
            toolCards.isNotEmpty() -> classifyToolWorkFamily(toolCards.first()).icon
            thinkingBlocks.isNotEmpty() -> "✦"
            else -> "•"
        }
    }

    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(
                when {
                    isRunning -> primary.copy(alpha = if (isDark) 0.09f else 0.06f)
                    expanded -> onSurface.copy(alpha = if (isDark) 0.045f else 0.03f)
                    else -> onSurface.copy(alpha = if (isDark) 0.032f else 0.022f)
                }
            )
            .border(
                width = 0.5.dp,
                color = if (isRunning) primary.copy(alpha = 0.30f) else outline.copy(alpha = if (isDark) 0.18f else 0.26f),
                shape = cardShape
            )
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    userExpandOverride = !expanded
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (isRunning) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = dotAlpha))
                )
            } else {
                Text(
                    text = leadGlyph,
                    fontSize = 11.5.sp,
                    color = if (hasFailedTool) AgydColors.RiskCritical else muted.copy(alpha = 0.85f)
                )
            }
            Text(
                text = summaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (isRunning) primary else onSurface.copy(alpha = 0.84f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            GroupChevronGlyph(
                expanded = expanded,
                color = if (isRunning) primary else muted.copy(alpha = 0.78f)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(160)),
            exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(130))
        ) {
            // Flat vertical timeline rail (Official Antigravity / DSH-Go style — no heavy nested cards)
            val railColor = outline.copy(alpha = if (isDark) 0.35f else 0.42f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp)
                    .drawBehind {
                        val strokePx = 1.5.dp.toPx()
                        val x = 3.5.dp.toPx()
                        drawLine(
                            color = railColor,
                            start = Offset(x, 2.dp.toPx()),
                            end = Offset(x, (size.height - 2.dp.toPx()).coerceAtLeast(2.dp.toPx())),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Round
                        )
                    }
                    .padding(start = 15.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                timelineRows.forEach { row ->
                    when (row) {
                        is ProcessTimelineRow.MergedReadOnlyBatch -> {
                            var batchExpanded by remember(row.id) { mutableStateOf(false) }
                            val firstLabel = row.cards.first().let { c ->
                                c.locations.firstOrNull()?.replace('\\', '/')?.substringAfterLast('/')
                                    ?: c.outputText.lineSequence().firstOrNull()?.replace('\\', '/')?.substringAfterLast('/')?.take(28)
                                    ?: c.title.ifBlank { c.toolName }
                            }.take(26)
                            val batchTitle = "${row.family.label} · $firstLabel 等 ${row.cards.size} 项"
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { batchExpanded = !batchExpanded }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(text = row.family.icon, fontSize = 11.5.sp)
                                    Text(
                                        text = batchTitle,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = onSurface.copy(alpha = 0.86f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (batchExpanded) "收起" else "✓",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (batchExpanded) primary else AgydColors.StatusConnected
                                    )
                                }
                                if (batchExpanded) {
                                    Column(
                                        modifier = Modifier.padding(start = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        row.cards.forEach { card ->
                                            CompactProcessToolRow(
                                                card = card,
                                                isGroupActive = group.isActiveGroup,
                                                onToggle = { onToggleTool(card.id) },
                                                onOpenImage = { onOpenImage(card) },
                                                onInspectSubagent = { onInspectSubagent(card) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        is ProcessTimelineRow.SingleItem -> when (val step = row.item) {
                        is ChatTimelineItem.ThinkingBlock -> {
                            val thinkDur = step.durationMs?.takeIf { it >= 500L }?.let { formatDurationMs(it) }
                            val titleText = when {
                                step.isThinking -> "✦ 正在思考…"
                                thinkDur != null -> "✦ 思考 $thinkDur"
                                else -> "✦ 思考过程"
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onToggleThinking(step.id) }
                                    .padding(vertical = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = titleText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (step.isThinking) primary else muted
                                    )
                                    if (step.text.isNotBlank()) {
                                        Text(
                                            text = if (step.expanded) "收起" else "全文",
                                            fontSize = 10.5.sp,
                                            color = primary.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                                if (step.text.isNotBlank()) {
                                    val body = if (step.expanded) {
                                        step.text.trim()
                                    } else if (step.isThinking) {
                                        step.text.trim()
                                            .lineSequence()
                                            .map { it.trim() }
                                            .filter { it.isNotEmpty() }
                                            .toList()
                                            .takeLast(4)
                                            .joinToString("\n")
                                    } else {
                                        step.text.trim().replace("\n", " ").take(120)
                                    }
                                    Text(
                                        text = body,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.5.sp,
                                        color = muted.copy(alpha = 0.88f),
                                        maxLines = if (step.expanded) Int.MAX_VALUE else if (step.isThinking) 4 else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        is ChatTimelineItem.ToolCard -> {
                            CompactProcessToolRow(
                                card = step,
                                isGroupActive = group.isActiveGroup,
                                onToggle = { onToggleTool(step.id) },
                                onOpenImage = { onOpenImage(step) },
                                onOpenTaskLog = { logPath -> onOpenTaskLog(step, logPath) },
                                onInspectSubagent = { onInspectSubagent(step) }
                            )
                        }
                        else -> Unit
                        }
                    }
                }
            }
        }
    }
}

private val TASK_LOG_PATH_REGEX = Regex(
    """(?:Task logs are available at|Log):\s*(file://[^\s"'<>]+|/[A-Za-z0-9._/\-:@%]+|[A-Za-z]:\\[^\s"'<>]+)""",
    RegexOption.IGNORE_CASE
)

internal fun extractTaskLogPath(card: ChatTimelineItem.ToolCard): String? {
    card.backgroundLogPath?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    val match = TASK_LOG_PATH_REGEX.find(card.outputText)?.groupValues?.getOrNull(1)
        ?: return null
    return io.github.comicfly.agyd.data.remote.AntigravityRemoteClient.decodeFileUriToPath(match)
        .takeIf { it.isNotBlank() }
}

@Composable
private fun CompactProcessToolRow(
    card: ChatTimelineItem.ToolCard,
    isGroupActive: Boolean = false,
    onToggle: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenTaskLog: (String?) -> Unit = {},
    onInspectSubagent: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary

    val isSubagent = remember(card.id, card.kind, card.toolName, card.title, card.inputText, card.outputText) {
        isSubagentToolCard(card)
    }
    val parsedQuestions = remember(card.id, card.toolName, card.title, card.inputText) {
        if (isAskQuestionToolCard(card)) parseAskQuestionItems(card.inputText) else null
    }
    val displayTitle = remember(card.id, card.inputText, card.title, card.toolName, parsedQuestions) {
        when {
            parsedQuestions != null -> "交互提问（${parsedQuestions.size} 题）"
            isSubagent -> extractSubagentDisplayTitle(card)
            else -> extractConciseToolDetail(card, maxLen = 42).ifBlank { card.title.ifBlank { card.toolName } }
        }
    }
    val stageLower = card.stage.lowercase()
    val isFailed = stageLower in setOf("failed", "error", "denied", "cancelled")
    val isDone = !isGroupActive || stageLower in setOf("completed", "done", "succeeded")
    val isRunning = isGroupActive && !isDone && !isFailed
    val statusColor = when {
        isFailed -> AgydColors.RiskCritical
        isDone -> AgydColors.StatusConnected
        else -> AgydColors.StatusConnecting
    }
    val durText = if (isDone) {
        val dur = card.durationMs?.takeIf { it >= 100L }
            ?: card.finishedAtMs?.let { (it - card.startedAtMs).takeIf { d -> d >= 100L } }
        dur?.let { formatDurationMs(it) }
    } else null
    val icon = when {
        parsedQuestions != null -> "❓"
        card.kind?.lowercase() == "subagent" -> "🤖"
        card.kind?.lowercase() in setOf("execute", "command", "shell") -> "⌘"
        card.kind?.lowercase() == "read" -> "📄"
        card.kind?.lowercase() in setOf("edit", "write") -> "✏️"
        card.kind?.lowercase() == "delete" -> "🗑️"
        card.kind?.lowercase() == "search" -> "🔍"
        card.kind?.lowercase() in setOf("fetch", "web") -> "🌐"
        isSubagent -> "🤖"
        else -> "🔧"
    }
    val displayInputText = remember(card.inputText, parsedQuestions) {
        if (parsedQuestions != null) {
            parsedQuestions.mapIndexed { idx, q ->
                val modeTag = if (q.isMultiSelect) "（多选）" else "（单选）"
                "${idx + 1}. ${q.question}$modeTag"
            }.joinToString("\n")
        } else {
            card.inputText
        }
    }
    val taskLogPath = remember(card.id, card.backgroundLogPath, card.outputText) {
        extractTaskLogPath(card)
    }
    val canOpenLiveOutput = taskLogPath != null || (isRunning && card.backgroundStepIndex != null)
    val hasDetails = displayInputText.isNotBlank() || card.outputText.isNotBlank() || card.locations.isNotEmpty()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = hasDetails || isSubagent || canOpenLiveOutput) {
                    when {
                        isSubagent && !hasDetails -> onInspectSubagent()
                        !hasDetails && canOpenLiveOutput -> onOpenTaskLog(taskLogPath)
                        else -> onToggle()
                    }
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(text = icon, fontSize = 11.5.sp)
            Text(
                text = displayTitle,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = onSurface.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isSubagent) {
                Text(
                    text = "详情",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(primary.copy(alpha = 0.12f))
                        .clickable(onClick = onInspectSubagent)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            } else if (canOpenLiveOutput) {
                Text(
                    text = when {
                        taskLogPath != null && isRunning -> "实时日志 ›"
                        taskLogPath != null -> "日志 ›"
                        else -> "实时输出 ›"
                    },
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(primary.copy(alpha = 0.12f))
                        .clickable { onOpenTaskLog(taskLogPath) }
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            Text(
                text = when {
                    isFailed -> "失败"
                    isRunning -> "执行中"
                    durText != null -> "✓ $durText"
                    else -> "✓"
                },
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = statusColor
            )
        }

        AnimatedVisibility(
            visible = card.expanded && hasDetails,
            enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(120))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(onSurface.copy(alpha = if (isDark) 0.055f else 0.04f))
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (card.locations.isNotEmpty()) {
                    Text(
                        text = card.locations.take(4).joinToString(" · "),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = primary.copy(alpha = 0.88f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (displayInputText.isNotBlank()) {
                    Text(
                        text = displayInputText.trim().take(600),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontFamily = if (parsedQuestions != null) FontFamily.Default else FontFamily.Monospace,
                        color = muted
                    )
                }
                if (card.outputText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = card.outputText.trim().take(3600),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            fontFamily = FontFamily.Monospace,
                            color = onSurface.copy(alpha = 0.82f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SystemNoticeRow(
    id: String,
    notices: List<ChatTimelineItem.SystemNotice>,
    isError: Boolean
) {
    if (notices.isEmpty()) return
    val isDark = LocalAgydDarkTheme.current
    val latestText = notices.last().text.trim()
    val isCollapsible = isError || notices.size > 1 || latestText.length > 48 || latestText.contains('\n')
    var expanded by remember(id) { mutableStateOf(false) }

    if (!isCollapsible) {
        AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
            Text(
                text = latestText,
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
            )
        }
        return
    }

    val (badgeLabel, conciseSummary) = remember(latestText, isError) {
        summarizeSystemNotice(latestText, isError)
    }
    val accentColor = if (isError) {
        if (isDark) Color(0xFFF87171) else AgydColors.RiskCritical
    } else {
        MiuixTheme.colorScheme.primary
    }
    val badgeBg = accentColor.copy(alpha = if (isDark) 0.18f else 0.12f)
    val badgeText = if (notices.size > 1) "$badgeLabel ×${notices.size}" else badgeLabel

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badgeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                }
                Text(
                    text = conciseSummary,
                    fontSize = 11.5.sp,
                    color = if (isError) {
                        MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (expanded) "收起 ▴" else "详情 ▾",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isError) accentColor else MiuixTheme.colorScheme.primary
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(140)),
                exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(110))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isError) accentColor.copy(alpha = if (isDark) 0.10f else 0.06f)
                            else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                        )
                        .border(
                            0.6.dp,
                            accentColor.copy(alpha = if (isError) 0.28f else 0.16f),
                            RoundedCornerShape(10.dp)
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    notices.forEachIndexed { idx, notice ->
                        if (notices.size > 1) {
                            Text(
                                text = "#${idx + 1}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor.copy(alpha = 0.85f)
                            )
                        }
                        Text(
                            text = notice.text.trim(),
                            fontFamily = if (isError) FontFamily.Monospace else FontFamily.Default,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = if (isError) {
                                MiuixTheme.colorScheme.onSurface.copy(alpha = 0.90f)
                            } else {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary
                            }
                        )
                    }
                }
            }
        }
    }
}

internal fun summarizeSystemNotice(rawText: String, isError: Boolean): Pair<String, String> {
    val trimmed = rawText.trim()
    val lower = trimmed.lowercase()
    val isReconnect = trimmed.contains("断线重连") ||
        trimmed.contains("重连") ||
        lower.contains("reconnect") ||
        lower.contains("retry")
    val badge = when {
        isReconnect -> "断线重连"
        isError -> "错误"
        else -> "提示"
    }
    val jsonMsg = if (trimmed.contains("\"message\"")) {
        Regex(""""message"\s*:\s*"([^"]{2,140})"""").find(trimmed)?.groupValues?.getOrNull(1)
    } else null
    val firstLine = trimmed.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()
    val rawSummary = when {
        !jsonMsg.isNullOrBlank() && (firstLine.startsWith("{") || firstLine.length > 90) -> jsonMsg
        else -> firstLine
    }
    val cleaned = rawSummary
        .removePrefix("断线重连中：")
        .removePrefix("断线重连中:")
        .removePrefix("错误：")
        .removePrefix("错误:")
        .trim()
        .ifBlank { trimmed.take(80) }
    val summary = if (cleaned.length > 72) cleaned.take(71) + "…" else cleaned
    return badge to summary
}

@Composable
internal fun ToolExecutionCard(
    card: ChatTimelineItem.ToolCard,
    onToggle: () -> Unit,
    onOpenImage: () -> Unit,
    onOpenFilePreview: (path: String, name: String) -> Unit = { _, _ -> },
    onOpenTaskLog: (String?) -> Unit = {},
    onInspectSubagent: () -> Unit = {}
) {
    val isSubagent = remember(card.id, card.kind, card.toolName, card.title, card.inputText, card.outputText) {
        isSubagentToolCard(card)
    }
    val taskLogPath = remember(card.id, card.backgroundLogPath, card.outputText) {
        extractTaskLogPath(card)
    }
    val subagentTitle = remember(card.id, card.inputText, card.title) {
        if (isSubagent) extractSubagentDisplayTitle(card) else card.title.ifBlank { card.toolName }
    }
    val subagentPrompt = remember(card.id, card.inputText) {
        if (isSubagent) {
            extractSubagentField(card.inputText, "Prompt")
                ?: extractSubagentField(card.inputText, "prompt")
        } else null
    }
    val stageLower = card.stage.lowercase()
    val isFailed = stageLower in setOf("failed", "error", "denied", "cancelled")
    val isDone = stageLower in setOf("completed", "done", "succeeded")
    val isRunning = !isDone && !isFailed

    val statusColor = when {
        isFailed -> AgydColors.RiskCritical
        isDone -> AgydColors.StatusConnected
        else -> AgydColors.StatusConnecting
    }
    val statusText = when {
        isFailed -> "失败"
        isDone -> {
            val dur = card.durationMs?.takeIf { it >= 100L }
                ?: card.finishedAtMs?.let { (it - card.startedAtMs).takeIf { d -> d >= 100L } }
            if (dur != null) "完成 · ${formatDurationMs(dur)}" else "已完成"
        }
        !card.fileEditPath.isNullOrBlank() -> if (card.fileEditIsCreate) "写入中" else "编辑中"
        else -> "执行中"
    }
    if (!card.fileEditPath.isNullOrBlank()) {
        FileEditDiffCard(
            card = card,
            statusColor = statusColor,
            statusText = statusText,
            isRunning = isRunning,
            onToggle = onToggle,
            onOpenFilePreview = onOpenFilePreview
        )
        return
    }
    val kindIcon = when (card.kind?.lowercase()) {
        "subagent" -> "🤖"
        "execute", "command", "shell" -> "⌘"
        "read" -> "📄"
        "edit", "write" -> "✏️"
        "delete" -> "🗑️"
        "search" -> "🔍"
        "fetch", "web" -> "🌐"
        "think" -> "✦"
        else -> when {
            isSubagentToolCard(card) -> "🤖"
            card.toolName in setOf("screen_capture", "input_action", "ui_tree") -> "📱"
            card.toolName == "root_shell" -> "⌘"
            else -> "🔧"
        }
    }

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = kindIcon,
                    fontSize = 13.5.sp
                )
                Text(
                    text = subagentTitle,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(statusColor.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (isRunning) "● $statusText" else statusText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusColor
                    )
                }
                if (isSubagent) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .clickable(onClick = onInspectSubagent)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "查看输出 ›",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
                } else if (taskLogPath != null || (isRunning && card.backgroundStepIndex != null)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.14f))
                            .clickable { onOpenTaskLog(taskLogPath) }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = when {
                                taskLogPath != null && isRunning -> "实时日志 ›"
                                taskLogPath != null -> "查看日志 ›"
                                else -> "实时输出 ›"
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary
                        )
                    }
                } else if (card.inputText.isNotBlank() || card.outputText.isNotBlank() || card.locations.isNotEmpty()) {
                    Text(
                        text = if (card.expanded) stringResource(R.string.common_hide) else stringResource(R.string.common_show),
                        fontSize = 11.5.sp,
                        color = MiuixTheme.colorScheme.primary
                    )
                }
            }

            if (isSubagent && !subagentPrompt.isNullOrBlank() && !card.expanded) {
                Text(
                    text = subagentPrompt,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onInspectSubagent)
                )
            }

            if (card.locations.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(card.locations) { loc ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = loc.substringAfterLast('/'),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                    }
                }
            }

            if (card.toolName == "screen_capture" && !card.imageBase64.isNullOrBlank()) {
                ScreenshotWithOverlayCanvas(
                    card = card,
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .clickable(onClick = onOpenImage)
                )
            }

            AnimatedVisibility(
                visible = card.expanded && (card.inputText.isNotBlank() || card.outputText.isNotBlank()),
                enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(160)),
                exit = shrinkVertically(animationSpec = tween(160)) + fadeOut(animationSpec = tween(120))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (card.inputText.isNotBlank()) {
                        ToolDetailMonoBox(label = "输入", content = card.inputText)
                    }
                    if (card.outputText.isNotBlank()) {
                        ToolDetailMonoBox(label = "输出", content = card.outputText)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileEditDiffCard(
    card: ChatTimelineItem.ToolCard,
    statusColor: Color,
    statusText: String,
    isRunning: Boolean,
    onToggle: () -> Unit,
    onOpenFilePreview: (path: String, name: String) -> Unit = { _, _ -> }
) {
    val isDark = LocalAgydDarkTheme.current
    val fullPath = card.fileEditPath.orEmpty()
    val normalized = fullPath.replace('\\', '/')
    val fileName = normalized.substringAfterLast('/').ifBlank { card.title }
    val parentDir = normalized.substringBeforeLast('/', "").takeIf { it.isNotBlank() && it != normalized }
    val addColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
    val delColor = if (isDark) Color(0xFFF87171) else Color(0xFFDC2626)
    val badgeBg = if (card.fileEditIsCreate) {
        addColor.copy(alpha = 0.16f)
    } else {
        MiuixTheme.colorScheme.primary.copy(alpha = 0.15f)
    }
    val badgeTextColor = if (card.fileEditIsCreate) addColor else MiuixTheme.colorScheme.primary
    val inlinePreviewLimit = 5
    val hasExpandableDiff = card.fileEditDiffLines.size > inlinePreviewLimit
    val hasDiffContent = card.fileEditDiffLines.isNotEmpty() || card.outputText.isNotBlank()

    val isFailedStatus = card.stage.lowercase() in setOf("failed", "error", "denied", "cancelled")

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        when {
                            hasExpandableDiff -> onToggle()
                            else -> onOpenFilePreview(fullPath, fileName)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (card.fileEditIsCreate) "新建" else "编辑",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeTextColor
                    )
                }
                Text(
                    text = fileName,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (card.fileEditAddedLines > 0 || card.fileEditRemovedLines > 0) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (card.fileEditAddedLines > 0) {
                            Text(
                                text = "+${card.fileEditAddedLines}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = addColor
                            )
                        }
                        if (card.fileEditRemovedLines > 0) {
                            Text(
                                text = "-${card.fileEditRemovedLines}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = delColor
                            )
                        }
                    }
                }
                if (isRunning || isFailedStatus) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (isRunning) "● $statusText" else statusText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = statusColor
                        )
                    }
                }
                if (hasExpandableDiff) {
                    Text(
                        text = when {
                            card.expanded -> "收起"
                            card.fileEditIsCreate -> "展开"
                            else -> "差异"
                        },
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.primary
                    )
                } else if (!isRunning) {
                    Text(
                        text = "›",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f)
                    )
                }
            }

            if (parentDir != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = parentDir,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isRunning && hasExpandableDiff && hasDiffContent) {
                        Text(
                            text = "打开 ›",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.primary.copy(alpha = 0.85f),
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { onOpenFilePreview(fullPath, fileName) }
                        )
                    }
                }
            }

            if (card.fileEditDiffLines.isNotEmpty()) {
                val allLines = card.fileEditDiffLines
                val collapsedPreview = remember(allLines) {
                    val changedStart = allLines.indexOfFirst {
                        it.kind == DiffLineKind.REMOVED || it.kind == DiffLineKind.ADDED
                    }.let { first -> if (first > 1) first - 1 else 0 }
                    allLines.drop(changedStart).take(inlinePreviewLimit)
                }
                val linesToRender = if (card.expanded) allLines else collapsedPreview
                val hasMoreLines = allLines.size > collapsedPreview.size
                val addRowBg = if (isDark) Color(0xFF14532D).copy(alpha = 0.42f) else Color(0xFFDCFCE7)
                val delRowBg = if (isDark) Color(0xFF7F1D1D).copy(alpha = 0.44f) else Color(0xFFFEE2E2)
                val hunkRowBg = MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.10f)
                val addTextColor = if (isDark) Color(0xFFBBF7D0) else Color(0xFF14532D)
                val delTextColor = if (isDark) Color(0xFFFECACA) else Color(0xFF7F1D1D)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isDark) Color(0xFF0E1117).copy(alpha = 0.90f)
                            else Color(0xFFF6F8FA)
                        )
                        .border(
                            0.6.dp,
                            MiuixTheme.colorScheme.outline.copy(alpha = 0.30f),
                            RoundedCornerShape(10.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (card.expanded) {
                                    Modifier
                                        .heightIn(max = 320.dp)
                                        .verticalScroll(rememberScrollState())
                                } else {
                                    Modifier
                                }
                            )
                            .padding(vertical = 4.dp)
                    ) {
                        linesToRender.forEach { line ->
                            val rowBg = when (line.kind) {
                                DiffLineKind.ADDED -> addRowBg
                                DiffLineKind.REMOVED -> delRowBg
                                DiffLineKind.HUNK -> hunkRowBg
                                DiffLineKind.CONTEXT -> Color.Transparent
                            }
                            val stripeColor = when (line.kind) {
                                DiffLineKind.ADDED -> addColor
                                DiffLineKind.REMOVED -> delColor
                                DiffLineKind.HUNK -> MiuixTheme.colorScheme.primary.copy(alpha = 0.65f)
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
                                DiffLineKind.HUNK -> MiuixTheme.colorScheme.primary
                                DiffLineKind.CONTEXT -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
                            }
                            val textColor = when (line.kind) {
                                DiffLineKind.ADDED -> addTextColor
                                DiffLineKind.REMOVED -> delTextColor
                                DiffLineKind.HUNK -> MiuixTheme.colorScheme.primary
                                DiffLineKind.CONTEXT -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .background(rowBg)
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .fillMaxHeight()
                                        .background(stripeColor)
                                )
                                Text(
                                    text = signText,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    color = signColor,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .width(16.dp)
                                        .padding(vertical = 1.dp)
                                )
                                Text(
                                    text = line.text,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    color = textColor,
                                    maxLines = if (card.expanded) 4 else 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 1.dp)
                                )
                            }
                        }
                    }

                    if (hasMoreLines || !isRunning) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isDark) Color(0xFF161B22) else Color(0xFFECEFF4)
                                )
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (hasMoreLines) {
                                Text(
                                    text = if (card.expanded) {
                                        "收起差异 ▴"
                                    } else {
                                        "展开全部 ${allLines.size} 行差异 ▾"
                                    },
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.primary,
                                    modifier = Modifier.clickable(onClick = onToggle)
                                )
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }
                            if (!isRunning) {
                                Text(
                                    text = "全屏对比 ›",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.clickable { onOpenFilePreview(fullPath, fileName) }
                                )
                            }
                        }
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = card.expanded && card.outputText.isNotBlank(),
                    enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(160)),
                    exit = shrinkVertically(animationSpec = tween(160)) + fadeOut(animationSpec = tween(120))
                ) {
                    ToolDetailMonoBox(label = "修改说明", content = card.outputText)
                }
            }
        }
    }
}

@Composable
private fun ToolDetailMonoBox(label: String, content: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .border(
                0.5.dp,
                MiuixTheme.colorScheme.outline.copy(alpha = 0.35f),
                RoundedCornerShape(10.dp)
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Text(
                text = content,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MiuixTheme.colorScheme.onSurface
            )
        }
    }
}

internal fun formatTokenCount(tokens: Long): String {
    return when {
        tokens >= 1_000_000L -> String.format("%.1fM", tokens / 1_000_000.0)
        tokens >= 1_000L -> String.format("%.1fk", tokens / 1_000.0)
        else -> tokens.toString()
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = ms / 1000L
    return when {
        ms < 10_000L -> String.format("%.1fs", ms / 1000.0)
        totalSec < 60L -> "${totalSec}s"
        totalSec < 3600L -> {
            val m = totalSec / 60L
            val s = totalSec % 60L
            if (s == 0L) "${m}m" else "${m}m ${s}s"
        }
        else -> {
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            "${h}h ${m}m"
        }
    }
}

@Composable
internal fun ScreenshotWithOverlayCanvas(
    card: ChatTimelineItem.ToolCard,
    modifier: Modifier = Modifier
) {
    val imageBytes = remember(card.imageBase64) {
        runCatching { Base64.decode(card.imageBase64, Base64.DEFAULT) }.getOrNull()
    }
    val aspect = remember(card.origWidth, card.origHeight, card.scaledWidth, card.scaledHeight) {
        val w = (card.scaledWidth ?: card.origWidth ?: 9).coerceAtLeast(1)
        val h = (card.scaledHeight ?: card.origHeight ?: 16).coerceAtLeast(1)
        w.toFloat() / h.toFloat()
    }

    Box(
        modifier = modifier
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
    ) {
        if (imageBytes != null) {
            AsyncImage(
                model = imageBytes,
                contentDescription = "screen_capture thumbnail",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (card.overlays.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                card.overlays.forEach { ov ->
                    drawInputOverlay(ov, size.width, size.height)
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawInputOverlay(
    overlay: InputOverlayEvent,
    width: Float,
    height: Float
) {
    val nx = overlay.normX ?: return
    val ny = overlay.normY ?: return
    val start = CoordinateMapper.normalizedToCanvas(nx, ny, width, height)
    val startOffset = Offset(start.x, start.y)

    if (overlay.action == "swipe" && overlay.normEndX != null && overlay.normEndY != null) {
        val end = CoordinateMapper.normalizedToCanvas(overlay.normEndX, overlay.normEndY, width, height)
        val endOffset = Offset(end.x, end.y)
        drawLine(
            color = AgydColors.SwipeOverlayAccent,
            start = startOffset,
            end = endOffset,
            strokeWidth = 6f,
            cap = StrokeCap.Round
        )
        val angle = atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())
        val headLen = 22f
        val left = Offset(
            (end.x - headLen * cos(angle - 0.5)).toFloat(),
            (end.y - headLen * sin(angle - 0.5)).toFloat()
        )
        val right = Offset(
            (end.x - headLen * cos(angle + 0.5)).toFloat(),
            (end.y - headLen * sin(angle + 0.5)).toFloat()
        )
        val path = Path().apply {
            moveTo(end.x, end.y)
            lineTo(left.x, left.y)
            lineTo(right.x, right.y)
            close()
        }
        drawPath(path = path, color = AgydColors.SwipeOverlayAccent)
    } else {
        drawCircle(
            color = AgydColors.TapOverlayAccent.copy(alpha = 0.35f),
            radius = 24f,
            center = startOffset
        )
        drawCircle(
            color = AgydColors.TapOverlayAccent,
            radius = 12f,
            center = startOffset,
            style = Stroke(width = 4f)
        )
    }
}


internal fun parseAskQuestionItems(rawJson: String): List<InteractiveQuestionItem>? {
    val trimmed = rawJson.trim()
    if (!trimmed.startsWith("{")) return null
    val root = runCatching { AgydJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
        ?: return null
    val arr = root["questions"] as? JsonArray ?: return null
    val out = mutableListOf<InteractiveQuestionItem>()
    for (elem in arr) {
        val obj = elem as? JsonObject ?: continue
        val qText = (obj["question"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (qText.isBlank()) continue
        val isMulti = (obj["is_multi_select"] as? JsonPrimitive)?.booleanOrNull
            ?: (obj["isMultiSelect"] as? JsonPrimitive)?.booleanOrNull
            ?: false
        val optsArr = obj["options"] as? JsonArray
        val parsedOpts = optsArr?.mapNotNull { optElem ->
            val raw = when (optElem) {
                is JsonPrimitive -> optElem.contentOrNull?.trim()
                is JsonObject -> (optElem["label"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?: (optElem["text"] as? JsonPrimitive)?.contentOrNull?.trim()
                else -> null
            }?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val recommended = raw.startsWith("(Recommended)", ignoreCase = true)
            val cleaned = if (recommended) {
                raw.removePrefix("(Recommended)").removePrefix("(recommended)").trim()
            } else {
                raw
            }.ifBlank { raw }
            InteractiveQuestionOption(
                rawLabel = raw,
                displayLabel = cleaned,
                isRecommended = recommended
            )
        }.orEmpty()
        out += InteractiveQuestionItem(
            question = qText,
            options = parsedOpts,
            isMultiSelect = isMulti
        )
    }
    return out.takeIf { it.isNotEmpty() }
}

internal fun formatInteractiveQuestionSubmission(
    questions: List<InteractiveQuestionItem>,
    selectedByIndex: Map<Int, List<String>>,
    customByIndex: Map<Int, String>
): String {
    val answers = questions.mapIndexedNotNull { idx, q ->
        val picks = selectedByIndex[idx].orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val custom = customByIndex[idx]?.trim().orEmpty()
        val combined = buildList {
            addAll(picks)
            if (custom.isNotBlank()) add(custom)
        }
        if (combined.isEmpty()) {
            null
        } else if (questions.size == 1) {
            combined.joinToString("、")
        } else {
            "${idx + 1}. ${q.question}\n答：${combined.joinToString("、")}"
        }
    }
    return answers.joinToString("\n\n")
}

@Composable
internal fun InteractiveQuestionFormCard(
    form: DisplayTimelineEntry.InteractiveQuestionForm,
    onSubmitAnswer: (String) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val outline = MiuixTheme.colorScheme.outline

    var submittedLocally by remember(form.id) { mutableStateOf(false) }
    val isCompleted = form.isAnswered || submittedLocally
    var collapsedExpanded by remember(form.id) { mutableStateOf(false) }

    val selectedMap = remember(form.id) {
        mutableStateMapOf<Int, List<String>>().apply {
            form.questions.forEachIndexed { idx, q ->
                val rec = q.options.firstOrNull { it.isRecommended }?.displayLabel
                if (rec != null) put(idx, listOf(rec))
            }
        }
    }
    val customMap = remember(form.id) { mutableStateMapOf<Int, String>() }

    if (isCompleted && !collapsedExpanded) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AgydColors.StatusConnected.copy(alpha = if (isDark) 0.11f else 0.08f))
                .border(0.75.dp, AgydColors.StatusConnected.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                .clickable { collapsedExpanded = true }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "✓ 已提交交互提问（共 ${form.questions.size} 题）",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = AgydColors.StatusConnected,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "展开 ›",
                fontSize = 11.sp,
                color = muted
            )
        }
        return
    }

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(primary.copy(alpha = if (isDark) 0.22f else 0.12f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "交互提问",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primary
                        )
                    }
                    Text(
                        text = "共 ${form.questions.size} 题",
                        fontSize = 11.5.sp,
                        color = muted
                    )
                }
                if (isCompleted) {
                    Text(
                        text = "收起",
                        fontSize = 11.sp,
                        color = primary,
                        modifier = Modifier.clickable { collapsedExpanded = false }
                    )
                }
            }

            form.questions.forEachIndexed { qIdx, q ->
                val picks = selectedMap[qIdx].orEmpty()
                val customVal = customMap[qIdx].orEmpty()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (form.questions.size > 1) "${qIdx + 1}. ${q.question}" else q.question,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 19.sp,
                            color = onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(onSurface.copy(alpha = if (isDark) 0.08f else 0.055f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (q.isMultiSelect) "多选" else "单选",
                                fontSize = 10.sp,
                                color = muted
                            )
                        }
                    }

                    q.options.forEach { opt ->
                        val isSelected = opt.displayLabel in picks
                        val rowBg = if (isSelected) {
                            primary.copy(alpha = if (isDark) 0.22f else 0.12f)
                        } else {
                            onSurface.copy(alpha = if (isDark) 0.05f else 0.035f)
                        }
                        val rowBorder = if (isSelected) {
                            primary.copy(alpha = 0.58f)
                        } else {
                            outline.copy(alpha = if (isDark) 0.26f else 0.30f)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(rowBg)
                                .border(0.75.dp, rowBorder, RoundedCornerShape(12.dp))
                                .clickable(enabled = !isCompleted) {
                                    if (q.isMultiSelect) {
                                        selectedMap[qIdx] = if (isSelected) {
                                            picks - opt.displayLabel
                                        } else {
                                            picks + opt.displayLabel
                                        }
                                    } else {
                                        selectedMap[qIdx] = listOf(opt.displayLabel)
                                    }
                                }
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val indicatorShape = if (q.isMultiSelect) RoundedCornerShape(4.dp) else CircleShape
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(indicatorShape)
                                    .background(if (isSelected) primary else Color.Transparent)
                                    .border(
                                        1.25.dp,
                                        if (isSelected) primary else muted.copy(alpha = 0.55f),
                                        indicatorShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Text(
                                        text = "✓",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                            Text(
                                text = opt.displayLabel,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (opt.isRecommended) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(primary.copy(alpha = if (isDark) 0.24f else 0.13f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "推荐",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = primary
                                    )
                                }
                            }
                        }
                    }

                    if (!isCompleted) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(onSurface.copy(alpha = if (isDark) 0.055f else 0.04f))
                                .border(0.75.dp, outline.copy(alpha = 0.24f), RoundedCornerShape(11.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            if (customVal.isEmpty()) {
                                Text(
                                    text = "其他 / 自定义补充（可选）…",
                                    fontSize = 12.sp,
                                    color = muted.copy(alpha = 0.72f)
                                )
                            }
                            BasicTextField(
                                value = customVal,
                                onValueChange = { customMap[qIdx] = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = onSurface,
                                    fontSize = 12.sp
                                ),
                                cursorBrush = SolidColor(primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            if (!isCompleted) {
                val formatted = formatInteractiveQuestionSubmission(
                    questions = form.questions,
                    selectedByIndex = selectedMap.toMap(),
                    customByIndex = customMap.toMap()
                )
                AgydPrimaryButton(
                    text = "提交回答",
                    enabled = formatted.isNotBlank(),
                    onClick = {
                        if (formatted.isNotBlank()) {
                            submittedLocally = true
                            onSubmitAnswer(formatted)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

