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
fun ChatScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    var showWorkDirDialog by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }
    var showApprovalModeDialog by remember { mutableStateOf(false) }
    var showFullSuWarningDialog by remember { mutableStateOf(false) }
    var showContextDetailDialog by remember { mutableStateOf(false) }
    var showAccountUsageDialog by remember { mutableStateOf(false) }
    var showWorkspaceInspector by remember { mutableStateOf(false) }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isRemote = state.controlMode == ControlMode.REMOTE
    val activeTimeline = if (isRemote) state.remoteTimeline else state.timeline
    val activeSessionKey = if (isRemote) state.remoteSelectedCascadeId else state.currentSessionId
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var expandedUserActionItemId by remember(activeSessionKey, isRemote) { mutableStateOf<String?>(null) }
    var editingUserMessage by remember(activeSessionKey, isRemote) {
        mutableStateOf<Triple<String, String, Boolean>?>(null)
    }
    val latestUserMessageId = remember(activeTimeline) {
        activeTimeline.lastOrNull { it is ChatTimelineItem.UserParagraph }?.id
    }
    val selectedRemoteInstance = remember(state.remoteInstances, state.remoteSelectedInstanceUuid) {
        state.remoteInstances.firstOrNull { it.uuid == state.remoteSelectedInstanceUuid }
    }
    val selectedRemoteSession = remember(state.remoteSessions, state.remoteSelectedCascadeId) {
        state.remoteSessions.firstOrNull { it.cascadeId == state.remoteSelectedCascadeId }
    }
    val turnCount = remember(activeTimeline) {
        activeTimeline.count { it is ChatTimelineItem.UserParagraph }
    }
    val hasInspectorActivity = remember(
        activeTimeline,
        isRemote,
        state.workspaceArtifacts,
        state.remoteWorkspaceArtifacts
    ) {
        val activeArtifacts = if (isRemote) state.remoteWorkspaceArtifacts else state.workspaceArtifacts
        activeTimeline.any { it is ChatTimelineItem.ToolCard } || activeArtifacts.isNotEmpty()
    }
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onIntent(AgydIntent.AttachFiles(uris))
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onIntent(AgydIntent.AddWorkDirFromTreeUri(uri, selectImmediately = true))
            showWorkDirDialog = false
        }
    }

    val isCurrentSessionTurnActive = if (isRemote) {
        state.remoteIsSending || selectedRemoteSession?.isRunning == true
    } else {
        state.activeTurn.isActive &&
            (state.activeTurn.sessionId == null || state.activeTurn.sessionId == state.currentSessionId)
    }
    val displayEntries = remember(
        activeTimeline,
        isRemote,
        state.sessionUsage,
        state.turnUsage,
        state.remoteSessionUsage,
        state.remoteTurnUsage,
        isCurrentSessionTurnActive
    ) {
        buildDisplayTimelineEntries(
            timeline = activeTimeline,
            sessionUsage = if (isRemote) state.remoteSessionUsage else state.sessionUsage,
            latestTurnUsage = if (isRemote) state.remoteTurnUsage else state.turnUsage,
            isTurnActive = isCurrentSessionTurnActive
        )
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var bottomOverlayHeightPx by remember { mutableIntStateOf(0) }
    val bottomOverlayHeightDp = with(density) { bottomOverlayHeightPx.toDp() }
    val activeApprovals = if (isRemote) state.remotePendingApprovals else state.pendingApprovals
    val activeRemoteBgTasks = if (isRemote) state.remoteBackgroundTasks else emptyList()
    val isRemoteWaiting = isRemote &&
        selectedRemoteSession?.status?.contains("WAITING", ignoreCase = true) == true
    val showActivityFooter = isCurrentSessionTurnActive ||
        activeApprovals.isNotEmpty() ||
        isRemoteWaiting ||
        activeRemoteBgTasks.isNotEmpty()
    val activeApprovalId = activeApprovals.firstOrNull()?.approvalId
    var shouldSnapToBottom by remember(activeSessionKey, isRemote) { mutableStateOf(true) }
    var lastTurnCount by remember(activeSessionKey, isRemote) { mutableIntStateOf(0) }
    var lastActiveApprovalId by remember(activeSessionKey, isRemote) { mutableStateOf<String?>(null) }
    var pendingPrependAnchorKey by remember(activeSessionKey, isRemote) { mutableStateOf<String?>(null) }
    var pendingPrependAnchorOffset by remember(activeSessionKey, isRemote) { mutableIntStateOf(0) }
    var pendingPrependPrevSize by remember(activeSessionKey, isRemote) { mutableIntStateOf(0) }
    val hasOlderRemoteHeader = isRemote && state.remoteWindowStartIndex > 0 && activeTimeline.isNotEmpty()
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    val lastEntryTextLen = remember(displayEntries) {
        when (val last = displayEntries.lastOrNull()) {
            is DisplayTimelineEntry.Single -> when (val item = last.item) {
                is ChatTimelineItem.AssistantParagraph -> item.text.length
                is ChatTimelineItem.ThinkingBlock -> item.text.length
                is ChatTimelineItem.UserParagraph -> item.text.length
                else -> 0
            }
            is DisplayTimelineEntry.ProcessGroup -> last.items.size
            is DisplayTimelineEntry.SystemNoticeGroup -> last.items.size
            is DisplayTimelineEntry.InteractiveQuestionForm -> last.questions.size
            is DisplayTimelineEntry.TurnFileChangesSummary -> last.files.size
            is DisplayTimelineEntry.TurnUsageFooter -> last.turnNumber
            null -> 0
        }
    }

    LaunchedEffect(isUserDragging) {
        if (isUserDragging) {
            shouldSnapToBottom = false
        }
    }

    // Preserve scroll anchor cleanly when older remote messages are prepended (official PreservePrependAnchor pattern)
    LaunchedEffect(displayEntries.size, state.remoteIsLoadingOlderSteps, hasOlderRemoteHeader) {
        val anchorKey = pendingPrependAnchorKey ?: return@LaunchedEffect
        if (state.remoteIsLoadingOlderSteps) return@LaunchedEffect
        if (displayEntries.size > pendingPrependPrevSize) {
            val anchorIdx = displayEntries.indexOfFirst { it.key == anchorKey }
            if (anchorIdx >= 0) {
                val headerOffset = if (hasOlderRemoteHeader) 1 else 0
                listState.scrollToItem(
                    index = anchorIdx + headerOffset,
                    scrollOffset = pendingPrependAnchorOffset
                )
            }
        }
        lastTurnCount = turnCount
        pendingPrependAnchorKey = null
    }

    LaunchedEffect(
        state.currentSessionId,
        displayEntries.size,
        lastEntryTextLen,
        turnCount,
        activeApprovalId,
        showActivityFooter,
        bottomOverlayHeightPx
    ) {
        if (displayEntries.isEmpty() && !showActivityFooter) return@LaunchedEffect
        if (pendingPrependAnchorKey != null || state.remoteIsLoadingOlderSteps) {
            lastTurnCount = turnCount
            return@LaunchedEffect
        }
        val sentNewMessage = turnCount > lastTurnCount
        lastTurnCount = turnCount
        val newApprovalAppeared = activeApprovalId != null && activeApprovalId != lastActiveApprovalId
        lastActiveApprovalId = activeApprovalId
        if (sentNewMessage || newApprovalAppeared) {
            shouldSnapToBottom = true
        }
        if (shouldSnapToBottom) {
            val headerOffset = if (hasOlderRemoteHeader) 1 else 0
            val targetIndex = headerOffset + if (showActivityFooter) displayEntries.size else displayEntries.lastIndex.coerceAtLeast(0)
            listState.scrollToItem(
                index = targetIndex,
                scrollOffset = 100_000
            )
        }
    }

    AgydBackdropHost(
        policy = glassPolicy,
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.background)
    ) { backdropModifier ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(backdropModifier),
            contentPadding = PaddingValues(
                top = statusBarTop + 124.dp,
                bottom = maxOf(navBarBottom + 180.dp, bottomOverlayHeightDp + 16.dp),
                start = 16.dp,
                end = 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (hasOlderRemoteHeader) {
                item(key = "remote-older-pages-header") {
                    LoadEarlierRemoteBanner(
                        remainingOlderSteps = state.remoteWindowStartIndex,
                        isLoading = state.remoteIsLoadingOlderSteps,
                        errorMessage = state.remoteOlderLoadError,
                        onLoadOlder = {
                            shouldSnapToBottom = false
                            val firstDisplayIdx = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
                            pendingPrependAnchorKey = displayEntries.getOrNull(firstDisplayIdx)?.key
                                ?: displayEntries.firstOrNull()?.key
                            pendingPrependAnchorOffset = listState.firstVisibleItemScrollOffset
                            pendingPrependPrevSize = displayEntries.size
                            onIntent(AgydIntent.LoadOlderRemoteMessages)
                        }
                    )
                }
            }

            if (activeTimeline.isEmpty()) {
                item(key = "empty-placeholder") {
                    if (isRemote) {
                        val isLoadingRemoteView = state.remoteHasCredentials && (
                            state.remoteIsLoadingSteps ||
                                (state.remoteSelectedCascadeId != null && state.remoteIsLoadingSessions) ||
                                (state.remoteInstances.isEmpty() && state.remoteIsLoadingHosts) ||
                                (state.remoteSessions.isEmpty() && state.remoteIsLoadingSessions && selectedRemoteInstance != null)
                            )
                        if (isLoadingRemoteView) {
                            val loadingTitle = when {
                                state.remoteIsLoadingSteps -> "正在加载远程对话…"
                                state.remoteIsLoadingSessions -> "正在加载远程会话…"
                                else -> "正在发现远程主机…"
                            }
                            val loadingSubtitle = when {
                                state.remoteIsLoadingSteps -> selectedRemoteSession?.title?.takeIf { it.isNotBlank() }
                                    ?: selectedRemoteInstance?.name?.let { "正在从 $it 同步消息记录" }
                                    ?: "正在同步消息记录"
                                state.remoteIsLoadingSessions -> selectedRemoteInstance?.name?.let { "正在同步 $it 上的会话列表" }
                                    ?: "正在同步远程会话列表"
                                else -> "正在连接并获取在线主机列表"
                            }
                            AgydLoadingStateCard(
                                title = loadingTitle,
                                subtitle = loadingSubtitle
                            )
                        } else {
                            RemoteEmptyStateCard(
                                hasCredentials = state.remoteHasCredentials,
                                isLoading = state.remoteIsLoading,
                                error = state.remoteError,
                                selectedInstance = selectedRemoteInstance,
                                instanceCount = state.remoteInstances.size,
                                onLoginClick = { onIntent(AgydIntent.SetShowRemoteLoginDialog(true)) },
                                onRefreshClick = { onIntent(AgydIntent.RefreshRemoteInstances) },
                                onOpenDrawer = { onIntent(AgydIntent.SetDrawerOpen(true)) }
                            )
                        }
                    } else if (state.loadingLocalSessionId != null && state.loadingLocalSessionId == state.currentSessionId) {
                        val loadingTitle = state.currentSessionId?.let { sid ->
                            state.preferences.customSessionTitles[sid]?.takeIf { it.isNotBlank() }
                                ?: state.sessions.firstOrNull { it.sessionId == sid }?.title?.takeIf { it.isNotBlank() }
                        }
                        AgydLoadingStateCard(
                            title = "正在加载会话记录…",
                            subtitle = loadingTitle ?: "正在读取历史对话内容"
                        )
                    } else {
                        EmptySessionWelcomeView(
                            connectionState = state.connectionState,
                            agyVersion = state.agyVersion,
                            workDir = state.preferences.workDir,
                            onSelectPrompt = { prompt -> onIntent(AgydIntent.UpdateInputDraft(prompt)) },
                            onReconnect = { onIntent(AgydIntent.StartAndConnectDaemon) },
                            onManageWorkDir = { showWorkDirDialog = true }
                        )
                    }
                }
            }

            items(items = displayEntries, key = { it.key }) { entry ->
                when (entry) {
                    is DisplayTimelineEntry.Single -> when (val item = entry.item) {
                        is ChatTimelineItem.UserParagraph -> {
                            val isLatestUser = item.id == latestUserMessageId
                            UserMessageRow(
                                text = item.text,
                                deliveryState = item.deliveryState,
                                deliveryError = item.deliveryError,
                                actionsExpanded = expandedUserActionItemId == item.id,
                                isLatestUserMessage = isLatestUser,
                                onToggleActions = {
                                    expandedUserActionItemId =
                                        if (expandedUserActionItemId == item.id) null else item.id
                                },
                                onCopy = {
                                    val cm = appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("agyd_message", item.text))
                                },
                                onEdit = {
                                    expandedUserActionItemId = null
                                    editingUserMessage = Triple(item.id, item.text, isLatestUser)
                                },
                                onRecall = {
                                    expandedUserActionItemId = null
                                    onIntent(
                                        AgydIntent.RecallUserMessage(
                                            itemId = item.id,
                                            text = item.text,
                                            isLatestUserMessage = isLatestUser
                                        )
                                    )
                                },
                                onRetryFailed = {
                                    expandedUserActionItemId = null
                                    onIntent(AgydIntent.RetryFailedUserMessage(item.id))
                                },
                                onEditFailed = {
                                    expandedUserActionItemId = null
                                    onIntent(AgydIntent.EditFailedUserMessage(item.id))
                                },
                                onDismissFailed = {
                                    expandedUserActionItemId = null
                                    onIntent(AgydIntent.DismissFailedUserMessage(item.id))
                                }
                            )
                        }
                        is ChatTimelineItem.ThinkingBlock -> ThinkingBlockCard(
                            block = item,
                            onToggle = { onIntent(AgydIntent.ToggleThinkingBlock(item.id)) }
                        )
                        is ChatTimelineItem.AssistantParagraph -> AssistantParagraphRow(
                            text = item.text,
                            isStreaming = item.isStreaming,
                            onFileLinkClick = { path, name ->
                                onIntent(
                                    if (isRemote) AgydIntent.OpenRemoteArtifactPreview(path, name)
                                    else AgydIntent.OpenArtifactPreview(path, name)
                                )
                            }
                        )
                        is ChatTimelineItem.ToolCard -> ToolExecutionCard(
                            card = item,
                            onToggle = { onIntent(AgydIntent.ToggleToolCard(item.id)) },
                            onOpenImage = { onIntent(AgydIntent.OpenFullScreenImage(item)) },
                            onOpenFilePreview = { path, name ->
                                onIntent(
                                    if (isRemote) AgydIntent.OpenRemoteArtifactPreview(path, name, sourceCardId = item.id)
                                    else AgydIntent.OpenArtifactPreview(path, name, sourceCardId = item.id)
                                )
                            },
                            onOpenTaskLog = { logPath ->
                                onIntent(
                                    AgydIntent.OpenBackgroundTaskOutput(
                                        title = item.title.ifBlank { item.toolName },
                                        logPath = logPath,
                                        fallbackOutput = item.outputText,
                                        isRemote = isRemote,
                                        stepIndex = item.backgroundStepIndex
                                    )
                                )
                            },
                            onInspectSubagent = {
                                onIntent(
                                    AgydIntent.OpenSubagentOutput(
                                        conversationId = extractSubagentConversationId(item),
                                        callId = item.callId,
                                        title = extractSubagentDisplayTitle(item),
                                        prompt = extractSubagentField(item.inputText, "Prompt")
                                            ?: extractSubagentField(item.inputText, "prompt"),
                                        rawOutput = item.outputText
                                    )
                                )
                            }
                        )
                        is ChatTimelineItem.CompactionNotice -> CompactionNoticeCard(item)
                        is ChatTimelineItem.TodoChecklistCard -> {
                            val lastUserIdx = activeTimeline.indexOfLast { it is ChatTimelineItem.UserParagraph }
                            val itemIdx = activeTimeline.indexOfFirst { it.id == item.id }
                            val isActiveTodoTurn = isCurrentSessionTurnActive && itemIdx > lastUserIdx
                            TodoChecklistCardRow(card = item, isActiveTurn = isActiveTodoTurn)
                        }
                        is ChatTimelineItem.SystemNotice -> SystemNoticeRow(
                            id = item.id,
                            notices = listOf(item),
                            isError = item.isError
                        )
                    }
                    is DisplayTimelineEntry.SystemNoticeGroup -> SystemNoticeRow(
                        id = entry.id,
                        notices = entry.items,
                        isError = entry.isError
                    )
                    is DisplayTimelineEntry.ProcessGroup -> CollapsibleProcessGroupCard(
                        group = entry,
                        onToggleThinking = { onIntent(AgydIntent.ToggleThinkingBlock(it)) },
                        onToggleTool = { onIntent(AgydIntent.ToggleToolCard(it)) },
                        onOpenImage = { onIntent(AgydIntent.OpenFullScreenImage(it)) },
                        onOpenTaskLog = { card, logPath ->
                            onIntent(
                                AgydIntent.OpenBackgroundTaskOutput(
                                    title = card.title.ifBlank { card.toolName },
                                    logPath = logPath,
                                    fallbackOutput = card.outputText,
                                    isRemote = isRemote,
                                    stepIndex = card.backgroundStepIndex
                                )
                            )
                        },
                        onInspectSubagent = { card ->
                            onIntent(
                                AgydIntent.OpenSubagentOutput(
                                    conversationId = extractSubagentConversationId(card),
                                    callId = card.callId,
                                    title = extractSubagentDisplayTitle(card),
                                    prompt = extractSubagentField(card.inputText, "Prompt")
                                        ?: extractSubagentField(card.inputText, "prompt"),
                                    rawOutput = card.outputText
                                )
                            )
                        }
                    )
                    is DisplayTimelineEntry.InteractiveQuestionForm -> InteractiveQuestionFormCard(
                        form = entry,
                        onSubmitAnswer = { answer ->
                            onIntent(AgydIntent.SendCustomPrompt(answer))
                        }
                    )
                    is DisplayTimelineEntry.TurnFileChangesSummary -> TurnFileChangesSummaryCard(
                        summary = entry,
                        onOpenFilePreview = { path, name, sourceCardId ->
                            onIntent(
                                if (isRemote) AgydIntent.OpenRemoteArtifactPreview(path, name, sourceCardId = sourceCardId)
                                else AgydIntent.OpenArtifactPreview(path, name, sourceCardId = sourceCardId)
                            )
                        }
                    )
                    is DisplayTimelineEntry.TurnUsageFooter -> TurnUsageFooterRow(
                        turnNumber = entry.turnNumber,
                        usage = entry.usage
                    )
                }
            }

            if (showActivityFooter) {
                item(key = "live-turn-status-footer") {
                    val latestBgTask = activeRemoteBgTasks.lastOrNull()
                    val activeStartedAtMs = if (isRemote) {
                        state.remoteActiveTurnStartedAtMs ?: latestBgTask?.startedAtMs
                    } else {
                        state.activeTurnStartedAtMs ?: state.activeTurn.startedAtMs
                    }
                    val waitingApproval = activeApprovals.firstOrNull()
                    val latestRunningTool = activeTimeline.lastOrNull { item ->
                        item is ChatTimelineItem.ToolCard &&
                            item.stage.lowercase() !in setOf(
                                "completed", "done", "succeeded", "failed", "error", "denied", "cancelled"
                            )
                    } as? ChatTimelineItem.ToolCard
                    val latestActiveThinking = activeTimeline.lastOrNull { item ->
                        item is ChatTimelineItem.ThinkingBlock && item.isThinking
                    } as? ChatTimelineItem.ThinkingBlock
                    val isActivelyStreamingReply =
                        (activeTimeline.lastOrNull() as? ChatTimelineItem.AssistantParagraph)?.isStreaming == true
                    val effectiveToolTitle = if (latestRunningTool != null && !latestRunningTool.fileEditPath.isNullOrBlank()) {
                        val fn = latestRunningTool.fileEditPath.replace('\\', '/')
                            .substringAfterLast('/')
                            .ifBlank { latestRunningTool.title }
                        if (latestRunningTool.fileEditIsCreate) "新建 $fn" else "编辑 $fn"
                    } else if (!isRemote) {
                        latestRunningTool?.title?.ifBlank { latestRunningTool.toolName }
                            ?: state.activeToolTitle
                            ?: state.activeTurn.activeTool
                    } else {
                        latestRunningTool?.title?.ifBlank { latestRunningTool.toolName }
                    }
                    val bgTaskLabel = latestBgTask?.let { t ->
                        if (activeRemoteBgTasks.size > 1) {
                            "后台任务运行中 (${activeRemoteBgTasks.size}) · ${t.label.take(22)}"
                        } else {
                            "后台任务运行中 · ${t.label.take(26)}"
                        }
                    }
                    val effectivePhase = when {
                        waitingApproval != null || isRemoteWaiting -> ModelActivityPhase.WAITING
                        latestRunningTool != null -> ModelActivityPhase.TOOL_CALLING
                        latestActiveThinking != null || (!isRemote && state.modelPhase == ModelActivityPhase.THINKING) ->
                            ModelActivityPhase.THINKING
                        !isRemote && state.modelPhase == ModelActivityPhase.COMPACTING ->
                            ModelActivityPhase.COMPACTING
                        !isRemote && state.modelPhase == ModelActivityPhase.TOOL_CALLING && !effectiveToolTitle.isNullOrBlank() ->
                            ModelActivityPhase.TOOL_CALLING
                        isActivelyStreamingReply -> ModelActivityPhase.RESPONDING
                        else -> ModelActivityPhase.WAITING
                    }
                    val activeBgLogPath = latestBgTask?.logPath
                        ?: latestRunningTool?.let { extractTaskLogPath(it) }
                    val activeBgStepIndex = latestBgTask?.stepIndex ?: latestRunningTool?.backgroundStepIndex
                    val canInspectBgOutput = latestBgTask != null ||
                        activeBgLogPath != null ||
                        (isRemote && activeBgStepIndex != null)
                    val inspectBgFallback = buildString {
                        latestBgTask?.command?.takeIf { it.isNotBlank() }?.let { append("$ $it\n\n") }
                        val body = latestBgTask?.outputPreview?.takeIf { it.isNotBlank() }
                            ?: latestRunningTool?.outputText.orEmpty()
                        append(body)
                    }.trim()
                    InlineTurnStatusFooter(
                        phase = effectivePhase,
                        activeToolTitle = effectiveToolTitle,
                        waitingApprovalTitle = waitingApproval?.toolName,
                        backgroundTaskLabel = if (!isCurrentSessionTurnActive || latestRunningTool == null) bgTaskLabel else null,
                        isRemoteWaiting = isRemoteWaiting,
                        startedAtMs = activeStartedAtMs,
                        isRemoteMode = isRemote,
                        isRemoteSyncing = isRemote && state.remoteIsSyncing,
                        remoteLastSyncedAtMs = if (isRemote) state.remoteLastSyncedAtMs else null,
                        remoteSyncRetrying = isRemote && state.remoteConsecutiveSyncFailures >= 2,
                        onManualRefreshRemote = if (isRemote) {
                            { onIntent(AgydIntent.RefreshRemoteNow) }
                        } else null,
                        onInspectBackgroundOutput = if (canInspectBgOutput) {
                            {
                                onIntent(
                                    AgydIntent.OpenBackgroundTaskOutput(
                                        title = latestBgTask?.label ?: effectiveToolTitle ?: "后台任务输出",
                                        logPath = activeBgLogPath,
                                        fallbackOutput = inspectBgFallback,
                                        isRemote = isRemote,
                                        stepIndex = activeBgStepIndex
                                    )
                                )
                            }
                        } else null
                    )
                }
            }
        }

        // Floating Liquid Glass corner buttons + centered session title/status pill
        val effectiveConnectionState = if (isRemote) {
            when {
                selectedRemoteInstance?.isOnline == true -> DaemonConnectionState.CONNECTED
                state.remoteIsLoading -> DaemonConnectionState.CONNECTING
                else -> DaemonConnectionState.DISCONNECTED
            }
        } else {
            state.connectionState
        }
        val dotColor = when (effectiveConnectionState) {
            DaemonConnectionState.CONNECTED -> AgydColors.StatusConnected
            DaemonConnectionState.CONNECTING -> AgydColors.StatusConnecting
            DaemonConnectionState.DISCONNECTED -> AgydColors.StatusDisconnected
        }
        AgydFloatingGlassIconButton(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 14.dp),
            statusDotColor = dotColor,
            onClick = { onIntent(AgydIntent.SetDrawerOpen(true)) }
        ) {
            MenuIconGlyph(color = MiuixTheme.colorScheme.onSurface)
        }

        val currentSessionTitle = remember(
            isRemote,
            selectedRemoteSession,
            selectedRemoteInstance,
            state.currentSessionId,
            state.sessions,
            activeTimeline,
            state.preferences.customSessionTitles
        ) {
            if (isRemote) {
                selectedRemoteSession?.title?.takeIf { it.isNotBlank() }
                    ?: selectedRemoteInstance?.name?.let { "远程 · $it" }
                    ?: "远程控制"
            } else {
                val custom = state.currentSessionId?.let { sid ->
                    state.preferences.customSessionTitles[sid]?.trim()?.takeIf { it.isNotEmpty() }
                }
                val fromSummary = state.currentSessionId?.let { sid ->
                    state.sessions.firstOrNull { it.sessionId == sid }?.title?.trim()?.takeIf { it.isNotEmpty() }
                }
                val fromFirstUser = activeTimeline
                    .firstOrNull { it is ChatTimelineItem.UserParagraph }
                    ?.let { (it as ChatTimelineItem.UserParagraph).text.trim().replace("\n", " ").take(24) }
                    ?.takeIf { it.isNotBlank() }
                custom ?: fromSummary ?: fromFirstUser ?: "新会话"
            }
        }
        val topLoadingLabel = when {
            isRemote && state.remoteIsLoadingSteps -> "加载对话中…"
            isRemote && state.remoteIsLoadingSessions -> "加载会话中…"
            isRemote && state.remoteIsLoadingHosts -> "发现主机中…"
            isRemote && state.remoteConsecutiveSyncFailures >= 2 -> "同步重试中…"
            !isRemote && state.loadingLocalSessionId != null && state.loadingLocalSessionId == state.currentSessionId -> "加载会话中…"
            !isRemote && state.isLoadingLocalSessions && state.sessions.isEmpty() && state.connectionState == DaemonConnectionState.CONNECTED -> "加载会话列表…"
            else -> null
        }
        TopSessionGlassPill(
            title = currentSessionTitle,
            connectionState = effectiveConnectionState,
            isTurnActive = isCurrentSessionTurnActive,
            modelPhase = if (isRemote && isCurrentSessionTurnActive) ModelActivityPhase.RESPONDING else state.modelPhase,
            activeToolTitle = if (isRemote) selectedRemoteInstance?.name else (state.activeToolTitle ?: state.activeTurn.activeTool),
            pendingApprovalCount = if (isRemote) state.remotePendingApprovals.size else state.pendingApprovals.size,
            loadingLabel = topLoadingLabel,
            isSyncing = isRemote && state.remoteIsSyncing,
            isSyncRetrying = isRemote && state.remoteConsecutiveSyncFailures >= 2,
            onClick = { onIntent(AgydIntent.SetDrawerOpen(true)) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 72.dp, end = 72.dp, top = 12.dp)
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(end = 16.dp, top = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AgydFloatingGlassIconButton(
                onClick = { onIntent(AgydIntent.Navigate(AppDestination.SETTINGS)) }
            ) {
                SettingsIconGlyph(color = MiuixTheme.colorScheme.onSurface)
            }
            AgydFloatingGlassIconButton(
                statusDotColor = if (hasInspectorActivity) MiuixTheme.colorScheme.primary else null,
                onClick = {
                    onIntent(
                        if (isRemote) AgydIntent.RefreshRemoteWorkspaceArtifacts
                        else AgydIntent.RefreshWorkspaceArtifacts
                    )
                    showWorkspaceInspector = true
                }
            ) {
                WorkspacePanelGlyph(color = MiuixTheme.colorScheme.onSurface)
            }
        }

        // Bottom foreground controls: Floating Approval Bar + Outer Telemetry Strip + Liquid Glass Input Capsule
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { size ->
                    if (size.height != bottomOverlayHeightPx) {
                        bottomOverlayHeightPx = size.height
                    }
                }
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            state.bannerMessage?.let { msg ->
                AgydForegroundGlassCapsule(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    compact = true
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = msg,
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                .clickable { onIntent(AgydIntent.DismissBanner) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "×",
                                fontSize = 14.sp,
                                color = MiuixTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            activeApprovals.firstOrNull()?.let { approval ->
                FloatingApprovalGlassBar(
                    approval = approval,
                    onSelectOption = { option ->
                        val kind = option.kind?.lowercase().orEmpty()
                        val isApprove = approval.isQuestion || !(kind.contains("reject") || kind.contains("deny") || kind.contains("cancel"))
                        onIntent(
                            AgydIntent.ResolveApproval(
                                approvalId = approval.approvalId,
                                approve = isApprove,
                                selectedOptionId = option.optionId
                            )
                        )
                    },
                    onApprove = { onIntent(AgydIntent.ResolveApproval(approval.approvalId, true)) },
                    onReject = { onIntent(AgydIntent.ResolveApproval(approval.approvalId, false)) },
                    onSubmitCustomReply = { customText ->
                        val rejectOptId = approval.options.firstOrNull { opt ->
                            val k = opt.kind?.lowercase().orEmpty()
                            k.contains("reject") || k.contains("deny") || k.contains("cancel")
                        }?.optionId
                        onIntent(
                            AgydIntent.ResolveApproval(
                                approvalId = approval.approvalId,
                                approve = approval.isQuestion,
                                selectedOptionId = if (approval.isQuestion) null else rejectOptId,
                                reason = customText
                            )
                        )
                    }
                )
            }

            val activeContextWindow = if (isRemote) state.remoteContextWindow else state.contextWindow
            val activeTurnUsage = if (isRemote) state.remoteTurnUsage else state.turnUsage
            val activeSessionUsage = if (isRemote) state.remoteSessionUsage else state.sessionUsage
            val activeSessionConfig = if (isRemote) state.remoteSessionConfig else state.sessionConfig

            val fillRatio = activeContextWindow?.fillRatio?.toFloat()?.coerceIn(0f, 1f)
                ?: activeContextWindow?.let { cw ->
                    if (cw.usedTokens != null && cw.maxTokens != null && cw.maxTokens > 0L) {
                        (cw.usedTokens.toFloat() / cw.maxTokens.toFloat()).coerceIn(0f, 1f)
                    } else null
                }
            val totalTokensValue = activeSessionUsage?.reportedTotalTokens
                ?: activeTurnUsage?.reportedTotalTokens
            val cachedTokensValue = activeSessionUsage?.cacheReadTokens
                ?: activeTurnUsage?.cacheReadTokens
                ?: activeContextWindow?.cachedTokens
            val cacheHitRatio = activeSessionUsage?.cacheHitRatio
                ?: activeTurnUsage?.cacheHitRatio
            val totalTokenLabel = totalTokensValue?.let { formatTokenCount(it) } ?: "—"
            val cacheTokenLabel = when {
                cachedTokensValue != null && cacheHitRatio != null ->
                    "${formatTokenCount(cachedTokensValue)} (${(cacheHitRatio * 100.0).roundToInt()}%)"
                cachedTokensValue != null -> formatTokenCount(cachedTokensValue)
                else -> "—"
            }
            val displayTurnCount = activeSessionUsage?.turnCount?.toInt() ?: turnCount
            val displayStepCount = if (isRemote) {
                activeSessionUsage?.stepCount
                    ?: selectedRemoteSession?.stepCount?.takeIf { it > 0 }?.toLong()
            } else if (state.activeTurn.isActive) {
                state.activeTurn.stepCount ?: activeSessionUsage?.stepCount ?: activeTurnUsage?.stepCount
            } else {
                activeSessionUsage?.stepCount ?: activeTurnUsage?.stepCount
            }
            val stepCountLabel = displayStepCount?.let { "$it 步" } ?: "— 步"

            val composerTrigger = remember(state.inputDraft) {
                detectComposerTrigger(state.inputDraft)
            }
            val isMentionTriggerActive = composerTrigger is ComposerTrigger.Mention
            LaunchedEffect(isMentionTriggerActive, state.preferences.workDir) {
                if (isMentionTriggerActive) {
                    onIntent(AgydIntent.RefreshMentionFiles)
                }
            }

            // Outer-top telemetry bar: Session cumulative total · Cache read & hit% · Turns · Steps (+ compact workDir pill)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AgydForegroundGlassCapsule(
                    shape = RoundedCornerShape(14.dp),
                    compact = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                showContextDetailDialog = true
                                onIntent(
                                    if (isRemote) AgydIntent.RefreshRemoteUsage else AgydIntent.RefreshSessionUsage
                                )
                            }
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "总计 $totalTokenLabel",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            text = "·",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f)
                        )
                        Text(
                            text = "缓存 $cacheTokenLabel",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1
                        )
                        Text(
                            text = "·",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f)
                        )
                        Text(
                            text = "$displayTurnCount 轮",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1
                        )
                        Text(
                            text = "·",
                            fontSize = 11.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.55f)
                        )
                        Text(
                            text = stepCountLabel,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1
                        )
                    }
                }

                AgydForegroundGlassCapsule(
                    shape = RoundedCornerShape(14.dp),
                    compact = true
                ) {
                    val workDirPillLabel = if (isRemote) {
                        val rawUri = selectedRemoteSession?.workspaceUri.orEmpty()
                        val decoded = runCatching {
                            java.net.URLDecoder.decode(rawUri, "UTF-8")
                        }.getOrDefault(rawUri)
                            .removePrefix("file:///")
                            .removePrefix("file://")
                            .replace('\\', '/')
                            .trimEnd('/')
                        decoded.substringAfterLast('/').ifBlank {
                            selectedRemoteInstance?.name ?: "远程工作区"
                        }
                    } else {
                        val isDefaultWorkDir = io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(state.preferences.workDir) ==
                            io.github.comicfly.agyd.data.prefs.DEFAULT_WORK_DIR
                        if (isDefaultWorkDir) {
                            "默认工作区"
                        } else {
                            state.preferences.workDir.trimEnd('/').substringAfterLast('/').ifBlank { state.preferences.workDir }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .widthIn(max = 128.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (isRemote) {
                                    onIntent(AgydIntent.SetDrawerOpen(true))
                                } else {
                                    showWorkDirDialog = true
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ComposerFolderGlyph(
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                        Text(
                            text = workDirPillLabel,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            ChatComposerSuggestionOverlay(
                trigger = composerTrigger,
                availableCommands = state.availableCommands,
                localSkills = state.localSkills,
                mentionEntries = state.mentionEntries,
                isLoadingMentions = state.isLoadingMentions,
                workDir = state.preferences.workDir,
                onSelectSlashCommand = { cmd ->
                    composerTrigger?.let { trig ->
                        onIntent(
                            AgydIntent.UpdateInputDraft(
                                applyComposerSuggestion(state.inputDraft, trig, cmd.name)
                            )
                        )
                    }
                },
                onSelectMention = { path ->
                    composerTrigger?.let { trig ->
                        onIntent(
                            AgydIntent.UpdateInputDraft(
                                applyComposerSuggestion(state.inputDraft, trig, path)
                            )
                        )
                    }
                },
                onRefreshMentions = { onIntent(AgydIntent.RefreshMentionFiles) }
            )

            val activePendingAttachments = if (isRemote) {
                state.remotePendingAttachments
            } else {
                state.pendingAttachments
            }
            val isStagingAnyAttachment = if (isRemote) {
                state.isStagingRemoteAttachment
            } else {
                state.isStagingAttachment
            }

            if (activePendingAttachments.isNotEmpty() || isStagingAnyAttachment) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isStagingAnyAttachment) {
                        item(key = "staging-indicator") {
                            AgydForegroundGlassCapsule(
                                shape = RoundedCornerShape(14.dp),
                                compact = true
                            ) {
                                Text(
                                    text = "⏳ 正在准备文件…",
                                    fontSize = 11.5.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    items(items = activePendingAttachments, key = { it.id }) { att ->
                        AgydForegroundGlassCapsule(
                            shape = RoundedCornerShape(14.dp),
                            compact = true
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "📎 ${att.displayName}",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 160.dp)
                                )
                                Text(
                                    text = formatFileSize(att.sizeBytes),
                                    fontSize = 10.5.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f))
                                        .clickable { onIntent(AgydIntent.RemoveAttachment(att.id)) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "×",
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val activeSessionKey = if (isRemote) state.remoteSelectedCascadeId else state.currentSessionId
            val activeQueuedPrompts = state.queuedPrompts.filter {
                it.mode == state.controlMode && (it.sessionId == null || it.sessionId == activeSessionKey)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                AnimatedVisibility(
                    visible = activeQueuedPrompts.isNotEmpty(),
                    enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(140)),
                    exit = shrinkVertically(animationSpec = tween(150)) + fadeOut(animationSpec = tween(120))
                ) {
                    val qDark = LocalAgydDarkTheme.current
                    val qSurface = if (qDark) Color(0xE0181D2B) else Color(0xF2EFF4FF)
                    val qBorder = MiuixTheme.colorScheme.primary.copy(alpha = if (qDark) 0.42f else 0.28f)
                    val qShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .clip(qShape)
                            .background(qSurface)
                            .border(0.75.dp, qBorder, qShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.primary)
                                )
                                Text(
                                    text = "已挂起待发送（${activeQueuedPrompts.size}）· 本轮结束后自动发送",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MiuixTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (activeQueuedPrompts.size > 1) {
                                Text(
                                    text = "全部撤回",
                                    fontSize = 11.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .clickable { onIntent(AgydIntent.ClearQueuedPrompts) }
                                )
                            }
                        }
                        activeQueuedPrompts.forEach { queued ->
                            val preview = buildString {
                                if (queued.attachments.isNotEmpty()) {
                                    append(queued.attachments.joinToString(" ") { "📎 ${it.displayName}" })
                                    if (queued.text.isNotBlank()) append(" · ")
                                }
                                append(queued.text)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        MiuixTheme.colorScheme.onSurface.copy(alpha = if (qDark) 0.06f else 0.045f)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = preview,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MiuixTheme.colorScheme.primary.copy(alpha = if (qDark) 0.24f else 0.14f))
                                            .clickable { onIntent(AgydIntent.SendQueuedPromptNow(queued.id)) }
                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "立即发送",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MiuixTheme.colorScheme.primary
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = if (qDark) 0.10f else 0.07f))
                                            .clickable { onIntent(AgydIntent.EditQueuedPrompt(queued.id)) }
                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "编辑",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MiuixTheme.colorScheme.onSurface
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(AgydColors.RiskCritical.copy(alpha = if (qDark) 0.18f else 0.11f))
                                            .clickable { onIntent(AgydIntent.RemoveQueuedPrompt(queued.id)) }
                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "撤回",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = AgydColors.RiskCritical
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                BottomGlassInputCapsule(
                    draft = state.inputDraft,
                    hasAttachments = activePendingAttachments.isNotEmpty(),
                    hasDockedQueue = activeQueuedPrompts.isNotEmpty(),
                    isTurnActive = isCurrentSessionTurnActive,
                    isRemote = isRemote,
                modelIdOrName = activeSessionConfig.currentModelValue
                    ?: activeSessionConfig.currentModelName
                    ?: "gemini",
                modelLabel = activeSessionConfig.currentModelName
                    ?: activeSessionConfig.currentModelValue
                    ?: if (isRemote) (selectedRemoteInstance?.name ?: "远程模型") else "默认模型",
                thoughtLevel = activeSessionConfig.currentThoughtLevel,
                riskPolicyMode = if (isRemote) state.remoteApprovalMode else state.preferences.riskPolicyMode,
                fillRatio = fillRatio,
                onDraftChange = { onIntent(AgydIntent.UpdateInputDraft(it)) },
                onAttachClick = {
                    filePicker.launch(arrayOf("*/*"))
                },
                onModelClick = {
                    showModelDialog = !showModelDialog
                    if (isRemote && state.remoteSessionConfig.availableModels.isEmpty()) {
                        onIntent(AgydIntent.RefreshRemoteUsage)
                    } else if (!isRemote && state.sessionConfig.availableModels.isEmpty()) {
                        onIntent(AgydIntent.RefreshLocalModels)
                    }
                },
                onApprovalModeClick = {
                    showModelDialog = false
                    showApprovalModeDialog = true
                },
                onContextClick = {
                    showContextDetailDialog = true
                    onIntent(
                        if (isRemote) AgydIntent.RefreshRemoteUsage else AgydIntent.RefreshSessionUsage
                    )
                },
                    onSend = { onIntent(AgydIntent.SendPrompt) },
                    onStop = { onIntent(AgydIntent.EmergencyStop) }
                )
            }
        }

        if (showApprovalModeDialog) {
            ApprovalModePickerDialog(
                currentMode = if (isRemote) state.remoteApprovalMode else state.preferences.riskPolicyMode,
                isRemote = isRemote,
                onSelectMode = { mode ->
                    showApprovalModeDialog = false
                    if (isRemote) {
                        onIntent(AgydIntent.SetRemoteApprovalMode(mode))
                    } else if (mode == RiskPolicyMode.FULL_SU && state.preferences.riskPolicyMode != RiskPolicyMode.FULL_SU) {
                        showFullSuWarningDialog = true
                    } else {
                        onIntent(AgydIntent.SetRiskPolicyMode(mode))
                    }
                },
                onDismiss = { showApprovalModeDialog = false }
            )
        }

        if (showFullSuWarningDialog) {
            FullSuWarningDialog(
                onConfirm = {
                    showFullSuWarningDialog = false
                    onIntent(AgydIntent.SetRiskPolicyMode(RiskPolicyMode.FULL_SU))
                },
                onDismiss = { showFullSuWarningDialog = false }
            )
        }

        BackHandler(enabled = showModelDialog) {
            showModelDialog = false
        }

        ModelSelectorPopover(
            visible = showModelDialog,
            config = if (isRemote) state.remoteSessionConfig else state.sessionConfig,
            hasActiveSession = if (isRemote) {
                !state.remoteSelectedInstanceUuid.isNullOrBlank()
            } else {
                !state.currentSessionId.isNullOrBlank()
            },
            isLoadingModels = if (isRemote) {
                state.remoteAccountQuotaLoading && state.remoteSessionConfig.availableModels.isEmpty()
            } else {
                !state.backgroundModelProbeSessionId.isNullOrBlank() && state.sessionConfig.availableModels.isEmpty()
            },
            onSelectModel = { modelValue ->
                if (isRemote) {
                    onIntent(AgydIntent.SelectRemoteModel(modelValue))
                } else {
                    onIntent(AgydIntent.SetSessionConfig("model", modelValue))
                }
                showModelDialog = false
            },
            onSelectThoughtLevel = { levelValue ->
                if (isRemote) {
                    onIntent(AgydIntent.SelectRemoteThoughtLevel(levelValue))
                } else {
                    onIntent(AgydIntent.SetSessionConfig("thought_level", levelValue))
                }
            },
            onOpenUsageDetail = {
                showModelDialog = false
                showAccountUsageDialog = true
                onIntent(
                    if (isRemote) AgydIntent.RefreshRemoteUsage else AgydIntent.RefreshAccountUsage
                )
            },
            onDismiss = { showModelDialog = false }
        )

        BackHandler(enabled = state.drawerOpen) {
            onIntent(AgydIntent.SetDrawerOpen(false))
        }

        SessionDrawerOverlay(
            visible = state.drawerOpen,
            state = state,
            onSetControlMode = { mode -> onIntent(AgydIntent.SetControlMode(mode)) },
            onRefreshRemote = { onIntent(AgydIntent.RefreshRemoteInstances) },
            onSelectRemoteInstance = { uuid -> onIntent(AgydIntent.SelectRemoteInstance(uuid)) },
            onSelectRemoteSession = { cid -> onIntent(AgydIntent.SelectRemoteSession(cid)) },
            onDeleteRemoteSession = { cid -> onIntent(AgydIntent.DeleteRemoteSession(cid)) },
            onSelectSession = { onIntent(AgydIntent.SelectSession(it)) },
            onNewSession = { onIntent(AgydIntent.NewSession) },
            onNewSessionInWorkDir = { dir -> onIntent(AgydIntent.NewSessionInWorkDir(dir)) },
            onToggleGroupCollapsed = { key -> onIntent(AgydIntent.ToggleWorkDirGroupCollapsed(key)) },
            onOpenWorkDirManager = {
                onIntent(AgydIntent.SetDrawerOpen(false))
                showWorkDirDialog = true
            },
            onOpenExtensions = { tab ->
                onIntent(AgydIntent.OpenExtensions(tab))
            },
            onOpenTokenHeatmap = {
                onIntent(AgydIntent.OpenTokenHeatmap)
            },
            onRenameSession = { sessionId, title ->
                onIntent(AgydIntent.RenameSession(sessionId, title))
            },
            onToggleArchiveSession = { sessionId, archived ->
                onIntent(AgydIntent.ToggleArchiveSession(sessionId, archived))
            },
            onDeleteSession = { sessionId ->
                onIntent(AgydIntent.DeleteSession(sessionId))
            },
            onDismiss = { onIntent(AgydIntent.SetDrawerOpen(false)) }
        )

        if (state.showRemoteLoginDialog) {
            GoogleCredentialLoginDialog(
                onCredentialsCaptured = { onIntent(AgydIntent.OnRemoteCredentialsCaptured) },
                onDismiss = { onIntent(AgydIntent.SetShowRemoteLoginDialog(false)) }
            )
        }
    }

    if (showContextDetailDialog) {
        ContextWindowDetailDialog(
            contextWindow = if (isRemote) state.remoteContextWindow else state.contextWindow,
            turnUsage = if (isRemote) state.remoteTurnUsage else state.turnUsage,
            sessionUsage = if (isRemote) state.remoteSessionUsage else state.sessionUsage,
            sessionConfig = if (isRemote) state.remoteSessionConfig else state.sessionConfig,
            turnCount = if (isRemote) {
                state.remoteSessionUsage?.turnCount?.toInt() ?: turnCount
            } else {
                turnCount
            },
            onDismiss = { showContextDetailDialog = false }
        )
    }

    if (showAccountUsageDialog) {
        AccountUsageDialog(
            quota = if (isRemote) state.remoteAccountQuota else state.accountQuota,
            isLoading = if (isRemote) state.remoteAccountQuotaLoading else state.accountQuotaLoading,
            error = if (isRemote) state.remoteAccountQuotaError else state.accountQuotaError,
            onRefresh = {
                onIntent(
                    if (isRemote) AgydIntent.ForceRefreshRemoteUsage else AgydIntent.ForceRefreshAccountUsage
                )
            },
            onDismiss = { showAccountUsageDialog = false }
        )
    }

    if (showWorkspaceInspector) {
        val inspectorWorkDir = if (isRemote) {
            val rawUri = selectedRemoteSession?.workspaceUri.orEmpty()
            runCatching { java.net.URLDecoder.decode(rawUri, "UTF-8") }
                .getOrDefault(rawUri)
                .removePrefix("file:///")
                .removePrefix("file://")
                .ifBlank { selectedRemoteInstance?.name ?: "远程主机工作区" }
        } else {
            state.preferences.workDir
        }
        WorkspaceInspectorDialog(
            timeline = activeTimeline,
            artifacts = if (isRemote) state.remoteWorkspaceArtifacts else state.workspaceArtifacts,
            isLoadingArtifacts = if (isRemote) state.remoteIsLoadingArtifacts else state.isLoadingArtifacts,
            workDir = inspectorWorkDir,
            onRefreshArtifacts = {
                onIntent(
                    if (isRemote) AgydIntent.RefreshRemoteWorkspaceArtifacts
                    else AgydIntent.RefreshWorkspaceArtifacts
                )
            },
            onOpenArtifact = { item ->
                if (!item.isDirectory) {
                    onIntent(
                        if (isRemote) AgydIntent.OpenRemoteArtifactPreview(item.path, item.name)
                        else AgydIntent.OpenArtifactPreview(item.path, item.name)
                    )
                }
            },
            onInspectSubagent = { card ->
                onIntent(
                    AgydIntent.OpenSubagentOutput(
                        conversationId = extractSubagentConversationId(card),
                        callId = card.callId,
                        title = extractSubagentDisplayTitle(card),
                        prompt = extractSubagentField(card.inputText, "Prompt")
                            ?: extractSubagentField(card.inputText, "prompt"),
                        rawOutput = card.outputText
                    )
                )
            },
            onDismiss = { showWorkspaceInspector = false }
        )
    }

    val subagentTitle = state.inspectingSubagentTitle
    if (subagentTitle != null) {
        val subagentTimeline = state.inspectingSubagentId?.let { state.sessionTimelines[it] }.orEmpty()
        SubagentOutputDialog(
            title = subagentTitle,
            conversationId = state.inspectingSubagentId,
            prompt = state.inspectingSubagentPrompt,
            rawOutput = state.inspectingSubagentRawOutput,
            timeline = subagentTimeline,
            isLoading = state.isLoadingSubagentOutput,
            onRefresh = { onIntent(AgydIntent.RefreshSubagentOutput) },
            onDismiss = { onIntent(AgydIntent.CloseSubagentOutput) }
        )
    }

    val previewTitle = state.previewArtifactTitle
    val previewContent = state.previewArtifactContent
    val previewImageBytes = state.previewArtifactImageBytes
    val previewDiffLines = state.previewArtifactDiffLines
    if (previewTitle != null && (previewContent != null || previewImageBytes != null || previewDiffLines.isNotEmpty())) {
        val canRefreshPreview = !state.previewArtifactPath.isNullOrBlank() ||
            state.previewBackgroundStepIndex != null ||
            state.previewIsLiveActive
        EnhancedArtifactPreviewDialog(
            path = state.previewArtifactPath.orEmpty(),
            title = previewTitle,
            content = previewContent,
            imageBytes = previewImageBytes,
            diffLines = previewDiffLines,
            addedLines = state.previewArtifactAddedLines,
            removedLines = state.previewArtifactRemovedLines,
            isLiveActive = state.previewIsLiveActive,
            isLiveRefreshing = state.previewIsLiveRefreshing,
            lastUpdatedAtMs = state.previewLastUpdatedAtMs,
            onRefresh = if (canRefreshPreview) {
                { onIntent(AgydIntent.RefreshArtifactPreview) }
            } else null,
            onDismiss = { onIntent(AgydIntent.CloseArtifactPreview) }
        )
    }

    if (showWorkDirDialog) {
        WorkDirManagerDialog(
            currentWorkDir = state.preferences.workDir,
            savedWorkDirs = state.preferences.savedWorkDirs,
            tmpDir = state.preferences.tmpDir,
            browsingDirPath = state.browsingDirPath,
            browsingChildDirs = state.browsingChildDirs,
            isLoadingBrowserDirs = state.isLoadingBrowserDirs,
            onBrowseDirectory = { onIntent(AgydIntent.BrowseDirectory(it)) },
            onCreateSubdirectory = { parent, name ->
                onIntent(AgydIntent.CreateSubdirectoryAndBrowse(parent, name))
            },
            onLaunchSystemFolderPicker = { folderPicker.launch(null) },
            onSelectWorkDir = { onIntent(AgydIntent.SetWorkDir(it)) },
            onAddWorkDir = { path, select -> onIntent(AgydIntent.AddWorkDir(path, select)) },
            onRemoveWorkDir = { onIntent(AgydIntent.RemoveWorkDir(it)) },
            onDismiss = { showWorkDirDialog = false }
        )
    }

    state.fullScreenScreenshot?.let { shot ->
        FullScreenScreenshotDialog(
            card = shot,
            onDismiss = { onIntent(AgydIntent.OpenFullScreenImage(null)) }
        )
    }

    editingUserMessage?.let { (msgId, originalText, isLatestUser) ->
        EditUserMessageDialog(
            initialText = originalText,
            isLatestUserMessage = isLatestUser,
            onFillInputOnly = { edited ->
                editingUserMessage = null
                onIntent(AgydIntent.UpdateInputDraft(edited))
            },
            onConfirmResend = { edited ->
                editingUserMessage = null
                onIntent(
                    AgydIntent.EditAndResendUserMessage(
                        itemId = msgId,
                        originalText = originalText,
                        editedText = edited,
                        isLatestUserMessage = isLatestUser
                    )
                )
            },
            onDismiss = { editingUserMessage = null }
        )
    }
}

@Composable
private fun TopSessionGlassPill(
    title: String,
    connectionState: DaemonConnectionState,
    isTurnActive: Boolean,
    modelPhase: ModelActivityPhase,
    activeToolTitle: String?,
    pendingApprovalCount: Int,
    loadingLabel: String? = null,
    isSyncing: Boolean = false,
    isSyncRetrying: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isBusy = isTurnActive || modelPhase != ModelActivityPhase.IDLE
    val isLoadingStage = !loadingLabel.isNullOrBlank() && !isBusy && pendingApprovalCount == 0
    val shouldPulse = pendingApprovalCount > 0 ||
        connectionState == DaemonConnectionState.CONNECTING ||
        isBusy ||
        isLoadingStage ||
        isSyncing
    val pulseTransition = rememberInfiniteTransition(label = "top_session_status_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "top_session_dot_alpha"
    )

    val statusColor = when {
        pendingApprovalCount > 0 -> AgydColors.RiskCritical
        connectionState == DaemonConnectionState.DISCONNECTED -> AgydColors.StatusDisconnected
        connectionState == DaemonConnectionState.CONNECTING -> AgydColors.StatusConnecting
        isSyncRetrying -> AgydColors.StatusConnecting
        modelPhase == ModelActivityPhase.COMPACTING -> AgydColors.StatusConnecting
        isBusy -> MiuixTheme.colorScheme.primary
        isLoadingStage -> MiuixTheme.colorScheme.primary
        else -> AgydColors.StatusConnected
    }

    val statusLabel = when {
        pendingApprovalCount > 0 -> "待确认 ($pendingApprovalCount)"
        connectionState == DaemonConnectionState.DISCONNECTED -> "未连接"
        connectionState == DaemonConnectionState.CONNECTING -> "连接中…"
        isSyncRetrying -> "同步重试中…"
        modelPhase == ModelActivityPhase.THINKING -> "正在思考…"
        modelPhase == ModelActivityPhase.TOOL_CALLING -> {
            val tool = activeToolTitle?.trim()?.takeIf { it.isNotEmpty() }
            if (tool != null) "执行 · $tool" else "调用工具中…"
        }
        modelPhase == ModelActivityPhase.COMPACTING -> "压缩上下文…"
        isBusy -> if (isSyncing) "实时同步中…" else "正在回复…"
        isLoadingStage -> loadingLabel
        isSyncing -> "同步中…"
        else -> "已连接 · 就绪"
    }

    val accentTint = when {
        pendingApprovalCount > 0 -> AgydColors.RiskCritical.copy(alpha = 0.14f)
        isSyncRetrying -> AgydColors.StatusConnecting.copy(alpha = 0.12f)
        isBusy -> MiuixTheme.colorScheme.primary.copy(alpha = 0.10f)
        isLoadingStage -> MiuixTheme.colorScheme.primary.copy(alpha = 0.08f)
        else -> Color.Unspecified
    }

    AgydForegroundGlassCapsule(
        modifier = modifier.widthIn(min = 128.dp, max = 236.dp),
        shape = RoundedCornerShape(22.dp),
        compact = true,
        accentTint = accentTint
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(min = 128.dp, max = 236.dp)
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isLoadingStage || isSyncing || isSyncRetrying || connectionState == DaemonConnectionState.CONNECTING) {
                    AgydCompactSpinner(
                        size = 10.dp,
                        strokeWidth = 1.5.dp,
                        color = statusColor
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(
                                if (shouldPulse) statusColor.copy(alpha = pulseAlpha)
                                else statusColor
                            )
                    )
                }
                Text(
                    text = statusLabel,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isBusy || isLoadingStage || isSyncRetrying || pendingApprovalCount > 0) statusColor else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun UserMessageRow(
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
private fun EditUserMessageDialog(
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
private fun AssistantParagraphRow(
    text: String,
    isStreaming: Boolean,
    onFileLinkClick: ((path: String, name: String) -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MiuixTheme.colorScheme.surface)
            .border(
                0.75.dp,
                MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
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

@Composable
private fun LoadEarlierRemoteBanner(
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
private fun ThinkingBlockCard(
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
private fun CompactionNoticeCard(item: ChatTimelineItem.CompactionNotice) {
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
private fun InlineTurnStatusFooter(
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

    data class Single(val item: ChatTimelineItem) : DisplayTimelineEntry {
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
    return result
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
private fun TodoChecklistCardRow(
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
private fun TurnFileChangesSummaryCard(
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
private fun TurnUsageFooterRow(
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
        val toolLabel = if (isSubagentToolCard(runningTool)) {
            extractSubagentDisplayTitle(runningTool)
        } else {
            runningTool.title.ifBlank { runningTool.toolName }
        }
        return "正在${fam.label} · ${toolLabel.take(24)} ($totalStepCount 步)"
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
                val detail = if (isSubagentToolCard(single)) {
                    extractSubagentDisplayTitle(single)
                } else {
                    single.title.ifBlank { single.toolName }
                }.take(26)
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
private fun CollapsibleProcessGroupCard(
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

    val cardShape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(
                when {
                    isRunning -> primary.copy(alpha = if (isDark) 0.09f else 0.06f)
                    expanded -> onSurface.copy(alpha = if (isDark) 0.045f else 0.03f)
                    else -> onSurface.copy(alpha = if (isDark) 0.035f else 0.025f)
                }
            )
            .border(
                width = 0.75.dp,
                color = if (isRunning) primary.copy(alpha = 0.30f) else outline.copy(alpha = if (isDark) 0.28f else 0.34f),
                shape = cardShape
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    userExpandOverride = !expanded
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        if (isRunning) accent.copy(alpha = dotAlpha)
                        else accent.copy(alpha = 0.75f)
                    )
            )
            Text(
                text = summaryText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isRunning) primary else onSurface.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            GroupChevronGlyph(
                expanded = expanded,
                color = if (isRunning) primary else muted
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
            else -> card.title.ifBlank { card.toolName }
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
private fun SystemNoticeRow(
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
private fun ToolExecutionCard(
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

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                        text = "查看 ›",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onOpenFilePreview(fullPath, fileName) }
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
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isRunning && hasDiffContent) {
                        Text(
                            text = "打开文件 ›",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.primary.copy(alpha = 0.88f),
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

private fun formatTokenCount(tokens: Long): String {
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
private fun ScreenshotWithOverlayCanvas(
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
private fun FloatingApprovalGlassBar(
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

private fun formatFileSize(bytes: Long): String = when {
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
private fun ApprovalModePickerDialog(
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
private fun FullSuWarningDialog(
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
private fun BottomGlassInputCapsule(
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
private fun ContextRingIndicator(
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

@Composable
private fun SessionDrawerOverlay(
    visible: Boolean,
    state: AgydUiState,
    onSetControlMode: (ControlMode) -> Unit,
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

            // Unified Local / Remote Control mode switcher at top of sidebar
            SidebarModeSwitcher(
                isRemoteActive = isRemoteMode,
                onSelectLocal = { onSetControlMode(ControlMode.LOCAL) },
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.44f))
                    .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    false to "活跃 (${activeSessions.size})",
                    true to "归档 (${archivedSessions.size})"
                ).forEach { (isArchivedTab, label) ->
                    val active = showArchivedTab == isArchivedTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (active) MiuixTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else Color.Transparent
                            )
                            .clickable { showArchivedTab = isArchivedTab }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) MiuixTheme.colorScheme.primary
                            else MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }
            }

            val sessionGroups = remember(displayedSessions, state.preferences.workDir) {
                groupSessionsByWorkDir(
                    sessions = displayedSessions,
                    activeWorkDir = state.preferences.workDir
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
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.48f))
                            .border(0.75.dp, MiuixTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = if (showArchivedTab) "暂无已归档会话" else stringResource(R.string.chat_drawer_empty),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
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
                            io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(state.preferences.workDir)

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
                                Text(
                                    text = "${group.sessions.size}",
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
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
private fun FullScreenScreenshotDialog(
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

private fun effortColorForLevel(level: String): Color = when (level.lowercase()) {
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
private fun ModelSelectorPopover(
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

private data class StarDustSpec(
    val xFrac: Float,
    val yFrac: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Int = 1,
    val sparkle: Boolean = false
)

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
private fun AccountUsageDialog(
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
private fun ContextWindowDetailDialog(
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

private fun isSubagentToolCard(card: ChatTimelineItem.ToolCard): Boolean {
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

private val SubagentUuidRegex = Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""")

private fun extractSubagentField(text: String, key: String): String? {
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

private fun extractSubagentConversationId(card: ChatTimelineItem.ToolCard): String? {
    val keys = listOf("conversationId", "conversation_id", "sessionId", "session_id")
    for (src in listOf(card.outputText, card.inputText)) {
        for (k in keys) {
            extractSubagentField(src, k)?.let { return it }
        }
    }
    return SubagentUuidRegex.find(card.outputText)?.value
        ?: SubagentUuidRegex.find(card.inputText)?.value
}

private fun extractSubagentDisplayTitle(card: ChatTimelineItem.ToolCard): String {
    return extractSubagentField(card.inputText, "Role")
        ?: extractSubagentField(card.inputText, "role")
        ?: card.title.takeIf { it.isNotBlank() && !it.equals("other", ignoreCase = true) }
        ?: "Subagent"
}

@Composable
private fun WorkspaceInspectorDialog(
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
                subagents.isNotEmpty() -> 1
                terminalTools.isNotEmpty() -> 2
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "工作台 · 产物与工具",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = MiuixTheme.colorScheme.onSurface
                            )
                            Text(
                                text = workDir,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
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
                                    .size(32.dp)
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

                    // 4-tab segmented selector (Files / Web Browser / Subagent / Terminal)
                    val tabs = listOf(
                        "文件 (${sortedArtifacts.size})",
                        "网页",
                        "Agent (${subagents.size})",
                        "终端 (${terminalTools.size})"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        tabs.forEachIndexed { idx, label ->
                            val active = selectedTab == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        if (active) MiuixTheme.colorScheme.primary
                                        else Color.Transparent
                                    )
                                    .clickable { selectedTab = idx }
                                    .padding(vertical = 7.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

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
                                    Text(
                                        text = "正在扫描工作区文件产物…",
                                        fontSize = 13.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.padding(vertical = 18.dp)
                                    )
                                } else if (sortedArtifacts.isEmpty()) {
                                    Text(
                                        text = "当前工作区暂无生成的文件产物。",
                                        fontSize = 13.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.padding(vertical = 18.dp)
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
private fun SubagentOutputDialog(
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

@Composable
private fun EmptySessionWelcomeView(
    connectionState: DaemonConnectionState,
    agyVersion: String?,
    workDir: String,
    onSelectPrompt: (String) -> Unit,
    onReconnect: () -> Unit,
    onManageWorkDir: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.42f else 0.52f)
    val surfaceBg = MiuixTheme.colorScheme.surface.copy(alpha = if (isDark) 0.88f else 0.94f)

    val statusDot = when (connectionState) {
        DaemonConnectionState.CONNECTED -> AgydColors.StatusConnected
        DaemonConnectionState.CONNECTING -> AgydColors.StatusConnecting
        DaemonConnectionState.DISCONNECTED -> AgydColors.StatusDisconnected
    }
    val statusText = when (connectionState) {
        DaemonConnectionState.CONNECTED -> buildString {
            append("已连接")
            agyVersion?.takeIf { it.isNotBlank() }?.let { append(" · agy v$it") }
        }
        DaemonConnectionState.CONNECTING -> "正在连接…"
        DaemonConnectionState.DISCONNECTED -> "未连接 · 点击重连"
    }

    val quickPrompts = remember {
        listOf(
            "查看设备状态" to "查看当前设备的系统版本、内核与运行状态",
            "分析当前屏幕" to "截取当前屏幕并简述界面上的主要内容",
            "查看工作目录" to "列出当前工作目录的文件结构并说明主要内容",
            "制定任务清单" to "根据我的目标拆解步骤，列出执行计划"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 28.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Brand identity + live daemon readiness badge
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AgydBrandMark(size = 42.dp)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "agyd",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = onSurface
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = connectionState == DaemonConnectionState.DISCONNECTED, onClick = onReconnect)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusDot)
                        )
                        Text(
                            text = statusText,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (connectionState == DaemonConnectionState.DISCONNECTED) {
                                AgydColors.RiskCritical
                            } else {
                                muted
                            }
                        )
                    }
                }
            }

            Text(
                text = "在手机本地运行 Antigravity，随时开始对话或操控设备。",
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = muted
            )
        }

        // 2x2 quiet starter prompt grid
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "快速开始",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = muted,
                modifier = Modifier.padding(start = 4.dp)
            )
            quickPrompts.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { (title, prompt) ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(surfaceBg)
                                .border(0.75.dp, outline, RoundedCornerShape(16.dp))
                                .clickable { onSelectPrompt(prompt) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = prompt,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Compact workspace & architecture footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.035f))
                .border(0.5.dp, outline.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "当前工作目录",
                    fontSize = 11.sp,
                    color = muted
                )
                Text(
                    text = workDir,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = onSurface.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "切换目录",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onManageWorkDir)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
internal fun AgydCompactSpinner(
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 14.dp,
    strokeWidth: androidx.compose.ui.unit.Dp = 1.8.dp,
    color: Color = MiuixTheme.colorScheme.primary
) {
    val transition = rememberInfiniteTransition(label = "agyd_compact_spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 860, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "agyd_spinner_angle"
    )
    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(
            (this.size.width - strokePx).coerceAtLeast(1f),
            (this.size.height - strokePx).coerceAtLeast(1f)
        )
        drawArc(
            color = color.copy(alpha = 0.20f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        drawArc(
            color = color,
            startAngle = angle - 90f,
            sweepAngle = 220f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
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
private fun AgydLoadingStateCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgydSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 22.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    AgydCompactSpinner(
                        size = 20.dp,
                        strokeWidth = 2.3.dp,
                        color = MiuixTheme.colorScheme.primary
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteEmptyStateCard(
    hasCredentials: Boolean,
    isLoading: Boolean,
    error: String?,
    selectedInstance: io.github.comicfly.agyd.data.remote.RemoteInstance?,
    instanceCount: Int,
    onLoginClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onOpenDrawer: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgydSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 22.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isLoading) {
                        AgydCompactSpinner(
                            size = 18.dp,
                            strokeWidth = 2.1.dp,
                            color = MiuixTheme.colorScheme.primary
                        )
                    } else {
                        RemoteGlobeGlyph(color = MiuixTheme.colorScheme.primary)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                !hasCredentials -> "Antigravity 远程控制"
                                selectedInstance != null -> "远程主机 · ${selectedInstance.name}"
                                isLoading -> "正在同步远程主机…"
                                else -> "Antigravity 远程控制"
                            },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MiuixTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when {
                                !hasCredentials -> "登录 Google 账号后，可远程控制电脑上的 Antigravity。"
                                selectedInstance != null -> {
                                    val statusLabel = if (selectedInstance.isOnline) "在线" else "离线"
                                    val ver = selectedInstance.version.takeIf { it.isNotBlank() }?.let { " · v$it" }.orEmpty()
                                    "$statusLabel$ver · 在下方发消息即可开始任务"
                                }
                                isLoading -> "正在连接远程主机…"
                                instanceCount == 0 -> "暂未发现远程主机，请确认电脑端 Antigravity 已登录同一账号并开启远程控制。"
                                else -> "请在侧栏选择远程主机。"
                            },
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }

                if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = AgydColors.StatusDisconnected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AgydColors.StatusDisconnected.copy(alpha = 0.10f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!hasCredentials) {
                        AgydPrimaryButton(
                            text = "登录 Google 获取凭据",
                            onClick = onLoginClick,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        AgydPrimaryButton(
                            text = if (isLoading) "同步中…" else "刷新远程主机",
                            onClick = onRefreshClick,
                            modifier = Modifier.weight(1f)
                        )
                        AgydSecondaryButton(
                            text = "主机与会话",
                            onClick = onOpenDrawer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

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
private fun InteractiveQuestionFormCard(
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
