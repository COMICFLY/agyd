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
internal fun SessionDrawerOverlay(
    visible: Boolean,
    state: AgydUiState,
    onSetControlMode: (ControlMode) -> Unit,
    onSetDaemonEndpointMode: (io.github.comicfly.agyd.data.prefs.DaemonEndpointMode) -> Unit,
    onRefreshRemote: () -> Unit,
    onSelectRemoteInstance: (String) -> Unit,
    onSelectRemoteSession: (String) -> Unit,
    onDeleteRemoteSession: (String) -> Unit,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onNewSessionInWorkDir: (String) -> Unit,
    onToggleGroupCollapsed: (String) -> Unit,
    onOpenWorkDirManager: () -> Unit,
    onOpenExtensions: (ExtensionsHubTab) -> Unit,
    onOpenTokenHeatmap: () -> Unit,
    onRenameSession: (String, String) -> Unit,
    onToggleArchiveSession: (String, Boolean) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isRemoteMode = state.controlMode == ControlMode.REMOTE
    val drawerShape = RoundedCornerShape(28.dp)
    val drawerInteraction = remember { MutableInteractionSource() }
    val scrimInteraction = remember { MutableInteractionSource() }
    var showArchivedTab by remember { mutableStateOf(false) }
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var menuAnchorRect by remember { mutableStateOf<Rect?>(null) }
    var lastMenuSession by remember { mutableStateOf<io.github.comicfly.agyd.data.protocol.SessionSummary?>(null) }
    var renamingSessionId by remember { mutableStateOf<String?>(null) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(visible) {
        if (!visible) {
            menuSessionId = null
        }
    }

    val visibleSessions = remember(
        state.sessions,
        state.preferences.deletedSessionIds,
        state.preferences.customSessionTitles
    ) {
        state.sessions
            .filterNot { it.sessionId in state.preferences.deletedSessionIds }
            .map { session ->
                val customTitle = state.preferences.customSessionTitles[session.sessionId]?.trim()
                if (!customTitle.isNullOrEmpty()) session.copy(title = customTitle) else session
            }
    }
    val activeSessions = remember(visibleSessions, state.preferences.archivedSessionIds) {
        visibleSessions.filterNot { it.sessionId in state.preferences.archivedSessionIds }
    }
    val archivedSessions = remember(visibleSessions, state.preferences.archivedSessionIds) {
        visibleSessions.filter { it.sessionId in state.preferences.archivedSessionIds }
    }
    val displayedSessions = if (showArchivedTab) archivedSessions else activeSessions
    val activeMenuSession = menuSessionId?.let { sid ->
        visibleSessions.firstOrNull { it.sessionId == sid }
    }
    if (activeMenuSession != null) {
        lastMenuSession = activeMenuSession
    }
    val renamingSession = renamingSessionId?.let { sid ->
        visibleSessions.firstOrNull { it.sessionId == sid }
    }

    BackHandler(enabled = visible && menuSessionId != null) {
        menuSessionId = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { overlaySize = it }
            .onGloballyPositioned { coords -> overlayOrigin = coords.boundsInRoot().topLeft }
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.24f))
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f),
                initialOffsetX = { -it }
            ) + fadeIn(animationSpec = tween(durationMillis = 180)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                targetOffsetX = { -it }
            ) + fadeOut(animationSpec = tween(durationMillis = 160))
        ) {
            AgydForegroundGlassCapsule(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                    .fillMaxHeight()
                    .width(296.dp),
                shape = drawerShape,
                frostedPanel = true
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(drawerShape)
                        .clickable(
                            interactionSource = drawerInteraction,
                            indication = null,
                            onClick = {}
                        )
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.chat_drawer_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.52f))
                        .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.45f), CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "×",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                }
            }

            // Unified On-Device / Remote PC / Official Remote mode switcher at top of sidebar
            SidebarModeSwitcher(
                isRemoteActive = isRemoteMode,
                isRemotePcDaemonActive = state.preferences.isRemotePcDaemon,
                onSelectLocal = {
                    onSetDaemonEndpointMode(io.github.comicfly.agyd.data.prefs.DaemonEndpointMode.ON_DEVICE)
                },
                onSelectRemotePc = {
                    onSetDaemonEndpointMode(io.github.comicfly.agyd.data.prefs.DaemonEndpointMode.REMOTE_PC)
                },
                onSelectRemote = { onSetControlMode(ControlMode.REMOTE) }
            )

            if (isRemoteMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.primary)
                            .clickable(onClick = onNewSession),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "新建远程任务",
                            color = MiuixTheme.colorScheme.onPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.54f))
                            .border(
                                0.75.dp,
                                MiuixTheme.colorScheme.outline.copy(alpha = 0.42f),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable(onClick = onRefreshRemote),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "↻",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface
                        )
                    }
                }

                if (!state.remoteError.isNullOrBlank()) {
                    Text(
                        text = state.remoteError,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = AgydColors.StatusDisconnected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AgydColors.StatusDisconnected.copy(alpha = 0.10f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "remote-hosts-hdr") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "远程主机 (${state.remoteInstances.size})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                            if (state.remoteIsLoadingHosts) {
                                AgydCompactSpinner(
                                    size = 11.dp,
                                    strokeWidth = 1.6.dp,
                                    color = MiuixTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    if (state.remoteInstances.isEmpty()) {
                        item(key = "remote-hosts-empty") {
                            if (state.remoteHasCredentials && state.remoteIsLoadingHosts) {
                                AgydSidebarLoadingRow(text = "正在发现远程主机…")
                            } else {
                                Text(
                                    text = when {
                                        !state.remoteHasCredentials -> "请前往「设置 → 账号与登录」登录 Google 账号。"
                                        else -> "未检测到已绑定主机，请确认电脑端 Antigravity 已开启 Remote Control。"
                                    },
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.44f))
                                        .padding(12.dp)
                                )
                            }
                        }
                    } else {
                        items(items = state.remoteInstances, key = { "ri-${it.uuid}" }) { inst ->
                            val selected = inst.uuid == state.remoteSelectedInstanceUuid
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        else MiuixTheme.colorScheme.surface.copy(alpha = 0.48f)
                                    )
                                    .border(
                                        0.75.dp,
                                        if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.45f)
                                        else MiuixTheme.colorScheme.outline.copy(alpha = 0.30f),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .clickable { onSelectRemoteInstance(inst.uuid) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (inst.isOnline) AgydColors.StatusConnected else AgydColors.StatusDisconnected)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = inst.name,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(if (inst.isOnline) "在线" else "离线")
                                            if (inst.version.isNotBlank()) append(" · v${inst.version}")
                                        },
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    item(key = "remote-sessions-hdr") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "远程会话 (${state.remoteSessions.size})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                            if (state.remoteIsLoadingSessions) {
                                AgydCompactSpinner(
                                    size = 11.dp,
                                    strokeWidth = 1.6.dp,
                                    color = MiuixTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    if (state.remoteSessions.isEmpty()) {
                        item(key = "remote-sessions-empty") {
                            if (state.remoteHasCredentials && (state.remoteIsLoadingSessions || state.remoteIsLoadingHosts)) {
                                AgydSidebarLoadingRow(
                                    text = if (state.remoteIsLoadingHosts) "正在连接远程主机…" else "正在加载远程会话…"
                                )
                            } else {
                                Text(
                                    text = "暂无远程会话，点击上方「新建远程任务」开始。",
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.44f))
                                        .padding(12.dp)
                                )
                            }
                        }
                    } else {
                        items(items = state.remoteSessions, key = { "rs-${it.cascadeId}" }) { session ->
                            val selected = session.cascadeId == state.remoteSelectedCascadeId
                            val isLoadingThisRemote = selected && state.remoteIsLoadingSteps
                            val waitingCount = if (selected && state.remotePendingApprovals.isNotEmpty()) {
                                state.remotePendingApprovals.size
                            } else {
                                session.waitingInteractions.size
                            }
                            val needsApproval = waitingCount > 0 ||
                                session.status.contains("WAITING", ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        when {
                                            needsApproval -> AgydColors.RiskCritical.copy(alpha = if (selected) 0.18f else 0.12f)
                                            selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
                                            else -> MiuixTheme.colorScheme.surface.copy(alpha = 0.48f)
                                        }
                                    )
                                    .border(
                                        width = if (needsApproval || selected) 1.dp else 0.75.dp,
                                        color = when {
                                            needsApproval -> AgydColors.RiskCritical.copy(alpha = 0.65f)
                                            selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.45f)
                                            else -> MiuixTheme.colorScheme.outline.copy(alpha = 0.30f)
                                        },
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable { onSelectRemoteSession(session.cascadeId) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.title,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected || needsApproval) FontWeight.SemiBold else FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append("${session.stepCount} 步")
                                            when {
                                                needsApproval -> append(" · 待审核确认")
                                                session.isRunning -> append(" · 运行中")
                                            }
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = if (needsApproval) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            needsApproval -> AgydColors.RiskCritical
                                            session.isRunning -> MiuixTheme.colorScheme.primary
                                            else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        },
                                        maxLines = 1
                                    )
                                }
                                if (needsApproval) {
                                    Text(
                                        text = if (waitingCount > 1) "待确认 $waitingCount" else "待确认",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AgydColors.RiskCritical,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(AgydColors.RiskCritical.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                } else if (isLoadingThisRemote) {
                                    AgydCompactSpinner(
                                        size = 12.dp,
                                        strokeWidth = 1.6.dp,
                                        color = MiuixTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "×",
                                    fontSize = 16.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { onDeleteRemoteSession(session.cascadeId) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MiuixTheme.colorScheme.primary)
                        .clickable(onClick = onNewSession),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.chat_drawer_new_session),
                        color = MiuixTheme.colorScheme.onPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.54f))
                        .border(
                            0.75.dp,
                            MiuixTheme.colorScheme.outline.copy(alpha = 0.42f),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(onClick = onOpenWorkDirManager),
                    contentAlignment = Alignment.Center
                ) {
                    ComposerFolderGlyph(color = MiuixTheme.colorScheme.onSurface)
                }
            }

            // Active / Archived segmented tabs
            io.github.comicfly.agyd.ui.glass.AgydSegmentedTabBar(
                labels = listOf(
                    "活跃 (${activeSessions.size})",
                    "归档 (${archivedSessions.size})"
                ),
                selectedIndex = if (showArchivedTab) 1 else 0,
                onSelect = { showArchivedTab = (it == 1) }
            )

            val sessionGroups = remember(displayedSessions, state.preferences.isRemotePcDaemon, state.preferences.workDir, state.preferences.remoteDaemonWorkDir, state.currentSessionId) {
                val activeWd = io.github.comicfly.agyd.state.SessionWorkDirResolver.resolveActiveWorkDir(
                    sessionId = state.currentSessionId,
                    sessions = displayedSessions,
                    preferences = state.preferences
                )
                groupSessionsByWorkDir(
                    sessions = displayedSessions,
                    activeWorkDir = activeWd,
                    isRemotePc = state.preferences.isRemotePcDaemon
                )
            }

            if (displayedSessions.isEmpty()) {
                val isBootstrappingLocal = !showArchivedTab &&
                    (state.isLoadingLocalSessions || state.connectionState == DaemonConnectionState.CONNECTING)
                if (isBootstrappingLocal) {
                    AgydSidebarLoadingRow(
                        text = if (state.connectionState == DaemonConnectionState.CONNECTED) {
                            "正在加载本地会话…"
                        } else {
                            "正在连接并加载本地会话…"
                        }
                    )
                } else {
                    io.github.comicfly.agyd.ui.glass.AgydEmptyStateCard(
                        message = if (showArchivedTab) "暂无已归档会话" else stringResource(R.string.chat_drawer_empty)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items = sessionGroups, key = { "grp-${it.groupKey}" }) { group ->
                        val isCollapsed = group.groupKey in state.preferences.collapsedWorkDirGroups
                        val isActiveGroup = io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(group.workDirPath) ==
                            io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(if (state.preferences.isRemotePcDaemon) state.preferences.remoteDaemonWorkDir else state.preferences.workDir)

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Collapsible workspace folder group header
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onToggleGroupCollapsed(group.groupKey) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                GroupChevronGlyph(
                                    expanded = !isCollapsed,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                                ComposerFolderGlyph(
                                    color = if (isActiveGroup) MiuixTheme.colorScheme.primary
                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                                Text(
                                    text = group.displayName,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isActiveGroup) MiuixTheme.colorScheme.onSurface
                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                io.github.comicfly.agyd.ui.glass.AgydCountBadge(
                                    text = "${group.sessions.size}"
                                )
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                                        .clickable { onNewSessionInWorkDir(group.workDirPath) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "+",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = !isCollapsed,
                                enter = expandVertically(animationSpec = tween(180)) + fadeIn(tween(150)),
                                exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(tween(120))
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    group.sessions.forEach { s ->
                                        val selected = s.sessionId == state.currentSessionId
                                        val localWaitingCount = state.pendingApprovals.count { ap ->
                                            ap.sessionId == s.sessionId || (ap.sessionId.isNullOrBlank() && selected)
                                        }
                                        val needsApproval = localWaitingCount > 0
                                        val itemShape = RoundedCornerShape(14.dp)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(itemShape)
                                                .background(
                                                    when {
                                                        needsApproval -> AgydColors.RiskCritical.copy(alpha = if (selected) 0.18f else 0.12f)
                                                        selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                        else -> MiuixTheme.colorScheme.surface.copy(alpha = 0.48f)
                                                    }
                                                )
                                                .border(
                                                    width = if (needsApproval || selected) 1.dp else 0.75.dp,
                                                    color = when {
                                                        needsApproval -> AgydColors.RiskCritical.copy(alpha = 0.65f)
                                                        selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.55f)
                                                        else -> MiuixTheme.colorScheme.outline.copy(alpha = 0.38f)
                                                    },
                                                    shape = itemShape
                                                )
                                                .clickable { onSelectSession(s.sessionId) }
                                                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            if (s.sessionId == state.loadingLocalSessionId) {
                                                AgydCompactSpinner(
                                                    size = 11.dp,
                                                    strokeWidth = 1.6.dp,
                                                    color = MiuixTheme.colorScheme.primary
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            when {
                                                                needsApproval -> AgydColors.RiskCritical
                                                                selected -> MiuixTheme.colorScheme.primary
                                                                else -> MiuixTheme.colorScheme.outline
                                                            }
                                                        )
                                                )
                                            }
                                            Text(
                                                text = s.title,
                                                fontSize = 13.5.sp,
                                                fontWeight = if (selected || needsApproval) FontWeight.SemiBold else FontWeight.Normal,
                                                color = when {
                                                    selected -> MiuixTheme.colorScheme.primary
                                                    else -> MiuixTheme.colorScheme.onSurface
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (needsApproval) {
                                                Text(
                                                    text = if (localWaitingCount > 1) "待确认 $localWaitingCount" else "待确认",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = AgydColors.RiskCritical,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(7.dp))
                                                        .background(AgydColors.RiskCritical.copy(alpha = 0.16f))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            var dotBounds by remember(s.sessionId) { mutableStateOf<Rect?>(null) }
                                            val isMenuTarget = menuSessionId == s.sessionId
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isMenuTarget) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                                                        else Color.Transparent
                                                    )
                                                    .onGloballyPositioned { coords ->
                                                        dotBounds = coords.boundsInRoot()
                                                    }
                                                    .clickable {
                                                        if (isMenuTarget) {
                                                            menuSessionId = null
                                                        } else {
                                                            menuAnchorRect = dotBounds
                                                            menuSessionId = s.sessionId
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                MoreHorizontalDotsGlyph(
                                                    color = if (isMenuTarget) MiuixTheme.colorScheme.onSurface
                                                    else MiuixTheme.colorScheme.onSurfaceVariantSummary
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

            // Official agy extensions dock: MCP Tools + Plugins & Skills
            val totalMcpTools = remember(state.mcpServers) {
                state.mcpServers.sumOf { it.tools.size }
            }
            val mcpSummary = when {
                state.mcpServers.isEmpty() -> "点击查看与同步"
                totalMcpTools > 0 -> "${state.mcpServers.size} 服务 · $totalMcpTools 工具"
                else -> "${state.mcpServers.size} 个服务"
            }
            val pluginsSummary = "${state.installedPlugins.size} 插件 · ${state.availableCommands.size} 命令"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.56f))
                        .border(
                            0.75.dp,
                            MiuixTheme.colorScheme.outline.copy(alpha = 0.42f),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onOpenExtensions(ExtensionsHubTab.MCP) }
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        McpNodesGlyph(color = MiuixTheme.colorScheme.primary)
                        Text(
                            text = "MCP 工具",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = mcpSummary,
                        fontSize = 10.5.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.56f))
                        .border(
                            0.75.dp,
                            MiuixTheme.colorScheme.outline.copy(alpha = 0.42f),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { onOpenExtensions(ExtensionsHubTab.PLUGINS) }
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PluginBlocksGlyph(color = MiuixTheme.colorScheme.primary)
                        Text(
                            text = "插件与技能",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = pluginsSummary,
                        fontSize = 10.5.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            }

            // Bottom sidebar dock: full-screen Token Consumption Heatmap entry (both Local & Remote)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.56f))
                    .border(
                        0.75.dp,
                        MiuixTheme.colorScheme.outline.copy(alpha = 0.42f),
                        RoundedCornerShape(14.dp)
                    )
                    .clickable(onClick = onOpenTokenHeatmap)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TokenHeatmapGridGlyph(color = MiuixTheme.colorScheme.primary)
                Text(
                    text = "Token 消耗热力图",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                val heatmapMatchesMode = (isRemoteMode && state.tokenHeatmapSource == io.github.comicfly.agyd.data.usage.TokenHeatmapSource.REMOTE) ||
                    (!isRemoteMode && state.tokenHeatmapSource == io.github.comicfly.agyd.data.usage.TokenHeatmapSource.LOCAL)
                state.tokenHeatmapSummary?.takeIf { heatmapMatchesMode && it.activeDays > 0 }?.let { hm ->
                    Text(
                        text = io.github.comicfly.agyd.data.usage.TokenHeatmapAggregator.formatTokenCount(hm.totalTokens),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1
                    )
                }
                DrawerChevronRightGlyph(
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f)
                )
            }
                }
            }
        }

        // Animated anchored context menu popover for the tapped session row
        val popoverSession = activeMenuSession ?: lastMenuSession
        if (popoverSession != null && menuAnchorRect != null) {
            val isArchived = popoverSession.sessionId in state.preferences.archivedSessionIds
            SessionActionPopover(
                visible = visible && activeMenuSession != null,
                anchorRect = menuAnchorRect!!,
                containerOrigin = overlayOrigin,
                containerSize = overlaySize,
                isArchived = isArchived,
                onRenameClick = {
                    val sid = popoverSession.sessionId
                    menuSessionId = null
                    renamingSessionId = sid
                },
                onToggleArchive = {
                    val sid = popoverSession.sessionId
                    menuSessionId = null
                    onToggleArchiveSession(sid, !isArchived)
                },
                onDelete = {
                    val sid = popoverSession.sessionId
                    menuSessionId = null
                    onDeleteSession(sid)
                },
                onDismiss = { menuSessionId = null }
            )
        }
    }

    if (renamingSession != null) {
        RenameSessionDialog(
            initialTitle = renamingSession.title,
            onConfirm = { newTitle ->
                onRenameSession(renamingSession.sessionId, newTitle)
                renamingSessionId = null
            },
            onDismiss = { renamingSessionId = null }
        )
    }
}

@Composable
private fun MoreHorizontalDotsGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(16.dp)) {
        val radius = 1.45.dp.toPx()
        val spacing = 4.6.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        drawCircle(color = color, radius = radius, center = Offset(cx - spacing, cy))
        drawCircle(color = color, radius = radius, center = Offset(cx, cy))
        drawCircle(color = color, radius = radius, center = Offset(cx + spacing, cy))
    }
}

