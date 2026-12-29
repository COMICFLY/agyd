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
private fun WorkDirQuickDialog(
    currentWorkDir: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(currentWorkDir) }
    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(text = stringResource(R.string.chat_workdir_title), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(
                text = stringResource(R.string.chat_workdir_desc),
                fontSize = 12.5.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            AgydInputField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "/data/local/tmp/agyd/workspace"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                AgydPrimaryButton(
                    text = stringResource(R.string.common_apply),
                    onClick = { if (draft.isNotBlank()) onSave(draft) },
                    enabled = draft.isNotBlank(),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun FullScreenScreenshotDialog(
    card: ChatTimelineItem.ToolCard,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(onClick = onDismiss)
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ScreenshotWithOverlayCanvas(
                    card = card,
                    modifier = Modifier.fillMaxWidth(0.92f)
                )
                Text(
                    text = stringResource(
                        R.string.chat_fullscreen_meta,
                        card.origWidth?.toString() ?: "—",
                        card.origHeight?.toString() ?: "—",
                        card.scaledWidth?.toString() ?: "—",
                        card.scaledHeight?.toString() ?: "—",
                        card.overlays.size
                    ),
                    color = Color.White,
                    fontSize = 12.sp
                )
            }
        }
    }
}

internal fun effortColorForLevel(level: String): Color = when (level.lowercase()) {
    "standard", "default" -> Color(0xFF60A5FA) // Crisp blue
    "low", "minimal" -> Color(0xFF38BDF8)      // Sky blue
    "medium", "med" -> Color(0xFF7B8BFF)       // Periwinkle indigo
    "high", "thinking" -> Color(0xFF9E7BFF)    // Bright lavender-violet
    "xhigh", "extra", "max" -> Color(0xFFF472B6) // Cosmic orchid-coral
    else -> Color(0xFF7B8BFF)
}

private fun effortShortZh(level: String): String = when (level.lowercase()) {
    "standard", "default" -> "标准"
    "minimal" -> "极低"
    "low" -> "低"
    "medium", "med" -> "中"
    "high" -> "高"
    "thinking" -> "思考"
    "xhigh", "extra", "max" -> "极高"
    else -> level
}

private fun isOrchestratorModel(value: String, name: String): Boolean {
    val s = "$value $name".lowercase()
    return s.contains("orchestrator")
}

private fun orchestratorSubName(value: String, name: String): String {
    val match = Regex("\\(([^)]+)\\)").find(name)?.groupValues?.getOrNull(1)?.trim()
    if (!match.isNullOrBlank()) return match
    return when {
        value.contains("neon", ignoreCase = true) -> "Neon"
        value.contains("argon", ignoreCase = true) -> "Argon"
        else -> "Carbon"
    }
}

