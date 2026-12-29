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


private fun formatApprovalOptionLabel(option: ApprovalOption, isQuestion: Boolean): String {
    val raw = option.label.trim()
    if (isQuestion && raw.isNotEmpty()) return raw
    val kind = option.kind?.lowercase().orEmpty()
    val norm = raw.lowercase()
    val isGenericLabel = norm.isEmpty() ||
        norm == kind ||
        norm == "allow" ||
        norm == "allow once" ||
        norm == "approve" ||
        norm == "allow always" ||
        norm == "always allow" ||
        norm == "reject" ||
        norm == "reject once" ||
        norm == "deny" ||
        norm == "reject always" ||
        norm == "always reject"
    if (isGenericLabel) {
        return when (kind) {
            "allow_once" -> "允许一次"
            "allow_always" -> "始终允许"
            "reject_once" -> "拒绝一次"
            "reject_always" -> "始终拒绝"
            else -> raw.ifEmpty { option.optionId }
        }
    }
    return raw
}

@Composable
private fun ApprovalSingleLinePill(
    text: String,
    tone: String, // "primary" | "secondary" | "destructive"
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val bg = when (tone) {
        "primary" -> primary
        "destructive" -> AgydColors.RiskCritical.copy(alpha = if (isDark) 0.16f else 0.10f)
        else -> onSurface.copy(alpha = if (isDark) 0.09f else 0.06f)
    }
    val border = when (tone) {
        "primary" -> Color.Transparent
        "destructive" -> AgydColors.RiskCritical.copy(alpha = 0.32f)
        else -> onSurface.copy(alpha = if (isDark) 0.16f else 0.12f)
    }
    val textColor = when (tone) {
        "primary" -> Color.White
        "destructive" -> AgydColors.RiskCritical
        else -> onSurface.copy(alpha = 0.90f)
    }
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .then(
                if (border != Color.Transparent) Modifier.border(0.75.dp, border, RoundedCornerShape(12.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun FloatingApprovalGlassBar(
    approval: ApprovalPayload,
    onSelectOption: (ApprovalOption) -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onSubmitCustomReply: (String) -> Unit = {}
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary

    val pkgLine = approval.targetPackage?.let { stringResource(R.string.chat_approval_package, it) }
    val argvLine = approval.argv?.let { stringResource(R.string.chat_approval_argv, it.joinToString(" ")) }
    val isQuestion = approval.isQuestion
    val isCritical = !isQuestion && approval.riskLevel.equals("critical", ignoreCase = true)

    var customReply by remember(approval.approvalId) { mutableStateOf("") }

    val badgeLabel = when {
        isQuestion -> "需要回答"
        isCritical -> "高危操作"
        else -> "等待确认"
    }
    val badgeColor = when {
        isQuestion -> primary
        isCritical -> AgydColors.RiskCritical
        else -> primary
    }
    val headerTitle = if (isQuestion) {
        approval.toolName.takeIf { it.isNotBlank() && it != "acp_permission" } ?: "Agent 提问"
    } else {
        approval.toolName.ifBlank { "权限审批" }
    }
    val detailText = listOfNotNull(approval.summary, pkgLine, argvLine)
        .filter { it.isNotBlank() }
        .joinToString("\n")

    // Neutral, crisp Miuix card surface (no muddy yellow tint!)
    AgydForegroundGlassCapsule(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        accentTint = if (isCritical) AgydColors.RiskCritical.copy(alpha = 0.08f) else null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Header row: status pill + tool title
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(badgeColor.copy(alpha = if (isDark) 0.20f else 0.12f))
                        .padding(horizontal = 7.dp, vertical = 2.5.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Text(
                    text = headerTitle,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            // Summary / command detail box
            if (detailText.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(onSurface.copy(alpha = if (isDark) 0.06f else 0.045f))
                        .border(0.5.dp, onSurface.copy(alpha = 0.10f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = detailText,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontFamily = if (!isQuestion && (detailText.contains("$ ") || detailText.contains("/"))) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                        color = onSurface.copy(alpha = 0.92f),
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val options = approval.options
            if (options.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ApprovalSingleLinePill(
                        text = stringResource(R.string.common_reject),
                        tone = "destructive",
                        onClick = onReject,
                        modifier = Modifier.weight(1f)
                    )
                    ApprovalSingleLinePill(
                        text = stringResource(R.string.common_allow_once),
                        tone = "primary",
                        onClick = onApprove,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else if (isQuestion || options.any { !it.description.isNullOrBlank() }) {
                // Question or rich options: clean full-width selectable rows
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.forEachIndexed { idx, option ->
                        val label = formatApprovalOptionLabel(option, isQuestion)
                        val kind = option.kind?.lowercase().orEmpty()
                        val isReject = !isQuestion && (kind.contains("reject") || kind.contains("deny") || kind.contains("cancel"))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isReject) AgydColors.RiskCritical.copy(alpha = if (isDark) 0.14f else 0.08f)
                                    else onSurface.copy(alpha = if (isDark) 0.07f else 0.045f)
                                )
                                .border(
                                    0.75.dp,
                                    if (isReject) AgydColors.RiskCritical.copy(alpha = 0.30f)
                                    else onSurface.copy(alpha = 0.12f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectOption(option) }
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isQuestion) {
                                Text(
                                    text = "${idx + 1}.",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primary
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = label,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isReject) AgydColors.RiskCritical else onSurface
                                )
                                option.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                    Text(
                                        text = desc,
                                        fontSize = 11.sp,
                                        color = muted
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Multi-option permission/command bar: never wraps!
                // Separate primary allow, primary reject, and extra scope pills (e.g. 本会话允许 / 始终允许 / 始终拒绝)
                val rejectOpt = options.firstOrNull { opt ->
                    val k = opt.kind?.lowercase().orEmpty()
                    k == "reject_once" || k == "reject" || k == "deny"
                } ?: options.firstOrNull { opt ->
                    val k = opt.kind?.lowercase().orEmpty()
                    k.contains("reject") || k.contains("deny") || k.contains("cancel")
                }
                val allowOpt = options.firstOrNull { opt ->
                    opt.kind?.lowercase().orEmpty() == "allow_once"
                } ?: options.firstOrNull { it != rejectOpt }
                val extraOpts = options.filter { it != allowOpt && it != rejectOpt }

                if (extraOpts.size == 1 && rejectOpt != null && allowOpt != null) {
                    // 3-option bar (e.g. 拒绝 | 本会话允许 | 允许一次): uniform 3-column equal width
                    val extra = extraOpts.first()
                    val extraKind = extra.kind?.lowercase().orEmpty()
                    val extraTone = if (extraKind.contains("reject") || extraKind.contains("deny") || extraKind.contains("cancel")) {
                        "destructive"
                    } else {
                        "secondary"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ApprovalSingleLinePill(
                            text = formatApprovalOptionLabel(rejectOpt, false),
                            tone = "destructive",
                            onClick = { onSelectOption(rejectOpt) },
                            modifier = Modifier.weight(1f)
                        )
                        ApprovalSingleLinePill(
                            text = formatApprovalOptionLabel(extra, false),
                            tone = extraTone,
                            onClick = { onSelectOption(extra) },
                            modifier = Modifier.weight(1f)
                        )
                        ApprovalSingleLinePill(
                            text = formatApprovalOptionLabel(allowOpt, false),
                            tone = "primary",
                            onClick = { onSelectOption(allowOpt) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    if (extraOpts.isNotEmpty()) {
                        // Uniform equal-width rows (2 per row) for extra scope buttons
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            extraOpts.chunked(2).forEach { rowOpts ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowOpts.forEach { opt ->
                                        val k = opt.kind?.lowercase().orEmpty()
                                        val isRej = k.contains("reject") || k.contains("deny") || k.contains("cancel")
                                        ApprovalSingleLinePill(
                                            text = formatApprovalOptionLabel(opt, false),
                                            tone = if (isRej) "destructive" else "secondary",
                                            onClick = { onSelectOption(opt) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (rejectOpt != null) {
                            ApprovalSingleLinePill(
                                text = formatApprovalOptionLabel(rejectOpt, false),
                                tone = "destructive",
                                onClick = { onSelectOption(rejectOpt) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (allowOpt != null) {
                            ApprovalSingleLinePill(
                                text = formatApprovalOptionLabel(allowOpt, false),
                                tone = "primary",
                                onClick = { onSelectOption(allowOpt) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Official-style custom reply / "Tell the agent what to do instead" input row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(11.dp))
                        .background(onSurface.copy(alpha = if (isDark) 0.065f else 0.05f))
                        .border(0.75.dp, onSurface.copy(alpha = 0.14f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    if (customReply.isEmpty()) {
                        Text(
                            text = if (isQuestion) "输入自定义回答…" else "告诉 Agent 改怎么做…",
                            fontSize = 12.sp,
                            color = muted.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = customReply,
                        onValueChange = { customReply = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = onSurface,
                            fontSize = 12.sp
                        ),
                        cursorBrush = SolidColor(primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val txt = customReply.trim()
                            if (txt.isNotEmpty()) {
                                customReply = ""
                                onSubmitCustomReply(txt)
                            }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val canSendCustom = customReply.trim().isNotEmpty()
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (canSendCustom) primary else onSurface.copy(alpha = 0.07f)
                        )
                        .clickable(enabled = canSendCustom) {
                            val txt = customReply.trim()
                            if (txt.isNotEmpty()) {
                                customReply = ""
                                onSubmitCustomReply(txt)
                            }
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "发送",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSendCustom) Color.White else muted.copy(alpha = 0.55f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

internal fun formatFileSize(bytes: Long): String = when {
    bytes < 0L -> "—"
    bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 100L * 1024L -> "${bytes / 1024L} KB"
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun ApprovalModeIcon(
    mode: RiskPolicyMode,
    size: androidx.compose.ui.unit.Dp = 15.dp,
    tint: Color? = null
) {
    val iconColor = tint ?: when (mode) {
        RiskPolicyMode.ASK -> MiuixTheme.colorScheme.onSurface
        RiskPolicyMode.AUTO_INTERACTIVE -> MiuixTheme.colorScheme.primary
        RiskPolicyMode.FULL_SU -> AgydColors.RiskCritical
    }
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (mode) {
            RiskPolicyMode.ASK -> {
                // Shield outline
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.10f)
                    lineTo(w * 0.86f, h * 0.24f)
                    lineTo(w * 0.82f, h * 0.58f)
                    quadraticTo(w * 0.74f, h * 0.80f, w * 0.50f, h * 0.92f)
                    quadraticTo(w * 0.26f, h * 0.80f, w * 0.18f, h * 0.58f)
                    lineTo(w * 0.14f, h * 0.24f)
                    close()
                }
                drawPath(path = path, color = iconColor, style = stroke)
                // Checkmark inside shield
                val check = Path().apply {
                    moveTo(w * 0.34f, h * 0.52f)
                    lineTo(w * 0.46f, h * 0.64f)
                    lineTo(w * 0.68f, h * 0.40f)
                }
                drawPath(path = check, color = iconColor, style = stroke)
            }
            RiskPolicyMode.AUTO_INTERACTIVE -> {
                // Lightning bolt
                val bolt = Path().apply {
                    moveTo(w * 0.56f, h * 0.08f)
                    lineTo(w * 0.22f, h * 0.54f)
                    lineTo(w * 0.48f, h * 0.54f)
                    lineTo(w * 0.42f, h * 0.92f)
                    lineTo(w * 0.78f, h * 0.44f)
                    lineTo(w * 0.52f, h * 0.44f)
                    close()
                }
                drawPath(path = bolt, color = iconColor, style = stroke)
            }
            RiskPolicyMode.FULL_SU -> {
                // Red root `#` inside rounded terminal badge
                drawRoundRect(
                    color = iconColor.copy(alpha = 0.18f),
                    topLeft = Offset(w * 0.06f, h * 0.08f),
                    size = Size(w * 0.88f, h * 0.84f),
                    cornerRadius = CornerRadius(w * 0.24f, w * 0.24f)
                )
                drawRoundRect(
                    color = iconColor,
                    topLeft = Offset(w * 0.06f, h * 0.08f),
                    size = Size(w * 0.88f, h * 0.84f),
                    cornerRadius = CornerRadius(w * 0.24f, w * 0.24f),
                    style = Stroke(width = w * 0.10f)
                )
                // `#` superuser glyph
                val hashStroke = w * 0.11f
                drawLine(iconColor, Offset(w * 0.38f, h * 0.28f), Offset(w * 0.32f, h * 0.72f), strokeWidth = hashStroke, cap = StrokeCap.Round)
                drawLine(iconColor, Offset(w * 0.66f, h * 0.28f), Offset(w * 0.60f, h * 0.72f), strokeWidth = hashStroke, cap = StrokeCap.Round)
                drawLine(iconColor, Offset(w * 0.25f, h * 0.42f), Offset(w * 0.75f, h * 0.42f), strokeWidth = hashStroke, cap = StrokeCap.Round)
                drawLine(iconColor, Offset(w * 0.23f, h * 0.59f), Offset(w * 0.73f, h * 0.59f), strokeWidth = hashStroke, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun ApprovalModePickerDialog(
    currentMode: RiskPolicyMode,
    isRemote: Boolean = false,
    onSelectMode: (RiskPolicyMode) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val items = if (isRemote) {
        listOf(
            Triple(
                RiskPolicyMode.ASK,
                "每次询问（Always Review）",
                "远程主机执行终端命令与变更产物前均暂停请求人工确认。"
            ),
            Triple(
                RiskPolicyMode.AUTO_INTERACTIVE,
                "自动审核（Auto）",
                "安全/只读操作自动执行，高危命令与敏感变更仍需确认。"
            ),
            Triple(
                RiskPolicyMode.FULL_SU,
                "全自动执行（Turbo / Eager）",
                "远程主机自动放行终端命令与文件修改，加速连续执行。"
            )
        )
    } else {
        listOf(
            Triple(
                RiskPolicyMode.ASK,
                "每次询问（默认）",
                "所有交互操作与高危命令均弹窗确认，最安全。"
            ),
            Triple(
                RiskPolicyMode.AUTO_INTERACTIVE,
                "自动放行常规操作",
                "常规操作自动允许，敏感应用与高危命令仍需确认。"
            ),
            Triple(
                RiskPolicyMode.FULL_SU,
                "全 su 权限（免审批）",
                "自动批准所有权限请求及 root/su 命令，仅保留 Agent 提问交互。"
            )
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(
                text = if (isRemote) "远程审核模式" else "审批模式",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = MiuixTheme.colorScheme.onSurface
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEach { (mode, title, desc) ->
                    val selected = mode == currentMode
                    val isDanger = mode == RiskPolicyMode.FULL_SU
                    val bgColor = when {
                        isDanger && selected -> AgydColors.RiskCritical.copy(alpha = if (isDark) 0.24f else 0.14f)
                        isDanger -> AgydColors.RiskCritical.copy(alpha = if (isDark) 0.10f else 0.06f)
                        selected -> MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.22f else 0.12f)
                        else -> MiuixTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.06f else 0.04f)
                    }
                    val borderColor = when {
                        isDanger && selected -> AgydColors.RiskCritical.copy(alpha = 0.70f)
                        isDanger -> AgydColors.RiskCritical.copy(alpha = 0.30f)
                        selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.55f)
                        else -> MiuixTheme.colorScheme.outline.copy(alpha = 0.25f)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bgColor)
                            .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                            .clickable { onSelectMode(mode) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ApprovalModeIcon(mode = mode, size = 20.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDanger) AgydColors.RiskCritical else MiuixTheme.colorScheme.onSurface
                            )
                            Text(
                                text = desc,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                        if (selected) {
                            Text(
                                text = "✓",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDanger) AgydColors.RiskCritical else MiuixTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
            AgydSecondaryButton(
                text = stringResource(R.string.common_cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
internal fun FullSuWarningDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ApprovalModeIcon(mode = RiskPolicyMode.FULL_SU, size = 22.dp)
                Text(
                    text = "高危权限警告",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = AgydColors.RiskCritical
                )
            }
            Text(
                text = "开启「全 su 权限」后，Agent 执行的所有操作（包括 root_shell、系统文件修改、应用卸载及高危命令）都将自动放行，不再弹出审批确认。\n\n误操作可能导致数据丢失、应用损坏或系统无法启动。请仅在完全信任当前任务时开启，用完建议切回「每次询问」。",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MiuixTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                AgydSecondaryButton(
                    text = "确认开启",
                    onClick = onConfirm,
                    destructive = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun BottomGlassInputCapsule(
    draft: String,
    hasAttachments: Boolean,
    hasDockedQueue: Boolean = false,
    isTurnActive: Boolean,
    isRemote: Boolean,
    modelIdOrName: String,
    modelLabel: String,
    thoughtLevel: String?,
    riskPolicyMode: RiskPolicyMode,
    fillRatio: Float?,
    onDraftChange: (String) -> Unit,
    onAttachClick: () -> Unit,
    onModelClick: () -> Unit,
    onApprovalModeClick: () -> Unit,
    onContextClick: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val chipFill = if (isDark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.56f)
    val chipRim = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (isDark) 0.22f else 0.88f),
            MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.24f else 0.40f)
        )
    )
    val sendTop = if (isDark) Color(0xFF4F8FF7) else Color(0xFF3B82F6)
    val sendBottom = if (isDark) Color(0xFF2563EB) else Color(0xFF1D4ED8)
    val ctxToneColor = when {
        fillRatio != null && fillRatio >= 0.88f -> AgydColors.RiskCritical
        fillRatio != null && fillRatio >= 0.70f -> AgydColors.StatusConnecting
        else -> MiuixTheme.colorScheme.primary
    }
    val pctLabel = fillRatio?.let { "${(it * 100f).toInt()}%" } ?: "—"

    AgydForegroundGlassCapsule(
        modifier = Modifier.fillMaxWidth(),
        shape = if (hasDockedQueue) {
            RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 26.dp, bottomEnd = 26.dp)
        } else {
            RoundedCornerShape(26.dp)
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 58.dp)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.TopStart
            ) {
                if (draft.isEmpty()) {
                    val hintText = when {
                        isTurnActive && isRemote -> "运行中，可继续输入追加消息…"
                        isTurnActive -> "运行中，输入内容将在本轮结束后自动发送…"
                        else -> stringResource(R.string.chat_input_label)
                    }
                    Text(
                        text = hintText,
                        fontSize = 15.5.sp,
                        lineHeight = 22.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                var fieldValue by remember {
                    mutableStateOf(TextFieldValue(text = draft, selection = TextRange(draft.length)))
                }
                val displayedValue = if (fieldValue.text != draft) {
                    TextFieldValue(text = draft, selection = TextRange(draft.length))
                } else {
                    fieldValue
                }
                SideEffect {
                    if (fieldValue.text != draft) {
                        fieldValue = displayedValue
                    }
                }
                BasicTextField(
                    value = displayedValue,
                    onValueChange = { next ->
                        fieldValue = next
                        if (next.text != draft) {
                            onDraftChange(next.text)
                        }
                    },
                    minLines = 2,
                    maxLines = 5,
                    textStyle = TextStyle(
                        color = MiuixTheme.colorScheme.onSurface,
                        fontSize = 15.5.sp,
                        lineHeight = 22.sp
                    ),
                    cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Attach button
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(chipFill)
                        .border(0.75.dp, chipRim, CircleShape)
                        .clickable(onClick = onAttachClick),
                    contentAlignment = Alignment.Center
                ) {
                    AttachIconGlyph(color = MiuixTheme.colorScheme.onSurface)
                }

                // Codex-style model + reasoning effort pill with brand-accurate icon
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(chipFill)
                        .border(0.75.dp, chipRim, RoundedCornerShape(18.dp))
                        .clickable(onClick = onModelClick)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ModelBrandIcon(
                        modelIdOrName = modelIdOrName,
                        size = 15.dp
                    )
                    Text(
                        text = modelLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 128.dp)
                    )
                    if (!thoughtLevel.isNullOrBlank()) {
                        val effortTone = effortColorForLevel(thoughtLevel)
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(effortTone)
                        )
                    }
                    Text(
                        text = "▾",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }

                // Pure-icon approval mode quick-switch button (Ask / Auto / Full su)
                val isFullSu = riskPolicyMode == RiskPolicyMode.FULL_SU
                val approvalPillFill = if (isFullSu) {
                    AgydColors.RiskCritical.copy(alpha = if (isDark) 0.22f else 0.13f)
                } else {
                    chipFill
                }
                val approvalPillBorder = if (isFullSu) {
                    Brush.verticalGradient(
                        listOf(
                            AgydColors.RiskCritical.copy(alpha = 0.65f),
                            AgydColors.RiskCritical.copy(alpha = 0.45f)
                        )
                    )
                } else {
                    chipRim
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(approvalPillFill)
                        .border(0.75.dp, approvalPillBorder, CircleShape)
                        .clickable(onClick = onApprovalModeClick),
                    contentAlignment = Alignment.Center
                ) {
                    ApprovalModeIcon(
                        mode = riskPolicyMode,
                        size = 16.dp
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                // Context window circular ring button
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(chipFill)
                        .border(0.75.dp, chipRim, RoundedCornerShape(18.dp))
                        .clickable(onClick = onContextClick)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ContextRingIndicator(
                        fillRatio = fillRatio ?: 0f,
                        ringColor = ctxToneColor,
                        size = 18.dp,
                        strokeWidth = 2.6.dp
                    )
                    Text(
                        text = pctLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (fillRatio != null && fillRatio >= 0.88f) ctxToneColor else MiuixTheme.colorScheme.onSurface
                    )
                }

                // Send / Append & Stop buttons
                val canSend = draft.isNotBlank() || hasAttachments
                val sendBrush = Brush.verticalGradient(
                    listOf(
                        sendTop.copy(alpha = if (canSend) 1f else 0.34f),
                        sendBottom.copy(alpha = if (canSend) 1f else 0.34f)
                    )
                )
                val sendRim = Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (canSend) 0.38f else 0.14f),
                        Color.White.copy(alpha = 0.04f)
                    )
                )
                if (isTurnActive) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(AgydColors.RiskCritical.copy(alpha = if (isDark) 0.24f else 0.16f))
                                .border(
                                    0.75.dp,
                                    Brush.verticalGradient(
                                        listOf(
                                            AgydColors.RiskCritical.copy(alpha = 0.65f),
                                            AgydColors.RiskCritical.copy(alpha = 0.28f)
                                        )
                                    ),
                                    CircleShape
                                )
                                .clickable(onClick = onStop),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(AgydColors.RiskCritical)
                            )
                        }
                        AnimatedVisibility(visible = canSend) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(sendBrush)
                                    .border(0.75.dp, sendRim, CircleShape)
                                    .clickable(enabled = canSend, onClick = onSend),
                                contentAlignment = Alignment.Center
                            ) {
                                SendArrowGlyph(color = Color.White)
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(sendBrush)
                            .border(0.75.dp, sendRim, CircleShape)
                            .clickable(enabled = canSend, onClick = onSend),
                        contentAlignment = Alignment.Center
                    ) {
                        SendArrowGlyph(color = Color.White.copy(alpha = if (canSend) 1f else 0.78f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ContextRingIndicator(
    fillRatio: Float,
    ringColor: Color,
    size: androidx.compose.ui.unit.Dp,
    strokeWidth: androidx.compose.ui.unit.Dp
) {
    val trackColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val clamped = fillRatio.coerceIn(0f, 1f)
    Canvas(modifier = Modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        if (clamped > 0f) {
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = (clamped * 360f).coerceAtLeast(10f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
    }
}

