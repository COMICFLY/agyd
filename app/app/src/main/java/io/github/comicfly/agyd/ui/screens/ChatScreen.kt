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
    val effectiveWorkDir = remember(
        state.preferences.isRemotePcDaemon,
        state.preferences.workDir,
        state.preferences.remoteDaemonWorkDir,
        state.currentSessionId,
        state.sessions
    ) {
        io.github.comicfly.agyd.state.SessionWorkDirResolver.resolveActiveWorkDir(
            sessionId = state.currentSessionId,
            sessions = state.sessions,
            preferences = state.preferences
        )
    }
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
                bottom = maxOf(navBarBottom + 192.dp, bottomOverlayHeightDp + 28.dp),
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
                            workDir = io.github.comicfly.agyd.state.SessionWorkDirResolver.resolveDisplayWorkDir(
                                effectiveWorkDir = effectiveWorkDir,
                                preferences = state.preferences
                            ),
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
                            isIntermediateCommentary = entry.isIntermediateCommentary,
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

        // Soft vertical scrim behind bottom composer so scrolled timeline cards fade cleanly
        // instead of visually clashing behind the translucent glass input capsule.
        val bottomScrimColor = MiuixTheme.colorScheme.background
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(maxOf(navBarBottom + 168.dp, bottomOverlayHeightDp + 24.dp))
                .background(
                    Brush.verticalGradient(
                        0.0f to bottomScrimColor.copy(alpha = 0f),
                        0.32f to bottomScrimColor.copy(alpha = 0.72f),
                        0.72f to bottomScrimColor.copy(alpha = 0.94f),
                        1.0f to bottomScrimColor
                    )
                )
        )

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
            LaunchedEffect(isMentionTriggerActive, effectiveWorkDir) {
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
                        val resolved = io.github.comicfly.agyd.state.SessionWorkDirResolver.resolveRemoteHostWorkDir(
                            rawWorkspaceUri = selectedRemoteSession?.workspaceUri,
                            instanceName = selectedRemoteInstance?.name
                        )
                        resolved.replace('\\', '/').trimEnd('/').substringAfterLast('/').ifBlank { resolved }
                    } else {
                        io.github.comicfly.agyd.state.SessionWorkDirResolver.displayName(
                            rawPath = effectiveWorkDir,
                            isRemotePc = state.preferences.isRemotePcDaemon
                        )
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
                workDir = effectiveWorkDir,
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
            onSetDaemonEndpointMode = { ep -> onIntent(AgydIntent.SetDaemonEndpointMode(ep)) },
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
        val inspectorWorkDir = io.github.comicfly.agyd.state.SessionWorkDirResolver.resolveInspectorWorkDir(
            isOfficialRemote = isRemote,
            remoteWorkspaceUri = selectedRemoteSession?.workspaceUri,
            remoteInstanceName = selectedRemoteInstance?.name,
            effectiveWorkDir = effectiveWorkDir,
            preferences = state.preferences
        )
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
        val filteredSavedWorkDirs = remember(state.preferences.savedWorkDirs, state.preferences.isRemotePcDaemon, effectiveWorkDir) {
            val base = if (state.preferences.isRemotePcDaemon) {
                state.preferences.savedWorkDirs.filter { io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(it) }
            } else {
                state.preferences.savedWorkDirs.filterNot { io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(it) }
            }
            if (effectiveWorkDir.isNotBlank() && base.none { io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(it) == io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(effectiveWorkDir) }) {
                listOf(effectiveWorkDir) + base
            } else base
        }
        WorkDirManagerDialog(
            currentWorkDir = effectiveWorkDir,
            savedWorkDirs = filteredSavedWorkDirs,
            isRemotePc = state.preferences.isRemotePcDaemon,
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