@Composable
internal fun ModelSelectorPopover(
    visible: Boolean,
    config: SessionConfigState,
    hasActiveSession: Boolean,
    isLoadingModels: Boolean = false,
    onSelectModel: (String) -> Unit,
    onSelectThoughtLevel: (String) -> Unit,
    onOpenUsageDetail: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    var orchestratorExpanded by remember(visible) { mutableStateOf(false) }

    val primaryModels = remember(config.availableModels) {
        config.availableModels.filterNot { isOrchestratorModel(it.value, it.name) }
    }
    val orchestratorModels = remember(config.availableModels) {
        config.availableModels.filter { isOrchestratorModel(it.value, it.name) }
    }
    val activeOrchestrator = remember(orchestratorModels, config.currentModelValue) {
        orchestratorModels.firstOrNull { it.value == config.currentModelValue }
    }
    val activeLevelValue = config.currentThoughtLevel ?: "medium"
    val activeLevelColor = effortColorForLevel(activeLevelValue)
    val activeLevelZh = effortShortZh(activeLevelValue)

    val cardBg = if (isDark) Color(0xFF1A1B20).copy(alpha = 0.96f) else Color(0xFFF8F9FC).copy(alpha = 0.97f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f)
    val selectedRowBg = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val subCardBg = if (isDark) Color(0xFF131419).copy(alpha = 0.92f) else Color(0xFFEEF1F7).copy(alpha = 0.95f)
    val subCardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    val dividerColor = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomStart
    ) {
        // Transparent outside-tap catcher when menu is open (no dimmed full-screen modal)
        if (visible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(150)) + expandVertically(
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Bottom
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(
                animationSpec = tween(140, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Bottom
            ),
            modifier = Modifier
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 12.dp, bottom = 84.dp)
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 278.dp, max = 316.dp)
                    .shadow(
                        elevation = if (isDark) 20.dp else 14.dp,
                        shape = RoundedCornerShape(16.dp),
                        ambientColor = Color.Black.copy(alpha = 0.45f),
                        spotColor = Color.Black.copy(alpha = 0.45f)
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "模型",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.85f),
                    modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 4.dp)
                )

                if (config.availableModels.isEmpty()) {
                    Text(
                        text = when {
                            isLoadingModels -> "正在加载可用模型列表…"
                            hasActiveSession -> "当前会话尚未返回模型列表，请稍候重试。"
                            else -> "暂无可用模型，请等待连接完成或发送消息。"
                        },
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                } else {
                    val hasCategories = remember(primaryModels) {
                        primaryModels.any { !it.group.isNullOrBlank() }
                    }
                    val groupedModels = remember(primaryModels, hasCategories) {
                        if (hasCategories) {
                            primaryModels.groupBy { it.group?.takeIf { g -> g.isNotBlank() } ?: "其他模型" }
                        } else {
                            mapOf("" to primaryModels)
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 304.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        groupedModels.entries.forEachIndexed { groupIdx, (groupName, itemsInGroup) ->
                            if (groupName.isNotBlank()) {
                                Text(
                                    text = groupName,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                                    modifier = Modifier.padding(
                                        start = 10.dp,
                                        top = if (groupIdx == 0) 2.dp else 8.dp,
                                        bottom = 2.dp
                                    )
                                )
                            }
                            itemsInGroup.forEach { choice ->
                                val selected = choice.value == config.currentModelValue
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) selectedRowBg else Color.Transparent)
                                        .clickable { onSelectModel(choice.value) }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    ModelBrandIcon(
                                        modelIdOrName = "${choice.value} ${choice.name}",
                                        size = 16.dp
                                    )
                                    Text(
                                        text = choice.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (selected && config.availableThoughtLevels.isNotEmpty()) {
                                        Text(
                                            text = activeLevelZh,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = activeLevelColor
                                        )
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (selected) {
                                        Text(
                                            text = "✓",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MiuixTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        // Compact Orchestrator row with expandable inline secondary submenu
                        if (orchestratorModels.isNotEmpty()) {
                            if (hasCategories) {
                                Text(
                                    text = "编排",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                                    modifier = Modifier.padding(
                                        start = 10.dp,
                                        top = if (groupedModels.isEmpty()) 2.dp else 8.dp,
                                        bottom = 2.dp
                                    )
                                )
                            }
                            val orchSelected = activeOrchestrator != null
                            val subLabel = activeOrchestrator?.let {
                                orchestratorSubName(it.value, it.name)
                            } ?: orchestratorSubName(
                                orchestratorModels.first().value,
                                orchestratorModels.first().name
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (orchSelected || orchestratorExpanded) selectedRowBg else Color.Transparent)
                                    .clickable { orchestratorExpanded = !orchestratorExpanded }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                ModelBrandIcon(
                                    modelIdOrName = "orchestrator",
                                    size = 16.dp
                                )
                                Text(
                                    text = "Orchestrator",
                                    fontSize = 13.5.sp,
                                    fontWeight = if (orchSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Text(
                                    text = subLabel,
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (orchSelected && config.availableThoughtLevels.isNotEmpty()) {
                                    Text(
                                        text = activeLevelZh,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = activeLevelColor
                                    )
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = if (orchestratorExpanded) "⌄" else "›",
                                    fontSize = 15.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }

                            AnimatedVisibility(
                                visible = orchestratorExpanded,
                                enter = fadeIn(tween(120)) + expandVertically(tween(150)),
                                exit = fadeOut(tween(100)) + shrinkVertically(tween(120))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 18.dp, top = 2.dp, bottom = 4.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(subCardBg)
                                        .border(0.6.dp, subCardBorder, RoundedCornerShape(10.dp))
                                        .padding(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    orchestratorModels.forEach { choice ->
                                        val isCurrent = choice.value == config.currentModelValue
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(34.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isCurrent) selectedRowBg else Color.Transparent)
                                                .clickable { onSelectModel(choice.value) }
                                                .padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = orchestratorSubName(choice.value, choice.name),
                                                fontSize = 12.5.sp,
                                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                                color = MiuixTheme.colorScheme.onSurface
                                            )
                                            if (isCurrent) {
                                                Text(
                                                    text = "✓",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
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

                // Inset starry-nebula Reasoning Effort slider card
                if (config.availableThoughtLevels.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(subCardBg)
                            .border(0.75.dp, subCardBorder, RoundedCornerShape(13.dp))
                            .padding(horizontal = 11.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "推理等级",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurface
                            )
                            Text(
                                text = activeLevelZh,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = activeLevelColor
                            )
                        }

                        StarryReasoningEffortSlider(
                            levels = config.availableThoughtLevels,
                            currentValue = config.currentThoughtLevel,
                            onSelectLevel = onSelectThoughtLevel
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.6.dp)
                        .background(dividerColor)
                )

                // Footer action: 查看用量明细
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenUsageDetail)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    UsageGaugeGlyph(
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "查看用量明细",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "›",
                        fontSize = 15.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
        }
    }
}

internal data class StarDustSpec(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Int = 1,
    val sparkle: Boolean = false
)

@Composable
private fun StarryReasoningEffortSlider(
    levels: List<io.github.comicfly.agyd.data.protocol.ModelChoice>,
    currentValue: String?,
    onSelectLevel: (String) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val maxIdx = (levels.size - 1).coerceAtLeast(1)
    val selectedIdx = levels.indexOfFirst { it.value.equals(currentValue, ignoreCase = true) }
        .let { if (it >= 0) it else 0 }
    val selectedLevel = levels.getOrNull(selectedIdx)
    val isExtra = selectedLevel?.value?.lowercase() in setOf("xhigh", "extra", "max")
    val targetFraction = selectedIdx.toFloat() / maxIdx.toFloat()
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = 420f),
        label = "starry_slider_pos"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "starry_flow")
    // Continuous seamless scrolling progress (0..1) with linear easing
    val flowProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "starry_scroll_flow"
    )
    val twinklePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "starry_twinkle_phase"
    )

    val railColor = if (isDark) Color(0xFF282A33) else Color(0xFFD6DAE6)
    val railBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)
    val dotColor = if (isDark) Color.White.copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.25f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(levels) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val idx = (frac * maxIdx).roundToInt().coerceIn(0, maxIdx)
                    onSelectLevel(levels[idx].value)
                }
            }
            .pointerInput(levels) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val idx = (frac * maxIdx).roundToInt().coerceIn(0, maxIdx)
                    if (levels[idx].value != currentValue) {
                        onSelectLevel(levels[idx].value)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val capsuleH = 30.dp.toPx()
            val topY = (size.height - capsuleH) / 2f
            val cy = size.height / 2f
            val corner = capsuleH / 2f
            val thumbR = 13.dp.toPx()
            val minThumbX = corner
            val maxThumbX = (size.width - corner).coerceAtLeast(minThumbX + 1f)
            val thumbX = minThumbX + (maxThumbX - minThumbX) * animatedFraction
            val fillRight = (thumbX + thumbR * 0.45f).coerceAtMost(size.width)
            val fillW = fillRight.coerceAtLeast(capsuleH)

            // Breathing outer violet/indigo nebula glow behind the filled capsule
            val glowBreath = 0.80f + 0.20f * sin(twinklePhase)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF5B6CFA).copy(alpha = (0.24f + 0.08f * animatedFraction) * glowBreath),
                        Color(0xFFA855F7).copy(alpha = (0.30f + 0.12f * animatedFraction) * glowBreath),
                        Color.Transparent
                    ),
                    startX = 0f,
                    endX = (fillRight + 18.dp.toPx()).coerceAtMost(size.width)
                ),
                topLeft = Offset(-2.dp.toPx(), topY - 2.dp.toPx()),
                size = Size(size.width + 4.dp.toPx(), capsuleH + 4.dp.toPx()),
                cornerRadius = CornerRadius(corner + 2.dp.toPx(), corner + 2.dp.toPx())
            )

            // Base dark capsule rail
            drawRoundRect(
                color = railColor,
                topLeft = Offset(0f, topY),
                size = Size(size.width, capsuleH),
                cornerRadius = CornerRadius(corner, corner)
            )
            drawRoundRect(
                color = railBorder,
                topLeft = Offset(0f, topY),
                size = Size(size.width, capsuleH),
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(width = 0.8.dp.toPx())
            )

            // Unfilled stop dots along rail
            for (i in levels.indices) {
                val stopX = minThumbX + (maxThumbX - minThumbX) * (i.toFloat() / maxIdx.toFloat())
                drawCircle(
                    color = dotColor,
                    radius = 1.9.dp.toPx(),
                    center = Offset(stopX, cy)
                )
            }

            // Filled cosmic gradient capsule + scrolling nebula wave + drifting stardust particles
            val fillPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(0f, topY, fillW, topY + capsuleH),
                        cornerRadius = CornerRadius(corner, corner)
                    )
                )
            }
            val nebulaColors = if (isExtra) {
                listOf(
                    Color(0xFF5366E8),
                    Color(0xFF815CF8),
                    Color(0xFFC25CF6),
                    Color(0xFFF472B6),
                    Color(0xFFC25CF6),
                    Color(0xFF815CF8),
                    Color(0xFF5366E8)
                )
            } else {
                listOf(
                    Color(0xFF4F62E6),
                    Color(0xFF7B5BF7),
                    Color(0xFFA855F7),
                    Color(0xFFD06FF8),
                    Color(0xFFA855F7),
                    Color(0xFF7B5BF7),
                    Color(0xFF4F62E6)
                )
            }
            val scrollOffset = flowProgress * size.width

            clipPath(fillPath) {
                // 1) Seamless scrolling cosmic nebula gradient
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = nebulaColors,
                        startX = scrollOffset,
                        endX = scrollOffset + size.width,
                        tileMode = TileMode.Repeated
                    ),
                    topLeft = Offset(0f, topY),
                    size = Size(fillW, capsuleH)
                )

                // 2) Sweeping translucent aurora light band drifting left -> right
                val sheenWidth = size.width * 0.48f
                val sheenCenter = -sheenWidth * 0.5f + flowProgress * (size.width + sheenWidth)
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.22f + 0.08f * animatedFraction),
                            Color(0xFFE9D5FF).copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        startX = sheenCenter - sheenWidth * 0.5f,
                        endX = sheenCenter + sheenWidth * 0.5f
                    ),
                    topLeft = Offset(0f, topY),
                    size = Size(fillW, capsuleH)
                )

                // 3) Soft glossy top-to-bottom capsule depth highlight
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.16f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.12f)
                        ),
                        startY = topY,
                        endY = topY + capsuleH
                    ),
                    topLeft = Offset(0f, topY),
                    size = Size(fillW, capsuleH)
                )

                // 4) Parallax scrolling stardust particles, motion trails & twinkling 4-point sparkles
                val visibleSpan = (thumbX - thumbR * 0.45f).coerceAtLeast(1f)
                StarDustParticles.forEach { star ->
                    val scrolledFrac = (star.xFrac + flowProgress * star.speed) % 1f
                    val sx = size.width * scrolledFrac
                    if (sx < visibleSpan) {
                        // Smooth edge fade near left border & approaching thumb
                        val leftFade = (sx / 14.dp.toPx()).coerceIn(0f, 1f)
                        val rightFade = ((visibleSpan - sx) / 14.dp.toPx()).coerceIn(0f, 1f)
                        val edgeAlpha = leftFade * rightFade
                        val driftY = sin(twinklePhase + star.phase) * 1.1.dp.toPx()
                        val sy = (topY + capsuleH * star.yFrac + driftY)
                            .coerceIn(topY + 3.dp.toPx(), topY + capsuleH - 3.dp.toPx())
                        val twinkle = 0.42f + 0.58f * ((sin(twinklePhase * 1.5f + star.phase) + 1f) / 2f)
                        val alpha = (twinkle * edgeAlpha).coerceIn(0f, 1f)
                        val r = star.radiusDp.dp.toPx()

                        // Subtle comet motion tail for faster foreground stars
                        if (star.speed >= 2) {
                            val tailLen = (4.5f + star.speed * 2.5f).dp.toPx()
                            drawLine(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = alpha * 0.42f)
                                    ),
                                    startX = sx - tailLen,
                                    endX = sx
                                ),
                                start = Offset(sx - tailLen, sy),
                                end = Offset(sx, sy),
                                strokeWidth = r * 0.9f,
                                cap = StrokeCap.Round
                            )
                        }

                        drawCircle(
                            color = Color.White.copy(alpha = alpha * 0.95f),
                            radius = r,
                            center = Offset(sx, sy)
                        )
                        if (star.sparkle) {
                            val arm = r * 2.25f * (0.72f + 0.28f * twinkle)
                            drawLine(
                                color = Color.White.copy(alpha = alpha * 0.70f),
                                start = Offset(sx - arm, sy),
                                end = Offset(sx + arm, sy),
                                strokeWidth = 0.85.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = Color.White.copy(alpha = alpha * 0.70f),
                                start = Offset(sx, sy - arm),
                                end = Offset(sx, sy + arm),
                                strokeWidth = 0.85.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }

                // Bright first-stop dot inside filled area
                drawCircle(
                    color = Color.White.copy(alpha = 0.78f),
                    radius = 1.9.dp.toPx(),
                    center = Offset(minThumbX, cy)
                )
            }

            // Crisp large off-white tactile thumb
            drawCircle(
                color = Color.Black.copy(alpha = 0.24f),
                radius = thumbR + 1.dp.toPx(),
                center = Offset(thumbX, cy + 1.dp.toPx())
            )
            drawCircle(
                color = Color(0xFFEBECEF),
                radius = thumbR,
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = thumbR - 0.8.dp.toPx(),
                center = Offset(thumbX, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}

@Composable
private fun UsageGaugeGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stroke = 1.4.dp.toPx()
        val inset = stroke
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        drawArc(
            color = color,
            startAngle = 150f,
            sweepAngle = 240f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        val cx = size.width / 2f
        val cy = size.height * 0.56f
        drawLine(
            color = color,
            start = Offset(cx, cy),
            end = Offset(cx + size.width * 0.22f, cy - size.height * 0.22f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = color,
            radius = 1.3.dp.toPx(),
            center = Offset(cx, cy)
        )
    }
}

private fun bucketTitleZh(bucket: AccountQuotaBucket): String = when (bucket.window.lowercase()) {
    "5h" -> "5 小时额度"
    "weekly" -> "每周额度"
    else -> bucket.name
}

private fun quotaBarColor(fraction: Double, disabled: Boolean): Color = when {
    disabled -> Color(0xFF71717A)
    fraction >= 0.50 -> Color(0xFF34D399)
    fraction >= 0.15 -> Color(0xFFFBBF24)
    else -> Color(0xFFF87171)
}

private fun formatResetTimeZh(resetTimeIso: String?): String? {
    if (resetTimeIso.isNullOrBlank()) return null
    return runCatching {
        val target = java.time.Instant.parse(resetTimeIso)
        // Per AGENTS.md §4: ignore placeholder timestamps earlier than year 2000 (e.g. 1970-01-01T00:00:00Z).
        if (target.atZone(java.time.ZoneOffset.UTC).year < 2000) return null
        val now = java.time.Instant.now()
        val local = target.atZone(java.time.ZoneId.systemDefault())
        val clockStr = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").format(local)
        val diff = java.time.Duration.between(now, target)
        if (diff.isNegative || diff.isZero) {
            "即将重置 · $clockStr"
        } else {
            val totalMins = diff.toMinutes()
            val days = totalMins / (24 * 60)
            val hours = (totalMins % (24 * 60)) / 60
            val mins = totalMins % 60
            val rel = when {
                days > 0 -> "${days} 天 ${hours} 小时后重置"
                hours > 0 -> "${hours} 小时 ${mins} 分钟后重置"
                else -> "${mins.coerceAtLeast(1)} 分钟后重置"
            }
            "$rel · $clockStr"
        }
    }.getOrNull()
}

@Composable
internal fun AccountUsageDialog(
    quota: AccountQuotaState?,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.035f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val trackBg = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (isDark) 0.45f else 0.28f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                AgydDialogCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Header row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UsageGaugeGlyph(
                                    color = MiuixTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "账号额度明细",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MiuixTheme.colorScheme.onSurface
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                                        .border(
                                            0.75.dp,
                                            MiuixTheme.colorScheme.primary.copy(alpha = 0.35f),
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable(enabled = !isLoading, onClick = onRefresh)
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = if (isLoading) "刷新中…" else "刷新",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MiuixTheme.colorScheme.primary
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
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

                        if (!error.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF87171).copy(alpha = if (isDark) 0.16f else 0.12f))
                                    .border(0.75.dp, Color(0xFFF87171).copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    text = error,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)
                                )
                            }
                        }

                        if (quota != null && !quota.supported) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(cardBg)
                                    .border(0.75.dp, cardBorder, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 14.dp, vertical = 14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "无订阅额度（API Key 模式）",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = quota.description
                                            ?: "当前使用自定义 API Key，配额由 API Key 所属项目单独计费。",
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    )
                                }
                            }
                        } else if (quota == null && isLoading) {
                            Text(
                                text = "正在查询账号剩余额度…",
                                fontSize = 13.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(vertical = 18.dp)
                            )
                        } else if (quota == null || quota.groups.isEmpty()) {
                            if (error.isNullOrBlank()) {
                                Text(
                                    text = "暂无额度数据，请确认已登录官方账号并点击右上角刷新。",
                                    fontSize = 13.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                quota.groups.forEach { group ->
                                    val brandKey = group.name
                                    val modelsSubtitle = group.description
                                        ?.removePrefix("Models within this group:")
                                        ?.trim()
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(cardBg)
                                            .border(0.75.dp, cardBorder, RoundedCornerShape(14.dp))
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            ModelBrandIcon(
                                                modelIdOrName = brandKey,
                                                size = 18.dp
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = group.name,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MiuixTheme.colorScheme.onSurface
                                                )
                                                if (!modelsSubtitle.isNullOrBlank()) {
                                                    Text(
                                                        text = modelsSubtitle,
                                                        fontSize = 11.sp,
                                                        lineHeight = 15.sp,
                                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }

                                        // Show 5h bucket first if present, then weekly bucket
                                        val orderedBuckets = group.buckets.sortedBy {
                                            when (it.window.lowercase()) {
                                                "5h" -> 0
                                                "weekly" -> 1
                                                else -> 2
                                            }
                                        }
                                        orderedBuckets.forEach { bucket ->
                                            val pct = (bucket.remainingFraction * 100.0).roundToInt().coerceIn(0, 100)
                                            val barColor = quotaBarColor(bucket.remainingFraction, bucket.disabled)
                                            val resetStr = formatResetTimeZh(bucket.resetTimeIso)
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = bucketTitleZh(bucket),
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = MiuixTheme.colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = if (bucket.disabled) "已暂挂" else "剩余 $pct%",
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = barColor
                                                    )
                                                }

                                                // Progress bar
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(7.dp)
                                                        .clip(CircleShape)
                                                        .background(trackBg)
                                                ) {
                                                    val fillFrac = if (bucket.disabled) 0f else bucket.remainingFraction.toFloat().coerceIn(0f, 1f)
                                                    if (fillFrac > 0f) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth(fillFrac)
                                                                .fillMaxHeight()
                                                                .clip(CircleShape)
                                                                .background(barColor)
                                                        )
                                                    }
                                                }

                                                if (bucket.disabled) {
                                                    Text(
                                                        text = "每周额度已耗尽，5 小时限额当前不生效",
                                                        fontSize = 11.sp,
                                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    )
                                                } else if (!resetStr.isNullOrBlank()) {
                                                    Text(
                                                        text = resetStr,
                                                        fontSize = 11.sp,
                                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = "同组模型共享每周与 5 小时额度。",
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.85f),
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ContextWindowDetailDialog(
    contextWindow: ContextWindowUsage?,
    turnUsage: TurnUsage?,
    sessionUsage: SessionUsage?,
    sessionConfig: SessionConfigState,
    turnCount: Int,
    onDismiss: () -> Unit
) {
    val used = contextWindow?.usedTokens
    val max = contextWindow?.maxTokens
    val fillRatio = contextWindow?.fillRatio?.toFloat()?.coerceIn(0f, 1f)
        ?: if (used != null && max != null && max > 0L) {
            (used.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        } else null
    val remaining = if (used != null && max != null && max >= used) max - used else null
    val ringColor = when {
        fillRatio != null && fillRatio >= 0.88f -> AgydColors.RiskCritical
        fillRatio != null && fillRatio >= 0.70f -> AgydColors.StatusConnecting
        else -> MiuixTheme.colorScheme.primary
    }
    val pctText = fillRatio?.let { "${(it * 100f).toInt()}%" } ?: "—"
    val cardBg = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    val effectiveTurnCount = sessionUsage?.turnCount?.toInt() ?: turnCount

    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "上下文窗口与 Token 用量",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Instantaneous Context Window (strictly separate from cumulative tokens)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        ContextRingIndicator(
                            fillRatio = fillRatio ?: 0f,
                            ringColor = ringColor,
                            size = 96.dp,
                            strokeWidth = 8.dp
                        )
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = pctText,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = MiuixTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "当前窗口",
                                fontSize = 11.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "当前上下文窗口",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary
                        )
                        ContextDetailMetricRow(
                            label = "当前模型",
                            value = buildString {
                                append(sessionConfig.currentModelName ?: sessionConfig.currentModelValue ?: "—")
                                sessionConfig.currentThoughtLevel?.takeIf { it.isNotBlank() }?.let {
                                    append(" · $it")
                                }
                            }
                        )
                        ContextDetailMetricRow(
                            label = "窗口填充 / 上限",
                            value = if (used != null && max != null) {
                                "${formatTokenCount(used)} / ${formatTokenCount(max)}"
                            } else if (used != null) {
                                "${formatTokenCount(used)} / —"
                            } else {
                                "—"
                            }
                        )
                        ContextDetailMetricRow(
                            label = "窗口剩余可用",
                            value = remaining?.let { formatTokenCount(it) } ?: "—"
                        )
                    }

                    // 1b. Context Window Content Breakdown (multi-segment bar + expandable categories)
                    val tokenGroups = contextWindow?.tokenGroups.orEmpty().filter { it.numTokens > 0L }
                    if (tokenGroups.isNotEmpty() || (used != null && max != null && max > 0L)) {
                        ContextBreakdownCard(
                            tokenGroups = tokenGroups,
                            usedTokens = used,
                            maxTokens = max,
                            cachedTokens = contextWindow?.cachedTokens,
                            remainingTokens = remaining,
                            cardBg = cardBg
                        )
                    }

                    // 2. Latest Turn Usage (aggregated across tool-loop steps; null stays "—")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "本轮用量",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary
                        )
                        ContextDetailMetricRow(
                            label = "未缓存输入",
                            value = turnUsage?.uncachedInputTokens?.let { formatTokenCount(it) } ?: "—"
                        )
                        ContextDetailMetricRow(
                            label = "缓存读取",
                            value = turnUsage?.cacheReadTokens?.let { formatTokenCount(it) } ?: "—"
                        )
                        ContextDetailMetricRow(
                            label = "缓存写入",
                            value = turnUsage?.cacheWriteTokens?.let { formatTokenCount(it) } ?: "—"
                        )
                        ContextDetailMetricRow(
                            label = "输出 / 思考",
                            value = "${turnUsage?.outputTokens?.let { formatTokenCount(it) } ?: "—"} / ${turnUsage?.thinkingTokens?.let { formatTokenCount(it) } ?: "—"}"
                        )
                        ContextDetailMetricRow(
                            label = "本轮步数",
                            value = turnUsage?.stepCount?.let { "$it 步" } ?: "—"
                        )
                    }

                    // 3. Cumulative Session Usage (reconciled from native transcript_full.jsonl)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardBg)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "会话累计",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.primary
                        )
                        ContextDetailMetricRow(
                            label = "累计未缓存输入",
                            value = sessionUsage?.uncachedInputTokens?.let { formatTokenCount(it) } ?: "—"
                        )
                        ContextDetailMetricRow(
                            label = "累计缓存读取 / 写入",
                            value = "${sessionUsage?.cacheReadTokens?.let { formatTokenCount(it) } ?: "—"} / ${sessionUsage?.cacheWriteTokens?.let { formatTokenCount(it) } ?: "—"}"
                        )
                        ContextDetailMetricRow(
                            label = "累计输出 / 思考",
                            value = "${sessionUsage?.outputTokens?.let { formatTokenCount(it) } ?: "—"} / ${sessionUsage?.thinkingTokens?.let { formatTokenCount(it) } ?: "—"}"
                        )
                        ContextDetailMetricRow(
                            label = "缓存命中率",
                            value = sessionUsage?.cacheHitRatio?.let { "${(it * 100.0).roundToInt()}%" } ?: "—"
                        )
                        ContextDetailMetricRow(
                            label = "会话轮数 / 总步数",
                            value = "$effectiveTurnCount 轮 · ${sessionUsage?.stepCount?.let { "$it 步" } ?: "— 步"}"
                        )

                        val byModel = sessionUsage?.byModel.orEmpty()
                        if (byModel.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .height(0.75.dp)
                                    .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.25f))
                            )
                            Text(
                                text = "按模型小计",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                            byModel.forEachIndexed { idx, m ->
                                if (idx > 0) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(0.5.dp)
                                            .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.14f))
                                    )
                                }
                                ModelSubtotalBreakdownRow(subtotal = m)
                            }
                        }
                    }
                }

                AgydSecondaryButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun contextCategoryColor(typeKey: String): Color = when (typeKey.uppercase()) {
    "CHAT_MESSAGES" -> Color(0xFF3B82F6) // Blue
    "SYSTEM_PROMPT" -> Color(0xFF8B5CF6) // Violet
    "TOOLS" -> Color(0xFF14B8A6)         // Teal
    "MCP_TOOLS" -> Color(0xFFF59E0B)     // Amber
    "RULES" -> Color(0xFFF43F5E)         // Rose
    "SKILLS" -> Color(0xFF10B981)        // Emerald
    "PLUGINS" -> Color(0xFF6366F1)       // Indigo
    "SUBAGENTS" -> Color(0xFF06B6D4)     // Cyan
    "WORKFLOWS", "FLOWS" -> Color(0xFFF97316) // Orange
    "CACHED" -> Color(0xFF34D399)        // Green
    "UNCACHED" -> Color(0xFF60A5FA)      // Sky Blue
    else -> Color(0xFF94A3B8)            // Slate
}

