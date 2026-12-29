package io.github.comicfly.agyd.state

import android.net.Uri
import io.github.comicfly.agyd.data.prefs.AppPreferencesRepository
import io.github.comicfly.agyd.data.prefs.DEFAULT_WORK_DIR
import io.github.comicfly.agyd.data.prefs.DaemonEndpointMode
import io.github.comicfly.agyd.data.prefs.DropTargetMode
import io.github.comicfly.agyd.data.prefs.RiskPolicyMode
import io.github.comicfly.agyd.data.prefs.UpdateChannel
import io.github.comicfly.agyd.data.prefs.UserPreferences
import io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath
import io.github.comicfly.agyd.data.protocol.AccountQuotaState
import io.github.comicfly.agyd.data.protocol.ActiveTurnStatus
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.protocol.DaemonEvent
import io.github.comicfly.agyd.data.protocol.InputOverlayEvent
import io.github.comicfly.agyd.data.protocol.SessionConfigState
import io.github.comicfly.agyd.data.protocol.SessionSummary
import io.github.comicfly.agyd.data.protocol.SessionUsage
import io.github.comicfly.agyd.data.protocol.SlashCommandInfo
import io.github.comicfly.agyd.data.protocol.TodoStepItem
import io.github.comicfly.agyd.data.protocol.TurnUsage
import io.github.comicfly.agyd.data.remote.AntigravityRemoteClient
import io.github.comicfly.agyd.data.remote.RemoteBackgroundTask
import io.github.comicfly.agyd.data.remote.RemoteInstance
import io.github.comicfly.agyd.data.remote.RemoteMessageStep
import io.github.comicfly.agyd.data.remote.RemoteSession
import io.github.comicfly.agyd.data.remote.RemoteStepRole
import io.github.comicfly.agyd.data.remote.RemoteStepsBatch
import io.github.comicfly.agyd.data.remote.RemoteTrajectoryFileDiff
import io.github.comicfly.agyd.data.runtime.AgyProbeResult
import io.github.comicfly.agyd.data.runtime.AgyUpdateInfo
import io.github.comicfly.agyd.data.runtime.AppUpdateInfo
import io.github.comicfly.agyd.data.runtime.ConfiguredMcpServerInfo
import io.github.comicfly.agyd.data.runtime.McpProbeResult
import io.github.comicfly.agyd.data.runtime.DaemonDeployResult
import io.github.comicfly.agyd.data.runtime.DaemonWsClient
import io.github.comicfly.agyd.data.runtime.DirectoryEntry
import io.github.comicfly.agyd.data.runtime.InstalledPluginInfo
import io.github.comicfly.agyd.data.runtime.LocalSkillInfo
import io.github.comicfly.agyd.data.runtime.RemoteHeatmapCacheEntry
import io.github.comicfly.agyd.data.runtime.RootCheckResult
import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import io.github.comicfly.agyd.data.runtime.StagedAttachment
import io.github.comicfly.agyd.data.runtime.WorkspaceArtifactItem
import io.github.comicfly.agyd.data.runtime.WorkspaceMentionEntry
import io.github.comicfly.agyd.data.stream.StreamChunkBatcher
import io.github.comicfly.agyd.data.usage.DailyTokenBucket
import io.github.comicfly.agyd.data.usage.TokenHeatmapAggregator
import io.github.comicfly.agyd.data.usage.TokenHeatmapRange
import io.github.comicfly.agyd.data.usage.TokenHeatmapSource
import io.github.comicfly.agyd.data.usage.TokenHeatmapSummary
import io.github.comicfly.agyd.ui.glass.GlassTierOverride
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference


object AgydReducer {

    private data class ResolvedLocalTarget(
        val sessionId: String?,
        val isCurrentView: Boolean,
        val didBindNewSession: Boolean = false
    )

    /**
     * Single source of truth for routing every local daemon event to its exact owning session.
     *
     * Invariants:
     * 1. An event carrying an explicit `sessionId` NEVER writes into a different open session's
     *    timeline, and NEVER hijacks an empty `NewSession` (`currentSessionId == null`) unless
     *    `awaitingNewSessionId == true` AND the incoming `sessionId` is genuinely brand-new.
     * 2. An event with `sessionId == null` routes to `activeTurn.sessionId` (if a turn is active)
     *    or `loadingLocalSessionId` (if replaying) rather than blindly dumping into whatever
     *    session the user just switched to.
     */
    private fun resolveLocalTarget(
        state: AgydUiState,
        eventSessionId: String?,
        allowBindNewSession: Boolean = false
    ): ResolvedLocalTarget {
        val explicitSid = eventSessionId?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitSid != null) {
            val isBackgroundHelper = (explicitSid == state.inspectingSubagentId ||
                explicitSid == state.backgroundModelProbeSessionId) &&
                explicitSid != state.currentSessionId
            if (isBackgroundHelper) {
                return ResolvedLocalTarget(sessionId = explicitSid, isCurrentView = false)
            }
            if (explicitSid == state.currentSessionId) {
                return ResolvedLocalTarget(sessionId = explicitSid, isCurrentView = true)
            }
            val hasExistingTimeline = !state.sessionTimelines[explicitSid].isNullOrEmpty()
            val hasPendingDraft = state.awaitingNewSessionId || state.timeline.isNotEmpty()
            if (allowBindNewSession &&
                state.currentSessionId == null &&
                hasPendingDraft &&
                !hasExistingTimeline
            ) {
                return ResolvedLocalTarget(
                    sessionId = explicitSid,
                    isCurrentView = true,
                    didBindNewSession = true
                )
            }
            return ResolvedLocalTarget(sessionId = explicitSid, isCurrentView = false)
        }