@Composable
private fun SessionActionPopover(
    visible: Boolean,
    anchorRect: Rect,
    containerOrigin: Offset,
    containerSize: IntSize,
    isArchived: Boolean,
    onRenameClick: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val density = LocalDensity.current
    var confirmDelete by remember(visible, anchorRect) { mutableStateOf(false) }
    var measuredMenuSize by remember { mutableStateOf(IntSize.Zero) }

    val menuWidthDp = 178.dp
    val menuWidthPx = with(density) { menuWidthDp.roundToPx() }
    val gapPx = with(density) { 6.dp.roundToPx() }
    val edgePadPx = with(density) { 12.dp.roundToPx() }
    val fallbackHeightPx = with(density) { 156.dp.roundToPx() }
    val menuHeightPx = if (measuredMenuSize.height > 0) measuredMenuSize.height else fallbackHeightPx

    val relRight = (anchorRect.right - containerOrigin.x).roundToInt()
    val relBottom = (anchorRect.bottom - containerOrigin.y).roundToInt()
    val relTop = (anchorRect.top - containerOrigin.y).roundToInt()

    val maxX = (containerSize.width - menuWidthPx - edgePadPx).coerceAtLeast(edgePadPx)
    val xPx = (relRight - menuWidthPx).coerceIn(edgePadPx, maxX)

    val openUpward = containerSize.height > 0 &&
        (relBottom + gapPx + menuHeightPx > containerSize.height - edgePadPx * 2)
    val yPx = if (openUpward) {
        (relTop - gapPx - menuHeightPx).coerceAtLeast(edgePadPx)
    } else {
        relBottom + gapPx
    }

    val origin = if (openUpward) TransformOrigin(0.90f, 1f) else TransformOrigin(0.90f, 0f)
    val cardBg = if (isDark) Color(0xFF1D1F26).copy(alpha = 0.97f) else Color(0xFFFAFBFD).copy(alpha = 0.98f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)
    val dividerColor = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)

    Box(modifier = Modifier.fillMaxSize()) {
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
            enter = fadeIn(tween(140)) + scaleIn(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 540f),
                initialScale = 0.84f,
                transformOrigin = origin
            ),
            exit = fadeOut(tween(105)) + scaleOut(
                animationSpec = tween(115, easing = FastOutSlowInEasing),
                targetScale = 0.90f,
                transformOrigin = origin
            ),
            modifier = Modifier.offset { IntOffset(xPx, yPx) }
        ) {
            Column(
                modifier = Modifier
                    .width(menuWidthDp)
                    .onSizeChanged { measuredMenuSize = it }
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
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                SessionPopoverActionRow(
                    label = "重命名",
                    tint = MiuixTheme.colorScheme.onSurface,
                    icon = { tint -> RenamePencilGlyph(color = tint) },
                    onClick = onRenameClick
                )
                SessionPopoverActionRow(
                    label = if (isArchived) "取消归档" else "归档会话",
                    tint = MiuixTheme.colorScheme.onSurface,
                    icon = { tint -> ArchiveBoxGlyph(color = tint) },
                    onClick = onToggleArchive
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                        .height(0.5.dp)
                        .background(dividerColor)
                )

                if (!confirmDelete) {
                    SessionPopoverActionRow(
                        label = "删除会话",
                        tint = AgydColors.RiskCritical,
                        icon = { tint -> TrashCanGlyph(color = tint) },
                        onClick = { confirmDelete = true }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AgydColors.RiskCritical.copy(alpha = if (isDark) 0.14f else 0.08f))
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "确认永久删除？",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = AgydColors.RiskCritical
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                    .clickable { confirmDelete = false },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "取消",
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurface
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AgydColors.RiskCritical)
                                    .clickable(onClick = onDelete),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "删除",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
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
private fun SessionPopoverActionRow(
    label: String,
    tint: Color,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        icon(tint)
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RenamePencilGlyph(color: Color) {
    Canvas(modifier = Modifier.size(15.dp)) {
        val sw = 1.4.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.20f, h * 0.80f)
            lineTo(w * 0.28f, h * 0.56f)
            lineTo(w * 0.72f, h * 0.12f)
            lineTo(w * 0.88f, h * 0.28f)
            lineTo(w * 0.44f, h * 0.72f)
            close()
        }
        drawPath(path = path, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(w * 0.18f, h * 0.88f),
            end = Offset(w * 0.84f, h * 0.88f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun ArchiveBoxGlyph(color: Color) {
    Canvas(modifier = Modifier.size(15.dp)) {
        val sw = 1.4.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.22f),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = stroke
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.18f, h * 0.38f),
            size = Size(w * 0.64f, h * 0.46f),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = stroke
        )
        drawLine(
            color = color,
            start = Offset(w * 0.38f, h * 0.58f),
            end = Offset(w * 0.62f, h * 0.58f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun TrashCanGlyph(color: Color) {
    Canvas(modifier = Modifier.size(15.dp)) {
        val sw = 1.4.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawLine(
            color = color,
            start = Offset(w * 0.16f, h * 0.26f),
            end = Offset(w * 0.84f, h * 0.26f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.38f, h * 0.14f),
            end = Offset(w * 0.62f, h * 0.14f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        val body = Path().apply {
            moveTo(w * 0.24f, h * 0.26f)
            lineTo(w * 0.30f, h * 0.84f)
            lineTo(w * 0.70f, h * 0.84f)
            lineTo(w * 0.76f, h * 0.26f)
        }
        drawPath(path = body, color = color, style = stroke)
        drawLine(
            color = color,
            start = Offset(w * 0.42f, h * 0.44f),
            end = Offset(w * 0.42f, h * 0.68f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.58f, h * 0.44f),
            end = Offset(w * 0.58f, h * 0.68f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun RenameSessionDialog(
    initialTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var titleInput by remember(initialTitle) { mutableStateOf(initialTitle) }
    val trimmed = titleInput.trim()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AgydDialogCard(
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "重命名会话",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface
                )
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
                        fontSize = 16.sp,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                }
            }
            Text(
                text = "修改后的名称仅影响本机侧边栏与顶栏显示。",
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            AgydInputField(
                value = titleInput,
                onValueChange = { titleInput = it },
                placeholder = "输入会话名称",
                singleLine = true
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AgydSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                AgydPrimaryButton(
                    text = "保存",
                    enabled = trimmed.isNotEmpty(),
                    onClick = { onConfirm(trimmed) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun AgydSidebarLoadingRow(
    text: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.48f))
            .border(
                0.75.dp,
                MiuixTheme.colorScheme.outline.copy(alpha = 0.35f),
                RoundedCornerShape(14.dp)
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AgydCompactSpinner(
            size = 14.dp,
            strokeWidth = 1.9.dp,
            color = MiuixTheme.colorScheme.primary
        )
        Text(
            text = text,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}

@Composable
private fun TokenHeatmapGridGlyph(color: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val gap = 1.6.dp.toPx()
        val cell = (size.width - gap * 2f) / 3f
        val radius = 1.1.dp.toPx()
        val opacities = floatArrayOf(
            0.26f, 0.55f, 0.26f,
            0.55f, 1.00f, 0.78f,
            0.26f, 0.78f, 1.00f
        )
        for (row in 0..2) {
            for (col in 0..2) {
                val alpha = opacities[row * 3 + col]
                drawRoundRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(col * (cell + gap), row * (cell + gap)),
                    size = Size(cell, cell),
                    cornerRadius = CornerRadius(radius, radius)
                )
            }
        }
    }
}

@Composable
private fun DrawerChevronRightGlyph(color: Color) {
    Canvas(modifier = Modifier.size(14.dp)) {
        val stroke = 1.6.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.36f, size.height * 0.22f)
            lineTo(size.width * 0.68f, size.height * 0.50f)
            lineTo(size.width * 0.36f, size.height * 0.78f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