private fun formatBreakdownPercent(tokens: Long, denom: Long): String {
    if (denom <= 0L || tokens <= 0L) return "0%"
    val pct = tokens.toDouble() * 100.0 / denom.toDouble()
    return when {
        pct < 0.1 -> "<0.1%"
        pct < 10.0 -> String.format(java.util.Locale.US, "%.1f%%", pct)
        else -> "${pct.roundToInt()}%"
    }
}

@Composable
private fun ContextBreakdownCard(
    tokenGroups: List<io.github.comicfly.agyd.data.protocol.ContextTokenGroup>,
    usedTokens: Long?,
    maxTokens: Long?,
    cachedTokens: Long?,
    remainingTokens: Long?,
    cardBg: Color
) {
    val isDark = LocalAgydDarkTheme.current
    val trackBg = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary

    // Build unified display segments: prefer official category groups, fallback to official cached/uncached split
    val effectiveGroups = remember(tokenGroups, usedTokens, cachedTokens) {
        if (tokenGroups.isNotEmpty()) {
            tokenGroups
        } else if (usedTokens != null && usedTokens > 0L) {
            val cached = cachedTokens?.coerceIn(0L, usedTokens)
            if (cached != null && cached > 0L) {
                val uncached = (usedTokens - cached).coerceAtLeast(0L)
                buildList {
                    add(
                        io.github.comicfly.agyd.data.protocol.ContextTokenGroup(
                            type = "CACHED",
                            name = "已缓存上下文",
                            numTokens = cached
                        )
                    )
                    if (uncached > 0L) {
                        add(
                            io.github.comicfly.agyd.data.protocol.ContextTokenGroup(
                                type = "UNCACHED",
                                name = "新增 / 未缓存",
                                numTokens = uncached
                            )
                        )
                    }
                }
            } else {
                listOf(
                    io.github.comicfly.agyd.data.protocol.ContextTokenGroup(
                        type = "CHAT_MESSAGES",
                        name = "已占用上下文",
                        numTokens = usedTokens
                    )
                )
            }
        } else {
            emptyList()
        }
    }

    val groupsSum = effectiveGroups.sumOf { it.numTokens }
    val denom = when {
        maxTokens != null && maxTokens > 0L -> maxOf(maxTokens, groupsSum)
        usedTokens != null && usedTokens > 0L -> maxOf(usedTokens, groupsSum)
        else -> groupsSum.coerceAtLeast(1L)
    }
    val freeSlice = if (maxTokens != null && maxTokens > 0L) {
        (remainingTokens ?: (maxTokens - groupsSum)).coerceAtLeast(0L)
    } else null

    val expandedKeys = remember { mutableStateMapOf<String, Boolean>() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "上下文内容占比",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.primary
            )
            Text(
                text = if (maxTokens != null && maxTokens > 0L) {
                    "基于 ${formatTokenCount(maxTokens)} 窗口"
                } else {
                    "基于已用 ${formatTokenCount(denom)}"
                },
                fontSize = 10.5.sp,
                color = muted
            )
        }

        // Multi-segment stacked bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(9.dp)
                .clip(CircleShape)
                .background(trackBg),
            horizontalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            effectiveGroups.forEach { grp ->
                val frac = (grp.numTokens.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                if (frac >= 0.004f) {
                    Box(
                        modifier = Modifier
                            .weight(frac)
                            .fillMaxHeight()
                            .background(contextCategoryColor(grp.type))
                    )
                }
            }
            if (freeSlice != null && freeSlice > 0L) {
                val freeFrac = (freeSlice.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                if (freeFrac >= 0.004f) {
                    Spacer(modifier = Modifier.weight(freeFrac))
                }
            }
        }

        // Category rows with expandable children
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            effectiveGroups.forEach { grp ->
                val color = contextCategoryColor(grp.type)
                val rowKey = "${grp.type}:${grp.name}"
                val hasChildren = grp.children.isNotEmpty()
                val isExpanded = expandedKeys[rowKey] == true
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .let { mod ->
                                if (hasChildren) {
                                    mod.clickable { expandedKeys[rowKey] = !isExpanded }
                                } else mod
                            }
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                        Text(
                            text = grp.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (hasChildren) {
                            Text(
                                text = if (isExpanded) "▾" else "▸",
                                fontSize = 11.sp,
                                color = muted
                            )
                        }
                        Text(
                            text = "${formatTokenCount(grp.numTokens)}  (${formatBreakdownPercent(grp.numTokens, denom)})",
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = onSurface.copy(alpha = 0.88f),
                            maxLines = 1
                        )
                    }
                    if (hasChildren && isExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 1.dp, bottom = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            grp.children.take(12).forEach { child ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = child.name,
                                        fontSize = 11.sp,
                                        color = muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${formatTokenCount(child.numTokens)} · ${formatBreakdownPercent(child.numTokens, denom)}",
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = muted,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (grp.children.size > 12) {
                                Text(
                                    text = "… 其余 ${grp.children.size - 12} 项",
                                    fontSize = 10.5.sp,
                                    color = muted.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }
            }

            if (freeSlice != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(trackBg)
                            .border(0.75.dp, muted.copy(alpha = 0.45f), CircleShape)
                    )
                    Text(
                        text = "剩余可用",
                        fontSize = 12.sp,
                        color = muted,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${formatTokenCount(freeSlice)}  (${formatBreakdownPercent(freeSlice, denom)})",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = muted,
                        maxLines = 1
                    )
                }
            }

            if (tokenGroups.isEmpty()) {
                val hasCacheSplit = cachedTokens != null && usedTokens != null && cachedTokens > 0L && cachedTokens <= usedTokens
                Text(
                    text = if (hasCacheSplit) {
                        "当前模式仅展示已缓存与新增占用，暂不提供系统提示词、工具等分类明细。"
                    } else {
                        "当前模式仅上报上下文总占用，暂不提供按类别细分明细。"
                    },
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = muted.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ModelSubtotalBreakdownRow(
    subtotal: io.github.comicfly.agyd.data.protocol.ModelUsageSubtotal
) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val inText = subtotal.uncachedInputTokens?.let { formatTokenCount(it) } ?: "—"
    val cacheText = subtotal.cacheReadTokens?.let { formatTokenCount(it) } ?: "—"
    val outText = subtotal.outputTokens?.let { formatTokenCount(it) } ?: "—"
    val thinkText = subtotal.thinkingTokens?.takeIf { it > 0L }?.let { formatTokenCount(it) }
    val totalTokens = listOfNotNull(
        subtotal.uncachedInputTokens,
        subtotal.cacheReadTokens,
        subtotal.cacheWriteTokens,
        subtotal.outputTokens,
        subtotal.thinkingTokens
    ).takeIf { it.isNotEmpty() }?.sum()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ModelBrandIcon(
                modelIdOrName = subtotal.model,
                size = 14.dp
            )
            Text(
                text = subtotal.model,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (totalTokens != null) {
                Text(
                    text = formatTokenCount(totalTokens),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "↑ $inText",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = muted,
                maxLines = 1
            )
            Text(
                text = "缓 $cacheText",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = muted,
                maxLines = 1
            )
            Text(
                text = "↓ $outText",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = muted,
                maxLines = 1
            )
            if (thinkText != null) {
                Text(
                    text = "思 $thinkText",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = muted,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ContextDetailMetricRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}


private val StarDustParticles = listOf(
    StarDustSpec(0.05f, 0.30f, 0.95f, 0.4f, speed = 1),
    StarDustSpec(0.14f, 0.72f, 1.35f, 1.2f, speed = 2, sparkle = true),
    StarDustSpec(0.22f, 0.46f, 0.90f, 2.3f, speed = 1),
    StarDustSpec(0.31f, 0.26f, 1.40f, 3.1f, speed = 2, sparkle = true),
    StarDustSpec(0.39f, 0.68f, 1.00f, 0.9f, speed = 1),
    StarDustSpec(0.47f, 0.40f, 1.55f, 4.2f, speed = 3, sparkle = true),
    StarDustSpec(0.55f, 0.76f, 1.10f, 2.0f, speed = 2),
    StarDustSpec(0.62f, 0.30f, 0.95f, 5.0f, speed = 1),
    StarDustSpec(0.70f, 0.60f, 1.45f, 1.7f, speed = 3, sparkle = true),
    StarDustSpec(0.78f, 0.36f, 1.00f, 3.8f, speed = 2),
    StarDustSpec(0.86f, 0.68f, 1.35f, 0.5f, speed = 2, sparkle = true),
    StarDustSpec(0.94f, 0.44f, 1.00f, 2.8f, speed = 1),
    StarDustSpec(0.27f, 0.78f, 0.85f, 4.6f, speed = 1),
    StarDustSpec(0.66f, 0.22f, 1.15f, 2.6f, speed = 2)
)

internal val SubagentUuidRegex = Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""")

internal data class InteractiveQuestionOption(
    val rawLabel: String,
    val displayLabel: String,
    val isRecommended: Boolean
)

internal data class InteractiveQuestionItem(
    val question: String,
    val options: List<InteractiveQuestionOption>,
    val isMultiSelect: Boolean
)

internal fun isAskQuestionToolCard(card: ChatTimelineItem.ToolCard): Boolean {
    val combined = (card.toolName + " " + card.title).lowercase()
    return combined.contains("ask_question") ||
        combined.contains("ask_user") ||
        card.kind.equals("question", ignoreCase = true)
}