        // Event omitted sessionId: prefer the session actually running or loading, NOT an unrelated tab.
        val fallbackSid = when {
            state.activeTurn.isActive && !state.activeTurn.sessionId.isNullOrBlank() -> state.activeTurn.sessionId
            !state.loadingLocalSessionId.isNullOrBlank() -> state.loadingLocalSessionId
            state.currentSessionId == null && (state.awaitingNewSessionId || state.timeline.isNotEmpty()) -> null
            else -> state.currentSessionId
        }
        val isCurrent = if (fallbackSid == null) {
            state.currentSessionId == null &&
                (state.awaitingNewSessionId || state.timeline.isNotEmpty() || (state.sessions.isEmpty() && state.sessionTimelines.isEmpty()))
        } else {
            fallbackSid == state.currentSessionId
        }
        return ResolvedLocalTarget(sessionId = fallbackSid, isCurrentView = isCurrent)
    }

    fun reduceDaemonEvent(state: AgydUiState, event: DaemonEvent): AgydUiState = when (event) {
        is DaemonEvent.Connected -> state.copy(
            connectionState = DaemonConnectionState.CONNECTED,
            daemonVersion = event.hello.daemonVersion,
            agyVersion = event.hello.agyVersion ?: state.agyVersion,
            activeTurn = event.hello.activeTurn,
            modelPhase = if (event.hello.activeTurn.isActive) ModelActivityPhase.WAITING else ModelActivityPhase.IDLE,
            activeToolTitle = if (event.hello.activeTurn.isActive) event.hello.activeTurn.activeTool else null,
            pendingApprovals = event.hello.pendingApprovals,
            isLoadingLocalSessions = state.sessions.isEmpty(),
            bannerMessage = null
        )

        is DaemonEvent.Disconnected -> state.copy(
            connectionState = DaemonConnectionState.DISCONNECTED,
            activeTurn = ActiveTurnStatus(),
            modelPhase = ModelActivityPhase.IDLE,
            activeToolTitle = null,
            activeTurnStartedAtMs = null,
            backgroundModelProbeSessionId = null,
            isLoadingLocalSessions = false,
            loadingLocalSessionId = null,
            awaitingNewSessionId = false,
            bannerMessage = event.reason?.takeIf { it.isNotBlank() }?.let { "连接断开：$it" } ?: "守护连接已断开"
        )

        is DaemonEvent.TurnStatusUpdated -> {
            val eventSid = event.activeTurn.sessionId?.takeIf { it.isNotBlank() }
            val resolved = resolveLocalTarget(
                state = state,
                eventSessionId = eventSid,
                allowBindNewSession = true
            )
            val isCurrent = resolved.isCurrentView

            if (!isCurrent) {
                val bgSid = resolved.sessionId
                val bgTimeline = bgSid?.let { state.sessionTimelines[it] }
                val updatedBgTimelines = if (bgSid != null && bgTimeline != null && !event.activeTurn.isActive) {
                    state.sessionTimelines + (bgSid to finalizeActiveTimelineItems(bgTimeline, finalizeTools = true))
                } else {
                    state.sessionTimelines
                }
                state.copy(
                    activeTurn = event.activeTurn,
                    modelPhase = if (!event.activeTurn.isActive) ModelActivityPhase.IDLE else state.modelPhase,
                    activeToolTitle = if (!event.activeTurn.isActive) null else state.activeToolTitle,
                    sessionTimelines = updatedBgTimelines
                )
            } else {
                val finalizedTimeline = if (!event.activeTurn.isActive) {
                    finalizeActiveTimelineItems(state.timeline, finalizeTools = true)
                } else {
                    state.timeline
                }
                val nextSid = resolved.sessionId ?: state.currentSessionId
                val updatedSessions = if (!nextSid.isNullOrBlank()) {
                    upsertSessionSummary(
                        sessions = state.sessions,
                        sessionId = nextSid,
                        preferredTitle = null,
                        timeline = finalizedTimeline,
                        workDir = state.preferences.effectiveLocalWorkDir.takeIf { it.isNotBlank() }
                    )
                } else {
                    state.sessions
                }
                val updatedTimelines = if (!nextSid.isNullOrBlank()) {
                    state.sessionTimelines + (nextSid to finalizedTimeline)
                } else {
                    state.sessionTimelines
                }
                val nextPhase = when {
                    !event.activeTurn.isActive -> ModelActivityPhase.IDLE
                    !event.activeTurn.activeTool.isNullOrBlank() -> ModelActivityPhase.TOOL_CALLING
                    state.modelPhase != ModelActivityPhase.IDLE -> state.modelPhase
                    else -> ModelActivityPhase.WAITING
                }
                val now = System.currentTimeMillis()
                val wasActive = state.activeTurn.isActive
                val isNowActive = event.activeTurn.isActive
                val nextStartedAtMs = when {
                    isNowActive && !wasActive -> state.activeTurnStartedAtMs ?: now
                    isNowActive -> state.activeTurnStartedAtMs ?: now
                    else -> null
                }
                var nextLocalDurations = state.localTurnDurationsMs
                var updatedTurnUsage = state.turnUsage
                var updatedSessionUsage = state.sessionUsage
                if (wasActive && !isNowActive && state.activeTurnStartedAtMs != null) {
                    val elapsed = (now - state.activeTurnStartedAtMs).coerceAtLeast(100L)
                    val sidKey = nextSid ?: "_default"
                    val turnIdx = finalizedTimeline.count { it is ChatTimelineItem.UserParagraph }.coerceAtLeast(1)
                    val perSess = (nextLocalDurations[sidKey].orEmpty()) + (turnIdx to elapsed)
                    nextLocalDurations = nextLocalDurations + (sidKey to perSess)
                    updatedTurnUsage = (updatedTurnUsage ?: TurnUsage(turnIndex = turnIdx.toLong()))
                        .copy(durationMs = elapsed)
                    updatedSessionUsage = attachLocalDurations(updatedSessionUsage, perSess)
                }
                state.copy(
                    activeTurn = event.activeTurn,
                    activeTurnStartedAtMs = nextStartedAtMs,
                    localTurnDurationsMs = nextLocalDurations,
                    turnUsage = updatedTurnUsage,
                    sessionUsage = updatedSessionUsage,
                    modelPhase = nextPhase,
                    activeToolTitle = if (!event.activeTurn.isActive) null else event.activeTurn.activeTool ?: state.activeToolTitle,
                    currentSessionId = nextSid,
                    awaitingNewSessionId = if (resolved.didBindNewSession || !nextSid.isNullOrBlank()) false else state.awaitingNewSessionId,
                    sessions = updatedSessions,
                    sessionTimelines = updatedTimelines,
                    timeline = finalizedTimeline
                )
            }
        }

        is DaemonEvent.ApprovalRequested -> {
            val updated = (state.pendingApprovals.filterNot { it.approvalId == event.approval.approvalId } + event.approval)
            state.copy(pendingApprovals = updated)
        }

        is DaemonEvent.ApprovalResolved -> state.copy(
            pendingApprovals = state.pendingApprovals.filterNot { it.approvalId == event.approvalId }
        )

        is DaemonEvent.ToolProgress -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val updatedTimeline = (if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()).toMutableList()
            val existingIdx = updatedTimeline.indexOfFirst {
                it is ChatTimelineItem.ToolCard && it.callId == event.callId
            }
            if (existingIdx >= 0) {
                val old = updatedTimeline[existingIdx] as ChatTimelineItem.ToolCard
                updatedTimeline[existingIdx] = old.copy(stage = event.stage)
            } else {
                updatedTimeline.add(
                    ChatTimelineItem.ToolCard(
                        id = "tool-${event.callId}-${event.seq}",
                        callId = event.callId,
                        toolName = event.toolName,
                        stage = event.stage
                    )
                )
            }

            // Attach subsequent tap/swipe normalized overlay onto the most recent screen_capture thumbnail
            val overlay = event.overlay
            if (overlay != null && (overlay.action == "tap" || overlay.action == "long_press" || overlay.action == "swipe")) {
                val lastShotIdx = updatedTimeline.indexOfLast {
                    it is ChatTimelineItem.ToolCard && it.toolName == "screen_capture"
                }
                if (lastShotIdx >= 0) {
                    val shot = updatedTimeline[lastShotIdx] as ChatTimelineItem.ToolCard
                    updatedTimeline[lastShotIdx] = shot.copy(overlays = shot.overlays + overlay)
                }
            }
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to updatedTimeline)
            } else {
                state.sessionTimelines
            }
            state.copy(
                timeline = if (isCurrent) updatedTimeline else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.ToolOutput -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val updatedTimeline = (if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()).toMutableList()
            val idx = updatedTimeline.indexOfLast {
                it is ChatTimelineItem.ToolCard && it.callId == event.callId
            }
            val card = ChatTimelineItem.ToolCard(
                id = if (idx >= 0) updatedTimeline[idx].id else "tool-${event.callId}-${event.seq}",
                callId = event.callId,
                toolName = event.toolName,
                stage = "completed",
                outputText = event.content,
                imageBase64 = event.imageBase64,
                origWidth = event.origWidth,
                origHeight = event.origHeight,
                scaledWidth = event.scaledWidth,
                scaledHeight = event.scaledHeight
            )
            if (idx >= 0) updatedTimeline[idx] = card else updatedTimeline.add(card)
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to updatedTimeline)
            } else {
                state.sessionTimelines
            }
            state.copy(
                timeline = if (isCurrent) updatedTimeline else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.UsageUpdated -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val prevCtx = if (isCurrent) state.contextWindow else state.sessionContextWindows[targetSid]
            val incCtx = event.contextWindow
            val mergedCtx = when {
                incCtx == null -> prevCtx
                prevCtx == null -> incCtx
                else -> {
                    val nextUsedTokens = incCtx.usedTokens ?: prevCtx.usedTokens
                    val prevCachedSafe = prevCtx.cachedTokens?.takeIf { c ->
                        nextUsedTokens == null || c <= nextUsedTokens
                    }
                    incCtx.copy(
                        usedTokens = nextUsedTokens,
                        maxTokens = incCtx.maxTokens ?: prevCtx.maxTokens,
                        fillRatio = incCtx.fillRatio ?: prevCtx.fillRatio,
                        cachedTokens = incCtx.cachedTokens ?: prevCachedSafe,
                        totalTokens = incCtx.totalTokens ?: prevCtx.totalTokens,
                        tokenGroups = incCtx.tokenGroups.ifEmpty { prevCtx.tokenGroups },
                        breakdownTotalTokens = incCtx.breakdownTotalTokens ?: prevCtx.breakdownTotalTokens
                    )
                }
            }
            val prevTurnDur = (if (isCurrent) state.turnUsage else state.sessionTurnUsages[targetSid])?.durationMs
            val durMapForSid = targetSid?.let { state.localTurnDurationsMs[it] }.orEmpty()
            val rawTurn = event.turnUsage ?: if (isCurrent) state.turnUsage else state.sessionTurnUsages[targetSid]
            val mergedTurn = rawTurn?.let { tu ->
                val resolvedDur = tu.durationMs
                    ?: tu.turnIndex?.toInt()?.let { durMapForSid[it] }
                    ?: prevTurnDur
                if (resolvedDur != tu.durationMs) tu.copy(durationMs = resolvedDur) else tu
            }
            val rawSession = event.sessionUsage ?: if (isCurrent) state.sessionUsage else state.sessionUsages[targetSid]
            val mergedSession = attachLocalDurations(rawSession, durMapForSid)

            val prevUsed = prevCtx?.usedTokens
            val nextUsed = mergedCtx?.usedTokens
            val detectedAutoCompaction = isCurrent &&
                event.source != "transcript_reconciled" &&
                prevUsed != null &&
                nextUsed != null &&
                prevUsed >= 12_000L &&
                nextUsed < (prevUsed * 0.70).toLong() &&
                (prevUsed - nextUsed) >= 4_000L &&
                state.timeline.isNotEmpty()
            val updatedTimeline = if (detectedAutoCompaction) {
                val alreadyNoted = state.timeline.lastOrNull() is ChatTimelineItem.CompactionNotice
                if (alreadyNoted) {
                    state.timeline
                } else {
                    state.timeline + ChatTimelineItem.CompactionNotice(
                        id = "compact-auto-${event.seq}-${UUID.randomUUID()}",
                        phase = "completed",
                        summary = "上下文窗口已自动压缩以释放空间",
                        beforeTokens = prevUsed,
                        afterTokens = nextUsed
                    )
                }
            } else {
                state.timeline
            }

            val nextCtxMap = if (!targetSid.isNullOrBlank() && mergedCtx != null) {
                state.sessionContextWindows + (targetSid to mergedCtx)
            } else {
                state.sessionContextWindows
            }
            val nextTurnMap = if (!targetSid.isNullOrBlank() && mergedTurn != null) {
                state.sessionTurnUsages + (targetSid to mergedTurn)
            } else {
                state.sessionTurnUsages
            }
            val nextSessionMap = if (!targetSid.isNullOrBlank() && mergedSession != null) {
                state.sessionUsages + (targetSid to mergedSession)
            } else {
                state.sessionUsages
            }
            val nextTimelines = if (isCurrent && !targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to updatedTimeline)
            } else {
                state.sessionTimelines
            }
            state.copy(
                contextWindow = if (isCurrent) mergedCtx else state.contextWindow,
                turnUsage = if (isCurrent) mergedTurn else state.turnUsage,
                sessionUsage = if (isCurrent) mergedSession else state.sessionUsage,
                sessionContextWindows = nextCtxMap,
                sessionTurnUsages = nextTurnMap,
                sessionUsages = nextSessionMap,
                timeline = updatedTimeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.SessionConfigUpdated -> {
            val cur = state.sessionConfig
            val inc = event.config
            val isBackgroundProbe = state.backgroundModelProbeSessionId != null &&
                state.currentSessionId == null &&
                (event.sessionId == null || event.sessionId == state.backgroundModelProbeSessionId)
            val mergedModels = if (inc.availableModels.isNotEmpty()) inc.availableModels else cur.availableModels
            val mergedThoughtLevels = if (inc.availableThoughtLevels.isNotEmpty()) inc.availableThoughtLevels else cur.availableThoughtLevels
            val nextModelVal = if (isBackgroundProbe) {
                cur.currentModelValue?.takeIf { it.isNotBlank() } ?: inc.currentModelValue
            } else {
                inc.currentModelValue ?: cur.currentModelValue
            }
            val nextModelName = if (isBackgroundProbe) {
                mergedModels.firstOrNull { it.value == nextModelVal }?.name
                    ?: cur.currentModelName?.takeIf { it.isNotBlank() }
                    ?: inc.currentModelName
                    ?: nextModelVal
            } else {
                inc.currentModelName
                    ?: mergedModels.firstOrNull { it.value == nextModelVal }?.name
                    ?: cur.currentModelName
                    ?: nextModelVal
            }
            val nextThoughtLevel = if (isBackgroundProbe) {
                cur.currentThoughtLevel?.takeIf { it.isNotBlank() } ?: inc.currentThoughtLevel
            } else {
                inc.currentThoughtLevel ?: cur.currentThoughtLevel
            }
            state.copy(
                sessionConfig = SessionConfigState(
                    currentModelValue = nextModelVal,
                    currentModelName = nextModelName,
                    availableModels = mergedModels,
                    currentThoughtLevel = nextThoughtLevel,
                    availableThoughtLevels = mergedThoughtLevels
                )
            )
        }

        is DaemonEvent.ThoughtDelta -> {
            val resolved = resolveLocalTarget(state, event.sessionId, allowBindNewSession = true)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val baseList = (if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()).toMutableList()
            val last = baseList.lastOrNull()
            if (last is ChatTimelineItem.ThinkingBlock && last.isThinking) {
                baseList[baseList.lastIndex] = last.copy(text = last.text + event.delta)
            } else {
                baseList.add(
                    ChatTimelineItem.ThinkingBlock(
                        id = "think-${event.seq}-${UUID.randomUUID()}",
                        text = event.delta,
                        isThinking = true,
                        startedAtMs = System.currentTimeMillis(),
                        expanded = false
                    )
                )
            }
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to baseList)
            } else {
                state.sessionTimelines
            }
            state.copy(
                currentSessionId = if (resolved.didBindNewSession) targetSid else state.currentSessionId,
                awaitingNewSessionId = if (resolved.didBindNewSession) false else state.awaitingNewSessionId,
                modelPhase = if (isCurrent && state.activeTurn.isActive) ModelActivityPhase.THINKING else state.modelPhase,
                timeline = if (isCurrent) baseList else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.AcpToolCall -> {
            val resolved = resolveLocalTarget(state, event.sessionId, allowBindNewSession = true)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val baseList = finalizeActiveTimelineItems(
                if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()
            ).toMutableList()

            val now = System.currentTimeMillis()
            val normalizedStatus = event.status.lowercase()
            val isTerminal = normalizedStatus in setOf("completed", "done", "succeeded", "failed", "error", "cancelled", "denied")
            val existingIdx = baseList.indexOfLast {
                it is ChatTimelineItem.ToolCard && it.callId == event.callId
            }

            if (existingIdx >= 0) {
                val old = baseList[existingIdx] as ChatTimelineItem.ToolCard
                val incomingTitleIsGeneric = event.title.isBlank() ||
                    event.title.equals("other", ignoreCase = true) ||
                    event.title.equals("tool", ignoreCase = true) ||
                    (event.title.equals("Subagent", ignoreCase = true) && old.title.isNotBlank() && !old.title.equals("other", ignoreCase = true))
                val mergedTitle = if (!incomingTitleIsGeneric) event.title else old.title
                val mergedStage = event.status.takeIf { it.isNotBlank() } ?: old.stage
                val incomingKindIsGeneric = event.kind.isNullOrBlank() || event.kind.equals("other", ignoreCase = true)
                val mergedKind = when {
                    !incomingKindIsGeneric -> event.kind
                    old.kind != null && !old.kind.equals("other", ignoreCase = true) -> old.kind
                    else -> event.kind ?: old.kind
                }
                val mergedInput = event.inputSummary?.takeIf { it.isNotBlank() } ?: old.inputText
                val mergedOutput = event.outputSummary?.takeIf { it.isNotBlank() } ?: old.outputText
                val mergedLocations = if (event.locations.isNotEmpty()) event.locations else old.locations
                val editMeta = extractLocalFileEditMeta(
                    toolName = mergedTitle.ifBlank { old.toolName },
                    kind = mergedKind,
                    locations = mergedLocations,
                    inputText = mergedInput,
                    outputText = mergedOutput
                )
                val endAt = if (isTerminal) (old.finishedAtMs ?: now) else old.finishedAtMs
                val durMs = if (endAt != null && endAt > old.startedAtMs) endAt - old.startedAtMs else old.durationMs
                baseList[existingIdx] = old.copy(
                    title = mergedTitle,
                    toolName = mergedTitle.ifBlank { old.toolName },
                    kind = mergedKind,
                    stage = mergedStage,
                    inputText = mergedInput,
                    outputText = mergedOutput,
                    locations = mergedLocations,
                    finishedAtMs = endAt,
                    durationMs = durMs,
                    fileEditPath = editMeta?.path ?: old.fileEditPath,
                    fileEditIsCreate = editMeta?.isCreate ?: old.fileEditIsCreate,
                    fileEditAddedLines = editMeta?.addedLines?.takeIf { it > 0 } ?: old.fileEditAddedLines,
                    fileEditRemovedLines = editMeta?.removedLines?.takeIf { it > 0 } ?: old.fileEditRemovedLines,
                    fileEditDiffLines = editMeta?.diffLines?.takeIf { it.isNotEmpty() } ?: old.fileEditDiffLines
                )
            } else {
                val label = event.title.ifBlank { event.kind ?: "工具调用" }
                val inText = event.inputSummary.orEmpty()
                val outText = event.outputSummary.orEmpty()
                val editMeta = extractLocalFileEditMeta(
                    toolName = label,
                    kind = event.kind,
                    locations = event.locations,
                    inputText = inText,
                    outputText = outText
                )
                baseList.add(
                    ChatTimelineItem.ToolCard(
                        id = "acp-tool-${event.callId}-${event.seq}",
                        callId = event.callId,
                        toolName = label,
                        title = label,
                        kind = event.kind,
                        stage = event.status.ifBlank { "in_progress" },
                        inputText = inText,
                        outputText = outText,
                        locations = event.locations,
                        startedAtMs = now,
                        finishedAtMs = if (isTerminal) now else null,
                        defaultCollapsed = true,
                        expanded = false,
                        fileEditPath = editMeta?.path,
                        fileEditIsCreate = editMeta?.isCreate ?: false,
                        fileEditAddedLines = editMeta?.addedLines ?: 0,
                        fileEditRemovedLines = editMeta?.removedLines ?: 0,
                        fileEditDiffLines = editMeta?.diffLines.orEmpty()
                    )
                )
            }

            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to baseList)
            } else {
                state.sessionTimelines
            }
            val nextPhase = when {
                !isCurrent || !state.activeTurn.isActive -> state.modelPhase
                !isTerminal -> ModelActivityPhase.TOOL_CALLING
                else -> ModelActivityPhase.WAITING
            }
            val activeLabel = if (!isTerminal) event.title.ifBlank { event.kind ?: "工具" } else null
            state.copy(
                currentSessionId = if (resolved.didBindNewSession) targetSid else state.currentSessionId,
                awaitingNewSessionId = if (resolved.didBindNewSession) false else state.awaitingNewSessionId,
                modelPhase = nextPhase,
                activeToolTitle = if (isCurrent) activeLabel else state.activeToolTitle,
                loadingLocalSessionId = if (isCurrent && (targetSid == null || targetSid == state.loadingLocalSessionId)) null else state.loadingLocalSessionId,
                timeline = if (isCurrent) baseList else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.ContextCompaction -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val baseList = finalizeActiveTimelineItems(
                if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()
            ).toMutableList()
            val normalizedPhase = event.phase.lowercase()
            val isRunning = normalizedPhase in setOf("started", "starting", "in_progress", "running")
            val lastIdx = baseList.lastIndex
            if (lastIdx >= 0 && baseList[lastIdx] is ChatTimelineItem.CompactionNotice) {
                val prev = baseList[lastIdx] as ChatTimelineItem.CompactionNotice
                baseList[lastIdx] = prev.copy(
                    phase = event.phase,
                    summary = event.summary ?: prev.summary,
                    beforeTokens = event.beforeTokens ?: prev.beforeTokens,
                    afterTokens = event.afterTokens ?: prev.afterTokens
                )
            } else {
                baseList.add(
                    ChatTimelineItem.CompactionNotice(
                        id = "compact-${event.seq}-${UUID.randomUUID()}",
                        phase = event.phase,
                        summary = event.summary,
                        beforeTokens = event.beforeTokens,
                        afterTokens = event.afterTokens
                    )
                )
            }
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to baseList)
            } else {
                state.sessionTimelines
            }
            state.copy(
                modelPhase = when {
                    !isCurrent -> state.modelPhase
                    isRunning -> ModelActivityPhase.COMPACTING
                    state.activeTurn.isActive -> ModelActivityPhase.WAITING
                    else -> ModelActivityPhase.IDLE
                },
                timeline = if (isCurrent) baseList else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.TodoListUpdated -> {
            val resolved = resolveLocalTarget(state, event.sessionId, allowBindNewSession = true)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val baseList = finalizeActiveTimelineItems(
                if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()
            ).toMutableList()

            // Remove any stray raw update_steps ToolCard with the same callId before updating checklist.
            if (event.callId.isNotBlank() && !event.callId.startsWith("plan-")) {
                baseList.removeAll { it is ChatTimelineItem.ToolCard && it.callId == event.callId }
            }

            // Update existing TodoChecklistCard STRICTLY within the current turn (after the latest UserParagraph)
            // so successive update_steps/plan calls update progress in-place without ever overwriting an earlier turn.
            val lastUserIdx = baseList.indexOfLast { it is ChatTimelineItem.UserParagraph }
            val existingIdx = baseList.indices.lastOrNull { idx ->
                idx > lastUserIdx && baseList[idx] is ChatTimelineItem.TodoChecklistCard
            } ?: -1

            if (existingIdx >= 0) {
                val old = baseList[existingIdx] as ChatTimelineItem.TodoChecklistCard
                val updated = old.copy(
                    callId = event.callId,
                    title = event.title.ifBlank { old.title },
                    steps = event.steps
                )
                if (old.steps != event.steps && existingIdx < baseList.lastIndex) {
                    // Move updated checklist to the latest frontier in this turn (preserving stable id)
                    // so progress stays visible instead of buried above earlier tool steps.
                    baseList.removeAt(existingIdx)
                    baseList.add(updated)
                } else {
                    baseList[existingIdx] = updated
                }
            } else {
                baseList.add(
                    ChatTimelineItem.TodoChecklistCard(
                        id = "todo-${event.callId}-${event.seq}",
                        callId = event.callId,
                        title = event.title.ifBlank { "任务清单" },
                        steps = event.steps
                    )
                )
            }
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to baseList)
            } else {
                state.sessionTimelines
            }
            state.copy(
                loadingLocalSessionId = if (isCurrent && (targetSid == null || targetSid == state.loadingLocalSessionId)) null else state.loadingLocalSessionId,
                timeline = if (isCurrent) baseList else state.timeline,
                sessionTimelines = nextTimelines
            )
        }

        is DaemonEvent.FocusUpdated -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            if (resolved.isCurrentView && state.activeTurn.isActive) {
                state.copy(activeToolTitle = event.focus)
            } else {
                state
            }
        }

        is DaemonEvent.EmergencyStopAck -> state.copy(
            bannerMessage = event.message ?: "Emergency stop: ${event.stage}"
        )

        is DaemonEvent.DiagnosticsReady -> state.copy(
            diagnosticsPreview = event.jsonPayload,
            bannerMessage = if (event.ok) "Redacted diagnostics ready" else "Diagnostics export failed"
        )

        is DaemonEvent.WorkspaceArtifactsLoaded -> {
            val nextArtifacts = if (event.ok) event.items else state.workspaceArtifacts
            val baseDir = event.workDir?.trim().orEmpty().replace(92.toChar(), '/').trimEnd('/')
            val nextMentions = if (event.ok && state.isLoadingMentions) {
                event.items.map { item ->
                    val normPath = item.path.replace(92.toChar(), '/')
                    val rel = if (baseDir.isNotEmpty() && normPath.startsWith("$baseDir/", ignoreCase = true)) {
                        normPath.substring(baseDir.length + 1)
                    } else item.name
                    io.github.comicfly.agyd.data.runtime.WorkspaceMentionEntry(
                        name = item.name,
                        relativePath = rel,
                        absolutePath = item.path,
                        isDirectory = item.isDirectory,
                        sizeBytes = item.sizeBytes
                    )
                }
            } else state.mentionEntries
            state.copy(
                workspaceArtifacts = nextArtifacts,
                isLoadingArtifacts = false,
                mentionEntries = nextMentions,
                isLoadingMentions = false
            )
        }
        is DaemonEvent.WorkspaceDirsLoaded -> state.copy(
            browsingDirPath = if (event.ok) event.currentPath else state.browsingDirPath,
            browsingChildDirs = if (event.ok) event.entries else state.browsingChildDirs,
            isLoadingBrowserDirs = false,
            bannerMessage = if (!event.ok) (event.error ?: "读取远程目录失败") else state.bannerMessage
        )
        is DaemonEvent.WorkspaceMkdirResult -> state.copy(
            bannerMessage = if (!event.ok) (event.error ?: "远程新建文件夹失败") else state.bannerMessage
        )
        is DaemonEvent.WorkspaceArtifactRead -> {
            if (!event.ok) {
                state.copy(
                    previewArtifactImageBytes = null,
                    previewArtifactContent = "读取失败：${event.error ?: "未知错误"}"
                )
            } else if (event.isImage) {
                val bytes = event.imageBase64?.let { b64 ->
                    runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                }
                state.copy(
                    previewArtifactImageBytes = bytes,
                    previewArtifactContent = if (bytes == null) "图片解码失败" else ""
                )
            } else {
                state.copy(
                    previewArtifactImageBytes = null,
                    previewArtifactContent = event.content.orEmpty()
                )
            }
        }
        is DaemonEvent.ErrorNotice -> {
            val resolved = resolveLocalTarget(state, null)
            val targetSid = resolved.sessionId
            val isPromptRejection = event.code in setOf(
                "turn_already_running",
                "agy_not_running",
                "acp_initialize_failed",
                "acp_session_new_failed",
                "acp_prompt_failed"
            )
            fun markTrailingUserFailed(list: List<ChatTimelineItem>): List<ChatTimelineItem> {
                if (!isPromptRejection) return list
                val last = list.lastOrNull() as? ChatTimelineItem.UserParagraph ?: return list
                if (last.deliveryState != UserMessageDeliveryState.SENT) return list
                return list.dropLast(1) + last.copy(
                    deliveryState = UserMessageDeliveryState.FAILED,
                    deliveryError = event.message
                )
            }
            val notice = ChatTimelineItem.SystemNotice(
                id = "err-${UUID.randomUUID()}",
                text = "[${event.code}] ${event.message}",
                isError = true
            )
            val clearAwaiting = isPromptRejection && event.code != "turn_already_running"
            if (resolved.isCurrentView) {
                val updated = markTrailingUserFailed(state.timeline) + notice
                state.copy(
                    timeline = updated,
                    sessionTimelines = if (!targetSid.isNullOrBlank()) state.sessionTimelines + (targetSid to updated) else state.sessionTimelines,
                    awaitingNewSessionId = if (clearAwaiting) false else state.awaitingNewSessionId,
                    activeTurnStartedAtMs = if (clearAwaiting) null else state.activeTurnStartedAtMs,
                    bannerMessage = event.message
                )
            } else if (!targetSid.isNullOrBlank()) {
                val updated = markTrailingUserFailed(state.sessionTimelines[targetSid].orEmpty()) + notice
                state.copy(
                    sessionTimelines = state.sessionTimelines + (targetSid to updated),
                    bannerMessage = event.message
                )
            } else {
                state.copy(
                    awaitingNewSessionId = if (clearAwaiting) false else state.awaitingNewSessionId,
                    bannerMessage = event.message
                )
            }
        }

        is DaemonEvent.TextDelta -> {
            val resolved = resolveLocalTarget(state, event.sessionId, allowBindNewSession = true)
            val targetSid = resolved.sessionId
            val isCurrent = resolved.isCurrentView
            if (!isCurrent && targetSid.isNullOrBlank()) return state
            val baseList = if (isCurrent) state.timeline else state.sessionTimelines[targetSid].orEmpty()
            val updatedList = appendStreamedParagraphsToList(baseList, event.delta)
            if (isCurrent) {
                val adoptedSid = targetSid ?: state.currentSessionId
                val next = state.copy(
                    modelPhase = if (state.activeTurn.isActive) ModelActivityPhase.RESPONDING else state.modelPhase,
                    loadingLocalSessionId = if (adoptedSid == null || adoptedSid == state.loadingLocalSessionId) null else state.loadingLocalSessionId,
                    awaitingNewSessionId = if (resolved.didBindNewSession || !adoptedSid.isNullOrBlank()) false else state.awaitingNewSessionId,
                    timeline = updatedList
                )
                if (!adoptedSid.isNullOrBlank()) {
                    next.copy(
                        currentSessionId = adoptedSid,
                        sessions = upsertSessionSummary(
                            sessions = next.sessions,
                            sessionId = adoptedSid,
                            preferredTitle = null,
                            timeline = updatedList,
                            workDir = next.preferences.effectiveLocalWorkDir.takeIf { it.isNotBlank() }
                        ),
                        sessionTimelines = next.sessionTimelines + (adoptedSid to updatedList)
                    )
                } else {
                    next
                }
            } else {
                state.copy(
                    sessionTimelines = if (!targetSid.isNullOrBlank()) {
                        state.sessionTimelines + (targetSid to updatedList)
                    } else {
                        state.sessionTimelines
                    }
                )
            }
        }
        is DaemonEvent.SessionsLoaded -> {
            val deleted = state.preferences.deletedSessionIds
            val customTitles = state.preferences.customSessionTitles
            val filteredRemote = event.sessions
                .filterNot { it.sessionId in deleted }
                .map { s ->
                    val custom = customTitles[s.sessionId]?.takeIf { it.isNotBlank() }
                    if (custom != null) s.copy(title = custom) else s
                }
            val remoteIds = filteredRemote.map { it.sessionId }.toSet()
            val localOnly = state.sessions
                .filterNot { it.sessionId in remoteIds || it.sessionId in deleted }
                .map { s ->
                    val custom = customTitles[s.sessionId]?.takeIf { it.isNotBlank() }
                    if (custom != null) s.copy(title = custom) else s
                }
            state.copy(
                sessions = localOnly + filteredRemote,
                isLoadingLocalSessions = false
            )
        }
        is DaemonEvent.UserMessageReplay -> {
            val resolved = resolveLocalTarget(state, event.sessionId)
            val targetSid = resolved.sessionId
            val isTargetCurrent = resolved.isCurrentView
            if (!isTargetCurrent && targetSid.isNullOrBlank()) return state
            val baseTimeline = if (isTargetCurrent) {
                state.timeline
            } else {
                state.sessionTimelines[targetSid].orEmpty()
            }
            val finalized = finalizeActiveTimelineItems(baseTimeline, finalizeTools = true)
            val updatedTimeline = finalized + ChatTimelineItem.UserParagraph(
                id = "replay-usr-${event.seq}-${UUID.randomUUID()}",
                text = event.text
            )
            val nextTimelines = if (!targetSid.isNullOrBlank()) {
                state.sessionTimelines + (targetSid to updatedTimeline)
            } else {
                state.sessionTimelines
            }
            state.copy(
                loadingLocalSessionId = if (isTargetCurrent && (targetSid == null || targetSid == state.loadingLocalSessionId)) null else state.loadingLocalSessionId,
                timeline = if (isTargetCurrent) updatedTimeline else state.timeline,
                sessionTimelines = nextTimelines
            )
        }
        is DaemonEvent.SessionLoadCompleted -> {
            val isCurrent = state.currentSessionId == event.sessionId
            val sourceTimeline = if (isCurrent) {
                state.timeline
            } else {
                state.sessionTimelines[event.sessionId].orEmpty()
            }
            val finalized = finalizeActiveTimelineItems(sourceTimeline, finalizeTools = true)
            val updatedTimelines = state.sessionTimelines + (event.sessionId to finalized)
            state.copy(
                timeline = if (isCurrent) finalized else state.timeline,
                sessionTimelines = updatedTimelines,
                loadingLocalSessionId = if (state.loadingLocalSessionId == event.sessionId) {
                    null
                } else {
                    state.loadingLocalSessionId
                },
                backgroundModelProbeSessionId = if (state.backgroundModelProbeSessionId == event.sessionId) {
                    null
                } else {
                    state.backgroundModelProbeSessionId
                },
                isLoadingSubagentOutput = if (state.inspectingSubagentId == event.sessionId) {
                    false
                } else {
                    state.isLoadingSubagentOutput
                }
            )
        }
        is DaemonEvent.AccountUsageResult -> state.copy(
            accountQuota = event.quota ?: state.accountQuota,
            accountQuotaLoading = false,
            accountQuotaError = if (event.ok) null else (event.error ?: "查询账号额度失败")
        )
        is DaemonEvent.SessionInfoUpdated -> {
            val resolved = resolveLocalTarget(state, event.sessionId, allowBindNewSession = true)
            if (state.inspectingSubagentId == event.sessionId && state.currentSessionId != event.sessionId) {
                state
            } else {
                val targetTimeline = if (resolved.isCurrentView) {
                    state.timeline
                } else {
                    state.sessionTimelines[event.sessionId].orEmpty()
                }
                state.copy(
                    currentSessionId = if (resolved.didBindNewSession) event.sessionId else state.currentSessionId,
                    awaitingNewSessionId = if (resolved.didBindNewSession) false else state.awaitingNewSessionId,
                    sessions = upsertSessionSummary(
                        sessions = state.sessions,
                        sessionId = event.sessionId,
                        preferredTitle = event.title,
                        timeline = targetTimeline,
                        workDir = state.preferences.effectiveLocalWorkDir.takeIf { it.isNotBlank() }
                    )
                )
            }
        }
        is DaemonEvent.AvailableCommandsUpdated -> state.copy(
            availableCommands = event.commands
        )
        is DaemonEvent.McpConfigApplied -> state.copy(
            extensionActionMessage = event.message,
            bannerMessage = event.message
        )
        is DaemonEvent.RawAcpFrame -> state
    }

    fun upsertSessionSummary(
        sessions: List<SessionSummary>,
        sessionId: String,
        preferredTitle: String?,
        timeline: List<ChatTimelineItem>,
        workDir: String?
    ): List<SessionSummary> {
        val existing = sessions.firstOrNull { it.sessionId == sessionId }
        val fallbackFromUser = timeline
            .firstOrNull { it is ChatTimelineItem.UserParagraph }
            ?.let { (it as ChatTimelineItem.UserParagraph).text.trim().replace("\n", " ").take(28) }
            ?.takeIf { it.isNotBlank() }
        val title = preferredTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.title?.takeIf { it.isNotBlank() && !it.startsWith("会话 ") }
            ?: fallbackFromUser
            ?: existing?.title
            ?: "会话 ${sessionId.take(8)}"
        val preservedWorkDir = existing?.workDir?.takeIf { it.isNotBlank() }
            ?: workDir?.takeIf { it.isNotBlank() }
        val updated = SessionSummary(
            sessionId = sessionId,
            title = title,
            workDir = preservedWorkDir,
            updatedAtMs = System.currentTimeMillis()
        )
        return listOf(updated) + sessions.filterNot { it.sessionId == sessionId }
    }

    /**
     * Finalize any open streaming assistant paragraphs or active thinking blocks.
     */
    fun finalizeActiveTimelineItems(
        timeline: List<ChatTimelineItem>,
        finalizeTools: Boolean = false
    ): List<ChatTimelineItem> {
        val now = System.currentTimeMillis()
        val terminalToolStages = setOf("completed", "done", "succeeded", "failed", "error", "denied", "cancelled")
        return timeline.map { item ->
            when (item) {
                is ChatTimelineItem.AssistantParagraph -> if (item.isStreaming) item.copy(isStreaming = false) else item
                is ChatTimelineItem.ThinkingBlock -> if (item.isThinking) {
                    item.copy(
                        isThinking = false,
                        durationMs = item.durationMs ?: (now - item.startedAtMs).coerceAtLeast(0L)
                    )
                } else {
                    item
                }
                is ChatTimelineItem.ToolCard -> if (finalizeTools && item.stage.lowercase() !in terminalToolStages) {
                    item.copy(
                        stage = "completed",
                        finishedAtMs = item.finishedAtMs ?: now,
                        durationMs = item.durationMs ?: (now - item.startedAtMs).coerceAtLeast(0L)
                    )
                } else {
                    item
                }
                else -> item
            }
        }
    }

    /**
     * Appends streamed assistant text into a single cohesive assistant message block
     * instead of fragmenting every blank line (`\n\n`) into separate bordered cards.
     * Strips leading newlines when starting a new message block so empty ghost bubbles
     * never appear.
     */
    fun appendStreamedParagraphsToList(
        timeline: List<ChatTimelineItem>,
        batchedDelta: String
    ): List<ChatTimelineItem> {
        if (batchedDelta.isEmpty()) return timeline
        val now = System.currentTimeMillis()
        val list = timeline.map { item ->
            if (item is ChatTimelineItem.ThinkingBlock && item.isThinking) {
                item.copy(
                    isThinking = false,
                    durationMs = item.durationMs ?: (now - item.startedAtMs).coerceAtLeast(0L)
                )
            } else {
                item
            }
        }.toMutableList()

        val last = list.lastOrNull()
        if (last is ChatTimelineItem.AssistantParagraph && last.isStreaming) {
            list[list.lastIndex] = last.copy(text = last.text + batchedDelta)
            return list
        }

        val cleanedStart = batchedDelta.trimStart('\r', '\n')
        if (cleanedStart.isBlank()) {
            return list
        }
        // Guard against duplicate full-reply replay within the same turn (e.g. ACP session/load
        // or retry re-emitting an identical finalized AssistantParagraph back-to-back).
        val lastUserIdx = list.indexOfLast { it is ChatTimelineItem.UserParagraph }
        val prevAsst = list.drop((lastUserIdx + 1).coerceAtLeast(0))
            .lastOrNull { it is ChatTimelineItem.AssistantParagraph } as? ChatTimelineItem.AssistantParagraph
        if (prevAsst != null &&
            !prevAsst.isStreaming &&
            cleanedStart.trim().length >= 24 &&
            prevAsst.text.trim() == cleanedStart.trim()
        ) {
            return list
        }
        list.add(
            ChatTimelineItem.AssistantParagraph(
                id = "asst-${list.size}-${cleanedStart.hashCode()}-${UUID.randomUUID().toString().take(6)}",
                text = cleanedStart,
                isStreaming = true
            )
        )
        return list
    }

    fun appendStreamedParagraphs(state: AgydUiState, batchedDelta: String): AgydUiState {
        if (batchedDelta.isEmpty()) return state
        return state.copy(
            modelPhase = if (state.activeTurn.isActive) ModelActivityPhase.RESPONDING else state.modelPhase,
            timeline = appendStreamedParagraphsToList(state.timeline, batchedDelta)
        )
    }

    internal data class ParsedFileEditMeta(
        val path: String,
        val isCreate: Boolean,
        val addedLines: Int,
        val removedLines: Int,
        val diffLines: List<FileDiffLine>
    )

    private fun attachLocalDurations(
        sessionUsage: SessionUsage?,
        perSessionTurnDurations: Map<Int, Long>
    ): SessionUsage? {
        if (sessionUsage == null || perSessionTurnDurations.isEmpty()) return sessionUsage
        val updatedTurns = sessionUsage.turns.mapIndexed { idx, turn ->
            val tIdx = turn.turnIndex?.toInt() ?: (idx + 1)
            val dur = turn.durationMs ?: perSessionTurnDurations[tIdx]
            if (dur != turn.durationMs) turn.copy(durationMs = dur) else turn
        }
        val summed = updatedTurns.mapNotNull { it.durationMs }.takeIf { it.isNotEmpty() }?.sum()
            ?: perSessionTurnDurations.values.takeIf { it.isNotEmpty() }?.sum()
        return sessionUsage.copy(
            turns = updatedTurns,
            totalDurationMs = sessionUsage.totalDurationMs ?: summed
        )
    }

    private fun extractLocalFileEditMeta(
        toolName: String,
        kind: String?,
        locations: List<String>,
        inputText: String,
        outputText: String
    ): ParsedFileEditMeta? {
        val nameLower = toolName.lowercase()
        val kindLower = kind?.lowercase().orEmpty()
        if (kindLower in setOf("execute", "command", "shell")) {
            return extractShellFileMutation(
                toolName = toolName,
                kindLower = kindLower,
                inputText = inputText,
                outputText = outputText
            )
        }
        val isEditTool = kindLower in setOf("edit", "write", "create", "patch") ||
            nameLower.contains("edit_file") ||
            nameLower.contains("write_file") ||
            nameLower.contains("write_to_file") ||
            nameLower.contains("create_file") ||
            nameLower.contains("replace_file") ||
            nameLower.contains("multi_replace") ||
            nameLower.contains("apply_patch") ||
            nameLower.startsWith("edit ") ||
            nameLower.startsWith("write ") ||
            nameLower.startsWith("create ") ||
            nameLower.startsWith("created ") ||
            nameLower.startsWith("wrote ") ||
            toolName.contains("新建") ||
            toolName.contains("创建") ||
            toolName.contains("写入") ||
            toolName.contains("编辑")
        if (!isEditTool) {
            return extractShellFileMutation(
                toolName = toolName,
                kindLower = kindLower,
                inputText = inputText,
                outputText = outputText
            )
        }

        val pathRegex = Regex("""(?i)(?:path|targetfile|file_path|filepath|file)\s*[:=]\s*["']?([^\r\n"',}]+)""")
        val rawPath = locations.firstOrNull { it.isNotBlank() }
            ?: pathRegex.find(inputText)?.groupValues?.getOrNull(1)?.trim()
            ?: pathRegex.find(outputText)?.groupValues?.getOrNull(1)?.trim()
            ?: toolName.substringAfter(' ', "").trim().takeIf { !it.contains(' ') && (it.contains('/') || it.contains('.')) }
            ?: return extractShellFileMutation(
                toolName = toolName,
                kindLower = kindLower,
                inputText = inputText,
                outputText = outputText
            )

        val outputLower = outputText.lowercase()
        val isCreateCandidate = kindLower in setOf("write", "create") ||
            nameLower.contains("write_file") ||
            nameLower.contains("write_to_file") ||
            nameLower.contains("create_file") ||
            nameLower.startsWith("create ") ||
            nameLower.startsWith("created ") ||
            nameLower.startsWith("wrote ") ||
            toolName.contains("新建") ||
            toolName.contains("创建") ||
            outputLower.contains("created") ||
            outputText.contains("创建文件")

        val diffLines = mutableListOf<FileDiffLine>()
        var added = 0
        var removed = 0

        // 1. Check if output or input already contains unified diff lines
        val combinedText = if (outputText.startsWith("+") || outputText.startsWith("-") ||
            outputText.contains("\n+") || outputText.contains("\n-") || outputText.contains("@@")
        ) {
            outputText
        } else if ((inputText.startsWith("+") || inputText.contains("\n+")) &&
            (inputText.startsWith("-") || inputText.contains("\n-"))
        ) {
            inputText
        } else {
            ""
        }
        if (combinedText.isNotBlank()) {
            val lines = combinedText.lines()
            var hasDiffMarkers = false
            for (line in lines) {
                when {
                    line.startsWith("@@") -> {
                        hasDiffMarkers = true
                        if (diffLines.size < 160) diffLines += FileDiffLine(DiffLineKind.HUNK, line)
                    }
                    line.startsWith("+") && !line.startsWith("+++") -> {
                        hasDiffMarkers = true
                        added++
                        if (diffLines.size < 160) diffLines += FileDiffLine(DiffLineKind.ADDED, line.drop(1))
                    }
                    line.startsWith("-") && !line.startsWith("---") -> {
                        hasDiffMarkers = true
                        removed++
                        if (diffLines.size < 160) diffLines += FileDiffLine(DiffLineKind.REMOVED, line.drop(1))
                    }
                    hasDiffMarkers && line.startsWith(" ") -> {
                        if (diffLines.size < 160) diffLines += FileDiffLine(DiffLineKind.CONTEXT, line.drop(1))
                    }
                }
            }
        }

        // 2. Parse (+N/-M lines) stats from tool output summary (e.g. edit_file output)
        if (added == 0 && removed == 0) {
            val statsMatch = Regex("""\(\+(\d+)\s*/\s*-(\d+)""").find(outputText)
            if (statsMatch != null) {
                added = statsMatch.groupValues[1].toIntOrNull() ?: 0
                removed = statsMatch.groupValues[2].toIntOrNull() ?: 0
            }
        }

        // 3. Fallback: extract Edits[] / ReplacementChunks[] / Target/Replacement/Content JSON fields from inputText
        if (diffLines.isEmpty() && inputText.trimStart().startsWith("{")) {
            val _ignored = runCatching {
                val obj = AgydJson.parseToJsonElement(inputText.trim()) as? kotlinx.serialization.json.JsonObject
                    ?: return@runCatching
                fun kotlinx.serialization.json.JsonObject.str(key: String): String =
                    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                fun kotlinx.serialization.json.JsonObject.intVal(key: String): Int =
                    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0

                fun appendTrimmedLocalDiff(
                    oldText: String,
                    newText: String,
                    maxLines: Int = 200
                ): Pair<Int, Int> {
                    if (oldText.isEmpty() && newText.isEmpty()) return 0 to 0
                    val oldLines = if (oldText.isEmpty()) emptyList() else oldText.replace("\r\n", "\n").lines()
                    val newLines = if (newText.isEmpty()) emptyList() else newText.replace("\r\n", "\n").lines()
                    var prefix = 0
                    val minLen = minOf(oldLines.size, newLines.size)
                    while (prefix < minLen && oldLines[prefix] == newLines[prefix]) prefix++
                    var suffix = 0
                    while (suffix < (minLen - prefix) &&
                        oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
                    ) suffix++
                    val remSlice = oldLines.subList(prefix, oldLines.size - suffix)
                    val addSlice = newLines.subList(prefix, newLines.size - suffix)
                    if (remSlice.isEmpty() && addSlice.isEmpty()) return 0 to 0
                    if (prefix > 0 && diffLines.size < maxLines) {
                        diffLines += FileDiffLine(DiffLineKind.CONTEXT, oldLines[prefix - 1])
                    }
                    remSlice.forEach { if (diffLines.size < maxLines) diffLines += FileDiffLine(DiffLineKind.REMOVED, it) }
                    addSlice.forEach { if (diffLines.size < maxLines) diffLines += FileDiffLine(DiffLineKind.ADDED, it) }
                    if (suffix > 0 && diffLines.size < maxLines) {
                        diffLines += FileDiffLine(DiffLineKind.CONTEXT, oldLines[oldLines.size - suffix])
                    }
                    return addSlice.size to remSlice.size
                }

                val reportedAdded = obj.intVal("AddedLines")
                val reportedRemoved = obj.intVal("RemovedLines")
                val editsArr = (obj["Edits"] ?: obj["edits"] ?: obj["ReplacementChunks"]) as? kotlinx.serialization.json.JsonArray
                if (editsArr != null && editsArr.isNotEmpty()) {
                    var arrAdded = 0
                    var arrRemoved = 0
                    for (k in editsArr.indices) {
                        val e = editsArr[k] as? kotlinx.serialization.json.JsonObject ?: continue
                        if (editsArr.size > 1 && diffLines.size < 200) {
                            diffLines += FileDiffLine(DiffLineKind.HUNK, "@@ 修改 #${k + 1} @@")
                        }
                        val target = e.str("Target")
                            .ifBlank { e.str("target") }
                            .ifBlank { e.str("TargetContent") }
                            .ifBlank { e.str("old_string") }
                            .ifBlank { e.str("oldString") }
                            .ifBlank { e.str("old_text") }
                        val repl = e.str("Replacement")
                            .ifBlank { e.str("replacement") }
                            .ifBlank { e.str("ReplacementContent") }
                            .ifBlank { e.str("new_string") }
                            .ifBlank { e.str("newString") }
                            .ifBlank { e.str("new_text") }
                        if (target.isNotEmpty() || repl.isNotEmpty()) {
                            val (a, r) = appendTrimmedLocalDiff(target, repl, maxLines = 200)
                            arrAdded += a
                            arrRemoved += r
                        }
                    }
                    if (added == 0) added = maxOf(arrAdded, reportedAdded)
                    if (removed == 0) removed = maxOf(arrRemoved, reportedRemoved)
                } else {
                    val target = obj.str("Target")
                        .ifBlank { obj.str("target") }
                        .ifBlank { obj.str("TargetContent") }
                        .ifBlank { obj.str("old_string") }
                        .ifBlank { obj.str("oldString") }
                        .ifBlank { obj.str("old_text") }
                    val repl = obj.str("Replacement")
                        .ifBlank { obj.str("replacement") }
                        .ifBlank { obj.str("ReplacementContent") }
                        .ifBlank { obj.str("new_string") }
                        .ifBlank { obj.str("newString") }
                        .ifBlank { obj.str("new_text") }
                    val content = obj.str("Content")
                        .ifBlank { obj.str("CodeContent") }
                        .ifBlank { obj.str("content") }
                        .ifBlank { obj.str("file_content") }
                    if (target.isNotEmpty() || repl.isNotEmpty()) {
                        val (a, r) = appendTrimmedLocalDiff(target, repl, maxLines = 200)
                        if (added == 0) added = maxOf(a, reportedAdded)
                        if (removed == 0) removed = maxOf(r, reportedRemoved)
                    } else if (content.isNotBlank()) {
                        val cLines = content.lines()
                        val reportedCount = obj.intVal("ContentLineCount")
                        if (added == 0) added = maxOf(reportedCount, cLines.size)
                        cLines.take(120).forEach { diffLines += FileDiffLine(DiffLineKind.ADDED, it) }
                        if (added > 120) {
                            diffLines += FileDiffLine(DiffLineKind.HUNK, "… 共 $added 行（已截取前 120 行）")
                        }
                    } else {
                        val reportedCount = obj.intVal("ContentLineCount")
                        if (added == 0 && reportedCount > 0) added = reportedCount
                        if (added == 0 && reportedAdded > 0) added = reportedAdded
                        if (removed == 0 && reportedRemoved > 0) removed = reportedRemoved
                    }
                }
            }
        }
        if (added == 0 && removed == 0) {
            Regex("""(?:^|[\s(\[])\+(\d+)\s*[/,\s]\s*-(\d+)""").find(outputText)?.let { m ->
                added = m.groupValues[1].toIntOrNull() ?: 0
                removed = m.groupValues[2].toIntOrNull() ?: 0
            }
        }
        if (added == 0 && removed == 0) {
            Regex("""(?i)(?:wrote|created|added)\s+(\d+)\s+lines?""").find(outputText)
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.let { added = it }
        }
        val isCreate = isCreateCandidate && (removed == 0 || outputLower.contains("created file") || outputText.contains("创建文件"))

        return ParsedFileEditMeta(
            path = rawPath,
            isCreate = isCreate,
            addedLines = added,
            removedLines = removed,
            diffLines = diffLines
        )
    }

    internal fun extractShellFileMutation(
        toolName: String,
        kindLower: String,
        inputText: String,
        outputText: String
    ): ParsedFileEditMeta? {
        val isShellCandidate = kindLower in setOf("execute", "command", "shell", "other", "") ||
            inputText.contains("CommandLine") ||
            inputText.contains("\"command\"") ||
            inputText.contains("\"cmd\"") ||
            inputText.contains("\"root_shell\"")
        if (!isShellCandidate || inputText.isBlank()) return null

        fun extractCommandScript(raw: String): String {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return trimmed
            return runCatching {
                val obj = AgydJson.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject
                    ?: return@runCatching trimmed
                fun kotlinx.serialization.json.JsonObject.str(k: String): String =
                    (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                fun extractFromArgsObj(argsObj: kotlinx.serialization.json.JsonObject): String {
                    val direct = argsObj.str("CommandLine")
                        .ifBlank { argsObj.str("command") }
                        .ifBlank { argsObj.str("cmd") }
                    if (direct.isNotBlank()) return direct
                    val argsArr = argsObj["args"] as? kotlinx.serialization.json.JsonArray
                    if (argsArr != null && argsArr.isNotEmpty()) {
                        val parts = argsArr.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                        val cIdx = parts.indexOf("-c")
                        if (cIdx >= 0 && cIdx + 1 < parts.size) {
                            return parts[cIdx + 1]
                        }
                        val prog = argsObj.str("program")
                        return if (prog.isNotBlank()) "$prog ${parts.joinToString(" ")}" else parts.joinToString(" ")
                    }
                    return ""
                }

                // Unwrap MCP call_mcp_tool { "Arguments": "{\"args\":[\"-c\",\"...\"]}", "ToolName": "root_shell" }
                val nestedArgs = obj["Arguments"] ?: obj["arguments"]
                val fromNested = when (nestedArgs) {
                    is kotlinx.serialization.json.JsonObject -> extractFromArgsObj(nestedArgs)
                    is kotlinx.serialization.json.JsonPrimitive -> {
                        val nestedStr = nestedArgs.content.trim()
                        if (nestedStr.startsWith("{")) {
                            (AgydJson.parseToJsonElement(nestedStr) as? kotlinx.serialization.json.JsonObject)
                                ?.let { extractFromArgsObj(it) }
                                .orEmpty()
                        } else ""
                    }
                    else -> ""
                }
                if (fromNested.isNotBlank()) return@runCatching fromNested
                extractFromArgsObj(obj).ifBlank { trimmed }
            }.getOrDefault(trimmed)
        }

        val cmdText = extractCommandScript(inputText)
        if (cmdText.isBlank()) return null

        // Strip quoted strings, comments, and heredoc bodies so `grep -E '^(< |> )'`,
        // `echo "a -> b"`, `awk '$1 > 10.5'`, or embedded script text NEVER trigger false redirections.
        fun stripQuotedAndHeredocBodies(script: String): String {
            val out = StringBuilder(script.length)
            val lines = script.replace("\r\n", "\n").lines()
            var heredocEnd: String? = null
            val heredocRx = Regex("""<<-?\s*['"]?([A-Za-z_][A-Za-z0-9_]*)['"]?""")
            for (line in lines) {
                if (heredocEnd != null) {
                    if (line.trim() == heredocEnd) {
                        heredocEnd = null
                    }
                    out.append('\n')
                    continue
                }
                val hd = heredocRx.find(line)
                if (hd != null) {
                    heredocEnd = hd.groupValues[1]
                }
                var inSingle = false
                var inDouble = false
                var escaped = false
                for (ch in line) {
                    if (escaped) {
                        out.append(' ')
                        escaped = false
                        continue
                    }
                    if (ch == '\\' && !inSingle) {
                        out.append(' ')
                        escaped = true
                        continue
                    }
                    if (ch == '\'' && !inDouble) {
                        inSingle = !inSingle
                        out.append(' ')
                        continue
                    }
                    if (ch == '"' && !inSingle) {
                        inDouble = !inDouble
                        out.append(' ')
                        continue
                    }
                    if (ch == '#' && !inSingle && !inDouble) {
                        break
                    }
                    out.append(if (inSingle || inDouble) ' ' else ch)
                }
                out.append('\n')
            }
            return out.toString()
        }

        val sanitizedCmd = stripQuotedAndHeredocBodies(cmdText)

        fun isValidTargetFile(raw: String): Boolean {
            val p = raw.trim().trim('"', '\'', ';', ',', ')')
            if (p.isBlank() || p.length > 260) return false
            if (p.startsWith("-") || p.startsWith("&") || p.startsWith("$") || p.startsWith("~")) return false
            if (p.endsWith("/")) return false
            if (p.any { it == '\\' || it == '\n' || it == '\r' || it == '*' || it == '?' || it == '$' || it == '`' || it == '(' || it == ')' || it == '[' || it == ']' || it == '{' || it == '}' || it == ':' || it == '=' }) {
                return false
            }
            if (p.matches(Regex("""^\d+(?:\.\d+)+$"""))) return false
            val low = p.lowercase()
            if (low.startsWith("http://") || low.startsWith("https://")) return false
            if (low.startsWith("/dev/") ||
                low.startsWith("/proc/") ||
                low.startsWith("/sys/") ||
                low.startsWith("/tmp/") ||
                low.startsWith("/var/tmp/") ||
                low.startsWith("/data/local/tmp/agyd/tmp/") ||
                low.startsWith("/data/local/tmp/sb_diag") ||
                low.contains("/.system_generated/")
            ) return false
            if (low.endsWith(".tmp") || low.endsWith(".bak") || low.endsWith(".pid") || low.endsWith(".lock") || low.endsWith(".log")) return false
            if (low == "null" || low == "nul") return false
            // On Android, root `/` is read-only; a single-segment path like `/login` is a URL route, not a real file.
            if (p.startsWith("/") && p.count { it == '/' } < 2) return false
            val fileName = p.substringAfterLast('/')
            if (fileName.isBlank() || fileName == "." || fileName == "..") return false
            return p.contains('/') || fileName.contains('.')
        }

        val titleLower = toolName.lowercase()
        val titleSuggestsEdit = titleLower.contains("reverse") ||
            titleLower.contains("modify") ||
            titleLower.contains("update") ||
            titleLower.contains("edit") ||
            titleLower.contains("replace") ||
            titleLower.contains("rewrite") ||
            toolName.contains("修改") ||
            toolName.contains("更新") ||
            toolName.contains("倒") ||
            toolName.contains("替换")
        val titleSuggestsCreate = titleLower.contains("create") ||
            titleLower.contains("new file") ||
            toolName.contains("新建") ||
            toolName.contains("创建")

        var detectedPath: String? = null
        var isCreate = false

        // 1. Atomic replace pattern: `mv <src> <dst>` (e.g. `... > foo.txt.tmp && mv foo.txt.tmp foo.txt`)
        val mvRegex = Regex("""(?:^|[\s;&|])mv\s+(?:-[a-zA-Z]+\s+)*([^\s"'|;&>]+)\s+([^\s"'|;&>]+)""")
        val mvMatch = mvRegex.findAll(sanitizedCmd).lastOrNull { m ->
            isValidTargetFile(m.groupValues[2])
        }
        if (mvMatch != null) {
            val src = mvMatch.groupValues[1].trim('"', '\'')
            val dst = mvMatch.groupValues[2].trim('"', '\'')
            val srcIsTemp = src.endsWith(".tmp", ignoreCase = true) ||
                src.endsWith(".new", ignoreCase = true) ||
                src.endsWith(".bak", ignoreCase = true) ||
                src.contains(".tmp.")
            if (srcIsTemp || sanitizedCmd.contains(">")) {
                detectedPath = dst
                isCreate = titleSuggestsCreate && !titleSuggestsEdit && !srcIsTemp
            }
        }

        // 2. Output redirection `>` / `>>` or `tee` (only outside quotes/heredocs; never match `->`, `=>`, `>=`, `2>`)
        if (detectedPath == null) {
            val redirRegex = Regex("""(?:(?<![0-9&\-=<>])(>>?)(?![=>&])|(?:^|[\s|;&])(tee(?:\s+-a)?))\s+([^\s"'|;&<>]+)""")
            val matches = redirRegex.findAll(sanitizedCmd).filter { m ->
                isValidTargetFile(m.groupValues[3])
            }.toList()
            val chosen = matches.lastOrNull()
            if (chosen != null) {
                detectedPath = chosen.groupValues[3].trim('"', '\'')
                // Shell redirections frequently overwrite existing configs; only mark as "新建"
                // when the tool title explicitly states creating a new file.
                isCreate = titleSuggestsCreate && !titleSuggestsEdit
            }
        }

        // 3. In-place edit `sed -i` or `touch`
        if (detectedPath == null) {
            val sedMatch = Regex("""(?:^|[\s;&|])sed\s+-i[^\n;&|]*\s+([^\s"'|;&<>]+)(?:\s*$|[\s;&|])""")
                .find(sanitizedCmd)
            if (sedMatch != null && isValidTargetFile(sedMatch.groupValues[1])) {
                detectedPath = sedMatch.groupValues[1].trim('"', '\'')
                isCreate = false
            }
        }
        if (detectedPath == null) {
            val touchMatch = Regex("""(?:^|[\s;&|])touch\s+(?:-[a-zA-Z]+\s+)*([^\s"'|;&<>]+)""")
                .find(sanitizedCmd)
            if (touchMatch != null && isValidTargetFile(touchMatch.groupValues[1])) {
                detectedPath = touchMatch.groupValues[1].trim('"', '\'')
                isCreate = true
            }
        }

        val finalPath = detectedPath ?: return null

        // Optional line count hint from `wc -l <file>` output (e.g. "100 /path/numbers.txt")
        var addedLines = 0
        if (outputText.isNotBlank()) {
            val fileNameOnly = finalPath.replace('\\', '/').substringAfterLast('/')
            val wcRegex = Regex("""(?m)^\s*(\d+)\s+.*${Regex.escape(fileNameOnly)}\s*$""")
            val wcCount = wcRegex.find(outputText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (wcCount != null && wcCount > 0 && isCreate) {
                addedLines = wcCount
            }
        }

        return ParsedFileEditMeta(
            path = finalPath,
            isCreate = isCreate,
            addedLines = addedLines,
            removedLines = 0,
            diffLines = emptyList()
        )
    }

    data class PendingUserReconcileResult(
        val timeline: List<ChatTimelineItem>,
        val remainingPending: List<PendingRemoteUserMessage>
    )

    private fun normalizeUserMatchText(raw: String): String =
        raw.trim().replace("\r\n", "\n").replace(Regex("\\s+"), " ")

    /**
     * Preserves in-flight, awaiting-echo, and failed optimistic user messages across
     * lagging/stale remote step polls so unstable networks can never swallow a user message
     * (or lose failed messages), while automatically deduplicating once the remote host
     * echoes the real `USER_INPUT` step in [serverTimeline].
     */
    fun reconcilePendingRemoteUserMessages(
        serverTimeline: List<ChatTimelineItem>,
        pending: List<PendingRemoteUserMessage>,
        nowMs: Long = System.currentTimeMillis()
    ): PendingUserReconcileResult {
        if (pending.isEmpty()) {
            return PendingUserReconcileResult(serverTimeline, emptyList())
        }
        val serverUsers = serverTimeline.filterIsInstance<ChatTimelineItem.UserParagraph>()
        val remaining = mutableListOf<PendingRemoteUserMessage>()
        val extraBubbles = mutableListOf<ChatTimelineItem.UserParagraph>()
        var cursor = 0

        for (p in pending) {
            val searchStart = maxOf(cursor, p.serverUserCountBeforeSend.coerceAtLeast(0))
            val normRaw = normalizeUserMatchText(p.rawText)
            val normDisplay = normalizeUserMatchText(p.displayText)
            var matchedIdx = -1

            if (searchStart < serverUsers.size) {
                for (i in searchStart until serverUsers.size) {
                    val normServer = normalizeUserMatchText(serverUsers[i].text)
                    val isMatch = if (normRaw.isNotBlank()) {
                        normServer == normRaw ||
                            normServer == normDisplay ||
                            normServer.endsWith(normRaw) ||
                            normRaw.endsWith(normServer)
                    } else {
                        // Attachment-only message: any newly committed server user turn at/after expected count matches.
                        true
                    }
                    if (isMatch) {
                        matchedIdx = i
                        break
                    }
                }
            }

            if (matchedIdx >= 0) {
                cursor = matchedIdx + 1
                continue
            }

            // Expire only confirmed-sent awaiting-echo entries after a generous 90s grace window.
            // Never expire actively SENDING or FAILED entries automatically.
            if (p.awaitingServerEcho && (nowMs - p.createdAtMs) > 90_000L) {
                continue
            }

            remaining += p
            val uiDeliveryState = if (p.awaitingServerEcho) {
                UserMessageDeliveryState.SENT
            } else {
                p.deliveryState
            }
            extraBubbles += ChatTimelineItem.UserParagraph(
                id = p.id,
                text = p.displayText,
                deliveryState = uiDeliveryState,
                deliveryError = p.deliveryError,
                rawText = p.rawText,
                rawAttachments = p.attachments
            )
        }

        val combined = if (extraBubbles.isEmpty()) serverTimeline else serverTimeline + extraBubbles
        return PendingUserReconcileResult(
            timeline = combined,
            remainingPending = remaining
        )
    }

    data class RemoteStepWindowMergeResult(
        val stepsByIndex: Map<Int, RemoteMessageStep>,
        val windowStartIndex: Int,
        val windowEndIndex: Int,
        val changed: Boolean
    )

    /**
     * Pure StepWindow merge matching Antigravity Mobile's `DeltaFoldResult` / `ApplyLatestPageOptions`:
     * - Replaces entries strictly inside `[batch.windowStartIndex, batch.windowEndIndex)` so removed/updated steps stay accurate
     * - Preserves already-loaded older steps outside the incremental tail slice
     * - Expands `[windowStartIndex, windowEndIndex)` monotonically without shrinking loaded history
     */
    fun mergeRemoteStepWindow(
        existing: Map<Int, RemoteMessageStep>,
        batch: RemoteStepsBatch,
        prevWindowStart: Int,
        prevWindowEnd: Int
    ): RemoteStepWindowMergeResult {
        val merged = java.util.TreeMap<Int, RemoteMessageStep>(existing)
        val hadWindow = prevWindowEnd > 0 || existing.isNotEmpty()
        var changed = !hadWindow

        // Remove stale steps strictly within the newly fetched slice before re-inserting
        if (batch.windowEndIndex > batch.windowStartIndex) {
            val staleKeys = merged.keys.filter { it >= batch.windowStartIndex && it < batch.windowEndIndex }
            val incomingByIdx = batch.steps.associateBy { it.index }
            for (k in staleKeys) {
                if (k !in incomingByIdx) {
                    merged.remove(k)
                    changed = true
                }
            }
        }
        for (step in batch.steps) {
            val prev = merged[step.index]
            if (prev != step) {
                merged[step.index] = step
                changed = true
            }
        }
        // Backfill completion outputs from SYSTEM_MESSAGE onto earlier launched background task steps
        // even when the launch step sits before the current incremental tail slice.
        if (batch.completedBackgroundTasks.isNotEmpty()) {
            for (comp in batch.completedBackgroundTasks) {
                val matchKey = merged.entries.lastOrNull { (_, s) ->
                    s.backgroundTaskId == comp.taskId || s.toolDetail.contains(comp.taskId)
                }?.key
                if (matchKey != null) {
                    val prev = merged[matchKey]!!
                    val updated = AntigravityRemoteClient.mergeBackgroundCompletionIntoStep(prev, comp)
                    if (updated != prev) {
                        merged[matchKey] = updated
                        changed = true
                    }
                }
            }
        }

        val nextStart = if (!hadWindow) {
            batch.windowStartIndex
        } else {
            minOf(prevWindowStart, batch.windowStartIndex)
        }
        val nextEnd = maxOf(prevWindowEnd, batch.windowEndIndex)
        if (nextStart != prevWindowStart || nextEnd != prevWindowEnd) {
            changed = true
        }
        return RemoteStepWindowMergeResult(
            stepsByIndex = merged,
            windowStartIndex = nextStart.coerceAtLeast(0),
            windowEndIndex = nextEnd.coerceAtLeast(0),
            changed = changed
        )
    }

    /**
     * Splits text on `\n\n` boundaries only when outside fenced code blocks (``` / ~~~).
     */
    fun splitMarkdownSafeParagraphs(text: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var activeFence: String? = null
        val lines = text.split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimStart()
            if (activeFence == null) {
                if (trimmed.startsWith("```")) {
                    activeFence = "```"
                } else if (trimmed.startsWith("~~~")) {
                    activeFence = "~~~"
                }
            } else if (trimmed.startsWith(activeFence)) {
                activeFence = null
            }

            if (activeFence == null && line.isEmpty() && i > 0 && current.isNotEmpty()) {
                result.add(current.toString())
                current.clear()
                i++
                continue
            }

            if (current.isNotEmpty()) {
                current.append('\n')
            }
            current.append(line)
            i++
        }
        if (current.isNotEmpty() || result.isEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    fun toggleToolCard(state: AgydUiState, cardId: String): AgydUiState {
        val updated = state.timeline.map { item ->
            if (item is ChatTimelineItem.ToolCard && item.id == cardId) {
                item.copy(expanded = !item.expanded)
            } else {
                item
            }
        }
        val updatedRemote = state.remoteTimeline.map { item ->
            if (item is ChatTimelineItem.ToolCard && item.id == cardId) {
                item.copy(expanded = !item.expanded)
            } else {
                item
            }
        }
        return state.copy(timeline = updated, remoteTimeline = updatedRemote)
    }

    fun toggleThinkingBlock(state: AgydUiState, blockId: String): AgydUiState {
        val updated = state.timeline.map { item ->
            if (item is ChatTimelineItem.ThinkingBlock && item.id == blockId) {
                item.copy(expanded = !item.expanded)
            } else {
                item
            }
        }
        val updatedRemote = state.remoteTimeline.map { item ->
            if (item is ChatTimelineItem.ThinkingBlock && item.id == blockId) {
                item.copy(expanded = !item.expanded)
            } else {
                item
            }
        }
        return state.copy(timeline = updated, remoteTimeline = updatedRemote)
    }
}

