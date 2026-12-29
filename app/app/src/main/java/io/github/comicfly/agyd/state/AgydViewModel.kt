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


class AgydViewModel(
    private val preferencesRepository: AppPreferencesRepository,
    private val wsClient: DaemonWsClient,
    private val runtimeManager: RootRuntimeManager,
    private val runtimeJsonFile: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private val _state = MutableStateFlow(AgydUiState())
    val state: StateFlow<AgydUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<AgydEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<AgydEffect> = _effects.asSharedFlow()

    private var initialRouteResolved = false
    private var bootstrapStarted = false
    private var keepAliveAppliedOnce = false
    private var localPromptDispatchInFlight = false
    private var reconnectJob: kotlinx.coroutines.Job? = null
    private var remotePollJob: kotlinx.coroutines.Job? = null
    private var remoteSessionsJob: kotlinx.coroutines.Job? = null
    private var remoteStepsJob: kotlinx.coroutines.Job? = null
    private var remoteOlderStepsJob: kotlinx.coroutines.Job? = null
    private var remoteDiffsJob: kotlinx.coroutines.Job? = null
    private var remoteUsageJob: kotlinx.coroutines.Job? = null
    private var remoteModelJob: kotlinx.coroutines.Job? = null
    private var remoteArtifactsJob: kotlinx.coroutines.Job? = null
    private var remoteFileSizeProbeJob: kotlinx.coroutines.Job? = null
    private var remoteSilentSessionsJob: kotlinx.coroutines.Job? = null
    private var remoteDiscoveryDeferred: kotlinx.coroutines.Deferred<Result<Pair<String, List<RemoteSession>>>>? = null
    private var remoteHeatmapPrewarmJob: kotlinx.coroutines.Job? = null
    private var lastRemoteDiscoveryAtMs: Long = 0L
    @Volatile
    private var remoteHeatmapDiskCacheHydrated: Boolean = false
    private var tokenHeatmapJob: kotlinx.coroutines.Job? = null
    private val tokenHeatmapRequestSeq = AtomicLong(0L)
    private val tokenHeatmapSummaryCache =
        ConcurrentHashMap<Pair<TokenHeatmapSource, TokenHeatmapRange>, TokenHeatmapSummary>()
    private data class CachedRemoteSessionHeatmap(
        val lastModifiedTime: String,
        val buckets: Map<String, DailyTokenBucket>
    )
    private val remoteSessionHeatmapCache = ConcurrentHashMap<RemoteSessionKey, CachedRemoteSessionHeatmap>()
    private var remoteModelCatalog: io.github.comicfly.agyd.data.remote.RemoteModelCatalog? = null
    private var previewArtifactSourceCardId: String? = null
    private var previewArtifactIsRemote: Boolean = false
    private var previewBackgroundFallbackOutput: String = ""
    private var previewBackgroundJob: kotlinx.coroutines.Job? = null
    private data class RemoteSessionKey(
        val instanceUuid: String,
        val cascadeId: String
    )
    private class RemoteSessionBucket(
        val stepsByIndex: java.util.TreeMap<Int, RemoteMessageStep> = java.util.TreeMap(),
        val fileDiffsByPath: MutableMap<String, RemoteTrajectoryFileDiff> = mutableMapOf(),
        val artifactContentCache: MutableMap<String, String> = mutableMapOf(),
        val fileSizeCache: MutableMap<String, Long> = mutableMapOf(),
        val pendingUserMessages: MutableList<PendingRemoteUserMessage> = mutableListOf(),
        var timeline: List<ChatTimelineItem> = emptyList(),
        var windowStartIndex: Int = 0,
        var windowEndIndex: Int = 0,
        var contextWindow: ContextWindowUsage? = null,
        var turnUsage: TurnUsage? = null,
        var sessionUsage: SessionUsage? = null,
        var workspaceArtifacts: List<WorkspaceArtifactItem> = emptyList(),
        var backgroundTasks: List<RemoteBackgroundTask> = emptyList(),
        var pendingApprovals: List<ApprovalPayload> = emptyList(),
        var selectedModelOverride: String? = null,
        var sessionConfig: SessionConfigState = SessionConfigState()
    )
    private val remoteSessionBuckets = LinkedHashMap<RemoteSessionKey, RemoteSessionBucket>(24, 0.75f, true)
    private var pendingRemoteDraftSendToken: String? = null
    private var remoteLastActivityAtMs: Long = 0L
    private val remoteInteractionMap = mutableMapOf<String, io.github.comicfly.agyd.data.remote.RemotePendingInteraction>()
    private val dismissedRemoteApprovalIds = mutableSetOf<String>()
    private val inFlightLocalLoadSessionIds = mutableSetOf<String>()
    private val appliedPreferredConfigSessions = mutableSetOf<String>()
    private var modelProbeAttemptedThisConnection = false
    private var activePolicyMode: RiskPolicyMode = RiskPolicyMode.ASK
    private var activeDaemonEndpointMode: DaemonEndpointMode = DaemonEndpointMode.ON_DEVICE
    private val sessionPolicyModes = mutableMapOf<String, RiskPolicyMode>()
    private var suppressAutoQueueDrain = false
    private var pendingImmediateLocalPrompt: QueuedFollowUpPrompt? = null

    private fun bucketFor(instanceUuid: String, cascadeId: String): RemoteSessionBucket {
        val key = RemoteSessionKey(instanceUuid, cascadeId)
        val bucket = remoteSessionBuckets.getOrPut(key) { RemoteSessionBucket() }
        if (remoteSessionBuckets.size > 24) {
            val activeUuid = _state.value.remoteSelectedInstanceUuid
            val activeCid = _state.value.remoteSelectedCascadeId
            val activeKey = if (!activeUuid.isNullOrBlank() && !activeCid.isNullOrBlank()) {
                RemoteSessionKey(activeUuid, activeCid)
            } else null
            val evictKey = remoteSessionBuckets.keys.firstOrNull { it != key && it != activeKey }
            if (evictKey != null) {
                remoteSessionBuckets.remove(evictKey)
            }
        }
        return bucket
    }

    private fun peekBucket(instanceUuid: String?, cascadeId: String?): RemoteSessionBucket? {
        if (instanceUuid.isNullOrBlank() || cascadeId.isNullOrBlank()) return null
        return remoteSessionBuckets[RemoteSessionKey(instanceUuid, cascadeId)]
    }

    private fun cancelActiveRemoteViewJobs() {
        remoteStepsJob?.cancel()
        remoteStepsJob = null
        remoteOlderStepsJob?.cancel()
        remoteOlderStepsJob = null
        remoteDiffsJob?.cancel()
        remoteDiffsJob = null
        remoteUsageJob?.cancel()
        remoteUsageJob = null
        remoteArtifactsJob?.cancel()
        remoteArtifactsJob = null
        remoteFileSizeProbeJob?.cancel()
        remoteFileSizeProbeJob = null
    }

    private val streamBatcher = StreamChunkBatcher(
        scope = scope,
        windowMs = 40L,
        onFlush = { targetSessionId, chunk ->
            _state.update { cur ->
                AgydReducer.reduceDaemonEvent(
                    cur,
                    DaemonEvent.TextDelta(seq = 0L, sessionId = targetSessionId, delta = chunk)
                )
            }
        }
    )

    init {
        scope.launch {
            preferencesRepository.preferencesFlow.collect { prefs ->
                val isFirstEmission = !initialRouteResolved
                initialRouteResolved = true
                val effectivePrefs = prefs.copy(riskPolicyMode = activePolicyMode, daemonEndpointMode = activeDaemonEndpointMode)
                _state.update { cur ->
                    val dest = if (isFirstEmission && effectivePrefs.onboardingCompleted && cur.destination == AppDestination.ONBOARDING) {
                        AppDestination.CHAT
                    } else {
                        cur.destination
                    }
                    val hydratedCfg = cur.sessionConfig.let { cfg ->
                        var next = cfg
                        if (next.availableModels.isEmpty() && effectivePrefs.cachedAvailableModels.isNotEmpty()) {
                            next = next.copy(availableModels = effectivePrefs.cachedAvailableModels)
                        }
                        if (next.availableThoughtLevels.isEmpty() && effectivePrefs.cachedThoughtLevels.isNotEmpty()) {
                            next = next.copy(availableThoughtLevels = effectivePrefs.cachedThoughtLevels)
                        }
                        if (next.currentModelValue.isNullOrBlank() && effectivePrefs.preferredModelValue.isNotBlank()) {
                            val resolvedName = next.availableModels
                                .firstOrNull { it.value == effectivePrefs.preferredModelValue }
                                ?.name
                                ?: effectivePrefs.preferredModelName.ifBlank { effectivePrefs.preferredModelValue }
                            next = next.copy(
                                currentModelValue = effectivePrefs.preferredModelValue,
                                currentModelName = resolvedName
                            )
                        } else if (
                            !next.currentModelValue.isNullOrBlank() &&
                            (next.currentModelName.isNullOrBlank() || next.currentModelName == next.currentModelValue)
                        ) {
                            val resolvedName = next.availableModels
                                .firstOrNull { it.value == next.currentModelValue }
                                ?.name
                            if (!resolvedName.isNullOrBlank()) {
                                next = next.copy(currentModelName = resolvedName)
                            }
                        }
                        if (next.currentThoughtLevel.isNullOrBlank() && effectivePrefs.preferredThoughtLevel.isNotBlank()) {
                            next = next.copy(currentThoughtLevel = effectivePrefs.preferredThoughtLevel)
                        }
                        next
                    }
                    cur.copy(preferences = effectivePrefs, destination = dest, sessionConfig = hydratedCfg)
                }
                if (!bootstrapStarted) {
                    bootstrapStarted = true
                    autoBootstrapRuntime(effectivePrefs)
                }
            }
        }

        scope.launch {
            wsClient.events.collect { event ->
                when (event) {
                    is DaemonEvent.TextDelta -> {
                        val cur = _state.value
                        val explicitSid = event.sessionId?.trim()?.takeIf { it.isNotEmpty() }
                        val isNonCurrentSession = explicitSid != null &&
                            ((cur.currentSessionId != null && explicitSid != cur.currentSessionId) ||
                                (explicitSid == cur.inspectingSubagentId && explicitSid != cur.currentSessionId) ||
                                (explicitSid == cur.backgroundModelProbeSessionId && explicitSid != cur.currentSessionId) ||
                                (cur.currentSessionId == null && !cur.awaitingNewSessionId))
                        if (isNonCurrentSession) {
                            _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        } else {
                            // Tag buffered chunks strictly with their owning sessionId so switching
                            // sessions within the 40ms window can NEVER leak text across sessions.
                            val resolvedKey = explicitSid
                                ?: cur.activeTurn.sessionId?.takeIf { cur.activeTurn.isActive && it.isNotBlank() }
                                ?: cur.loadingLocalSessionId?.takeIf { it.isNotBlank() }
                                ?: cur.currentSessionId
                            streamBatcher.append(resolvedKey, event.delta)
                        }
                    }
                    is DaemonEvent.DiagnosticsReady -> {
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        if (event.ok) {
                            _effects.tryEmit(AgydEffect.ShareDiagnostics(event.jsonPayload))
                        }
                    }
                    is DaemonEvent.WorkspaceMkdirResult -> {
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        if (event.ok && !event.path.isNullOrBlank()) {
                            dispatch(AgydIntent.BrowseDirectory(event.path))
                        }
                    }
                    is DaemonEvent.Connected -> {
                        reconnectJob?.cancel()
                        reconnectJob = null
                        modelProbeAttemptedThisConnection = false
                        streamBatcher.flushNow()
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        wsClient.sendSetPolicyMode(
                            mode = _state.value.preferences.riskPolicyMode.toDaemonWireValue(),
                            sessionId = _state.value.currentSessionId
                        )
                        wsClient.requestSessionList()
                        dispatch(AgydIntent.RefreshExtensions)
                        if (_state.value.preferences.geminiApiKey.isBlank()) {
                            // Silently pre-warm the daemon's 90s QuotaCache so opening quota details is instant.
                            wsClient.requestAccountUsage(forceRefresh = false)
                        }
                        if (_state.value.preferences.backgroundKeepAliveEnabled) {
                            _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                            if (!keepAliveAppliedOnce) {
                                keepAliveAppliedOnce = true
                                scope.launch {
                                    val res = runtimeManager.applyRootKeepAlive()
                                    if (_state.value.preferences.backgroundKeepAliveEnabled) {
                                        _state.update { it.copy(keepAliveStatus = res.detail) }
                                    }
                                }
                            } else {
                                scope.launch {
                                    runtimeManager.reinforceBackgroundProtection(immediateOnly = true)
                                }
                            }
                        } else {
                            _effects.tryEmit(AgydEffect.ToggleKeepAliveService(false))
                        }
                    }
                    is DaemonEvent.Disconnected -> {
                        localPromptDispatchInFlight = false
                        appliedPreferredConfigSessions.clear()
                        inFlightLocalLoadSessionIds.clear()
                        modelProbeAttemptedThisConnection = false
                        streamBatcher.flushNow()
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        if (_state.value.preferences.onboardingCompleted) {
                            scheduleAutoReconnect()
                        }
                    }
                    is DaemonEvent.SessionsLoaded -> {
                        streamBatcher.flushNow()
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        if (_state.value.sessionConfig.availableModels.isEmpty()) {
                            probeLocalModelCatalogIfNeeded(force = false)
                        }
                    }
                    is DaemonEvent.SessionConfigUpdated -> {
                        streamBatcher.flushNow()
                        val wasBackgroundProbe = _state.value.backgroundModelProbeSessionId != null &&
                            _state.value.currentSessionId == null &&
                            (event.sessionId == null || event.sessionId == _state.value.backgroundModelProbeSessionId)
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        if (event.config.availableModels.isNotEmpty() || event.config.availableThoughtLevels.isNotEmpty()) {
                            scope.launch {
                                preferencesRepository.setCachedSessionCatalog(
                                    models = event.config.availableModels,
                                    thoughtLevels = event.config.availableThoughtLevels
                                )
                            }
                        }
                        if (!wasBackgroundProbe) {
                            val sid = event.sessionId?.takeIf { it.isNotBlank() } ?: _state.value.currentSessionId
                            if (!sid.isNullOrBlank()) {
                                applyPreferredConfigToSession(sid)
                            }
                        }
                    }
                    else -> {
                        if (event is DaemonEvent.TurnStatusUpdated || event is DaemonEvent.ErrorNotice) {
                            localPromptDispatchInFlight = false
                        }
                        if (event is DaemonEvent.SessionLoadCompleted) {
                            inFlightLocalLoadSessionIds.remove(event.sessionId)
                        }
                        val prevSid = _state.value.currentSessionId
                        val wasLocalTurnActive = _state.value.activeTurn.isActive
                        streamBatcher.flushNow()
                        _state.update { AgydReducer.reduceDaemonEvent(it, event) }
                        val newSid = _state.value.currentSessionId
                        if (prevSid.isNullOrBlank() && !newSid.isNullOrBlank()) {
                            sessionPolicyModes.putIfAbsent(newSid, activePolicyMode)
                            wsClient.sendSetPolicyMode(
                                mode = activePolicyMode.toDaemonWireValue(),
                                sessionId = newSid
                            )
                            applyPreferredConfigToSession(newSid)
                        }
                        if (event is DaemonEvent.TurnStatusUpdated &&
                            wasLocalTurnActive &&
                            !event.activeTurn.isActive
                        ) {
                            val immediate = pendingImmediateLocalPrompt
                            if (immediate != null) {
                                pendingImmediateLocalPrompt = null
                                suppressAutoQueueDrain = false
                                dispatchLocalPromptNow(
                                    rawText = immediate.text,
                                    attachments = immediate.attachments,
                                    targetSessionId = immediate.sessionId ?: event.activeTurn.sessionId ?: _state.value.currentSessionId
                                )
                            } else if (suppressAutoQueueDrain) {
                                suppressAutoQueueDrain = false
                            } else {
                                drainNextQueuedLocalPrompt(event.activeTurn.sessionId ?: _state.value.currentSessionId)
                            }
                        }
                    }
                }
            }
        }
    }

    fun dispatch(intent: AgydIntent) {
        when (intent) {
            is AgydIntent.Navigate -> {
                val hasCreds = if (intent.destination == AppDestination.SETTINGS) {
                    runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(_state.value.remoteHasCredentials)
                } else {
                    _state.value.remoteHasCredentials
                }
                _state.update { cur ->
                    val target = if (intent.destination == AppDestination.ONBOARDING && cur.preferences.onboardingCompleted) {
                        cur.destination.takeUnless { it == AppDestination.ONBOARDING } ?: AppDestination.CHAT
                    } else {
                        intent.destination
                    }
                    cur.copy(
                        destination = target,
                        drawerOpen = false,
                        remoteHasCredentials = hasCreds
                    )
                }
            }
            is AgydIntent.OpenExtensions -> {
                _state.update {
                    it.copy(
                        destination = AppDestination.EXTENSIONS,
                        extensionsTab = intent.tab,
                        drawerOpen = false
                    )
                }
                dispatch(AgydIntent.RefreshExtensions)
            }
            AgydIntent.OpenTokenHeatmap -> {
                val cur = _state.value
                val defaultSource = if (cur.controlMode == ControlMode.REMOTE) {
                    TokenHeatmapSource.REMOTE
                } else {
                    TokenHeatmapSource.LOCAL
                }
                val cachedSummary = tokenHeatmapSummaryCache[defaultSource to cur.tokenHeatmapRange]
                val cacheIsFresh = cachedSummary != null &&
                    (System.currentTimeMillis() - cachedSummary.updatedAtMs) < 120_000L
                _state.update {
                    it.copy(
                        destination = AppDestination.TOKEN_HEATMAP,
                        drawerOpen = false,
                        tokenHeatmapSource = defaultSource,
                        tokenHeatmapSummary = cachedSummary,
                        tokenHeatmapSelectedDate = resolveDefaultHeatmapDate(cachedSummary, null),
                        isLoadingTokenHeatmap = !cacheIsFresh,
                        tokenHeatmapError = null,
                        tokenHeatmapProgressText = null
                    )
                }
                if (!cacheIsFresh) {
                    loadTokenHeatmap(
                        source = defaultSource,
                        range = cur.tokenHeatmapRange,
                        force = false
                    )
                }
            }
            is AgydIntent.RefreshTokenHeatmap -> {
                val cur = _state.value
                loadTokenHeatmap(
                    source = cur.tokenHeatmapSource,
                    range = cur.tokenHeatmapRange,
                    force = intent.force
                )
            }
            is AgydIntent.SetTokenHeatmapSource -> {
                val cur = _state.value
                if (cur.tokenHeatmapSource == intent.source && cur.tokenHeatmapSummary != null && !cur.isLoadingTokenHeatmap) {
                    return
                }
                val cachedSummary = tokenHeatmapSummaryCache[intent.source to cur.tokenHeatmapRange]
                val cacheIsFresh = cachedSummary != null &&
                    (System.currentTimeMillis() - cachedSummary.updatedAtMs) < 120_000L
                if (cacheIsFresh) {
                    tokenHeatmapJob?.cancel()
                    tokenHeatmapRequestSeq.incrementAndGet()
                }
                _state.update {
                    it.copy(
                        tokenHeatmapSource = intent.source,
                        tokenHeatmapSummary = cachedSummary,
                        tokenHeatmapSelectedDate = resolveDefaultHeatmapDate(cachedSummary, null),
                        isLoadingTokenHeatmap = !cacheIsFresh,
                        tokenHeatmapError = null,
                        tokenHeatmapProgressText = null
                    )
                }
                if (!cacheIsFresh) {
                    loadTokenHeatmap(
                        source = intent.source,
                        range = cur.tokenHeatmapRange,
                        force = false
                    )
                }
            }
            is AgydIntent.SetTokenHeatmapRange -> {
                val cur = _state.value
                if (cur.tokenHeatmapRange == intent.range && cur.tokenHeatmapSummary != null && !cur.isLoadingTokenHeatmap) {
                    return
                }
                val cachedSummary = tokenHeatmapSummaryCache[cur.tokenHeatmapSource to intent.range]
                val cacheIsFresh = cachedSummary != null &&
                    (System.currentTimeMillis() - cachedSummary.updatedAtMs) < 120_000L
                if (cacheIsFresh) {
                    tokenHeatmapJob?.cancel()
                    tokenHeatmapRequestSeq.incrementAndGet()
                }
                _state.update {
                    it.copy(
                        tokenHeatmapRange = intent.range,
                        tokenHeatmapSummary = cachedSummary,
                        tokenHeatmapSelectedDate = resolveDefaultHeatmapDate(cachedSummary, cur.tokenHeatmapSelectedDate),
                        isLoadingTokenHeatmap = !cacheIsFresh,
                        tokenHeatmapError = null,
                        tokenHeatmapProgressText = null
                    )
                }
                if (!cacheIsFresh) {
                    loadTokenHeatmap(
                        source = cur.tokenHeatmapSource,
                        range = intent.range,
                        force = false
                    )
                }
            }
            is AgydIntent.SelectTokenHeatmapDate -> {
                _state.update { it.copy(tokenHeatmapSelectedDate = intent.dateIso) }
            }
            is AgydIntent.SetControlMode -> {
                val hasCreds = runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(false)
                _state.update {
                    it.copy(
                        controlMode = intent.mode,
                        remoteHasCredentials = hasCreds,
                        remoteError = null
                    )
                }
                if (intent.mode == ControlMode.REMOTE) {
                    if (_state.value.preferences.backgroundKeepAliveEnabled) {
                        _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                        if (!keepAliveAppliedOnce) {
                            keepAliveAppliedOnce = true
                            scope.launch {
                                val res = runtimeManager.applyRootKeepAlive()
                                if (_state.value.preferences.backgroundKeepAliveEnabled) {
                                    _state.update { it.copy(keepAliveStatus = res.detail) }
                                }
                            }
                        }
                    }
                    if (hasCreds) {
                        val cur = _state.value
                        val discoveryFresh = (System.currentTimeMillis() - lastRemoteDiscoveryAtMs) < 60_000L
                        val inFlightPrewarm = remoteDiscoveryDeferred?.takeIf { it.isActive }
                        if (inFlightPrewarm != null) {
                            _state.update { it.copy(remoteIsLoadingHosts = it.remoteInstances.isEmpty(), remoteIsLoadingSessions = it.remoteSessions.isEmpty(), remoteIsLoading = true) }
                            scope.launch {
                                inFlightPrewarm.await()
                                val latest = _state.value
                                val uuid = latest.remoteSelectedInstanceUuid
                                val cid = latest.remoteSelectedCascadeId ?: latest.remoteSessions.firstOrNull()?.cascadeId
                                _state.update { st ->
                                    st.copy(
                                        remoteSelectedCascadeId = st.remoteSelectedCascadeId ?: cid,
                                        remoteIsLoadingHosts = false,
                                        remoteIsLoadingSessions = false,
                                        remoteIsLoading = st.remoteIsLoadingSteps
                                    )
                                }
                                if (!uuid.isNullOrBlank() && !cid.isNullOrBlank() && latest.remoteTimeline.isEmpty()) {
                                    loadRemoteSteps(uuid, cid, showSpinner = true, incremental = false)
                                    loadRemoteTrajectoryFileDiffs(uuid, cid)
                                    loadRemoteSessionUsage(uuid, cid, force = false)
                                }
                            }
                        } else if (cur.remoteInstances.isNotEmpty() && cur.remoteSessions.isNotEmpty()) {
                            val uuid = cur.remoteSelectedInstanceUuid
                            val cid = cur.remoteSelectedCascadeId ?: cur.remoteSessions.firstOrNull()?.cascadeId
                            if (cur.remoteSelectedCascadeId == null && cid != null) {
                                _state.update { it.copy(remoteSelectedCascadeId = cid) }
                            }
                            if (!uuid.isNullOrBlank()) {
                                if (!discoveryFresh) {
                                    refreshRemoteSessionsSilent(uuid)
                                }
                                if (!cid.isNullOrBlank()) {
                                    val needsInitialLoad = cur.remoteTimeline.isEmpty() && peekBucket(uuid, cid) == null
                                    loadRemoteSteps(uuid, cid, showSpinner = needsInitialLoad, incremental = !needsInitialLoad)
                                    if (needsInitialLoad) {
                                        loadRemoteTrajectoryFileDiffs(uuid, cid)
                                    }
                                    loadRemoteSessionUsage(uuid, cid, force = false)
                                }
                            }
                        } else {
                            refreshRemoteInstances()
                        }
                    }
                    startRemotePolling()
                } else if (!hasAnyActiveRemoteWork(_state.value)) {
                    remotePollJob?.cancel()
                    remotePollJob = null
                }
            }
            is AgydIntent.SetDaemonEndpointMode -> scope.launch {
                val cur = _state.value
                val targetMode = intent.mode
                val modeChanged = cur.preferences.daemonEndpointMode != targetMode
                if (cur.controlMode != ControlMode.LOCAL) {
                    _state.update { it.copy(controlMode = ControlMode.LOCAL, remoteError = null) }
                    if (!hasAnyActiveRemoteWork(_state.value)) {
                        remotePollJob?.cancel()
                        remotePollJob = null
                    }
                }
                if (modeChanged) {
                    reconnectJob?.cancel()
                    reconnectJob = null
                    streamBatcher.flushNow()
                    wsClient.disconnect()
                    wsClient.resetSequenceState()
                    localPromptDispatchInFlight = false
                    appliedPreferredConfigSessions.clear()
                    inFlightLocalLoadSessionIds.clear()
                    modelProbeAttemptedThisConnection = false
                    activeDaemonEndpointMode = targetMode
                    preferencesRepository.setDaemonEndpointMode(targetMode)
                    _state.update { st ->
                        st.copy(
                            preferences = st.preferences.copy(daemonEndpointMode = targetMode),
                            contextWindow = null,
                            turnUsage = null,
                            sessionUsage = null,
                            workspaceArtifacts = emptyList(),
                            mentionEntries = emptyList(),
                            browsingChildDirs = emptyList(),
                            isLoadingArtifacts = false,
                            isLoadingMentions = false,
                            isLoadingBrowserDirs = false,
                            connectionState = DaemonConnectionState.DISCONNECTED,
                            sessions = emptyList(),
                            sessionTimelines = emptyMap(),
                            timeline = emptyList(),
                            currentSessionId = null,
                            awaitingNewSessionId = false,
                            loadingLocalSessionId = null,
                            isLoadingLocalSessions = false,
                            activeTurn = ActiveTurnStatus(),
                            modelPhase = ModelActivityPhase.IDLE,
                            activeToolTitle = null,
                            pendingApprovals = emptyList(),
                            bannerMessage = null
                        )
                    }
                    dispatch(AgydIntent.StartAndConnectDaemon)
                } else if (_state.value.connectionState == DaemonConnectionState.DISCONNECTED) {
                    dispatch(AgydIntent.StartAndConnectDaemon)
                }
            }
            is AgydIntent.SaveRemoteDaemonConfig -> scope.launch {
                preferencesRepository.setRemoteDaemonConfig(
                    url = intent.url,
                    token = intent.token,
                    workDir = intent.workDir
                )
                _state.update { st ->
                    st.copy(
                        preferences = st.preferences.copy(
                            remoteDaemonUrl = intent.url.trim(),
                            remoteDaemonToken = intent.token.trim(),
                            remoteDaemonWorkDir = intent.workDir.trim()
                        ),
                        remoteDaemonTestStatus = null
                    )
                }
                if (_state.value.preferences.isRemotePcDaemon) {
                    reconnectJob?.cancel()
                    reconnectJob = null
                    wsClient.disconnect()
                    wsClient.resetSequenceState()
                    _state.update { it.copy(connectionState = DaemonConnectionState.DISCONNECTED, bannerMessage = null) }
                    dispatch(AgydIntent.StartAndConnectDaemon)
                }
            }
            is AgydIntent.ApplyRemotePairingUri -> scope.launch {
                val parsed = parseRemotePairingUri(intent.rawUri)
                if (parsed == null) {
                    _state.update {
                        it.copy(
                            remoteDaemonTestStatus = "配对二维码格式无效（需要 agyd://pair?url=...&token=...）",
                            bannerMessage = "配对二维码格式无效"
                        )
                    }
                    return@launch
                }
                val (pairUrl, pairToken, pairWorkDir) = parsed
                preferencesRepository.setRemoteDaemonConfig(
                    url = pairUrl,
                    token = pairToken,
                    workDir = pairWorkDir
                )
                if (intent.autoSwitchToRemotePc) {
                    activeDaemonEndpointMode = DaemonEndpointMode.REMOTE_PC
                    preferencesRepository.setDaemonEndpointMode(DaemonEndpointMode.REMOTE_PC)
                }
                reconnectJob?.cancel()
                reconnectJob = null
                streamBatcher.flushNow()
                wsClient.disconnect()
                wsClient.resetSequenceState()
                localPromptDispatchInFlight = false
                appliedPreferredConfigSessions.clear()
                inFlightLocalLoadSessionIds.clear()
                modelProbeAttemptedThisConnection = false
                _state.update { st ->
                    st.copy(
                        controlMode = if (intent.autoSwitchToRemotePc) ControlMode.LOCAL else st.controlMode,
                        destination = if (intent.autoSwitchToRemotePc) AppDestination.CHAT else st.destination,
                        preferences = st.preferences.copy(
                            daemonEndpointMode = if (intent.autoSwitchToRemotePc) DaemonEndpointMode.REMOTE_PC else st.preferences.daemonEndpointMode,
                            remoteDaemonUrl = pairUrl,
                            remoteDaemonToken = pairToken,
                            remoteDaemonWorkDir = pairWorkDir
                        ),
                        connectionState = DaemonConnectionState.DISCONNECTED,
                        sessions = emptyList(),
                        sessionTimelines = emptyMap(),
                        timeline = emptyList(),
                        currentSessionId = null,
                        awaitingNewSessionId = false,
                        loadingLocalSessionId = null,
                        isLoadingLocalSessions = false,
                        activeTurn = ActiveTurnStatus(),
                        modelPhase = ModelActivityPhase.IDLE,
                        activeToolTitle = null,
                        pendingApprovals = emptyList(),
                        remoteDaemonTestStatus = "扫码配对成功，正在连接...",
                        bannerMessage = null
                    )
                }
                dispatch(AgydIntent.StartAndConnectDaemon)
            }
            is AgydIntent.TestRemoteDaemonConnection -> scope.launch {
                _state.update {
                    it.copy(isTestingRemoteDaemon = true, remoteDaemonTestStatus = "正在测试连接...")
                }
                val res = wsClient.probeRemoteDaemonStatus(
                    rawUrl = intent.url,
                    bearerToken = intent.token,
                    timeoutMs = 5_000L
                )
                res.fold(
                    onSuccess = { hello ->
                        _state.update {
                            it.copy(
                                isTestingRemoteDaemon = false,
                                remoteDaemonTestStatus = "连接成功 · agyd v${hello.daemonVersion} (协议 v${hello.daemonProtocolVersion})"
                            )
                        }
                    },
                    onFailure = { err ->
                        _state.update {
                            it.copy(
                                isTestingRemoteDaemon = false,
                                remoteDaemonTestStatus = "连接失败：${err.message ?: "未知错误"}"
                            )
                        }
                    }
                )
            }
            AgydIntent.RefreshRemoteInstances -> refreshRemoteInstances()
            is AgydIntent.SelectRemoteInstance -> {
                cancelActiveRemoteViewJobs()
                remoteModelJob?.cancel()
                remoteModelCatalog = null
                pendingRemoteDraftSendToken = null
                remoteSessionBuckets.clear()
                remoteInteractionMap.clear()
                dismissedRemoteApprovalIds.clear()
                _state.update {
                    it.copy(
                        remoteSelectedInstanceUuid = intent.uuid,
                        remoteSelectedCascadeId = null,
                        remoteSessions = emptyList(),
                        remoteTimeline = emptyList(),
                        remoteContextWindow = null,
                        remoteTurnUsage = null,
                        remoteSessionUsage = null,
                        remoteSessionConfig = SessionConfigState(),
                        remoteSelectedModelOverride = null,
                        remoteAccountQuota = null,
                        remoteAccountQuotaError = null,
                        remotePendingAttachments = emptyList(),
                        isStagingRemoteAttachment = false,
                        remoteWorkspaceArtifacts = emptyList(),
                        remoteIsLoadingArtifacts = false,
                        remotePendingApprovals = emptyList(),
                        remoteBackgroundTasks = emptyList(),
                        remoteWindowStartIndex = 0,
                        remoteWindowEndIndex = 0,
                        remoteIsLoadingOlderSteps = false,
                        remoteOlderLoadError = null,
                        remotePollingParked = false,
                        remoteIsLoadingSessions = true,
                        remoteIsLoadingSteps = false,
                        remoteIsLoading = true,
                        remoteError = null
                    )
                }
                loadRemoteSessions(intent.uuid)
                loadRemoteModelCatalog(intent.uuid)
            }
            is AgydIntent.SelectRemoteSession -> {
                val cur = _state.value
                val uuid = cur.remoteSelectedInstanceUuid ?: return
                pendingRemoteDraftSendToken = null
                remoteLastActivityAtMs = System.currentTimeMillis()

                // 1. Tapping the already-open session: never wipe or show spinner, just close drawer & silently sync tail.
                val currentBucket = peekBucket(uuid, intent.cascadeId)
                if (intent.cascadeId == cur.remoteSelectedCascadeId &&
                    (cur.remoteTimeline.isNotEmpty() || currentBucket?.stepsByIndex?.isNotEmpty() == true)
                ) {
                    _state.update { it.copy(drawerOpen = false, remoteError = null) }
                    loadRemoteSteps(uuid, intent.cascadeId, showSpinner = false, incremental = true)
                    loadRemoteSessionUsage(uuid, intent.cascadeId, force = false)
                    startRemotePolling()
                    return
                }

                // 2. Sync current UI fields into the outgoing session's isolated bucket before switching.
                syncCurrentUiToRemoteBucket()

                // 3. Restoring a previously visited session from its isolated bucket: instant switch + silent tail sync.
                if (projectRemoteBucketToUi(uuid, intent.cascadeId, closeDrawer = true)) {
                    loadRemoteSteps(uuid, intent.cascadeId, showSpinner = false, incremental = true)
                    loadRemoteSessionUsage(uuid, intent.cascadeId, force = false)
                    startRemotePolling()
                    return
                }

                // 4. First time loading this session: cancel previous foreground jobs & fetch initial window.
                cancelActiveRemoteViewJobs()
                _state.update {
                    it.copy(
                        remoteSelectedCascadeId = intent.cascadeId,
                        remoteTimeline = emptyList(),
                        remoteContextWindow = null,
                        remoteTurnUsage = null,
                        remoteSessionUsage = null,
                        remoteSelectedModelOverride = null,
                        remoteWorkspaceArtifacts = emptyList(),
                        remoteIsLoadingArtifacts = false,
                        remotePendingApprovals = emptyList(),
                        remoteBackgroundTasks = emptyList(),
                        remoteWindowStartIndex = 0,
                        remoteWindowEndIndex = 0,
                        remoteIsLoadingOlderSteps = false,
                        remoteOlderLoadError = null,
                        remotePollingParked = false,
                        remoteIsLoadingSteps = true,
                        remoteIsLoading = true,
                        drawerOpen = false,
                        remoteError = null
                    )
                }
                loadRemoteSteps(uuid, intent.cascadeId, showSpinner = true, incremental = false)
                loadRemoteTrajectoryFileDiffs(uuid, intent.cascadeId)
                loadRemoteSessionUsage(uuid, intent.cascadeId, force = true)
                startRemotePolling()
            }
            AgydIntent.LoadOlderRemoteMessages -> loadOlderRemoteSteps()
            AgydIntent.RefreshRemoteUsage -> {
                refreshRemoteUsage(forceRefresh = false)
            }
            AgydIntent.ForceRefreshRemoteUsage -> {
                refreshRemoteUsage(forceRefresh = true)
            }
            is AgydIntent.SelectRemoteModel -> {
                val catalog = remoteModelCatalog
                _state.update { cur ->
                    if (catalog != null && catalog.families.isNotEmpty()) {
                        val (cfg, rawEnum) = catalog.resolveConfig(
                            rawModelOrFamilyKey = intent.modelValue,
                            preferredEffort = cur.remoteSessionConfig.currentThoughtLevel
                        )
                        cur.copy(
                            remoteSelectedModelOverride = rawEnum,
                            remoteSessionConfig = cfg
                        )
                    } else {
                        val label = cur.remoteSessionConfig.availableModels
                            .firstOrNull { it.value == intent.modelValue }
                            ?.name
                            ?: intent.modelValue
                        cur.copy(
                            remoteSelectedModelOverride = intent.modelValue,
                            remoteSessionConfig = cur.remoteSessionConfig.copy(
                                currentModelValue = intent.modelValue,
                                currentModelName = label
                            )
                        )
                    }
                }
            }
            is AgydIntent.SelectRemoteThoughtLevel -> {
                val catalog = remoteModelCatalog ?: return
                _state.update { cur ->
                    val currentFamilyOrRaw = cur.remoteSessionConfig.currentModelValue
                        ?: cur.remoteSelectedModelOverride
                    val (cfg, rawEnum) = catalog.resolveConfig(
                        rawModelOrFamilyKey = currentFamilyOrRaw,
                        preferredEffort = intent.levelValue
                    )
                    cur.copy(
                        remoteSelectedModelOverride = rawEnum,
                        remoteSessionConfig = cfg
                    )
                }
            }
            is AgydIntent.SetRemoteApprovalMode -> {
                _state.update { it.copy(remoteApprovalMode = intent.mode) }
            }
            AgydIntent.RefreshRemoteWorkspaceArtifacts -> refreshRemoteWorkspaceArtifacts()
            is AgydIntent.OpenRemoteArtifactPreview -> openRemoteArtifactPreview(
                path = intent.path,
                name = intent.name,
                sourceCardId = intent.sourceCardId,
                forceFresh = false
            )
            is AgydIntent.DeleteRemoteSession -> scope.launch {
                val uuid = _state.value.remoteSelectedInstanceUuid ?: return@launch
                AntigravityRemoteClient.deleteSession(uuid, intent.cascadeId)
                    .onSuccess {
                        remoteSessionBuckets.remove(RemoteSessionKey(uuid, intent.cascadeId))
                        _state.update { cur ->
                            val deletingCurrent = cur.remoteSelectedInstanceUuid == uuid &&
                                cur.remoteSelectedCascadeId == intent.cascadeId
                            if (deletingCurrent) {
                                cancelActiveRemoteViewJobs()
                            }
                            cur.copy(
                                remoteSessions = cur.remoteSessions.filterNot { it.cascadeId == intent.cascadeId },
                                remoteSelectedCascadeId = if (deletingCurrent) null else cur.remoteSelectedCascadeId,
                                remoteTimeline = if (deletingCurrent) emptyList() else cur.remoteTimeline,
                                remoteContextWindow = if (deletingCurrent) null else cur.remoteContextWindow,
                                remoteTurnUsage = if (deletingCurrent) null else cur.remoteTurnUsage,
                                remoteSessionUsage = if (deletingCurrent) null else cur.remoteSessionUsage,
                                remoteWorkspaceArtifacts = if (deletingCurrent) emptyList() else cur.remoteWorkspaceArtifacts,
                                remoteBackgroundTasks = if (deletingCurrent) emptyList() else cur.remoteBackgroundTasks,
                                remotePendingApprovals = if (deletingCurrent) emptyList() else cur.remotePendingApprovals,
                                remoteWindowStartIndex = if (deletingCurrent) 0 else cur.remoteWindowStartIndex,
                                remoteWindowEndIndex = if (deletingCurrent) 0 else cur.remoteWindowEndIndex
                            )
                        }
                    }
                    .onFailure { err ->
                        _state.update { it.copy(remoteError = err.message ?: "删除远程会话失败") }
                    }
            }
            is AgydIntent.SetShowRemoteLoginDialog -> _state.update {
                it.copy(showRemoteLoginDialog = intent.show)
            }
            AgydIntent.OnRemoteCredentialsCaptured -> {
                val hasCreds = runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(false)
                _state.update {
                    it.copy(
                        showRemoteLoginDialog = false,
                        remoteHasCredentials = hasCreds,
                        remoteError = null
                    )
                }
                if (hasCreds) {
                    if (_state.value.preferences.backgroundKeepAliveEnabled) {
                        _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                        if (!keepAliveAppliedOnce) {
                            keepAliveAppliedOnce = true
                            scope.launch {
                                val res = runtimeManager.applyRootKeepAlive()
                                if (_state.value.preferences.backgroundKeepAliveEnabled) {
                                    _state.update { it.copy(keepAliveStatus = res.detail) }
                                }
                            }
                        }
                    }
                    refreshRemoteInstances()
                    startRemotePolling()
                }
            }
            AgydIntent.SignOutRemote -> {
                remotePollJob?.cancel()
                remotePollJob = null
                cancelActiveRemoteViewJobs()
                remoteModelJob?.cancel()
                pendingRemoteDraftSendToken = null
                remoteSessionBuckets.clear()
                remoteInteractionMap.clear()
                dismissedRemoteApprovalIds.clear()
                remoteModelCatalog = null
                remoteDiscoveryDeferred?.cancel()
                remoteDiscoveryDeferred = null
                remoteHeatmapPrewarmJob?.cancel()
                remoteHeatmapPrewarmJob = null
                lastRemoteDiscoveryAtMs = 0L
                remoteSessionHeatmapCache.clear()
                tokenHeatmapSummaryCache.keys.removeIf { it.first != TokenHeatmapSource.LOCAL }
                scope.launch { runtimeManager.clearRemoteHeatmapCache() }
                AntigravityRemoteClient.clearCredentials {
                    _state.update {
                        it.copy(
                            remoteHasCredentials = false,
                            remoteInstances = emptyList(),
                            remoteSelectedInstanceUuid = null,
                            remoteSessions = emptyList(),
                            remoteSelectedCascadeId = null,
                            remoteBackgroundTasks = emptyList(),
                            remoteWindowStartIndex = 0,
                            remoteWindowEndIndex = 0,
                            remoteIsLoadingOlderSteps = false,
                            remoteOlderLoadError = null,
                            remotePollingParked = false,
                            remoteIsLoading = false,
                            remoteIsLoadingHosts = false,
                            remoteIsLoadingSessions = false,
                            remoteIsLoadingSteps = false,
                            remoteTimeline = emptyList(),
                            remoteContextWindow = null,
                            remoteTurnUsage = null,
                            remoteSessionUsage = null,
                            remoteSessionConfig = SessionConfigState(),
                            remoteSelectedModelOverride = null,
                            remoteAccountQuota = null,
                            remoteAccountQuotaError = null,
                            remotePendingAttachments = emptyList(),
                            isStagingRemoteAttachment = false,
                            remoteWorkspaceArtifacts = emptyList(),
                            remoteIsLoadingArtifacts = false,
                            remoteError = null
                        )
                    }
                }
            }
            is AgydIntent.SetDrawerOpen -> _state.update { it.copy(drawerOpen = intent.open) }
            is AgydIntent.UpdateInputDraft -> _state.update { it.copy(inputDraft = intent.text) }
            AgydIntent.DismissBanner -> _state.update { it.copy(bannerMessage = null) }
            is AgydIntent.ToggleToolCard -> _state.update { AgydReducer.toggleToolCard(it, intent.cardId) }
            is AgydIntent.ToggleThinkingBlock -> _state.update { AgydReducer.toggleThinkingBlock(it, intent.blockId) }
            is AgydIntent.OpenFullScreenImage -> _state.update { it.copy(fullScreenScreenshot = intent.card) }
            is AgydIntent.SelectSession -> scope.launch {
                streamBatcher.flushNow()
                var needsLoad = false
                var targetWorkDir = _state.value.preferences.effectiveLocalWorkDir
                val targetMode = sessionPolicyModes[intent.sessionId] ?: RiskPolicyMode.ASK
                activePolicyMode = targetMode
                _state.update { cur ->
                    val saved = if (!cur.currentSessionId.isNullOrBlank()) {
                        cur.sessionTimelines + (cur.currentSessionId to cur.timeline)
                    } else {
                        cur.sessionTimelines
                    }
                    val cached = saved[intent.sessionId].orEmpty()
                    val wasBackgroundProbe = cur.backgroundModelProbeSessionId == intent.sessionId
                    val alreadyInFlight = intent.sessionId in inFlightLocalLoadSessionIds
                    needsLoad = cached.isEmpty() && !wasBackgroundProbe && !alreadyInFlight
                    targetWorkDir = cur.sessions
                        .firstOrNull { it.sessionId == intent.sessionId }
                        ?.workDir
                        ?.takeIf { it.isNotBlank() }
                        ?: cur.preferences.effectiveLocalWorkDir
                    val isTargetTurnActive = cur.activeTurn.isActive &&
                        cur.activeTurn.sessionId == intent.sessionId
                    cur.copy(
                        currentSessionId = intent.sessionId,
                        awaitingNewSessionId = false,
                        loadingLocalSessionId = if (needsLoad || alreadyInFlight) intent.sessionId else null,
                        backgroundModelProbeSessionId = if (wasBackgroundProbe) null else cur.backgroundModelProbeSessionId,
                        modelPhase = if (isTargetTurnActive) {
                            cur.modelPhase.takeIf { it != ModelActivityPhase.IDLE } ?: ModelActivityPhase.WAITING
                        } else {
                            ModelActivityPhase.IDLE
                        },
                        activeToolTitle = if (isTargetTurnActive) cur.activeToolTitle else null,
                        sessionTimelines = saved,
                        timeline = cached,
                        contextWindow = cur.sessionContextWindows[intent.sessionId],
                        turnUsage = cur.sessionTurnUsages[intent.sessionId],
                        sessionUsage = cur.sessionUsages[intent.sessionId],
                        workspaceArtifacts = emptyList(),
                        drawerOpen = false,
                        preferences = cur.preferences.copy(riskPolicyMode = targetMode)
                    )
                }
                wsClient.sendSetPolicyMode(
                    mode = targetMode.toDaemonWireValue(),
                    sessionId = intent.sessionId
                )
                if (needsLoad) {
                    inFlightLocalLoadSessionIds += intent.sessionId
                    val reqId = wsClient.requestSessionLoad(intent.sessionId, targetWorkDir)
                    if (reqId == null) {
                        inFlightLocalLoadSessionIds.remove(intent.sessionId)
                        _state.update {
                            if (it.loadingLocalSessionId == intent.sessionId) it.copy(loadingLocalSessionId = null) else it
                        }
                    }
                }
                wsClient.requestSessionUsage(intent.sessionId)
            }
            AgydIntent.NewSession -> {
                if (_state.value.controlMode == ControlMode.REMOTE) {
                    syncCurrentUiToRemoteBucket()
                    cancelActiveRemoteViewJobs()
                    pendingRemoteDraftSendToken = null
                    _state.update {
                        it.copy(
                            remoteSelectedCascadeId = null,
                            remoteTimeline = emptyList(),
                            remoteContextWindow = null,
                            remoteTurnUsage = null,
                            remoteSessionUsage = null,
                            remoteWorkspaceArtifacts = emptyList(),
                            remoteIsLoadingArtifacts = false,
                            remotePendingApprovals = emptyList(),
                            remoteBackgroundTasks = emptyList(),
                            remoteWindowStartIndex = 0,
                            remoteWindowEndIndex = 0,
                            remoteIsLoadingOlderSteps = false,
                            remoteOlderLoadError = null,
                            remoteIsLoadingSteps = false,
                            remoteIsLoading = it.remoteIsLoadingHosts || it.remoteIsLoadingSessions,
                            remotePollingParked = false,
                            remoteError = null,
                            drawerOpen = false
                        )
                    }
                    return
                }
                scope.launch {
                    streamBatcher.flushNow()
                    activePolicyMode = RiskPolicyMode.ASK
                    _state.update { cur ->
                        val saved = if (!cur.currentSessionId.isNullOrBlank()) {
                            cur.sessionTimelines + (cur.currentSessionId to cur.timeline)
                        } else {
                            cur.sessionTimelines
                        }
                        cur.copy(
                            currentSessionId = null,
                            awaitingNewSessionId = false,
                            loadingLocalSessionId = null,
                            modelPhase = ModelActivityPhase.IDLE,
                            activeToolTitle = null,
                            sessionTimelines = saved,
                            timeline = emptyList(),
                            contextWindow = null,
                            turnUsage = null,
                            sessionUsage = null,
                            drawerOpen = false,
                            preferences = cur.preferences.copy(riskPolicyMode = RiskPolicyMode.ASK)
                        )
                    }
                    wsClient.sendSetPolicyMode(
                        mode = RiskPolicyMode.ASK.toDaemonWireValue(),
                        sessionId = null
                    )
                }
            }

            is AgydIntent.RenameSession -> scope.launch {
                val sid = intent.sessionId.trim()
                val newTitle = intent.newTitle.trim()
                if (sid.isEmpty() || newTitle.isEmpty()) return@launch
                preferencesRepository.renameSession(sid, newTitle)
                _state.update { cur ->
                    cur.copy(
                        sessions = cur.sessions.map { s ->
                            if (s.sessionId == sid) s.copy(title = newTitle) else s
                        }
                    )
                }
            }

            is AgydIntent.ToggleArchiveSession -> scope.launch {
                val sid = intent.sessionId.trim()
                if (sid.isEmpty()) return@launch
                preferencesRepository.setSessionArchived(sid, intent.archived)
                _state.update { cur ->
                    val nextArchived = if (intent.archived) {
                        cur.preferences.archivedSessionIds + sid
                    } else {
                        cur.preferences.archivedSessionIds - sid
                    }
                    cur.copy(
                        preferences = cur.preferences.copy(archivedSessionIds = nextArchived)
                    )
                }
            }

            is AgydIntent.DeleteSession -> scope.launch {
                val sid = intent.sessionId.trim()
                if (sid.isEmpty()) return@launch
                preferencesRepository.markSessionDeleted(sid)
                runCatching { runtimeManager.deleteSessionFiles(sid) }
                sessionPolicyModes.remove(sid)
                val deletingCurrent = _state.value.currentSessionId == sid
                if (deletingCurrent) {
                    activePolicyMode = RiskPolicyMode.ASK
                }
                _state.update { cur ->
                    cur.copy(
                        currentSessionId = if (deletingCurrent) null else cur.currentSessionId,
                        timeline = if (deletingCurrent) emptyList() else cur.timeline,
                        contextWindow = if (deletingCurrent) null else cur.contextWindow,
                        turnUsage = if (deletingCurrent) null else cur.turnUsage,
                        sessionUsage = if (deletingCurrent) null else cur.sessionUsage,
                        sessions = cur.sessions.filterNot { it.sessionId == sid },
                        sessionTimelines = cur.sessionTimelines - sid,
                        sessionContextWindows = cur.sessionContextWindows - sid,
                        sessionTurnUsages = cur.sessionTurnUsages - sid,
                        sessionUsages = cur.sessionUsages - sid,
                        preferences = cur.preferences.copy(
                            riskPolicyMode = if (deletingCurrent) RiskPolicyMode.ASK else cur.preferences.riskPolicyMode,
                            deletedSessionIds = cur.preferences.deletedSessionIds + sid,
                            archivedSessionIds = cur.preferences.archivedSessionIds - sid,
                            customSessionTitles = cur.preferences.customSessionTitles - sid
                        )
                    )
                }
                if (deletingCurrent) {
                    wsClient.sendSetPolicyMode(
                        mode = RiskPolicyMode.ASK.toDaemonWireValue(),
                        sessionId = null
                    )
                }
            }

            is AgydIntent.SetSessionConfig -> {
                val sid = _state.value.currentSessionId
                val cfgBefore = _state.value.sessionConfig
                val resolvedModelName = if (intent.configId == "model") {
                    cfgBefore.availableModels.firstOrNull { it.value == intent.value }?.name ?: intent.value
                } else {
                    ""
                }
                _state.update { cur ->
                    val cfg = cur.sessionConfig
                    val nextCfg = when (intent.configId) {
                        "model" -> cfg.copy(
                            currentModelValue = intent.value,
                            currentModelName = resolvedModelName
                        )
                        "thought_level" -> cfg.copy(currentThoughtLevel = intent.value)
                        else -> cfg
                    }
                    cur.copy(sessionConfig = nextCfg)
                }
                if (!sid.isNullOrBlank()) {
                    wsClient.requestSetSessionConfig(sid, intent.configId, intent.value)
                }
                scope.launch {
                    when (intent.configId) {
                        "model" -> preferencesRepository.setPreferredModel(intent.value, resolvedModelName)
                        "thought_level" -> preferencesRepository.setPreferredThoughtLevel(intent.value)
                    }
                }
            }

            AgydIntent.RefreshAccountUsage -> queryAccountUsage(forceRefresh = false)
            AgydIntent.ForceRefreshAccountUsage -> queryAccountUsage(forceRefresh = true)
            AgydIntent.RefreshSessionUsage -> {
                val sid = _state.value.currentSessionId
                if (!sid.isNullOrBlank()) {
                    wsClient.requestSessionUsage(sid)
                }
            }
            AgydIntent.RefreshLocalModels -> probeLocalModelCatalogIfNeeded(force = true)

            AgydIntent.RefreshWorkspaceArtifacts -> scope.launch {
                val cur = _state.value
                if (cur.controlMode == ControlMode.REMOTE) {
                    refreshRemoteWorkspaceArtifacts()
                    return@launch
                }
                _state.update { it.copy(isLoadingArtifacts = true) }
                val targetSessionId = cur.currentSessionId
                val touchedPaths = cur.timeline
                    .filterIsInstance<ChatTimelineItem.ToolCard>()
                    .flatMap { it.locations }
                val sessionWd = cur.currentSessionId?.let { sid ->
                    cur.sessions.firstOrNull { it.sessionId == sid }?.workDir?.takeIf { it.isNotBlank() }
                }
                if (cur.preferences.isRemotePcDaemon) {
                    val remoteWd = sessionWd ?: cur.preferences.remoteDaemonWorkDir.takeIf { it.isNotBlank() }
                    val sent = wsClient.requestWorkspaceList(remoteWd, touchedPaths)
                    if (sent == null) {
                        _state.update { it.copy(isLoadingArtifacts = false) }
                    }
                    return@launch
                }
                val localWd = sessionWd ?: cur.preferences.workDir
                val items = runCatching {
                    runtimeManager.listWorkspaceArtifacts(localWd, touchedPaths)
                }.getOrDefault(emptyList())
                _state.update { latest ->
                    if (latest.currentSessionId != targetSessionId) latest
                    else latest.copy(workspaceArtifacts = items, isLoadingArtifacts = false)
                }
            }

            is AgydIntent.OpenArtifactPreview -> openLocalArtifactPreview(
                path = intent.path,
                name = intent.name,
                sourceCardId = intent.sourceCardId
            )

            AgydIntent.RefreshArtifactPreview -> {
                val cur = _state.value
                val p = cur.previewArtifactPath
                val t = cur.previewArtifactTitle
                if (previewArtifactIsRemote && (cur.previewBackgroundStepIndex != null || cur.previewIsLiveActive)) {
                    openRemoteBackgroundStepOutput(
                        title = t.orEmpty(),
                        stepIndex = cur.previewBackgroundStepIndex,
                        logPath = p?.takeIf { it.isNotBlank() },
                        fallbackOutput = previewBackgroundFallbackOutput,
                        preserveExistingContent = true
                    )
                } else if (!p.isNullOrBlank() && !t.isNullOrBlank()) {
                    if (previewArtifactIsRemote) {
                        openRemoteArtifactPreview(
                            path = p,
                            name = t,
                            sourceCardId = previewArtifactSourceCardId,
                            forceFresh = true
                        )
                    } else {
                        openLocalArtifactPreview(
                            path = p,
                            name = t,
                            sourceCardId = previewArtifactSourceCardId
                        )
                    }
                }
            }

            is AgydIntent.OpenBackgroundTaskOutput -> {
                if (intent.isRemote) {
                    openRemoteBackgroundStepOutput(
                        title = intent.title,
                        stepIndex = intent.stepIndex,
                        logPath = intent.logPath,
                        fallbackOutput = intent.fallbackOutput
                    )
                } else {
                    val lp = intent.logPath?.trim()?.takeIf { it.isNotBlank() }
                    if (lp != null) {
                        openLocalArtifactPreview(
                            path = lp,
                            name = intent.title.ifBlank { "任务日志" },
                            sourceCardId = null
                        )
                    } else {
                        previewBackgroundJob?.cancel()
                        previewBackgroundJob = null
                        previewArtifactIsRemote = false
                        previewArtifactSourceCardId = null
                        previewBackgroundFallbackOutput = intent.fallbackOutput
                        _state.update {
                            it.copy(
                                previewArtifactPath = "",
                                previewArtifactTitle = intent.title.ifBlank { "挂起任务输出" },
                                previewArtifactContent = intent.fallbackOutput.ifBlank { "任务正在后台运行，暂未产生输出内容…" },
                                previewArtifactImageBytes = null,
                                previewArtifactDiffLines = emptyList(),
                                previewArtifactAddedLines = 0,
                                previewArtifactRemovedLines = 0,
                                previewBackgroundStepIndex = null,
                                previewIsLiveActive = false,
                                previewIsLiveRefreshing = false,
                                previewLastUpdatedAtMs = null
                            )
                        }
                    }
                }
            }

            AgydIntent.CloseArtifactPreview -> {
                previewBackgroundJob?.cancel()
                previewBackgroundJob = null
                previewBackgroundFallbackOutput = ""
                previewArtifactSourceCardId = null
                _state.update {
                    it.copy(
                        previewArtifactPath = null,
                        previewArtifactTitle = null,
                        previewArtifactContent = null,
                        previewArtifactImageBytes = null,
                        previewArtifactDiffLines = emptyList(),
                        previewArtifactAddedLines = 0,
                        previewArtifactRemovedLines = 0,
                        previewBackgroundStepIndex = null,
                        previewIsLiveActive = false,
                        previewIsLiveRefreshing = false,
                        previewLastUpdatedAtMs = null
                    )
                }
            }

            is AgydIntent.OpenSubagentOutput -> scope.launch {
                val directConvId = intent.conversationId?.trim()?.takeIf { it.isNotEmpty() }
                val parentSid = _state.value.currentSessionId?.trim()?.takeIf { it.isNotEmpty() }
                val callId = intent.callId?.trim()?.takeIf { it.isNotEmpty() }
                val workDir = _state.value.preferences.workDir
                val needsResolve = directConvId == null && parentSid != null && callId != null

                _state.update { cur ->
                    val nextTimelines = if (directConvId != null && directConvId != cur.currentSessionId) {
                        cur.sessionTimelines - directConvId
                    } else {
                        cur.sessionTimelines
                    }
                    cur.copy(
                        inspectingSubagentId = directConvId,
                        inspectingSubagentTitle = intent.title.ifBlank { "Subagent" },
                        inspectingSubagentPrompt = intent.prompt,
                        inspectingSubagentRawOutput = intent.rawOutput,
                        isLoadingSubagentOutput = (directConvId != null && directConvId != cur.currentSessionId) || needsResolve,
                        sessionTimelines = nextTimelines
                    )
                }

                val resolvedConvId = directConvId ?: if (parentSid != null && callId != null) {
                    runCatching { runtimeManager.resolveSubagentConversationId(parentSid, callId) }.getOrNull()
                } else {
                    null
                }

                if (resolvedConvId == null) {
                    _state.update { it.copy(isLoadingSubagentOutput = false) }
                    return@launch
                }

                // Abort if the user already closed the dialog while resolving
                if (_state.value.inspectingSubagentTitle == null) return@launch

                val isDifferentSession = resolvedConvId != _state.value.currentSessionId
                _state.update { cur ->
                    cur.copy(
                        inspectingSubagentId = resolvedConvId,
                        sessionTimelines = if (isDifferentSession) cur.sessionTimelines - resolvedConvId else cur.sessionTimelines,
                        isLoadingSubagentOutput = isDifferentSession
                    )
                }
                if (isDifferentSession) {
                    val reqId = wsClient.requestSessionLoad(resolvedConvId, workDir)
                    if (reqId == null) {
                        _state.update { it.copy(isLoadingSubagentOutput = false) }
                    }
                }
            }

            AgydIntent.RefreshSubagentOutput -> {
                val cur = _state.value
                val convId = cur.inspectingSubagentId?.trim()?.takeIf { it.isNotEmpty() }
                if (convId != null && convId != cur.currentSessionId) {
                    _state.update {
                        it.copy(
                            isLoadingSubagentOutput = true,
                            sessionTimelines = it.sessionTimelines - convId
                        )
                    }
                    val reqId = wsClient.requestSessionLoad(convId, cur.preferences.workDir)
                    if (reqId == null) {
                        _state.update { it.copy(isLoadingSubagentOutput = false) }
                    }
                }
            }

            AgydIntent.CloseSubagentOutput -> _state.update {
                it.copy(
                    inspectingSubagentId = null,
                    inspectingSubagentTitle = null,
                    inspectingSubagentPrompt = null,
                    inspectingSubagentRawOutput = null,
                    isLoadingSubagentOutput = false
                )
            }

            is AgydIntent.AttachFiles -> scope.launch {
                if (intent.uris.isEmpty()) return@launch
                if (_state.value.controlMode == ControlMode.REMOTE) {
                    _state.update { it.copy(isStagingRemoteAttachment = true, remoteError = null, bannerMessage = null) }
                    val added = mutableListOf<StagedAttachment>()
                    val errors = mutableListOf<String>()
                    for (uri in intent.uris) {
                        val res = runtimeManager.stageRemoteAttachmentUri(uri)
                        res.onSuccess { added.add(it) }
                            .onFailure { errors.add(it.message ?: "读取文件失败") }
                    }
                    _state.update { cur ->
                        cur.copy(
                            isStagingRemoteAttachment = false,
                            remotePendingAttachments = cur.remotePendingAttachments + added,
                            remoteError = errors.firstOrNull() ?: cur.remoteError,
                            bannerMessage = errors.firstOrNull()
                        )
                    }
                    return@launch
                }
                _state.update { it.copy(isStagingAttachment = true, bannerMessage = null) }
                val workDir = _state.value.preferences.workDir
                val added = mutableListOf<StagedAttachment>()
                val errors = mutableListOf<String>()
                for (uri in intent.uris) {
                    val res = runtimeManager.stageAttachmentUri(uri, workDir)
                    res.onSuccess { added.add(it) }
                        .onFailure { errors.add(it.message ?: "读取文件失败") }
                }
                _state.update { cur ->
                    cur.copy(
                        isStagingAttachment = false,
                        pendingAttachments = cur.pendingAttachments + added,
                        bannerMessage = errors.firstOrNull()
                    )
                }
            }

            is AgydIntent.RemoveAttachment -> _state.update { cur ->
                cur.remotePendingAttachments
                    .filter { it.id == intent.id }
                    .forEach { runtimeManager.deleteStagedRemoteAttachmentFiles(it) }
                cur.copy(
                    pendingAttachments = cur.pendingAttachments.filterNot { it.id == intent.id },
                    remotePendingAttachments = cur.remotePendingAttachments.filterNot { it.id == intent.id }
                )
            }

            AgydIntent.SendPrompt -> {
                suppressAutoQueueDrain = false
                val cur = _state.value
                if (cur.controlMode == ControlMode.REMOTE) {
                    sendRemotePrompt()
                    return
                }
                val rawText = cur.inputDraft.trim()
                val attachments = cur.pendingAttachments
                if (rawText.isEmpty() && attachments.isEmpty()) return

                // Local `agy acp --stdio` runs one prompt per turn; enqueue follow-up prompts
                // while a turn is active (or a prompt dispatch is in flight awaiting TurnStatusUpdated)
                // and auto-dispatch them as soon as the turn finishes.
                if (cur.activeTurn.isActive || localPromptDispatchInFlight) {
                    val queued = QueuedFollowUpPrompt(
                        id = "q-${UUID.randomUUID()}",
                        text = rawText,
                        attachments = attachments,
                        mode = ControlMode.LOCAL,
                        sessionId = cur.currentSessionId
                    )
                    _state.update {
                        it.copy(
                            inputDraft = "",
                            pendingAttachments = emptyList(),
                            queuedPrompts = it.queuedPrompts + queued,
                            bannerMessage = null
                        )
                    }
                    return
                }

                _state.update {
                    it.copy(
                        inputDraft = "",
                        pendingAttachments = emptyList(),
                        bannerMessage = null
                    )
                }
                dispatchLocalPromptNow(
                    rawText = rawText,
                    attachments = attachments,
                    targetSessionId = cur.currentSessionId
                )
            }

            is AgydIntent.SendCustomPrompt -> {
                val cleaned = intent.text.trim()
                if (cleaned.isEmpty()) return
                suppressAutoQueueDrain = false
                val cur = _state.value
                if (cur.controlMode == ControlMode.REMOTE) {
                    sendRemotePrompt(overrideText = cleaned, overrideAttachments = emptyList(), forceImmediate = true)
                } else if (cur.activeTurn.isActive || localPromptDispatchInFlight) {
                    val queued = QueuedFollowUpPrompt(
                        id = "q-${UUID.randomUUID()}",
                        text = cleaned,
                        attachments = emptyList(),
                        mode = ControlMode.LOCAL,
                        sessionId = cur.currentSessionId
                    )
                    _state.update { it.copy(queuedPrompts = it.queuedPrompts + queued, bannerMessage = null) }
                } else {
                    dispatchLocalPromptNow(
                        rawText = cleaned,
                        attachments = emptyList(),
                        targetSessionId = cur.currentSessionId
                    )
                }
            }

            is AgydIntent.SendPromptForMode -> {
                val cleaned = intent.text.trim()
                if (cleaned.isEmpty()) return
                suppressAutoQueueDrain = false
                val cur = _state.value
                if (intent.mode == ControlMode.REMOTE) {
                    sendRemotePrompt(
                        overrideText = cleaned,
                        overrideAttachments = emptyList(),
                        forceImmediate = !intent.queueIfBusy
                    )
                } else if ((cur.activeTurn.isActive || localPromptDispatchInFlight) && intent.queueIfBusy) {
                    val queued = QueuedFollowUpPrompt(
                        id = "q-${UUID.randomUUID()}",
                        text = cleaned,
                        attachments = emptyList(),
                        mode = ControlMode.LOCAL,
                        sessionId = cur.currentSessionId
                    )
                    _state.update { it.copy(queuedPrompts = it.queuedPrompts + queued, bannerMessage = null) }
                } else {
                    dispatchLocalPromptNow(
                        rawText = cleaned,
                        attachments = emptyList(),
                        targetSessionId = cur.currentSessionId
                    )
                }
            }

            AgydIntent.RefreshRemoteNow -> {
                val cur = _state.value
                val uuid = cur.remoteSelectedInstanceUuid
                val cid = cur.remoteSelectedCascadeId
                remoteLastActivityAtMs = System.currentTimeMillis()
                if (!uuid.isNullOrBlank()) {
                    _state.update { it.copy(remoteIsSyncing = true) }
                    refreshRemoteSessionsSilent(uuid)
                    if (!cid.isNullOrBlank()) {
                        loadRemoteSteps(uuid, cid, showSpinner = false, incremental = true)
                        loadRemoteSessionUsage(uuid, cid, force = false)
                    }
                    startRemotePolling()
                } else if (cur.remoteHasCredentials) {
                    refreshRemoteInstances()
                }
            }

            is AgydIntent.SendQueuedPromptNow -> {
                val cur = _state.value
                val target = cur.queuedPrompts.firstOrNull { it.id == intent.id } ?: return
                _state.update { it.copy(queuedPrompts = it.queuedPrompts.filterNot { q -> q.id == intent.id }) }
                if (target.mode == ControlMode.REMOTE) {
                    sendRemotePrompt(
                        overrideText = target.text,
                        overrideAttachments = target.attachments,
                        targetCascadeId = target.sessionId ?: cur.remoteSelectedCascadeId,
                        forceImmediate = true
                    )
                } else {
                    if (cur.activeTurn.isActive) {
                        pendingImmediateLocalPrompt = target
                        suppressAutoQueueDrain = true
                        wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = cur.currentSessionId)
                    } else {
                        dispatchLocalPromptNow(
                            rawText = target.text,
                            attachments = target.attachments,
                            targetSessionId = target.sessionId ?: cur.currentSessionId
                        )
                    }
                }
            }

            is AgydIntent.EditQueuedPrompt -> {
                val cur = _state.value
                val target = cur.queuedPrompts.firstOrNull { it.id == intent.id } ?: return
                _state.update { s ->
                    val mergedDraft = if (s.inputDraft.isBlank()) target.text else "${target.text}\n${s.inputDraft}"
                    s.copy(
                        queuedPrompts = s.queuedPrompts.filterNot { it.id == intent.id },
                        inputDraft = mergedDraft,
                        pendingAttachments = if (target.mode == ControlMode.LOCAL) {
                            target.attachments + s.pendingAttachments
                        } else {
                            s.pendingAttachments
                        },
                        remotePendingAttachments = if (target.mode == ControlMode.REMOTE) {
                            target.attachments + s.remotePendingAttachments
                        } else {
                            s.remotePendingAttachments
                        }
                    )
                }
            }

            is AgydIntent.RemoveQueuedPrompt -> {
                _state.update { cur ->
                    cur.copy(queuedPrompts = cur.queuedPrompts.filterNot { it.id == intent.id })
                }
            }

            AgydIntent.ClearQueuedPrompts -> {
                _state.update { cur ->
                    val activeSid = if (cur.controlMode == ControlMode.REMOTE) cur.remoteSelectedCascadeId else cur.currentSessionId
                    cur.copy(
                        queuedPrompts = cur.queuedPrompts.filterNot {
                            it.mode == cur.controlMode && (it.sessionId == null || it.sessionId == activeSid)
                        }
                    )
                }
            }

            is AgydIntent.RecallUserMessage -> handleRecallUserMessage(
                itemId = intent.itemId,
                text = intent.text,
                isLatestUserMessage = intent.isLatestUserMessage
            )

            is AgydIntent.EditAndResendUserMessage -> handleEditAndResendUserMessage(
                itemId = intent.itemId,
                originalText = intent.originalText,
                editedText = intent.editedText,
                isLatestUserMessage = intent.isLatestUserMessage
            )

            is AgydIntent.RetryFailedUserMessage -> handleRetryFailedUserMessage(intent.itemId)
            is AgydIntent.EditFailedUserMessage -> handleEditFailedUserMessage(intent.itemId)
            is AgydIntent.DismissFailedUserMessage -> handleDismissFailedUserMessage(intent.itemId)

            AgydIntent.EmergencyStop -> {
                suppressAutoQueueDrain = true
                if (_state.value.controlMode == ControlMode.REMOTE) {
                    cancelRemoteSession()
                    return
                }
                wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = _state.value.currentSessionId)
            }

            is AgydIntent.StopTaskForMode -> {
                suppressAutoQueueDrain = true
                if (intent.mode == ControlMode.REMOTE) {
                    cancelRemoteSession()
                } else {
                    wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = _state.value.currentSessionId)
                }
            }

            is AgydIntent.ForceKillProcessGroup -> {
                suppressAutoQueueDrain = true
                wsClient.sendEmergencyStop(forceKillGroup = true, sessionId = _state.value.currentSessionId)
            }

            is AgydIntent.ResolveApproval -> {
                if (intent.approvalId.startsWith("remote:")) {
                    resolveRemoteApproval(
                        approvalId = intent.approvalId,
                        approve = intent.approve,
                        selectedOptionId = intent.selectedOptionId,
                        reason = intent.reason
                    )
                } else {
                    wsClient.sendApprovalResponse(
                        approvalId = intent.approvalId,
                        approve = intent.approve,
                        selectedOptionId = intent.selectedOptionId,
                        reason = intent.reason
                    )
                    _state.update { cur ->
                        cur.copy(pendingApprovals = cur.pendingApprovals.filterNot { it.approvalId == intent.approvalId })
                    }
                }
            }

            AgydIntent.RunRootCheck -> scope.launch {
                val res = runtimeManager.checkRootAndMountMaster()
                _state.update { it.copy(rootCheck = res) }
            }

            AgydIntent.DeployDaemon -> scope.launch {
                val res = runtimeManager.deployDaemonFromAssets()
                _state.update { it.copy(deployResult = res, bannerMessage = res.message) }
            }

            AgydIntent.ProbeAgy -> scope.launch {
                val res = runtimeManager.probeLocalAgy(_state.value.preferences.agyBinPath)
                if (res.foundPath != null) {
                    preferencesRepository.setAgyBinPath(res.foundPath)
                }
                preferencesRepository.setDetectedTermuxUid(res.termuxOwnerUid)
                _state.update { it.copy(agyProbe = res, agyVersion = res.version) }
            }

            AgydIntent.DownloadLatestOfficialAgy -> scope.launch {
                if (_state.value.isDownloadingAgy) return@launch
                _state.update {
                    it.copy(
                        isDownloadingAgy = true,
                        agyDownloadProgress = "正在获取最新版本…"
                    )
                }
                val prefs = _state.value.preferences
                val proxy = prefs.httpsProxy.ifBlank { prefs.httpProxy.ifBlank { prefs.allProxy } }
                val res = runtimeManager.downloadLatestOfficialAgy(
                    channel = prefs.agyUpdateChannel,
                    knownUpdate = _state.value.agyUpdateInfo,
                    proxyUrl = proxy.ifBlank { null },
                    onProgress = { msg ->
                        _state.update { it.copy(agyDownloadProgress = msg) }
                    }
                )
                res.onSuccess { installed ->
                    preferencesRepository.setAgyBinPath(installed.path)
                    preferencesRepository.setDropTargetMode(DropTargetMode.SHELL_2000)
                    preferencesRepository.setDetectedTermuxUid(null)
                    _state.update {
                        it.copy(
                            isDownloadingAgy = false,
                            agyVersion = installed.version,
                            agyDownloadProgress = "安装完成（v${installed.version}）",
                            bannerMessage = "agy v${installed.version} 安装完成"
                        )
                    }
                    dispatch(AgydIntent.ProbeAgy)
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            isDownloadingAgy = false,
                            agyDownloadProgress = err.message ?: "下载失败",
                            bannerMessage = err.message ?: "下载失败"
                        )
                    }
                }
            }

            AgydIntent.StartOfficialLogin -> scope.launch {
                _state.update { it.copy(loginStatusText = "正在打开登录页面…") }
                val res = runtimeManager.startInteractiveLogin(_state.value.preferences)
                _state.update {
                    it.copy(
                        loginAuthUrl = res.authUrl,
                        loginStatusText = if (res.authUrl != null) {
                            "请在浏览器中完成登录，再将回调链接或授权码粘贴到下方提交。"
                        } else {
                            "未能获取登录链接：${res.rawOutput.ifBlank { "请检查网络或代理设置" }.take(240)}"
                        }
                    )
                }
                res.authUrl?.let { _effects.tryEmit(AgydEffect.OpenCustomTab(it)) }
            }

            is AgydIntent.SubmitManualAuthCode -> scope.launch {
                _state.update { it.copy(loginStatusText = "正在验证登录…") }
                val res = runtimeManager.submitInteractiveLoginCode(intent.code)
                res.onSuccess { msg ->
                    _state.update { it.copy(loginStatusText = "登录成功：$msg") }
                }.onFailure { err ->
                    _state.update { it.copy(loginStatusText = err.message ?: "登录失败") }
                }
            }

            is AgydIntent.SaveGeminiApiKeyMode -> scope.launch {
                preferencesRepository.setUseGeminiApiKeyMode(intent.enabled)
                _state.update {
                    it.copy(
                        loginStatusText = if (intent.enabled) {
                            "已切换到 API Key 模式"
                        } else {
                            "已切换到 Google 账号模式"
                        }
                    )
                }
            }

            is AgydIntent.SaveGeminiApiKey -> scope.launch {
                preferencesRepository.setGeminiApiKey(intent.apiKey)
                val cleared = intent.apiKey.isBlank()
                _state.update {
                    it.copy(
                        loginStatusText = if (cleared) {
                            "已清除 API Key"
                        } else {
                            "API Key 已保存，重启服务后生效"
                        }
                    )
                }
            }

            AgydIntent.StartAndConnectDaemon -> scope.launch {
                if (_state.value.connectionState == DaemonConnectionState.CONNECTED) return@launch
                val prefs = _state.value.preferences
                if (prefs.isRemotePcDaemon) {
                    if (prefs.remoteDaemonUrl.isBlank() || prefs.remoteDaemonToken.isBlank()) {
                        _state.update {
                            it.copy(
                                connectionState = DaemonConnectionState.DISCONNECTED,
                                isLoadingLocalSessions = false,
                                loadingLocalSessionId = null,
                                bannerMessage = "请先在「设置 → 远程 PC 节点」填写 WebSocket 地址与 Token"
                            )
                        }
                        return@launch
                    }
                    _state.update {
                        it.copy(
                            connectionState = DaemonConnectionState.CONNECTING,
                            isLoadingLocalSessions = it.sessions.isEmpty(),
                            bannerMessage = null
                        )
                    }
                    wsClient.connectRemote(
                        rawUrl = prefs.remoteDaemonUrl,
                        bearerToken = prefs.remoteDaemonToken
                    ).onFailure { err ->
                        _state.update {
                            it.copy(
                                connectionState = DaemonConnectionState.DISCONNECTED,
                                isLoadingLocalSessions = false,
                                loadingLocalSessionId = null,
                                bannerMessage = "远程 PC 连接失败：${err.message}"
                            )
                        }
                    }
                    return@launch
                }

                _state.update {
                    it.copy(
                        connectionState = DaemonConnectionState.CONNECTING,
                        isLoadingLocalSessions = it.sessions.isEmpty()
                    )
                }

                // 1. Reuse already-running Root daemon without spawning a duplicate or interrupting active turns
                val existing = wsClient.probeRunningDaemonStatus(timeoutMs = 1_500L)
                if (existing.isSuccess) {
                    wsClient.connect().onFailure { err ->
                        _state.update {
                            it.copy(
                                connectionState = DaemonConnectionState.DISCONNECTED,
                                isLoadingLocalSessions = false,
                                loadingLocalSessionId = null,
                                bannerMessage = err.message
                            )
                        }
                    }
                    return@launch
                }

                // 2. Otherwise deploy (if updated) and start agyd serve
                val deployRes = runtimeManager.deployDaemonFromAssets()
                _state.update { it.copy(deployResult = deployRes) }
                if (!deployRes.ok) {
                    _state.update {
                        it.copy(
                            connectionState = DaemonConnectionState.DISCONNECTED,
                            isLoadingLocalSessions = false,
                            loadingLocalSessionId = null,
                            bannerMessage = deployRes.message
                        )
                    }
                    return@launch
                }
                val startRes = runtimeManager.startDaemon(_state.value.preferences, runtimeJsonFile)
                startRes.onFailure { err ->
                    _state.update {
                        it.copy(
                            connectionState = DaemonConnectionState.DISCONNECTED,
                            isLoadingLocalSessions = false,
                            loadingLocalSessionId = null,
                            bannerMessage = err.message
                        )
                    }
                    return@launch
                }
                kotlinx.coroutines.delay(900L)
                wsClient.connect().onFailure { err ->
                    _state.update {
                        it.copy(
                            connectionState = DaemonConnectionState.DISCONNECTED,
                            isLoadingLocalSessions = false,
                            loadingLocalSessionId = null,
                            bannerMessage = err.message
                        )
                    }
                }
            }

            AgydIntent.EnsureConnected -> {
                val cur = _state.value
                if (cur.preferences.onboardingCompleted &&
                    cur.connectionState == DaemonConnectionState.DISCONNECTED
                ) {
                    dispatch(AgydIntent.StartAndConnectDaemon)
                }
                if (cur.remoteHasCredentials &&
                    (cur.controlMode == ControlMode.REMOTE || hasAnyActiveRemoteWork(cur))
                ) {
                    val uuid = cur.remoteSelectedInstanceUuid
                    val cid = cur.remoteSelectedCascadeId
                    if (!uuid.isNullOrBlank()) {
                        refreshRemoteSessionsSilent(uuid)
                        if (!cid.isNullOrBlank()) {
                            loadRemoteSteps(uuid, cid, showSpinner = false, incremental = true)
                            loadRemoteSessionUsage(uuid, cid, force = false)
                        }
                    }
                    startRemotePolling()
                }
            }

            AgydIntent.ApplyRootKeepAlive -> scope.launch {
                val res = runtimeManager.applyRootKeepAlive()
                _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                _state.update {
                    it.copy(
                        keepAliveStatus = res.detail,
                        bannerMessage = res.detail
                    )
                }
            }

            AgydIntent.OnAppBackgrounded -> scope.launch {
                val cur = _state.value
                val prefs = cur.preferences
                val hasActiveWork = cur.activeTurn.isActive || hasAnyActiveRemoteWork(cur)
                if (prefs.backgroundKeepAliveEnabled) {
                    _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                    runtimeManager.reinforceBackgroundProtection()
                }
                if (cur.remoteHasCredentials && (cur.controlMode == ControlMode.REMOTE || hasAnyActiveRemoteWork(cur))) {
                    startRemotePolling()
                }
            }

            AgydIntent.RequestEnableScreenControl -> {
                if (!_state.value.preferences.screenControlPrivacyAccepted) {
                    _state.update { it.copy(showScreenPrivacyDialog = true) }
                } else {
                    _state.update { it.copy(bannerMessage = "Screen control enabled.") }
                }
            }

            AgydIntent.AcceptScreenControlPrivacy -> scope.launch {
                preferencesRepository.setScreenControlPrivacyAccepted(true)
                _state.update { it.copy(showScreenPrivacyDialog = false) }
            }

            AgydIntent.DismissScreenPrivacyDialog -> _state.update { it.copy(showScreenPrivacyDialog = false) }

            AgydIntent.CompleteOnboarding -> scope.launch {
                preferencesRepository.setOnboardingCompleted(true)
                _state.update { it.copy(destination = AppDestination.CHAT) }
                if (_state.value.connectionState == DaemonConnectionState.DISCONNECTED) {
                    dispatch(AgydIntent.StartAndConnectDaemon)
                }
            }

            is AgydIntent.SetGlassOverride -> scope.launch { preferencesRepository.setGlassTierOverride(intent.override) }
            is AgydIntent.SetPowerSaveDegrade -> scope.launch { preferencesRepository.setPowerSaveDegrade(intent.enabled) }
            is AgydIntent.SetTopBarProgressiveBlur -> scope.launch { preferencesRepository.setTopBarProgressiveBlur(intent.enabled) }
            is AgydIntent.SetGlassRefraction -> scope.launch { preferencesRepository.setGlassRefractionEnabled(intent.enabled) }
            is AgydIntent.SetWorkDir -> scope.launch {
                val curPrefs = _state.value.preferences
                val normalized = normalizeWorkDirPath(intent.path)
                if (curPrefs.isRemotePcDaemon) {
                    preferencesRepository.setRemoteDaemonConfig(curPrefs.remoteDaemonUrl, curPrefs.remoteDaemonToken, normalized)
                    preferencesRepository.addWorkDir(normalized, selectAfterAdd = false)
                    _state.update { it.copy(preferences = it.preferences.copy(remoteDaemonWorkDir = normalized)) }
                    dispatch(AgydIntent.RefreshMentionFiles)
                    dispatch(AgydIntent.RefreshWorkspaceArtifacts)
                    return@launch
                }
                val check = runtimeManager.ensureWorkDirExists(normalized, curPrefs.tmpDir)
                check.onSuccess { validPath ->
                    preferencesRepository.setWorkDir(validPath)
                    dispatch(AgydIntent.RefreshMentionFiles)
                }.onFailure { err ->
                    _state.update { it.copy(bannerMessage = err.message ?: "工作目录无效") }
                }
            }
            is AgydIntent.AddWorkDir -> scope.launch {
                val curPrefs = _state.value.preferences
                val normalized = normalizeWorkDirPath(intent.path)
                if (curPrefs.isRemotePcDaemon) {
                    preferencesRepository.addWorkDir(normalized, selectAfterAdd = false)
                    if (intent.selectImmediately) {
                        preferencesRepository.setRemoteDaemonConfig(curPrefs.remoteDaemonUrl, curPrefs.remoteDaemonToken, normalized)
                        _state.update { it.copy(preferences = it.preferences.copy(remoteDaemonWorkDir = normalized)) }
                        dispatch(AgydIntent.RefreshMentionFiles)
                        dispatch(AgydIntent.RefreshWorkspaceArtifacts)
                    }
                    return@launch
                }
                val check = runtimeManager.ensureWorkDirExists(normalized, curPrefs.tmpDir)
                check.onSuccess { validPath ->
                    preferencesRepository.addWorkDir(validPath, selectAfterAdd = intent.selectImmediately)
                    if (intent.selectImmediately) {
                        dispatch(AgydIntent.RefreshMentionFiles)
                    }
                }.onFailure { err ->
                    _state.update { it.copy(bannerMessage = err.message ?: "添加工作目录失败") }
                }
            }
            is AgydIntent.AddWorkDirFromTreeUri -> scope.launch {
                val resolved = runtimeManager.resolveDocumentTreeUri(intent.uri)
                if (resolved.isNullOrBlank()) {
                    _state.update { it.copy(bannerMessage = "无法解析系统目录路径，请使用本机目录浏览器选择") }
                    return@launch
                }
                dispatch(AgydIntent.AddWorkDir(resolved, selectImmediately = intent.selectImmediately))
            }
            is AgydIntent.RemoveWorkDir -> scope.launch {
                preferencesRepository.removeWorkDir(intent.path)
            }
            is AgydIntent.BrowseDirectory -> scope.launch {
                if (_state.value.preferences.isRemotePcDaemon) {
                    val target = intent.path.trim()
                    _state.update { it.copy(browsingDirPath = target, isLoadingBrowserDirs = true) }
                    if (wsClient.requestWorkspaceDirs(target.ifBlank { null }) == null) {
                        _state.update { it.copy(isLoadingBrowserDirs = false, bannerMessage = "远程 PC 未连接，无法浏览目录") }
                    }
                    return@launch
                }
                val target = intent.path.trim().let { if (it.length > 1) it.trimEnd('/') else it }.ifBlank { "/" }
                _state.update { it.copy(browsingDirPath = target, isLoadingBrowserDirs = true) }
                val children = runCatching { runtimeManager.listChildDirectories(target) }.getOrDefault(emptyList())
                _state.update { it.copy(browsingDirPath = target, browsingChildDirs = children, isLoadingBrowserDirs = false) }
            }
            is AgydIntent.CreateSubdirectoryAndBrowse -> scope.launch {
                if (_state.value.preferences.isRemotePcDaemon) {
                    if (wsClient.requestWorkspaceMkdir(intent.parentPath, intent.folderName) == null) {
                        _state.update { it.copy(bannerMessage = "远程 PC 未连接，无法新建文件夹") }
                    }
                    return@launch
                }
                val res = runtimeManager.createSubdirectory(intent.parentPath, intent.folderName, _state.value.preferences.tmpDir)
                res.onSuccess { dispatch(AgydIntent.BrowseDirectory(it)) }
                    .onFailure { err -> _state.update { it.copy(bannerMessage = err.message ?: "新建文件夹失败") } }
            }
            is AgydIntent.ToggleWorkDirGroupCollapsed -> scope.launch {
                preferencesRepository.toggleWorkDirGroupCollapsed(intent.groupKey)
            }
            is AgydIntent.NewSessionInWorkDir -> scope.launch {
                val curPrefs = _state.value.preferences
                if (curPrefs.isRemotePcDaemon) {
                    val raw = intent.workDir.trim().ifBlank { curPrefs.remoteDaemonWorkDir }
                    if (raw.isNotBlank()) {
                        val norm = normalizeWorkDirPath(raw)
                        preferencesRepository.setRemoteDaemonConfig(curPrefs.remoteDaemonUrl, curPrefs.remoteDaemonToken, norm)
                        _state.update { it.copy(preferences = it.preferences.copy(remoteDaemonWorkDir = norm)) }
                    }
                    dispatch(AgydIntent.NewSession)
                    dispatch(AgydIntent.RefreshMentionFiles)
                    return@launch
                }
                val targetDir = normalizeWorkDirPath(intent.workDir.ifBlank { DEFAULT_WORK_DIR })
                val check = runtimeManager.ensureWorkDirExists(targetDir, curPrefs.tmpDir)
                check.onSuccess { validPath ->
                    preferencesRepository.setWorkDir(validPath)
                    dispatch(AgydIntent.NewSession)
                    dispatch(AgydIntent.RefreshMentionFiles)
                }.onFailure { err -> _state.update { it.copy(bannerMessage = err.message ?: "切换工作目录失败") } }
            }
            AgydIntent.RefreshExtensions -> scope.launch {
                val prefs = _state.value.preferences
                _state.update { it.copy(isLoadingExtensions = true) }
                val plugins = runCatching { runtimeManager.listOfficialPlugins(prefs) }.getOrDefault(emptyList())
                val mcps = runCatching { runtimeManager.listOfficialMcpServers(prefs) }.getOrDefault(emptyList())
                val skills = runCatching { runtimeManager.listLocalSkills(prefs, prefs.workDir) }.getOrDefault(emptyList())
                _state.update {
                    it.copy(
                        installedPlugins = plugins,
                        mcpServers = mcps,
                        localSkills = skills,
                        isLoadingExtensions = false
                    )
                }
            }
            is AgydIntent.RunPluginAction -> scope.launch {
                val prefs = _state.value.preferences
                _state.update { it.copy(isLoadingExtensions = true, extensionActionMessage = null) }
                val res = runtimeManager.runOfficialPluginAction(prefs, intent.action, intent.target)
                val msg = res.fold(onSuccess = { it }, onFailure = { it.message ?: "插件操作失败" })
                _state.update { it.copy(extensionActionMessage = msg, bannerMessage = msg) }
                dispatch(AgydIntent.RefreshExtensions)
            }
            is AgydIntent.RunMcpAction -> scope.launch {
                val prefs = _state.value.preferences
                _state.update {
                    it.copy(
                        isLoadingExtensions = true,
                        extensionActionMessage = null,
                        mcpTestResult = null
                    )
                }
                val res = runtimeManager.runOfficialMcpAction(
                    prefs = prefs,
                    action = intent.action,
                    name = intent.name,
                    serverType = intent.serverType,
                    commandOrUrl = intent.commandOrUrl,
                    args = intent.args,
                    headers = intent.headers
                )
                val msg = res.fold(onSuccess = { it }, onFailure = { it.message ?: "MCP 操作失败" })
                _state.update { it.copy(extensionActionMessage = msg, bannerMessage = msg) }
                dispatch(AgydIntent.RefreshExtensions)
            }
            is AgydIntent.TestMcpConnection -> scope.launch {
                val prefs = _state.value.preferences
                _state.update { it.copy(isTestingMcpConnection = true, mcpTestResult = null) }
                val res = runtimeManager.testMcpConnection(
                    prefs = prefs,
                    serverType = intent.serverType,
                    commandOrUrl = intent.commandOrUrl,
                    args = intent.args,
                    headers = intent.headers
                )
                _state.update { it.copy(isTestingMcpConnection = false, mcpTestResult = res) }
            }
            AgydIntent.ClearMcpTestResult -> {
                _state.update { it.copy(mcpTestResult = null) }
            }
            AgydIntent.SyncBuiltinAgydMcp -> {
                val req = wsClient.requestMcpConfigApply()
                if (req == null) {
                    _state.update { it.copy(extensionActionMessage = "请先连接本地服务后再同步工具") }
                } else {
                    scope.launch {
                        kotlinx.coroutines.delay(500L)
                        dispatch(AgydIntent.RefreshExtensions)
                    }
                }
            }
            AgydIntent.RefreshMentionFiles -> scope.launch {
                val cur = _state.value
                val sessionWd = cur.currentSessionId?.let { sid ->
                    cur.sessions.firstOrNull { it.sessionId == sid }?.workDir?.takeIf { it.isNotBlank() }
                }
                if (cur.preferences.isRemotePcDaemon) {
                    val remoteWd = sessionWd ?: cur.preferences.remoteDaemonWorkDir.takeIf { it.isNotBlank() }
                    _state.update { it.copy(isLoadingMentions = true) }
                    if (wsClient.requestWorkspaceList(remoteWd) == null) {
                        _state.update { it.copy(isLoadingMentions = false) }
                    }
                    return@launch
                }
                val localWd = sessionWd ?: cur.preferences.workDir
                _state.update { it.copy(isLoadingMentions = true) }
                val entries = runCatching { runtimeManager.listMentionableWorkspaceFiles(localWd) }.getOrDefault(emptyList())
                _state.update { it.copy(mentionEntries = entries, isLoadingMentions = false) }
            }
            is AgydIntent.SetDropTargetMode -> scope.launch { preferencesRepository.setDropTargetMode(intent.mode) }
            is AgydIntent.SetExtraPath -> scope.launch { preferencesRepository.setExtraPath(intent.path) }
            is AgydIntent.SetProxy -> scope.launch { preferencesRepository.setProxyConfig(intent.http, intent.https, intent.all) }
            is AgydIntent.SetRiskPolicyMode -> {
                activePolicyMode = intent.mode
                val sid = _state.value.currentSessionId
                if (!sid.isNullOrBlank()) {
                    sessionPolicyModes[sid] = intent.mode
                }
                _state.update { cur ->
                    cur.copy(preferences = cur.preferences.copy(riskPolicyMode = intent.mode))
                }
                wsClient.sendSetPolicyMode(
                    mode = intent.mode.toDaemonWireValue(),
                    sessionId = sid
                )
            }
            is AgydIntent.SetReadOnlyAutoAllow -> scope.launch { preferencesRepository.setReadOnlyAutoAllow(intent.enabled) }
            is AgydIntent.SetCustomBlacklist -> scope.launch { preferencesRepository.setCustomBlacklistPackages(intent.packages) }
            is AgydIntent.SetWireLog -> scope.launch { preferencesRepository.setEnableWireLog(intent.enabled) }
            is AgydIntent.SetBackgroundKeepAliveEnabled -> {
                _state.update { cur ->
                    cur.copy(
                        preferences = cur.preferences.copy(backgroundKeepAliveEnabled = intent.enabled),
                        keepAliveStatus = if (intent.enabled) cur.keepAliveStatus else null
                    )
                }
                if (intent.enabled) {
                    _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                } else {
                    keepAliveAppliedOnce = false
                    _effects.tryEmit(AgydEffect.ToggleKeepAliveService(false))
                }
                scope.launch {
                    preferencesRepository.setBackgroundKeepAliveEnabled(intent.enabled)
                    if (intent.enabled) {
                        val res = runtimeManager.applyRootKeepAlive()
                        keepAliveAppliedOnce = true
                        if (_state.value.preferences.backgroundKeepAliveEnabled) {
                            _state.update { it.copy(keepAliveStatus = res.detail) }
                        }
                    } else {
                        runtimeManager.releaseRootKeepAlive()
                    }
                }
            }
            is AgydIntent.SetLiveNotificationEnabled -> {
                _state.update { cur ->
                    cur.copy(
                        preferences = cur.preferences.copy(liveNotificationEnabled = intent.enabled)
                    )
                }
                scope.launch {
                    preferencesRepository.setLiveNotificationEnabled(intent.enabled)
                }
            }

            AgydIntent.ExportDiagnostics -> {
                val req = wsClient.requestExportDiagnostics()
                if (req == null) {
                    _state.update { it.copy(bannerMessage = "请先连接本地服务后再导出诊断信息") }
                }
            }

            AgydIntent.CheckAllUpdates -> scope.launch {
                if (_state.value.isCheckingUpdates) return@launch
                _state.update {
                    it.copy(
                        isCheckingUpdates = true,
                        updateError = null
                    )
                }
                val prefs = _state.value.preferences
                val proxy = prefs.httpsProxy.ifBlank { prefs.httpProxy.ifBlank { prefs.allProxy } }.ifBlank { null }
                var currentAgy = _state.value.agyVersion?.takeIf { it.isNotBlank() }
                if (currentAgy == null) {
                    val probe = runCatching { runtimeManager.probeLocalAgy(prefs.agyBinPath) }.getOrNull()
                    if (probe != null) {
                        currentAgy = probe.version
                        _state.update { it.copy(agyProbe = probe, agyVersion = probe.version ?: it.agyVersion) }
                    }
                }
                val appDeferred = async {
                    runtimeManager.checkAppUpdate(
                        currentVersion = io.github.comicfly.agyd.BuildConfig.VERSION_NAME,
                        channel = prefs.updateChannel,
                        proxyUrl = proxy
                    )
                }
                val agyDeferred = async {
                    runtimeManager.checkOfficialAgyUpdate(
                        currentVersion = currentAgy,
                        channel = prefs.agyUpdateChannel,
                        proxyUrl = proxy
                    )
                }
                val appInfo = appDeferred.await()
                val agyInfo = agyDeferred.await()
                _state.update {
                    it.copy(
                        isCheckingUpdates = false,
                        appUpdateInfo = appInfo,
                        agyUpdateInfo = agyInfo
                    )
                }
            }

            is AgydIntent.SetUpdateChannel -> scope.launch {
                preferencesRepository.setUpdateChannel(intent.channel)
                _state.update {
                    it.copy(
                        preferences = it.preferences.copy(updateChannel = intent.channel),
                        appUpdateInfo = null,
                        appUpdateProgress = null,
                        updateError = null
                    )
                }
                dispatch(AgydIntent.CheckAllUpdates)
            }

            is AgydIntent.SetAgyUpdateChannel -> scope.launch {
                preferencesRepository.setAgyUpdateChannel(intent.channel)
                _state.update {
                    it.copy(
                        preferences = it.preferences.copy(agyUpdateChannel = intent.channel),
                        agyUpdateInfo = null,
                        agyUpdateProgress = null,
                        updateError = null
                    )
                }
                dispatch(AgydIntent.CheckAllUpdates)
            }

            is AgydIntent.SetAutoCheckUpdatesOnLaunch -> scope.launch {
                preferencesRepository.setAutoCheckUpdatesOnLaunch(intent.enabled)
                _state.update {
                    it.copy(preferences = it.preferences.copy(autoCheckUpdatesOnLaunch = intent.enabled))
                }
            }

            AgydIntent.ClearAppUpdateCache -> scope.launch {
                runtimeManager.clearAppUpdateCache()
                _state.update {
                    it.copy(
                        appUpdateInfo = it.appUpdateInfo?.copy(cachedFilePath = null, partialBytes = 0L),
                        appUpdateProgress = "已清除安装包",
                        updateError = null
                    )
                }
            }

            AgydIntent.ClearAgyUpdateCache -> scope.launch {
                runtimeManager.clearAgyUpdateCache()
                _state.update {
                    it.copy(
                        agyUpdateInfo = it.agyUpdateInfo?.copy(cachedFilePath = null, partialBytes = 0L),
                        agyUpdateProgress = "已清除安装包",
                        updateError = null
                    )
                }
            }

            is AgydIntent.DownloadAndInstallAppUpdate -> scope.launch {
                val info = _state.value.appUpdateInfo ?: return@launch
                if (_state.value.isDownloadingAppUpdate) return@launch
                // Fast path: if verified local APK already exists and not forced, launch installer directly!
                val existingCached = info.cachedFilePath?.takeIf { !intent.forceRedownload }
                if (existingCached != null && File(existingCached).exists() && File(existingCached).length() > 0L) {
                    _state.update {
                        it.copy(
                            appUpdateProgress = "正在打开安装…",
                            updateError = null
                        )
                    }
                    _effects.tryEmit(AgydEffect.InstallApkFile(existingCached))
                    return@launch
                }
                if (info.apkDownloadUrl.isNullOrBlank()) {
                    _effects.tryEmit(AgydEffect.OpenCustomTab(info.releaseUrl))
                    return@launch
                }
                _state.update {
                    it.copy(
                        isDownloadingAppUpdate = true,
                        appUpdateInfo = if (intent.forceRedownload) {
                            it.appUpdateInfo?.copy(cachedFilePath = null, partialBytes = 0L)
                        } else {
                            it.appUpdateInfo
                        },
                        appUpdateProgress = "准备下载…",
                        updateError = null
                    )
                }
                val prefs = _state.value.preferences
                val proxy = prefs.httpsProxy.ifBlank { prefs.httpProxy.ifBlank { prefs.allProxy } }.ifBlank { null }
                val res = runtimeManager.downloadAppUpdateApk(
                    update = info,
                    forceRedownload = intent.forceRedownload,
                    proxyUrl = proxy,
                    onProgress = { msg -> _state.update { it.copy(appUpdateProgress = msg) } }
                )
                res.onSuccess { file ->
                    _state.update {
                        it.copy(
                            isDownloadingAppUpdate = false,
                            appUpdateInfo = it.appUpdateInfo?.copy(
                                cachedFilePath = file.absolutePath,
                                partialBytes = 0L
                            ),
                            appUpdateProgress = "下载完成，请确认安装"
                        )
                    }
                    _effects.tryEmit(AgydEffect.InstallApkFile(file.absolutePath))
                }.onFailure { err ->
                    val partial = runtimeManager.getPartialAppUpdateBytes(_state.value.appUpdateInfo)
                    _state.update {
                        it.copy(
                            isDownloadingAppUpdate = false,
                            appUpdateInfo = it.appUpdateInfo?.copy(partialBytes = partial),
                            appUpdateProgress = null,
                            updateError = err.message ?: "下载失败"
                        )
                    }
                }
            }

            is AgydIntent.UpdateOfficialAgy -> scope.launch {
                val cur = _state.value
                if (cur.isUpdatingAgy || cur.isDownloadingAgy) return@launch
                if (cur.activeTurn.isActive) {
                    _state.update {
                        it.copy(updateError = "当前有任务正在执行，请等待完成或停止后再更新")
                    }
                    return@launch
                }
                val wasConnected = cur.connectionState == DaemonConnectionState.CONNECTED
                _state.update {
                    it.copy(
                        isUpdatingAgy = true,
                        agyUpdateInfo = if (intent.forceRedownload) {
                            it.agyUpdateInfo?.copy(cachedFilePath = null, partialBytes = 0L)
                        } else {
                            it.agyUpdateInfo
                        },
                        agyUpdateProgress = "准备更新…",
                        updateError = null
                    )
                }
                if (wasConnected) {
                    wsClient.disconnect()
                    runtimeManager.stopDaemonGracefully()
                }
                val prefs = _state.value.preferences
                val proxy = prefs.httpsProxy.ifBlank { prefs.httpProxy.ifBlank { prefs.allProxy } }.ifBlank { null }
                val res = runtimeManager.downloadLatestOfficialAgy(
                    channel = prefs.agyUpdateChannel,
                    knownUpdate = cur.agyUpdateInfo,
                    forceRedownload = intent.forceRedownload,
                    proxyUrl = proxy,
                    onProgress = { msg -> _state.update { it.copy(agyUpdateProgress = msg) } }
                )
                res.onSuccess { installed ->
                    preferencesRepository.setAgyBinPath(installed.path)
                    preferencesRepository.setDropTargetMode(DropTargetMode.SHELL_2000)
                    preferencesRepository.setDetectedTermuxUid(null)
                    _state.update { st ->
                        st.copy(
                            isUpdatingAgy = false,
                            agyVersion = installed.version,
                            agyProbe = AgyProbeResult(
                                foundPath = installed.path,
                                version = installed.version,
                                meetsMinVersion = RootRuntimeManager.isVersionAtLeast(installed.version),
                                termuxOwnerUid = null,
                                detail = "已安装 v${installed.version}"
                            ),
                            agyUpdateInfo = st.agyUpdateInfo?.copy(
                                currentVersion = installed.version,
                                hasUpdate = RootRuntimeManager.isVersionNewer(
                                    st.agyUpdateInfo.latestVersion,
                                    installed.version
                                ),
                                cachedFilePath = null,
                                partialBytes = 0L
                            ),
                            agyUpdateProgress = "已更新至 v${installed.version}"
                        )
                    }
                    if (wasConnected) {
                        val restartRes = runtimeManager.startDaemon(_state.value.preferences, runtimeJsonFile)
                        if (restartRes.isSuccess) {
                            kotlinx.coroutines.delay(900L)
                            wsClient.connect()
                        }
                    }
                }.onFailure { err ->
                    val partial = runtimeManager.getPartialAgyUpdateBytes(_state.value.agyUpdateInfo)
                    _state.update {
                        it.copy(
                            isUpdatingAgy = false,
                            agyUpdateInfo = it.agyUpdateInfo?.copy(partialBytes = partial),
                            agyUpdateProgress = null,
                            updateError = err.message ?: "更新失败"
                        )
                    }
                    if (wasConnected) {
                        runtimeManager.startDaemon(_state.value.preferences, runtimeJsonFile)
                        kotlinx.coroutines.delay(900L)
                        wsClient.connect()
                    }
                }
            }

            is AgydIntent.OpenExternalUrl -> {
                _effects.tryEmit(AgydEffect.OpenCustomTab(intent.url))
            }
        }
    }

    private fun applyPreferredConfigToSession(sid: String) {
        if (!appliedPreferredConfigSessions.add(sid)) return
        val prefs = _state.value.preferences
        val cfg = _state.value.sessionConfig
        val prefModel = prefs.preferredModelValue.trim()
        val modelSupported = cfg.availableModels.isEmpty() ||
            cfg.availableModels.any { it.value == prefModel }
        if (prefModel.isNotEmpty() && prefModel != cfg.currentModelValue && modelSupported) {
            val resolvedName = cfg.availableModels.firstOrNull { it.value == prefModel }?.name
                ?: prefs.preferredModelName.ifBlank { prefModel }
            _state.update { cur ->
                cur.copy(
                    sessionConfig = cur.sessionConfig.copy(
                        currentModelValue = prefModel,
                        currentModelName = resolvedName
                    )
                )
            }
            wsClient.requestSetSessionConfig(sid, "model", prefModel)
        }
        val prefThought = prefs.preferredThoughtLevel.trim()
        val thoughtSupported = cfg.availableThoughtLevels.isEmpty() ||
            cfg.availableThoughtLevels.any { it.value == prefThought }
        if (prefThought.isNotEmpty() && prefThought != cfg.currentThoughtLevel && thoughtSupported) {
            _state.update { cur ->
                cur.copy(
                    sessionConfig = cur.sessionConfig.copy(
                        currentThoughtLevel = prefThought
                    )
                )
            }
            wsClient.requestSetSessionConfig(sid, "thought_level", prefThought)
        }
    }

    private fun probeLocalModelCatalogIfNeeded(force: Boolean = false) {
        val cur = _state.value
        if (cur.connectionState != DaemonConnectionState.CONNECTED) return
        if (!force && cur.sessionConfig.availableModels.isNotEmpty()) return
        if (!force && modelProbeAttemptedThisConnection) return
        if (cur.currentSessionId != null || cur.activeTurn.isActive) return
        if (!cur.backgroundModelProbeSessionId.isNullOrBlank()) return

        val candidate = cur.sessions.firstOrNull { it.sessionId !in cur.preferences.deletedSessionIds }
        if (candidate == null) {
            if (force) {
                wsClient.requestSessionList()
            }
            return
        }
        modelProbeAttemptedThisConnection = true
        val probeWorkDir = candidate.workDir?.takeIf { it.isNotBlank() } ?: cur.preferences.workDir
        inFlightLocalLoadSessionIds += candidate.sessionId
        _state.update { latest ->
            latest.copy(
                backgroundModelProbeSessionId = candidate.sessionId,
                sessionTimelines = latest.sessionTimelines - candidate.sessionId
            )
        }
        val reqId = wsClient.requestSessionLoad(candidate.sessionId, probeWorkDir)
        if (reqId == null) {
            inFlightLocalLoadSessionIds.remove(candidate.sessionId)
        }
    }

    private fun queryAccountUsage(forceRefresh: Boolean) {
        val prefs = _state.value.preferences
        if (prefs.useGeminiApiKeyMode) {
            _state.update {
                it.copy(
                    accountQuotaLoading = false,
                    accountQuotaError = null,
                    accountQuota = AccountQuotaState(
                        description = "当前使用自定义 API Key，无订阅额度。",
                        groups = emptyList(),
                        updatedAtMs = System.currentTimeMillis(),
                        supported = false,
                        authMode = "gemini_api_key",
                        cached = false,
                        debounced = false
                    )
                )
            }
            return
        }
        val now = System.currentTimeMillis()
        val cachedQuota = _state.value.accountQuota
        if (!forceRefresh &&
            cachedQuota != null &&
            (!cachedQuota.supported || cachedQuota.groups.isNotEmpty()) &&
            (now - cachedQuota.updatedAtMs) < 90_000L
        ) {
            return
        }
        _state.update { it.copy(accountQuotaLoading = true, accountQuotaError = null) }
        val reqId = wsClient.requestAccountUsage(forceRefresh = forceRefresh)
        if (reqId == null) {
            _state.update {
                it.copy(
                    accountQuotaLoading = false,
                    accountQuotaError = "Daemon 尚未连接，请稍后重试"
                )
            }
        }
    }

    /**
     * Automatically verify Root, sync bundled `agyd` daemon when SHA-256 changes, probe local
     * `agy`, and auto-connect `agyd serve` when onboarding was already completed.
     */
    private fun autoBootstrapRuntime(prefs: UserPreferences) {
        if (prefs.onboardingCompleted) {
            prewarmRemoteInBackground()
        }
        scope.launch {
            if (prefs.isRemotePcDaemon) {
                if (prefs.onboardingCompleted &&
                    prefs.remoteDaemonUrl.isNotBlank() &&
                    prefs.remoteDaemonToken.isNotBlank() &&
                    _state.value.connectionState == DaemonConnectionState.DISCONNECTED
                ) {
                    dispatch(AgydIntent.StartAndConnectDaemon)
                } else {
                    _state.update { it.copy(isLoadingLocalSessions = false) }
                }
                return@launch
            }
            val root = runtimeManager.checkRootAndMountMaster()
            _state.update { it.copy(rootCheck = root) }
            if (!root.hasRoot) {
                _state.update { it.copy(isLoadingLocalSessions = false) }
                return@launch
            }

            if (prefs.backgroundKeepAliveEnabled) {
                _effects.tryEmit(AgydEffect.ToggleKeepAliveService(true))
                if (!keepAliveAppliedOnce) {
                    keepAliveAppliedOnce = true
                    scope.launch {
                        val res = runtimeManager.applyRootKeepAlive()
                        if (_state.value.preferences.backgroundKeepAliveEnabled) {
                            _state.update { it.copy(keepAliveStatus = res.detail) }
                        }
                    }
                }
            }

            val deploy = runtimeManager.deployDaemonFromAssets()
            _state.update { it.copy(deployResult = deploy) }

            val probe = runtimeManager.probeLocalAgy(prefs.agyBinPath)
            if (probe.foundPath != null && probe.foundPath != prefs.agyBinPath) {
                preferencesRepository.setAgyBinPath(probe.foundPath)
            }
            if (prefs.autoCheckUpdatesOnLaunch) {
                dispatch(AgydIntent.CheckAllUpdates)
            }
            _state.update { it.copy(agyProbe = probe, agyVersion = probe.version) }

            if (prefs.onboardingCompleted && deploy.ok && probe.meetsMinVersion &&
                _state.value.connectionState == DaemonConnectionState.DISCONNECTED
            ) {
                dispatch(AgydIntent.StartAndConnectDaemon)
            } else if (_state.value.connectionState != DaemonConnectionState.CONNECTED) {
                _state.update { it.copy(isLoadingLocalSessions = false) }
            }
        }
    }

    /**
     * Automatically reconnect to the running Root `agyd` daemon with exponential backoff
     * whenever the WebSocket drops (e.g., after brief background suspension).
     */
    private fun scheduleAutoReconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val delaysMs = longArrayOf(1_500L, 3_000L, 6_000L, 10_000L)
            delaysMs.forEachIndexed { idx, waitMs ->
                val attempt = idx + 1
                val curBefore = _state.value
                if (curBefore.connectionState == DaemonConnectionState.CONNECTED) return@launch
                if (!curBefore.preferences.onboardingCompleted) return@launch
                val reasonSuffix = curBefore.bannerMessage
                    ?.substringAfter("：", "")
                    ?.substringBefore("（正在")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.startsWith("正在") }
                _state.update { s ->
                    if (s.connectionState == DaemonConnectionState.CONNECTED) s
                    else s.copy(
                        bannerMessage = if (reasonSuffix != null) {
                            "连接已断开（正在重连 $attempt/${delaysMs.size}）"
                        } else {
                            "连接已断开（正在重连 $attempt/${delaysMs.size}）"
                        }
                    )
                }
                kotlinx.coroutines.delay(waitMs)
                val cur = _state.value
                if (cur.connectionState == DaemonConnectionState.CONNECTED) return@launch
                if (!cur.preferences.onboardingCompleted) return@launch
                if (cur.preferences.isRemotePcDaemon) {
                    if (cur.preferences.remoteDaemonUrl.isBlank() || cur.preferences.remoteDaemonToken.isBlank()) {
                        return@launch
                    }
                    val probe = wsClient.probeRemoteDaemonStatus(
                        rawUrl = cur.preferences.remoteDaemonUrl,
                        bearerToken = cur.preferences.remoteDaemonToken,
                        timeoutMs = 3_000L
                    )
                    if (probe.isSuccess) {
                        _state.update { it.copy(connectionState = DaemonConnectionState.CONNECTING) }
                        wsClient.connectRemote(
                            rawUrl = cur.preferences.remoteDaemonUrl,
                            bearerToken = cur.preferences.remoteDaemonToken
                        )
                        return@launch
                    }
                } else {
                    val probe = wsClient.probeRunningDaemonStatus(timeoutMs = 1_500L)
                    if (probe.isSuccess) {
                        _state.update { it.copy(connectionState = DaemonConnectionState.CONNECTING) }
                        wsClient.connect()
                        return@launch
                    }
                }
            }
        }
    }

    private fun syncCurrentUiToRemoteBucket() {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid?.takeIf { it.isNotBlank() } ?: return
        val cid = cur.remoteSelectedCascadeId?.takeIf { it.isNotBlank() } ?: return
        val bucket = peekBucket(uuid, cid) ?: if (cur.remoteTimeline.isNotEmpty()) {
            bucketFor(uuid, cid)
        } else {
            return
        }
        bucket.timeline = cur.remoteTimeline
        bucket.windowStartIndex = cur.remoteWindowStartIndex
        bucket.windowEndIndex = cur.remoteWindowEndIndex
        bucket.contextWindow = cur.remoteContextWindow
        bucket.turnUsage = cur.remoteTurnUsage
        bucket.sessionUsage = cur.remoteSessionUsage
        bucket.workspaceArtifacts = cur.remoteWorkspaceArtifacts
        bucket.backgroundTasks = cur.remoteBackgroundTasks
        bucket.pendingApprovals = cur.remotePendingApprovals
        bucket.selectedModelOverride = cur.remoteSelectedModelOverride
        if (cur.remoteSessionConfig.availableModels.isNotEmpty()) {
            bucket.sessionConfig = cur.remoteSessionConfig
        }
    }

    private fun projectRemoteBucketToUi(
        instanceUuid: String,
        cascadeId: String,
        closeDrawer: Boolean
    ): Boolean {
        val bucket = peekBucket(instanceUuid, cascadeId) ?: return false
        if (bucket.stepsByIndex.isEmpty() && bucket.timeline.isEmpty()) return false
        cancelActiveRemoteViewJobs()

        _state.update { cur ->
            val sessWaiting = cur.remoteSessions
                .firstOrNull { it.cascadeId == cascadeId }
                ?.waitingInteractions
                .orEmpty()
            val mergedApprovals = if (sessWaiting.isNotEmpty()) {
                syncRemotePendingInteractions(cascadeId, sessWaiting)
            } else {
                bucket.pendingApprovals
            }
            cur.copy(
                remoteSelectedCascadeId = cascadeId,
                remoteTimeline = bucket.timeline,
                remoteContextWindow = bucket.contextWindow,
                remoteTurnUsage = bucket.turnUsage,
                remoteSessionUsage = bucket.sessionUsage,
                remoteWorkspaceArtifacts = bucket.workspaceArtifacts,
                remoteIsLoadingArtifacts = false,
                remotePendingApprovals = mergedApprovals,
                remoteBackgroundTasks = bucket.backgroundTasks,
                remoteWindowStartIndex = bucket.windowStartIndex,
                remoteWindowEndIndex = bucket.windowEndIndex,
                remoteSelectedModelOverride = bucket.selectedModelOverride,
                remoteSessionConfig = if (bucket.sessionConfig.availableModels.isNotEmpty()) {
                    bucket.sessionConfig
                } else {
                    cur.remoteSessionConfig
                },
                remoteIsLoadingOlderSteps = false,
                remoteOlderLoadError = null,
                remoteIsLoadingSteps = false,
                remoteIsLoading = cur.remoteIsLoadingHosts || cur.remoteIsLoadingSessions,
                remotePollingParked = false,
                drawerOpen = if (closeDrawer) false else cur.drawerOpen,
                remoteError = null
            )
        }
        return true
    }

    private fun stripAttachmentDisplayHeader(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith("📎 ")) return trimmed
        val sep = trimmed.indexOf("\n\n")
        return if (sep >= 0) trimmed.substring(sep + 2).trim() else ""
    }

    private fun handleRecallUserMessage(
        itemId: String,
        text: String,
        isLatestUserMessage: Boolean
    ) {
        val cur = _state.value
        val cleanText = stripAttachmentDisplayHeader(text).ifBlank { text.trim() }
        val mergedDraft = if (cur.inputDraft.isBlank()) cleanText else "$cleanText\n${cur.inputDraft}"

        if (cur.controlMode == ControlMode.REMOTE) {
            val uuid = cur.remoteSelectedInstanceUuid
            val cid = cur.remoteSelectedCascadeId
            if (itemId.startsWith("remote-opt-")) {
                pendingRemoteDraftSendToken = null
                peekBucket(uuid, cid)?.let { b ->
                    b.timeline = b.timeline.filterNot { it.id == itemId }
                }
                _state.update { s ->
                    s.copy(
                        remoteTimeline = s.remoteTimeline.filterNot { it.id == itemId },
                        inputDraft = mergedDraft,
                        bannerMessage = "已撤回消息至输入框"
                    )
                }
                return
            }
            if (uuid.isNullOrBlank() || cid.isNullOrBlank()) {
                _state.update { it.copy(inputDraft = mergedDraft, bannerMessage = "已填入输入框") }
                return
            }
            val sess = cur.remoteSessions.firstOrNull { it.cascadeId == cid }
            val wasRunning = sess?.isRunning == true || cur.remoteIsSending
            val msgIdx = cur.remoteTimeline.indexOfLast { it.id == itemId }
            val isOnlyTurn = cur.remoteWindowStartIndex == 0 &&
                msgIdx >= 0 &&
                cur.remoteTimeline.take(msgIdx).none { it is ChatTimelineItem.UserParagraph }

            scope.launch {
                if (wasRunning) {
                    AntigravityRemoteClient.cancelSession(uuid, cid)
                }
                if (isOnlyTurn) {
                    val delRes = AntigravityRemoteClient.deleteSession(uuid, cid)
                    if (delRes.isSuccess) {
                        remoteSessionBuckets.remove(RemoteSessionKey(uuid, cid))
                        cancelActiveRemoteViewJobs()
                        _state.update { s ->
                            val stillViewing = s.remoteSelectedInstanceUuid == uuid && s.remoteSelectedCascadeId == cid
                            s.copy(
                                remoteSessions = s.remoteSessions.filterNot { it.cascadeId == cid },
                                remoteSelectedCascadeId = if (stillViewing) null else s.remoteSelectedCascadeId,
                                remoteTimeline = if (stillViewing) emptyList() else s.remoteTimeline,
                                remoteContextWindow = if (stillViewing) null else s.remoteContextWindow,
                                remoteTurnUsage = if (stillViewing) null else s.remoteTurnUsage,
                                remoteSessionUsage = if (stillViewing) null else s.remoteSessionUsage,
                                remoteBackgroundTasks = if (stillViewing) emptyList() else s.remoteBackgroundTasks,
                                remotePendingApprovals = if (stillViewing) emptyList() else s.remotePendingApprovals,
                                remoteWindowStartIndex = if (stillViewing) 0 else s.remoteWindowStartIndex,
                                remoteWindowEndIndex = if (stillViewing) 0 else s.remoteWindowEndIndex,
                                remoteIsSending = false,
                                remoteActiveTurnStartedAtMs = null,
                                inputDraft = mergedDraft,
                                bannerMessage = "已撤回消息至输入框"
                            )
                        }
                        return@launch
                    }
                }
                _state.update { s ->
                    s.copy(
                        remoteIsSending = false,
                        remoteActiveTurnStartedAtMs = if (wasRunning) null else s.remoteActiveTurnStartedAtMs,
                        inputDraft = mergedDraft,
                        bannerMessage = if (wasRunning) "已停止当前执行，原文已退回输入框" else "原文已退回输入框"
                    )
                }
                if (wasRunning) {
                    refreshRemoteSessionsSilent(uuid)
                    loadRemoteSteps(uuid, cid, showSpinner = false, incremental = true)
                }
            }
            return
        }

        // Local mode recall
        val sid = cur.currentSessionId
        val isActiveHere = cur.activeTurn.isActive &&
            (cur.activeTurn.sessionId == null || cur.activeTurn.sessionId == sid)
        if (isActiveHere) {
            suppressAutoQueueDrain = true
            wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = sid)
        }
        val msgIdx = cur.timeline.indexOfLast { it.id == itemId }
        val isOnlyTurn = msgIdx >= 0 && cur.timeline.take(msgIdx).none { it is ChatTimelineItem.UserParagraph }

        if (isOnlyTurn) {
            if (!sid.isNullOrBlank()) {
                scope.launch {
                    preferencesRepository.markSessionDeleted(sid)
                    runCatching { runtimeManager.deleteSessionFiles(sid) }
                }
                sessionPolicyModes.remove(sid)
            }
            activePolicyMode = RiskPolicyMode.ASK
            _state.update { s ->
                s.copy(
                    currentSessionId = null,
                    awaitingNewSessionId = false,
                    loadingLocalSessionId = null,
                    timeline = emptyList(),
                    contextWindow = null,
                    turnUsage = null,
                    sessionUsage = null,
                    sessions = if (!sid.isNullOrBlank()) s.sessions.filterNot { it.sessionId == sid } else s.sessions,
                    sessionTimelines = if (!sid.isNullOrBlank()) s.sessionTimelines - sid else s.sessionTimelines,
                    inputDraft = mergedDraft,
                    bannerMessage = "已撤回消息至输入框"
                )
            }
        } else if (isLatestUserMessage && msgIdx >= 0) {
            val truncated = cur.timeline.take(msgIdx)
            _state.update { s ->
                s.copy(
                    timeline = truncated,
                    sessionTimelines = if (!sid.isNullOrBlank()) s.sessionTimelines + (sid to truncated) else s.sessionTimelines,
                    inputDraft = mergedDraft,
                    bannerMessage = if (isActiveHere) "已停止当前执行，消息已撤回至输入框" else "已将消息退回输入框"
                )
            }
        } else {
            _state.update { s ->
                s.copy(
                    inputDraft = mergedDraft,
                    bannerMessage = "已填入输入框"
                )
            }
        }
    }

    private fun handleEditAndResendUserMessage(
        itemId: String,
        originalText: String,
        editedText: String,
        isLatestUserMessage: Boolean
    ) {
        val cleaned = editedText.trim()
        if (cleaned.isEmpty()) return
        val cur = _state.value

        if (cur.controlMode == ControlMode.REMOTE) {
            val uuid = cur.remoteSelectedInstanceUuid ?: return
            val cid = cur.remoteSelectedCascadeId
            val sess = cur.remoteSessions.firstOrNull { it.cascadeId == cid }
            val wasRunning = sess?.isRunning == true || cur.remoteIsSending
            val msgIdx = cur.remoteTimeline.indexOfLast { it.id == itemId }
            val isOnlyTurn = cid != null &&
                cur.remoteWindowStartIndex == 0 &&
                msgIdx >= 0 &&
                cur.remoteTimeline.take(msgIdx).none { it is ChatTimelineItem.UserParagraph }

            scope.launch {
                if (wasRunning && !cid.isNullOrBlank()) {
                    AntigravityRemoteClient.cancelSession(uuid, cid)
                }
                if (isOnlyTurn && cid != null) {
                    val delRes = AntigravityRemoteClient.deleteSession(uuid, cid)
                    if (delRes.isSuccess) {
                        remoteSessionBuckets.remove(RemoteSessionKey(uuid, cid))
                        cancelActiveRemoteViewJobs()
                        _state.update { s ->
                            val stillViewing = s.remoteSelectedInstanceUuid == uuid && s.remoteSelectedCascadeId == cid
                            s.copy(
                                remoteSessions = s.remoteSessions.filterNot { it.cascadeId == cid },
                                remoteSelectedCascadeId = if (stillViewing) null else s.remoteSelectedCascadeId,
                                remoteTimeline = if (stillViewing) emptyList() else s.remoteTimeline,
                                remoteContextWindow = if (stillViewing) null else s.remoteContextWindow,
                                remoteTurnUsage = if (stillViewing) null else s.remoteTurnUsage,
                                remoteSessionUsage = if (stillViewing) null else s.remoteSessionUsage,
                                remoteBackgroundTasks = if (stillViewing) emptyList() else s.remoteBackgroundTasks,
                                remotePendingApprovals = if (stillViewing) emptyList() else s.remotePendingApprovals,
                                remoteWindowStartIndex = if (stillViewing) 0 else s.remoteWindowStartIndex,
                                remoteWindowEndIndex = if (stillViewing) 0 else s.remoteWindowEndIndex,
                                remoteIsSending = false,
                                remoteActiveTurnStartedAtMs = null
                            )
                        }
                        sendRemotePrompt(
                            overrideText = cleaned,
                            overrideAttachments = emptyList(),
                            targetCascadeId = null,
                            forceImmediate = true
                        )
                        return@launch
                    }
                }
                if (wasRunning) {
                    kotlinx.coroutines.delay(260L)
                }
                sendRemotePrompt(
                    overrideText = cleaned,
                    overrideAttachments = emptyList(),
                    targetCascadeId = cid,
                    forceImmediate = true
                )
            }
            return
        }

        // Local mode edit & resend
        val sid = cur.currentSessionId
        val isActiveHere = cur.activeTurn.isActive &&
            (cur.activeTurn.sessionId == null || cur.activeTurn.sessionId == sid)
        val msgIdx = cur.timeline.indexOfLast { it.id == itemId }
        val isOnlyTurn = msgIdx >= 0 && cur.timeline.take(msgIdx).none { it is ChatTimelineItem.UserParagraph }

        if (isOnlyTurn) {
            if (!sid.isNullOrBlank()) {
                scope.launch {
                    preferencesRepository.markSessionDeleted(sid)
                    runCatching { runtimeManager.deleteSessionFiles(sid) }
                }
                sessionPolicyModes.remove(sid)
            }
            _state.update { s ->
                s.copy(
                    currentSessionId = null,
                    awaitingNewSessionId = false,
                    loadingLocalSessionId = null,
                    timeline = emptyList(),
                    contextWindow = null,
                    turnUsage = null,
                    sessionUsage = null,
                    sessions = if (!sid.isNullOrBlank()) s.sessions.filterNot { it.sessionId == sid } else s.sessions,
                    sessionTimelines = if (!sid.isNullOrBlank()) s.sessionTimelines - sid else s.sessionTimelines
                )
            }
            if (isActiveHere) {
                pendingImmediateLocalPrompt = QueuedFollowUpPrompt(
                    id = "edit-${UUID.randomUUID()}",
                    text = cleaned,
                    attachments = emptyList(),
                    mode = ControlMode.LOCAL,
                    sessionId = null
                )
                suppressAutoQueueDrain = true
                wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = sid)
            } else {
                dispatchLocalPromptNow(
                    rawText = cleaned,
                    attachments = emptyList(),
                    targetSessionId = null
                )
            }
        } else {
            if (isLatestUserMessage && msgIdx >= 0) {
                val truncated = cur.timeline.take(msgIdx)
                _state.update { s ->
                    s.copy(
                        timeline = truncated,
                        sessionTimelines = if (!sid.isNullOrBlank()) s.sessionTimelines + (sid to truncated) else s.sessionTimelines
                    )
                }
            }
            if (isActiveHere) {
                pendingImmediateLocalPrompt = QueuedFollowUpPrompt(
                    id = "edit-${UUID.randomUUID()}",
                    text = cleaned,
                    attachments = emptyList(),
                    mode = ControlMode.LOCAL,
                    sessionId = sid
                )
                suppressAutoQueueDrain = true
                wsClient.sendEmergencyStop(forceKillGroup = false, sessionId = sid)
            } else {
                dispatchLocalPromptNow(
                    rawText = cleaned,
                    attachments = emptyList(),
                    targetSessionId = sid
                )
            }
        }
    }

    private fun openRemoteBackgroundStepOutput(
        title: String,
        stepIndex: Int?,
        logPath: String?,
        fallbackOutput: String,
        preserveExistingContent: Boolean = false
    ) {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid
        val cid = cur.remoteSelectedCascadeId
        val cleanLogPath = logPath?.trim()?.takeIf { it.isNotBlank() }
            ?.let { AntigravityRemoteClient.decodeFileUriToPath(it) }
        val displayTitle = title.ifBlank { "挂起任务输出" }

        previewBackgroundJob?.cancel()
        previewArtifactIsRemote = true
        previewArtifactSourceCardId = null
        previewBackgroundFallbackOutput = fallbackOutput

        val canFetchRemote = !uuid.isNullOrBlank() && !cid.isNullOrBlank() &&
            (!cleanLogPath.isNullOrBlank() || stepIndex != null)
        _state.update {
            val keepOldContent = preserveExistingContent &&
                !it.previewArtifactContent.isNullOrBlank() &&
                !it.previewArtifactContent.startsWith("正在获取")
            it.copy(
                previewArtifactPath = cleanLogPath ?: it.previewArtifactPath.orEmpty(),
                previewArtifactTitle = displayTitle,
                previewArtifactContent = when {
                    keepOldContent -> it.previewArtifactContent
                    canFetchRemote -> "正在获取任务实时输出…"
                    else -> fallbackOutput.ifBlank { "任务正在后台运行，暂未产生输出内容，可点击右上角刷新。" }
                },
                previewArtifactImageBytes = null,
                previewArtifactDiffLines = emptyList(),
                previewArtifactAddedLines = 0,
                previewArtifactRemovedLines = 0,
                previewBackgroundStepIndex = stepIndex,
                previewIsLiveActive = canFetchRemote,
                previewIsLiveRefreshing = canFetchRemote
            )
        }
        if (!canFetchRemote) return

        val targetUuid = uuid
        val targetCid = cid
        val selectedSess = cur.remoteSessions.firstOrNull { it.cascadeId == targetCid }
        val trajId = selectedSess?.trajectoryId?.ifBlank { targetCid } ?: targetCid
        val wsUri = selectedSess?.workspaceUri

        previewBackgroundJob = scope.launch(Dispatchers.IO) {
            var resolvedPath: String = cleanLogPath.orEmpty()
            var tick = 0
            while (true) {
                val snapBefore = _state.value
                if (snapBefore.previewArtifactTitle != displayTitle ||
                    snapBefore.previewBackgroundStepIndex != stepIndex
                ) {
                    return@launch
                }
                if (tick > 0) {
                    withContext(Dispatchers.Main.immediate) {
                        _state.update { s ->
                            if (s.previewArtifactTitle == displayTitle && s.previewBackgroundStepIndex == stepIndex) {
                                s.copy(previewIsLiveRefreshing = true)
                            } else s
                        }
                    }
                }

                var fetchedText: String? = null
                var stepIsTerminal = false

                // 1. If we already know the log file path, read its freshest contents directly.
                if (resolvedPath.isNotBlank()) {
                    val readRes = AntigravityRemoteClient.readRemoteFileDetailed(
                        instanceUuid = targetUuid,
                        cascadeId = targetCid,
                        pathOrUri = resolvedPath,
                        workspaceUri = wsUri,
                        isImage = false
                    )
                    fetchedText = readRes.getOrNull()?.text?.takeIf { it.isNotBlank() }
                }

                // 2. Also query the single step at FULL verbosity on initial load, whenever logPath is unknown,
                //    when ReadFile returned blank, or every 3rd tick to detect newly-created log files & completion.
                if (stepIndex != null && (tick == 0 || resolvedPath.isBlank() || fetchedText.isNullOrBlank() || tick % 3 == 0)) {
                    val liveRes = AntigravityRemoteClient.fetchRemoteStepLiveOutput(
                        instanceUuid = targetUuid,
                        cascadeId = targetCid,
                        stepIndex = stepIndex,
                        trajectoryId = trajId,
                        workspaceUri = wsUri
                    )
                    liveRes.onSuccess { live ->
                        stepIsTerminal = live.isTerminal
                        if (!live.logPath.isNullOrBlank()) {
                            resolvedPath = live.logPath
                        }
                        if (live.text.isNotBlank() && (fetchedText.isNullOrBlank() || live.text.length >= fetchedText.length)) {
                            fetchedText = live.text
                        }
                    }
                }

                val nowMs = System.currentTimeMillis()
                val latestState = _state.value
                val stillTrackedAsActive = latestState.remoteBackgroundTasks.any { t ->
                    (stepIndex != null && t.stepIndex == stepIndex) ||
                        (resolvedPath.isNotBlank() && t.logPath == resolvedPath)
                }
                val stillRunningInTimeline = stepIndex != null && latestState.remoteTimeline
                    .filterIsInstance<ChatTimelineItem.ToolCard>()
                    .any { c ->
                        c.backgroundStepIndex == stepIndex &&
                            c.stage.lowercase() !in setOf("completed", "done", "succeeded", "failed", "error", "denied", "cancelled")
                    }
                val keepPolling = !stepIsTerminal || stillTrackedAsActive || stillRunningInTimeline

                withContext(Dispatchers.Main.immediate) {
                    _state.update { s ->
                        if (s.previewArtifactTitle != displayTitle || s.previewBackgroundStepIndex != stepIndex) {
                            s
                        } else {
                            val prevValid = s.previewArtifactContent
                                ?.takeIf { it.isNotBlank() && !it.startsWith("正在获取") }
                            val finalContent = fetchedText?.takeIf { it.isNotBlank() }
                                ?: prevValid
                                ?: fallbackOutput.takeIf { it.isNotBlank() }
                                ?: "任务正在后台运行，暂未产生输出内容，正在持续刷新…"
                            s.copy(
                                previewArtifactPath = resolvedPath,
                                previewArtifactContent = finalContent,
                                previewArtifactImageBytes = null,
                                previewIsLiveRefreshing = false,
                                previewIsLiveActive = keepPolling,
                                previewLastUpdatedAtMs = nowMs
                            )
                        }
                    }
                }

                if (!keepPolling) {
                    return@launch
                }
                tick++
                kotlinx.coroutines.delay(2_000L)
            }
        }
    }

    private suspend fun hydrateRemoteHeatmapDiskCacheIfNeeded() {
        if (remoteHeatmapDiskCacheHydrated) return
        val entries = runtimeManager.readRemoteHeatmapCache()
        for (e in entries) {
            if (e.instanceUuid.isBlank() || e.cascadeId.isBlank() || e.lastModifiedTime.isBlank()) continue
            remoteSessionHeatmapCache.putIfAbsent(
                RemoteSessionKey(e.instanceUuid, e.cascadeId),
                CachedRemoteSessionHeatmap(
                    lastModifiedTime = e.lastModifiedTime,
                    buckets = e.buckets
                )
            )
        }
        remoteHeatmapDiskCacheHydrated = true
    }

    private fun persistRemoteHeatmapCacheAsync() {
        scope.launch(Dispatchers.IO) {
            val snapshot = remoteSessionHeatmapCache.entries.map { (key, value) ->
                RemoteHeatmapCacheEntry(
                    instanceUuid = key.instanceUuid,
                    cascadeId = key.cascadeId,
                    lastModifiedTime = value.lastModifiedTime,
                    buckets = value.buckets
                )
            }
            runtimeManager.writeRemoteHeatmapCache(snapshot)
        }
    }

    /**
     * Silently pre-warms remote hosts, sessions, model catalog, and recent uncached session
     * usage buckets once at app launch (single-flight deduplicated, off the main thread) so
     * switching to Remote or opening the Token Heatmap feels instant.
     */
    private fun prewarmRemoteInBackground() {
        scope.launch(Dispatchers.IO) {
            hydrateRemoteHeatmapDiskCacheIfNeeded()
            val hasCreds = runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(false)
            _state.update { it.copy(remoteHasCredentials = hasCreds) }
            if (!hasCreds) return@launch
            val res = ensureRemoteDiscoverySingleFlight(force = false)
            res.onSuccess { (uuid, sessions) ->
                prewarmRecentRemoteHeatmapBuckets(uuid, sessions)
            }
        }
    }

    private fun prewarmRecentRemoteHeatmapBuckets(
        instanceUuid: String,
        sessions: List<RemoteSession>
    ) {
        if (remoteHeatmapPrewarmJob?.isActive == true) return
        remoteHeatmapPrewarmJob = scope.launch(Dispatchers.IO) {
            hydrateRemoteHeatmapDiskCacheIfNeeded()
            val cutoffMs = System.currentTimeMillis() - (92L * 86_400_000L)
            val uncachedRecent = sessions
                .asSequence()
                .filter { it.stepCount > 0 }
                .filter { s ->
                    val modMs = TokenHeatmapAggregator.parseTimestampStringMs(s.lastModifiedTime)
                    modMs == null || modMs >= cutoffMs
                }
                .sortedByDescending { s ->
                    TokenHeatmapAggregator.parseTimestampStringMs(s.lastModifiedTime) ?: 0L
                }
                .filter { s ->
                    val cached = remoteSessionHeatmapCache[RemoteSessionKey(instanceUuid, s.cascadeId)]
                    cached == null || cached.lastModifiedTime != s.lastModifiedTime
                }
                .take(8)
                .toList()
            if (uncachedRecent.isEmpty()) return@launch
            val semaphore = Semaphore(2)
            var fetchedAny = false
            coroutineScope {
                uncachedRecent.map { sess ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            AntigravityRemoteClient.getSessionUsage(
                                instanceUuid = instanceUuid,
                                cascadeId = sess.cascadeId,
                                readTimeoutMs = 22_000,
                                includeTokenBaseFallback = false,
                                fallbackModifiedTime = sess.lastModifiedTime
                            ).onSuccess { snap ->
                                remoteSessionHeatmapCache[RemoteSessionKey(instanceUuid, sess.cascadeId)] =
                                    CachedRemoteSessionHeatmap(
                                        lastModifiedTime = sess.lastModifiedTime,
                                        buckets = snap.dailyBuckets
                                    )
                                fetchedAny = true
                            }
                        }
                    }
                }.awaitAll()
            }
            if (fetchedAny) {
                persistRemoteHeatmapCacheAsync()
            }
        }
    }

    private suspend fun ensureRemoteDiscoverySingleFlight(
        force: Boolean
    ): Result<Pair<String, List<RemoteSession>>> {
        val cur = _state.value
        val curUuid = cur.remoteSelectedInstanceUuid
        val curOnline = curUuid != null && cur.remoteInstances.any { it.uuid == curUuid && it.isOnline }
        val isFresh = (System.currentTimeMillis() - lastRemoteDiscoveryAtMs) < 60_000L

        if (!force && curUuid != null && curOnline && cur.remoteSessions.isNotEmpty() && isFresh) {
            return Result.success(curUuid to cur.remoteSessions)
        }

        if (!force) {
            remoteDiscoveryDeferred?.takeIf { it.isActive }?.let { inFlight ->
                return inFlight.await()
            }
        }

        val deferred = scope.async(Dispatchers.IO) {
            val hasCreds = runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(false)
            if (!hasCreds) {
                return@async Result.failure<Pair<String, List<RemoteSession>>>(
                    IllegalStateException("尚未登录远程控制账号，请先在设置中登录")
                )
            }
            val instances = AntigravityRemoteClient.listInstances().getOrElse {
                return@async Result.failure(IllegalStateException(it.message ?: "获取远程主机列表失败"))
            }
            val prevSelected = _state.value.remoteSelectedInstanceUuid
            val picked = instances.firstOrNull { it.uuid == prevSelected && it.isOnline }
                ?: instances.firstOrNull { it.isOnline }
                ?: instances.firstOrNull { it.uuid == prevSelected }
                ?: instances.firstOrNull()
                ?: return@async Result.failure(IllegalStateException("未检测到已绑定的远程主机"))
            if (!picked.isOnline) {
                _state.update { st ->
                    st.copy(
                        remoteHasCredentials = true,
                        remoteInstances = instances,
                        remoteSelectedInstanceUuid = st.remoteSelectedInstanceUuid ?: picked.uuid
                    )
                }
                return@async Result.failure(IllegalStateException("远程主机「${picked.name}」当前离线"))
            }
            val sessions = AntigravityRemoteClient.listSessions(picked.uuid, readTimeoutMs = 35_000)
                .getOrElse {
                    return@async Result.failure(IllegalStateException(it.message ?: "拉取远程会话列表失败"))
                }
            lastRemoteDiscoveryAtMs = System.currentTimeMillis()
            _state.update { st ->
                val sameHost = st.remoteSelectedInstanceUuid == null || st.remoteSelectedInstanceUuid == picked.uuid
                st.copy(
                    remoteHasCredentials = true,
                    remoteInstances = instances,
                    remoteSelectedInstanceUuid = if (sameHost) picked.uuid else st.remoteSelectedInstanceUuid,
                    remoteSessions = if (sameHost) sessions else st.remoteSessions
                )
            }
            if (_state.value.remoteSessionConfig.availableModels.isEmpty()) {
                loadRemoteModelCatalog(picked.uuid)
            }
            Result.success(picked.uuid to sessions)
        }
        remoteDiscoveryDeferred = deferred
        return deferred.await()
    }

    private fun refreshRemoteInstances() {
        scope.launch {
            val hasCreds = runCatching { AntigravityRemoteClient.hasCredentials() }.getOrDefault(false)
            if (!hasCreds) {
                _state.update {
                    it.copy(
                        remoteHasCredentials = false,
                        remoteIsLoading = false,
                        remoteIsLoadingHosts = false,
                        remoteIsLoadingSessions = false,
                        remoteIsLoadingSteps = false,
                        remoteInstances = emptyList(),
                        remoteSessions = emptyList()
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    remoteHasCredentials = true,
                    remoteIsLoadingHosts = true,
                    remoteIsLoading = true,
                    remoteError = null
                )
            }
            AntigravityRemoteClient.listInstances()
                .onSuccess { list ->
                    val prevSelected = _state.value.remoteSelectedInstanceUuid
                    val nextUuid = when {
                        prevSelected != null && list.any { it.uuid == prevSelected } -> prevSelected
                        else -> list.firstOrNull { it.isOnline }?.uuid ?: list.firstOrNull()?.uuid
                    }
                    _state.update {
                        val willLoadSessions = nextUuid != null
                        it.copy(
                            remoteInstances = list,
                            remoteSelectedInstanceUuid = nextUuid,
                            remoteIsLoadingHosts = false,
                            remoteIsLoadingSessions = willLoadSessions,
                            remoteIsLoading = willLoadSessions || it.remoteIsLoadingSteps
                        )
                    }
                    if (nextUuid != null) {
                        lastRemoteDiscoveryAtMs = System.currentTimeMillis()
                        loadRemoteSessions(nextUuid)
                    } else {
                        _state.update {
                            it.copy(
                                remoteSessions = emptyList(),
                                remoteTimeline = emptyList(),
                                remoteIsLoadingSessions = false,
                                remoteIsLoadingSteps = false,
                                remoteIsLoading = false
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            remoteIsLoadingHosts = false,
                            remoteIsLoading = it.remoteIsLoadingSessions || it.remoteIsLoadingSteps,
                            remoteError = err.message ?: "获取远程主机列表失败"
                        )
                    }
                }
        }
    }

    private fun loadRemoteSessions(instanceUuid: String) {
        remoteSessionsJob?.cancel()
        if (_state.value.remoteSessionConfig.availableModels.isEmpty()) {
            loadRemoteModelCatalog(instanceUuid)
        }
        val selectedBeforeFetch = _state.value.remoteSelectedCascadeId
        remoteSessionsJob = scope.launch {
            _state.update {
                it.copy(
                    remoteIsLoadingSessions = true,
                    remoteIsLoading = true,
                    remoteError = null
                )
            }
            AntigravityRemoteClient.listSessions(instanceUuid)
                .onSuccess { list ->
                    val cur = _state.value
                    if (cur.remoteSelectedInstanceUuid != instanceUuid) {
                        return@onSuccess
                    }
                    val prevCid = cur.remoteSelectedCascadeId
                    val userExplicitlySwitchedDuringFetch = prevCid != null && prevCid != selectedBeforeFetch
                    val nextCid = when {
                        userExplicitlySwitchedDuringFetch -> prevCid
                        prevCid != null && list.any { it.cascadeId == prevCid } -> prevCid
                        else -> list.firstOrNull()?.cascadeId
                    }
                    val initialApprovals = nextCid?.let { cid ->
                        val waiting = list.firstOrNull { it.cascadeId == cid }?.waitingInteractions.orEmpty()
                        syncRemotePendingInteractions(cid, waiting)
                    }.orEmpty()
                    val existingBucket = peekBucket(instanceUuid, nextCid)
                    val alreadyLoadedSame = nextCid != null &&
                        nextCid == prevCid &&
                        (cur.remoteTimeline.isNotEmpty() || existingBucket?.stepsByIndex?.isNotEmpty() == true)
                    val hasCachedNext = nextCid != null &&
                        !alreadyLoadedSame &&
                        (existingBucket != null && (existingBucket.stepsByIndex.isNotEmpty() || existingBucket.timeline.isNotEmpty()))
                    val needsInitialStepsFetch = nextCid != null && !alreadyLoadedSame && !hasCachedNext

                    _state.update { s ->
                        if (s.remoteSelectedInstanceUuid != instanceUuid) {
                            s
                        } else {
                            s.copy(
                                remoteSessions = list,
                                remoteSelectedCascadeId = nextCid,
                                remotePendingApprovals = initialApprovals,
                                remoteIsLoadingSessions = false,
                                remoteIsLoadingSteps = if (needsInitialStepsFetch) true else s.remoteIsLoadingSteps,
                                remoteIsLoading = s.remoteIsLoadingHosts || needsInitialStepsFetch || s.remoteIsLoadingSteps
                            )
                        }
                    }
                    if (nextCid != null) {
                        if (hasCachedNext) {
                            projectRemoteBucketToUi(instanceUuid, nextCid, closeDrawer = false)
                        }
                        loadRemoteSteps(
                            instanceUuid = instanceUuid,
                            cascadeId = nextCid,
                            showSpinner = needsInitialStepsFetch,
                            incremental = !needsInitialStepsFetch
                        )
                        if (needsInitialStepsFetch) {
                            loadRemoteTrajectoryFileDiffs(instanceUuid, nextCid)
                        }
                        loadRemoteSessionUsage(instanceUuid, nextCid, force = false)
                    } else {
                        _state.update {
                            if (it.remoteSelectedInstanceUuid != instanceUuid) it
                            else it.copy(
                                remoteTimeline = emptyList(),
                                remoteContextWindow = null,
                                remoteTurnUsage = null,
                                remoteSessionUsage = null,
                                remoteIsLoadingSteps = false,
                                remoteIsLoading = it.remoteIsLoadingHosts
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        if (it.remoteSelectedInstanceUuid != instanceUuid) it
                        else it.copy(
                            remoteIsLoadingSessions = false,
                            remoteIsLoading = it.remoteIsLoadingHosts || it.remoteIsLoadingSteps,
                            remoteError = err.message ?: "加载远程会话列表失败"
                        )
                    }
                }
        }
    }

    private fun refreshRemoteUsage(forceRefresh: Boolean) {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid
        if (uuid.isNullOrBlank()) {
            if (cur.remoteHasCredentials) {
                _state.update { it.copy(remoteAccountQuotaLoading = true, remoteAccountQuotaError = null) }
                refreshRemoteInstances()
            } else {
                _state.update {
                    it.copy(
                        remoteAccountQuotaLoading = false,
                        remoteAccountQuotaError = "请先在侧栏登录并选择在线远程主机"
                    )
                }
            }
            return
        }
        loadRemoteModelCatalog(uuid, forceRefresh = forceRefresh)
        val cid = cur.remoteSelectedCascadeId
        if (!cid.isNullOrBlank()) {
            loadRemoteSessionUsage(uuid, cid, force = true)
        }
    }

    private fun loadRemoteModelCatalog(instanceUuid: String, forceRefresh: Boolean = false) {
        remoteModelJob?.cancel()
        remoteModelJob = scope.launch {
            _state.update { it.copy(remoteAccountQuotaLoading = true, remoteAccountQuotaError = null) }
            val catalogDeferred = async { AntigravityRemoteClient.getModelCatalog(instanceUuid) }
            val quotaDeferred = async {
                AntigravityRemoteClient.getRemoteAccountQuota(
                    instanceUuid = instanceUuid,
                    forceRefresh = forceRefresh
                )
            }
            val catalogRes = catalogDeferred.await()
            val quotaRes = quotaDeferred.await()
            catalogRes
                .onSuccess { catalog ->
                    val quotaValue = quotaRes.getOrNull()
                    val bestQuota = when {
                        quotaValue != null && (!quotaValue.supported || quotaValue.groups.isNotEmpty()) -> quotaValue
                        catalog.quota != null && catalog.quota.groups.isNotEmpty() -> catalog.quota
                        quotaValue != null -> quotaValue
                        else -> catalog.quota
                    }
                    val quotaErr = if (bestQuota != null && (!bestQuota.supported || bestQuota.groups.isNotEmpty())) {
                        null
                    } else {
                        quotaRes.exceptionOrNull()?.message
                    }
                    _state.update { cur ->
                        if (cur.remoteSelectedInstanceUuid != instanceUuid) {
                            cur
                        } else {
                            remoteModelCatalog = catalog
                            val targetKey = cur.remoteSelectedModelOverride
                                ?: cur.remoteSessionConfig.currentModelValue
                            val (resolvedCfg, _) = catalog.resolveConfig(
                                rawModelOrFamilyKey = targetKey,
                                preferredEffort = cur.remoteSessionConfig.currentThoughtLevel
                            )
                            cur.copy(
                                remoteSessionConfig = resolvedCfg,
                                remoteAccountQuota = bestQuota ?: cur.remoteAccountQuota,
                                remoteAccountQuotaLoading = false,
                                remoteAccountQuotaError = quotaErr
                            )
                        }
                    }
                }
                .onFailure { err ->
                    val fallbackQuota = quotaRes.getOrNull()?.takeIf { !it.supported || it.groups.isNotEmpty() }
                    _state.update {
                        it.copy(
                            remoteAccountQuota = fallbackQuota ?: it.remoteAccountQuota,
                            remoteAccountQuotaLoading = false,
                            remoteAccountQuotaError = if (fallbackQuota != null) {
                                null
                            } else {
                                quotaRes.exceptionOrNull()?.message ?: err.message ?: "查询远程账号额度失败"
                            }
                        )
                    }
                }
        }
    }

    private fun loadRemoteSessionUsage(instanceUuid: String, cascadeId: String, force: Boolean) {
        if (!force && remoteUsageJob?.isActive == true) return
        if (force) {
            remoteUsageJob?.cancel()
        }
        remoteUsageJob = scope.launch {
            val remoteSess = _state.value.remoteSessions
                .firstOrNull { it.cascadeId == cascadeId }
            val wsUri = remoteSess
                ?.workspaceUri
                ?.takeIf { it.isNotBlank() }
            AntigravityRemoteClient.getSessionUsage(
                instanceUuid = instanceUuid,
                cascadeId = cascadeId,
                workspaceUri = wsUri,
                fallbackModifiedTime = remoteSess?.lastModifiedTime
            )
                .onSuccess { snap ->
                    val modTime = remoteSess?.lastModifiedTime
                    if (snap.dailyBuckets.isNotEmpty() && !modTime.isNullOrBlank()) {
                        remoteSessionHeatmapCache[RemoteSessionKey(instanceUuid, cascadeId)] =
                            CachedRemoteSessionHeatmap(
                                lastModifiedTime = modTime,
                                buckets = snap.dailyBuckets
                            )
                        persistRemoteHeatmapCacheAsync()
                    }
                    _state.update { cur ->
                        if (cur.remoteSelectedInstanceUuid != instanceUuid ||
                            cur.remoteSelectedCascadeId != cascadeId
                        ) {
                            cur
                        } else {
                            val catalog = remoteModelCatalog
                            val updatedConfig = if (cur.remoteSelectedModelOverride == null &&
                                (!snap.latestModelValue.isNullOrBlank() || !snap.latestModelDisplayName.isNullOrBlank())
                            ) {
                                if (catalog != null && catalog.families.isNotEmpty()) {
                                    catalog.resolveConfig(rawModelOrFamilyKey = snap.latestModelValue).first
                                } else {
                                    val resolvedVal = snap.latestModelValue ?: cur.remoteSessionConfig.currentModelValue
                                    val matchedChoice = cur.remoteSessionConfig.availableModels
                                        .firstOrNull { it.value == resolvedVal }
                                    val resolvedName = matchedChoice?.name
                                        ?: snap.latestModelDisplayName?.takeIf { it.isNotBlank() }
                                        ?: cur.remoteSessionConfig.currentModelName
                                    cur.remoteSessionConfig.copy(
                                        currentModelValue = resolvedVal,
                                        currentModelName = resolvedName
                                    )
                                }
                            } else {
                                cur.remoteSessionConfig
                            }
                            val isCurrentlyRunning = cur.remoteSessions
                                .firstOrNull { it.cascadeId == cascadeId }
                                ?.isRunning == true
                            val nextRemoteStartedAt = when {
                                !isCurrentlyRunning && !cur.remoteIsSending -> null
                                cur.remoteActiveTurnStartedAtMs != null -> cur.remoteActiveTurnStartedAtMs
                                snap.latestTurnStartedAtMs != null &&
                                    (System.currentTimeMillis() - snap.latestTurnStartedAtMs) in 0L..3_600_000L ->
                                    snap.latestTurnStartedAtMs
                                else -> System.currentTimeMillis()
                            }
                            val mergedCw = when {
                                snap.contextWindow == null -> cur.remoteContextWindow
                                snap.contextWindow.tokenGroups.isEmpty() && cur.remoteContextWindow?.tokenGroups?.isNotEmpty() == true ->
                                    snap.contextWindow.copy(
                                        tokenGroups = cur.remoteContextWindow.tokenGroups,
                                        breakdownTotalTokens = cur.remoteContextWindow.breakdownTotalTokens
                                    )
                                else -> snap.contextWindow
                            }
                            cur.copy(
                                remoteContextWindow = mergedCw,
                                remoteTurnUsage = snap.turnUsage ?: cur.remoteTurnUsage,
                                remoteSessionUsage = snap.sessionUsage ?: cur.remoteSessionUsage,
                                remoteSessionConfig = updatedConfig,
                                remoteActiveTurnStartedAtMs = nextRemoteStartedAt
                            )
                        }
                    }
                }
        }
    }

    private fun openLocalArtifactPreview(
        path: String,
        name: String,
        sourceCardId: String? = null
    ) {
        scope.launch {
            val curState = _state.value
            val sessionWd = curState.currentSessionId?.let { sid ->
                curState.sessions.firstOrNull { it.sessionId == sid }?.workDir?.takeIf { it.isNotBlank() }
            }
            val fallbackWd = if (curState.preferences.isRemotePcDaemon) {
                curState.preferences.remoteDaemonWorkDir
            } else {
                curState.preferences.workDir
            }
            val effectiveWd = (sessionWd ?: fallbackWd).trim()
            val cleanedPath = AntigravityRemoteClient.decodeFileUriToPath(path).trim()
            val isAbsPath = cleanedPath.startsWith("/") ||
                io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(cleanedPath)
            val resolvedPath = if (isAbsPath) {
                if (io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(cleanedPath)) {
                    io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(cleanedPath)
                } else cleanedPath
            } else {
                val normRel = cleanedPath.replace('\\', '/').trimStart('/')
                // 1. Prefer an exact match from currently loaded workspace artifacts.
                val fromArtifact = curState.workspaceArtifacts.firstOrNull { item ->
                    val itemNorm = item.path.replace('\\', '/')
                    item.name.replace('\\', '/').equals(normRel, ignoreCase = true) ||
                        itemNorm.endsWith("/$normRel", ignoreCase = true) ||
                        itemNorm.substringAfterLast('/').equals(normRel, ignoreCase = true)
                }?.path
                // 2. Otherwise match an absolute path seen in the current session's tool cards (Unix or Windows).
                val fromToolCard = fromArtifact ?: curState.timeline
                    .filterIsInstance<ChatTimelineItem.ToolCard>()
                    .asReversed()
                    .firstNotNullOfOrNull { card ->
                        val cands = buildList {
                            card.fileEditPath?.let { add(it) }
                            addAll(card.locations)
                        }
                        cands.map { AntigravityRemoteClient.decodeFileUriToPath(it).trim() }
                            .firstOrNull { cand ->
                                val candAbs = cand.startsWith("/") ||
                                    io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(cand)
                                if (!candAbs) return@firstOrNull false
                                val candNorm = cand.replace('\\', '/')
                                candNorm.endsWith("/$normRel", ignoreCase = true) ||
                                    candNorm.substringAfterLast('/').equals(normRel, ignoreCase = true)
                            }
                    }
                if (fromToolCard != null) {
                    if (io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(fromToolCard)) {
                        io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath(fromToolCard)
                    } else fromToolCard
                } else {
                    val wd = effectiveWd.trimEnd('/', '\\')
                    if (wd.isNotBlank()) {
                        val isWin = io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(wd) || wd.contains('\\')
                        val sep = if (isWin) "\\" else "/"
                        val relJoined = if (isWin) normRel.replace('/', '\\') else normRel
                        "$wd$sep$relJoined"
                    } else cleanedPath
                }
            }
            previewBackgroundJob?.cancel()
            previewBackgroundJob = null
            previewArtifactIsRemote = false
            previewArtifactSourceCardId = sourceCardId
            val matchingDiff = findLatestDiffForPath(
                timeline = _state.value.timeline,
                path = resolvedPath,
                sourceCardId = sourceCardId,
                allowRemoteCache = false
            )
            val ext = name.substringAfterLast('.', "").lowercase()
            val isImage = ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "heic", "heif")
            _state.update {
                it.copy(
                    previewArtifactPath = resolvedPath,
                    previewArtifactTitle = name,
                    previewArtifactContent = if (isImage) "正在加载图片 $name …" else "正在读取 $resolvedPath …",
                    previewArtifactImageBytes = null,
                    previewArtifactDiffLines = matchingDiff.first,
                    previewArtifactAddedLines = matchingDiff.second,
                    previewArtifactRemovedLines = matchingDiff.third,
                    previewBackgroundStepIndex = null,
                    previewIsLiveActive = false,
                    previewIsLiveRefreshing = false,
                    previewLastUpdatedAtMs = null
                )
            }
            if (curState.preferences.isRemotePcDaemon) {
                val sent = wsClient.requestWorkspaceRead(
                    path = resolvedPath,
                    workDir = effectiveWd.takeIf { it.isNotBlank() }
                )
                if (sent == null) {
                    _state.update { it.copy(previewArtifactContent = "读取失败：远程 PC 节点未连接") }
                }
                return@launch
            }
            if (isImage) {
                val bytes = runCatching {
                    runtimeManager.readArtifactBytes(resolvedPath)
                }.getOrNull()
                _state.update {
                    it.copy(
                        previewArtifactImageBytes = bytes,
                        previewArtifactContent = if (bytes == null) "图片读取失败或超过 8MB 限制" else ""
                    )
                }
            } else {
                val text = runCatching {
                    runtimeManager.readArtifactPreview(resolvedPath)
                }.getOrElse { err -> "读取失败：${err.message}" }
                _state.update { s ->
                    if (s.previewArtifactPath != resolvedPath) {
                        s
                    } else if (s.previewArtifactDiffLines.isEmpty() && !text.startsWith("读取失败：") && text.isNotBlank()) {
                        val targetCard = resolveTargetEditCard(s.timeline, resolvedPath, sourceCardId)
                        val shouldSynthesizeCreate = targetCard != null &&
                            targetCard.fileEditIsCreate &&
                            targetCard.fileEditRemovedLines == 0
                        if (shouldSynthesizeCreate) {
                            val fileLines = text.lines()
                            val synthesized = listOf(FileDiffLine(DiffLineKind.HUNK, "@@ 新建文件（共 ${fileLines.size} 行）@@")) +
                                fileLines.take(300).map { FileDiffLine(DiffLineKind.ADDED, it) } +
                                if (fileLines.size > 300) listOf(FileDiffLine(DiffLineKind.HUNK, "… 共 ${fileLines.size} 行（已截取前 300 行）")) else emptyList()
                            s.copy(
                                previewArtifactContent = text,
                                previewArtifactDiffLines = synthesized,
                                previewArtifactAddedLines = fileLines.size
                            )
                        } else {
                            s.copy(previewArtifactContent = text)
                        }
                    } else {
                        s.copy(previewArtifactContent = text)
                    }
                }
            }
        }
    }

    private fun refreshRemoteWorkspaceArtifacts() {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid
        val cid = cur.remoteSelectedCascadeId
        remoteArtifactsJob?.cancel()
        remoteFileSizeProbeJob?.cancel()
        if (uuid.isNullOrBlank() || cid.isNullOrBlank()) {
            _state.update { it.copy(remoteWorkspaceArtifacts = emptyList(), remoteIsLoadingArtifacts = false) }
            return
        }
        remoteArtifactsJob = scope.launch {
            _state.update { it.copy(remoteIsLoadingArtifacts = true) }
            val snapResult = AntigravityRemoteClient.getSessionArtifacts(uuid, cid)
            val snap = snapResult.getOrNull()
            val bucket = bucketFor(uuid, cid)
            val latest = _state.value
            val selectedSess = latest.remoteSessions.firstOrNull { it.cascadeId == cid }
            val sessionTimeline = if (latest.remoteSelectedInstanceUuid == uuid && latest.remoteSelectedCascadeId == cid) {
                latest.remoteTimeline
            } else {
                bucket.timeline
            }
            val merged = linkedMapOf<String, WorkspaceArtifactItem>()
            snap?.items?.forEach { item ->
                val normKey = AntigravityRemoteClient.normalizePathForMatch(item.path)
                if (normKey.isNotBlank()) {
                    val resolvedSize = if (item.sizeBytes >= 0L) {
                        bucket.fileSizeCache[normKey] = item.sizeBytes
                        item.sizeBytes
                    } else {
                        bucket.fileSizeCache[normKey] ?: -1L
                    }
                    merged[normKey] = item.copy(sizeBytes = resolvedSize)
                }
            }
            // Also surface files touched or edited strictly inside THIS remote session's timeline,
            // deduplicating cleanly against GetArtifactSnapshots via normalized paths.
            sessionTimeline
                .filterIsInstance<ChatTimelineItem.ToolCard>()
                .forEach { card ->
                    val rawPath = card.fileEditPath
                        ?: card.locations.firstOrNull()
                        ?: if (card.toolName == "查看文件") card.outputText.trim() else null
                    val decoded = rawPath?.let { AntigravityRemoteClient.decodeFileUriToPath(it) }?.trim()
                    val normKey = decoded?.let { AntigravityRemoteClient.normalizePathForMatch(it) }.orEmpty()
                    if (!decoded.isNullOrBlank() && normKey.isNotBlank() && normKey !in merged) {
                        val fileName = decoded.replace('\\', '/').substringAfterLast('/').ifBlank { decoded }
                        val knownSize = bucket.fileSizeCache[normKey] ?: -1L
                        merged[normKey] = WorkspaceArtifactItem(
                            name = fileName,
                            path = decoded,
                            sizeBytes = knownSize,
                            modifiedSec = card.startedAtMs / 1000L,
                            isDirectory = false
                        )
                    }
                }
            snap?.inlineContents?.forEach { (k, v) ->
                bucket.artifactContentCache[k] = v
                bucket.artifactContentCache[AntigravityRemoteClient.normalizePathForMatch(k)] = v
            }
            val initialList = merged.values.toList()
            bucket.workspaceArtifacts = initialList
            _state.update { s ->
                if (s.remoteSelectedInstanceUuid != uuid || s.remoteSelectedCascadeId != cid) {
                    s
                } else {
                    s.copy(
                        remoteWorkspaceArtifacts = initialList,
                        remoteIsLoadingArtifacts = false
                    )
                }
            }

            // Probe actual byte sizes for remote files lacking size metadata (up to 16 files, 4 in parallel).
            val unknownSizeItems = initialList.filter { !it.isDirectory && it.sizeBytes < 0L }.take(16)
            if (unknownSizeItems.isNotEmpty()) {
                remoteFileSizeProbeJob = scope.launch {
                    val wsUri = selectedSess?.workspaceUri
                    for (batch in unknownSizeItems.chunked(4)) {
                        val probed = coroutineScope {
                            batch.map { item ->
                                async(Dispatchers.IO) {
                                    val ext = item.name.substringAfterLast('.', "").lowercase()
                                    val isImg = ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "heic", "heif")
                                    val res = AntigravityRemoteClient.readRemoteFileDetailed(
                                        instanceUuid = uuid,
                                        cascadeId = cid,
                                        pathOrUri = item.path,
                                        workspaceUri = wsUri,
                                        isImage = isImg
                                    ).getOrNull()
                                    item.path to res
                                }
                            }.map { it.await() }
                        }
                        val sizeUpdates = mutableMapOf<String, Long>()
                        probed.forEach { (itemPath, res) ->
                            val sz = res?.totalBytes
                            if (sz != null && sz >= 0L) {
                                val nk = AntigravityRemoteClient.normalizePathForMatch(itemPath)
                                bucket.fileSizeCache[nk] = sz
                                sizeUpdates[nk] = sz
                                if (!res.isBinary && !res.text.isNullOrEmpty()) {
                                    bucket.artifactContentCache[itemPath] = res.text
                                    bucket.artifactContentCache[nk] = res.text
                                }
                            }
                        }
                        if (sizeUpdates.isNotEmpty()) {
                            bucket.workspaceArtifacts = bucket.workspaceArtifacts.map { art ->
                                val nk = AntigravityRemoteClient.normalizePathForMatch(art.path)
                                val sz = sizeUpdates[nk]
                                if (sz != null) art.copy(sizeBytes = sz) else art
                            }
                            _state.update { s ->
                                if (s.remoteSelectedInstanceUuid != uuid || s.remoteSelectedCascadeId != cid) {
                                    s
                                } else {
                                    s.copy(remoteWorkspaceArtifacts = bucket.workspaceArtifacts)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pathsMatchStrictly(a: String, b: String, allowUniqueBasename: Boolean, allKeys: Collection<String>): Boolean {
        val na = AntigravityRemoteClient.normalizePathForMatch(a)
        val nb = AntigravityRemoteClient.normalizePathForMatch(b)
        if (na.isBlank() || nb.isBlank()) return false
        if (na == nb || na.endsWith("/$nb") || nb.endsWith("/$na")) return true
        if (!allowUniqueBasename) return false
        val nameA = na.substringAfterLast('/')
        val nameB = nb.substringAfterLast('/')
        if (nameA.isBlank() || nameA != nameB) return false
        val distinctPathsWithSameName = allKeys
            .map { AntigravityRemoteClient.normalizePathForMatch(it) }
            .filter { it.substringAfterLast('/') == nameA }
            .distinct()
        return distinctPathsWithSameName.size <= 1
    }

    private fun resolveTargetEditCard(
        timeline: List<ChatTimelineItem>,
        path: String,
        sourceCardId: String?
    ): ChatTimelineItem.ToolCard? {
        val editCards = timeline.filterIsInstance<ChatTimelineItem.ToolCard>()
            .filter { !it.fileEditPath.isNullOrBlank() }
        if (!sourceCardId.isNullOrBlank()) {
            editCards.firstOrNull { it.id == sourceCardId }?.let { return it }
        }
        val allPaths = editCards.mapNotNull { it.fileEditPath }
        return editCards.lastOrNull { card ->
            pathsMatchStrictly(card.fileEditPath.orEmpty(), path, allowUniqueBasename = true, allKeys = allPaths)
        }
    }

    private fun findLatestDiffForPath(
        timeline: List<ChatTimelineItem>,
        path: String,
        sourceCardId: String? = null,
        allowRemoteCache: Boolean = true,
        remoteDiffsByPath: Map<String, RemoteTrajectoryFileDiff> = emptyMap()
    ): Triple<List<FileDiffLine>, Int, Int> {
        val editCards = timeline.filterIsInstance<ChatTimelineItem.ToolCard>()
            .filter { !it.fileEditPath.isNullOrBlank() }

        // 1. Exact clicked card takes strict priority so preview matches the clicked card's numbers 1:1.
        if (!sourceCardId.isNullOrBlank()) {
            val clicked = editCards.firstOrNull { it.id == sourceCardId }
            if (clicked != null && clicked.fileEditDiffLines.isNotEmpty()) {
                return Triple(clicked.fileEditDiffLines, clicked.fileEditAddedLines, clicked.fileEditRemovedLines)
            }
        }

        // 2. Match latest edit card for this normalized path (basename fallback only when unambiguous).
        val allCardPaths = editCards.mapNotNull { it.fileEditPath }
        val matchingCards = editCards.filter { card ->
            pathsMatchStrictly(card.fileEditPath.orEmpty(), path, allowUniqueBasename = true, allKeys = allCardPaths)
        }
        val withLines = matchingCards.lastOrNull { it.fileEditDiffLines.isNotEmpty() }
        if (withLines != null) {
            return Triple(withLines.fileEditDiffLines, withLines.fileEditAddedLines, withLines.fileEditRemovedLines)
        }

        // 3. Fallback to trajectory-level diff cache strictly scoped to this remote session's bucket.
        if (allowRemoteCache && remoteDiffsByPath.isNotEmpty()) {
            val targetNorm = AntigravityRemoteClient.normalizePathForMatch(path)
            val remoteCached = remoteDiffsByPath[targetNorm]
                ?: remoteDiffsByPath.entries.firstOrNull { (k, _) ->
                    pathsMatchStrictly(k, targetNorm, allowUniqueBasename = true, allKeys = remoteDiffsByPath.keys)
                }?.value
            if (remoteCached != null && remoteCached.diffLines.isNotEmpty()) {
                val mapped = remoteCached.diffLines.map { dl ->
                    val kind = when (dl.kind) {
                        "added" -> DiffLineKind.ADDED
                        "removed" -> DiffLineKind.REMOVED
                        "hunk" -> DiffLineKind.HUNK
                        else -> DiffLineKind.CONTEXT
                    }
                    FileDiffLine(kind = kind, text = dl.text)
                }
                return Triple(mapped, remoteCached.addedLines, remoteCached.removedLines)
            }
        }
        return Triple(emptyList(), 0, 0)
    }

    private fun openRemoteArtifactPreview(
        path: String,
        name: String,
        sourceCardId: String? = null,
        forceFresh: Boolean = false
    ) {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid ?: return
        val cid = cur.remoteSelectedCascadeId ?: return
        val bucket = bucketFor(uuid, cid)
        val selectedSess = cur.remoteSessions.firstOrNull { it.cascadeId == cid }
        val cleanPath = AntigravityRemoteClient.decodeFileUriToPath(path)
        val normKey = AntigravityRemoteClient.normalizePathForMatch(cleanPath)
        previewBackgroundJob?.cancel()
        previewBackgroundJob = null
        previewArtifactIsRemote = true
        previewArtifactSourceCardId = sourceCardId

        val matchingDiff = findLatestDiffForPath(
            timeline = cur.remoteTimeline,
            path = cleanPath,
            sourceCardId = sourceCardId,
            allowRemoteCache = true,
            remoteDiffsByPath = bucket.fileDiffsByPath
        )

        fun launchOnDemandDiffFetchIfNeeded() {
            if (matchingDiff.first.isNotEmpty()) return
            scope.launch {
                AntigravityRemoteClient.getTrajectoryFileDiffs(uuid, cid).onSuccess { diffs ->
                    if (diffs.isEmpty()) return@onSuccess
                    diffs.forEach { d ->
                        bucket.fileDiffsByPath[AntigravityRemoteClient.normalizePathForMatch(d.path)] = d
                    }
                    val latestState = _state.value
                    if (latestState.remoteSelectedInstanceUuid != uuid || latestState.remoteSelectedCascadeId != cid) {
                        return@onSuccess
                    }
                    val refreshed = findLatestDiffForPath(
                        timeline = latestState.remoteTimeline,
                        path = cleanPath,
                        sourceCardId = sourceCardId,
                        allowRemoteCache = true,
                        remoteDiffsByPath = bucket.fileDiffsByPath
                    )
                    if (refreshed.first.isNotEmpty()) {
                        _state.update { s ->
                            if (s.remoteSelectedInstanceUuid == uuid &&
                                s.remoteSelectedCascadeId == cid &&
                                s.previewArtifactPath == cleanPath &&
                                s.previewArtifactDiffLines.isEmpty()
                            ) {
                                s.copy(
                                    previewArtifactDiffLines = refreshed.first,
                                    previewArtifactAddedLines = refreshed.second,
                                    previewArtifactRemovedLines = refreshed.third
                                )
                            } else s
                        }
                    }
                }
            }
        }

        val cached = if (forceFresh) null else (
            bucket.artifactContentCache[cleanPath]
                ?: bucket.artifactContentCache[path]
                ?: bucket.artifactContentCache[normKey]
            )
        if (!cached.isNullOrBlank()) {
            _state.update {
                it.copy(
                    previewArtifactPath = cleanPath,
                    previewArtifactTitle = name,
                    previewArtifactContent = cached,
                    previewArtifactImageBytes = null,
                    previewArtifactDiffLines = matchingDiff.first,
                    previewArtifactAddedLines = matchingDiff.second,
                    previewArtifactRemovedLines = matchingDiff.third,
                    previewBackgroundStepIndex = null,
                    previewIsLiveActive = false,
                    previewIsLiveRefreshing = false,
                    previewLastUpdatedAtMs = null
                )
            }
            launchOnDemandDiffFetchIfNeeded()
            return
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        val isImage = ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "heic", "heif")
        _state.update {
            it.copy(
                previewArtifactPath = cleanPath,
                previewArtifactTitle = name,
                previewArtifactContent = if (isImage) "正在从远程主机加载图片 $name …" else "正在从远程主机读取 $name …",
                previewArtifactImageBytes = null,
                previewArtifactDiffLines = matchingDiff.first,
                previewArtifactAddedLines = matchingDiff.second,
                previewArtifactRemovedLines = matchingDiff.third,
                previewBackgroundStepIndex = null,
                previewIsLiveActive = false,
                previewIsLiveRefreshing = false,
                previewLastUpdatedAtMs = null
            )
        }
        launchOnDemandDiffFetchIfNeeded()
        scope.launch {
            val res = AntigravityRemoteClient.readRemoteFileDetailed(
                instanceUuid = uuid,
                cascadeId = cid,
                pathOrUri = cleanPath,
                workspaceUri = selectedSess?.workspaceUri,
                isImage = isImage
            )
            res.onSuccess { fileRes ->
                val actualBytes = fileRes.totalBytes
                if (actualBytes != null && actualBytes >= 0L && normKey.isNotBlank()) {
                    bucket.fileSizeCache[normKey] = actualBytes
                }
                if (!fileRes.isBinary && !fileRes.text.isNullOrEmpty() && !cleanPath.endsWith(".log", ignoreCase = true)) {
                    bucket.artifactContentCache[cleanPath] = fileRes.text
                    bucket.artifactContentCache[normKey] = fileRes.text
                }
            }
            _state.update { s ->
                if (s.remoteSelectedInstanceUuid != uuid || s.remoteSelectedCascadeId != cid) {
                    s
                } else {
                    val updatedArtifacts = res.getOrNull()?.totalBytes?.takeIf { it >= 0L }?.let { actualBytes ->
                        s.remoteWorkspaceArtifacts.map { art ->
                            if (AntigravityRemoteClient.normalizePathForMatch(art.path) == normKey) {
                                art.copy(sizeBytes = actualBytes)
                            } else art
                        }
                    } ?: s.remoteWorkspaceArtifacts
                    bucket.workspaceArtifacts = updatedArtifacts

                    if (s.previewArtifactPath != cleanPath) {
                        s.copy(remoteWorkspaceArtifacts = updatedArtifacts)
                    } else {
                        res.fold(
                            onSuccess = { fileRes ->
                                if (isImage && fileRes.bytes != null && fileRes.bytes.isNotEmpty()) {
                                    s.copy(
                                        remoteWorkspaceArtifacts = updatedArtifacts,
                                        previewArtifactImageBytes = fileRes.bytes,
                                        previewArtifactContent = ""
                                    )
                                } else if (fileRes.isBinary) {
                                    val kb = ((fileRes.totalBytes ?: fileRes.bytes?.size?.toLong() ?: 0L) / 1024L)
                                    s.copy(
                                        remoteWorkspaceArtifacts = updatedArtifacts,
                                        previewArtifactContent = "(二进制文件，约 $kb KB，不支持文本预览)",
                                        previewArtifactImageBytes = null
                                    )
                                } else {
                                    val loadedText = fileRes.text?.takeIf { it.isNotEmpty() } ?: "(空文件)"
                                    if (s.previewArtifactDiffLines.isEmpty() && !fileRes.text.isNullOrEmpty()) {
                                        val targetCard = resolveTargetEditCard(s.remoteTimeline, cleanPath, sourceCardId)
                                        val shouldSynthesizeCreate = targetCard != null &&
                                            targetCard.fileEditIsCreate &&
                                            targetCard.fileEditRemovedLines == 0
                                        if (shouldSynthesizeCreate) {
                                            val fileLines = fileRes.text.lines()
                                            val synthesized = listOf(FileDiffLine(DiffLineKind.HUNK, "@@ 新建文件（共 ${fileLines.size} 行）@@")) +
                                                fileLines.take(300).map { FileDiffLine(DiffLineKind.ADDED, it) } +
                                                if (fileLines.size > 300) listOf(FileDiffLine(DiffLineKind.HUNK, "… 共 ${fileLines.size} 行（已截取前 300 行）")) else emptyList()
                                            s.copy(
                                                remoteWorkspaceArtifacts = updatedArtifacts,
                                                previewArtifactContent = loadedText,
                                                previewArtifactImageBytes = null,
                                                previewArtifactDiffLines = synthesized,
                                                previewArtifactAddedLines = fileLines.size
                                            )
                                        } else {
                                            s.copy(
                                                remoteWorkspaceArtifacts = updatedArtifacts,
                                                previewArtifactContent = loadedText,
                                                previewArtifactImageBytes = null
                                            )
                                        }
                                    } else {
                                        s.copy(
                                            remoteWorkspaceArtifacts = updatedArtifacts,
                                            previewArtifactContent = loadedText,
                                            previewArtifactImageBytes = null
                                        )
                                    }
                                }
                            },
                            onFailure = { err ->
                                s.copy(
                                    remoteWorkspaceArtifacts = updatedArtifacts,
                                    previewArtifactContent = "读取远程文件失败：${err.message ?: "未知错误"}",
                                    previewArtifactImageBytes = null
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    private fun syncRemotePendingInteractions(
        cascadeId: String?,
        interactions: List<io.github.comicfly.agyd.data.remote.RemotePendingInteraction>
    ): List<ApprovalPayload> {
        if (cascadeId.isNullOrBlank()) return emptyList()
        val activeIds = interactions.map { it.approval.approvalId }.toSet()
        // Drop stale dismissed markers once the server clears those steps.
        dismissedRemoteApprovalIds.retainAll(activeIds)
        val filtered = interactions.filterNot { it.approval.approvalId in dismissedRemoteApprovalIds }
        filtered.forEach { item ->
            remoteInteractionMap[item.approval.approvalId] = item
        }
        return filtered.map { it.approval }
    }

    private fun resolveRemoteApproval(
        approvalId: String,
        approve: Boolean,
        selectedOptionId: String?,
        reason: String? = null
    ) {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid ?: return
        val interaction = remoteInteractionMap[approvalId] ?: return
        dismissedRemoteApprovalIds += approvalId
        _state.update { s ->
            s.copy(remotePendingApprovals = s.remotePendingApprovals.filterNot { it.approvalId == approvalId })
        }
        scope.launch {
            AntigravityRemoteClient.handleUserInteraction(
                instanceUuid = uuid,
                interaction = interaction,
                approve = approve,
                selectedOptionId = selectedOptionId,
                reason = reason
            ).onFailure { err ->
                dismissedRemoteApprovalIds -= approvalId
                _state.update { s ->
                    s.copy(
                        remoteError = err.message ?: "提交远程审批响应失败",
                        remotePendingApprovals = (s.remotePendingApprovals + interaction.approval)
                            .distinctBy { it.approvalId }
                    )
                }
            }
            refreshRemoteSessionsSilent(uuid)
            loadRemoteSteps(uuid, interaction.cascadeId, showSpinner = false)
        }
    }

    private fun enrichStepWithTrajectoryDiff(
        step: RemoteMessageStep,
        diffsByPath: Map<String, RemoteTrajectoryFileDiff>
    ): RemoteMessageStep {
        val rawPath = step.fileEditPath?.trim()?.takeIf { it.isNotBlank() } ?: return step
        if (step.fileEditDiffLines.isNotEmpty() && (step.fileEditAddedLines > 0 || step.fileEditRemovedLines > 0)) {
            return step
        }
        val key = AntigravityRemoteClient.normalizePathForMatch(rawPath)
        val diff = diffsByPath[key]
            ?: diffsByPath.entries.firstOrNull { (k, _) ->
                pathsMatchStrictly(k, key, allowUniqueBasename = true, allKeys = diffsByPath.keys)
            }?.value
            ?: return step
        if (step.fileEditDiffLines.isNotEmpty()) {
            return step.copy(
                fileEditAddedLines = if (step.fileEditAddedLines > 0) step.fileEditAddedLines else diff.addedLines,
                fileEditRemovedLines = if (step.fileEditRemovedLines > 0) step.fileEditRemovedLines else diff.removedLines
            )
        }
        val stepHasOwnStats = step.fileEditAddedLines > 0 || step.fileEditRemovedLines > 0
        val isLargeCumulativeDiff = diff.diffLines.isNotEmpty() && stepHasOwnStats && (
            diff.addedLines > step.fileEditAddedLines * 2 + 20 ||
                diff.removedLines > step.fileEditRemovedLines * 2 + 20
            )
        val annotatedDiffLines = if (isLargeCumulativeDiff) {
            listOf(
                io.github.comicfly.agyd.data.remote.RemoteDiffLine(
                    "hunk",
                    "@@ 会话累计变更 (+${diff.addedLines} / -${diff.removedLines}) @@"
                )
            ) + diff.diffLines
        } else {
            diff.diffLines
        }
        return step.copy(
            fileEditAddedLines = if (diff.diffLines.isNotEmpty()) diff.addedLines else if (step.fileEditAddedLines > 0) step.fileEditAddedLines else diff.addedLines,
            fileEditRemovedLines = if (diff.diffLines.isNotEmpty()) diff.removedLines else if (step.fileEditRemovedLines > 0) step.fileEditRemovedLines else diff.removedLines,
            fileEditDiffLines = annotatedDiffLines,
            fileEditDiffIsCumulative = true
        )
    }

    private fun loadRemoteTrajectoryFileDiffs(instanceUuid: String, cascadeId: String) {
        remoteDiffsJob?.cancel()
        remoteDiffsJob = scope.launch {
            AntigravityRemoteClient.getTrajectoryFileDiffs(instanceUuid, cascadeId)
                .onSuccess { diffs ->
                    if (diffs.isEmpty()) return@onSuccess
                    val bucket = bucketFor(instanceUuid, cascadeId)
                    diffs.forEach { d ->
                        val key = AntigravityRemoteClient.normalizePathForMatch(d.path)
                        bucket.fileDiffsByPath[key] = d
                    }
                    if (bucket.stepsByIndex.isNotEmpty()) {
                        val enriched = bucket.stepsByIndex.values.map {
                            enrichStepWithTrajectoryDiff(it, bucket.fileDiffsByPath)
                        }
                        val mapped = mapRemoteStepsToTimeline(enriched, bucket.timeline)
                        bucket.timeline = mapped
                        _state.update { latest ->
                            if (latest.remoteSelectedInstanceUuid != instanceUuid || latest.remoteSelectedCascadeId != cascadeId) {
                                latest
                            } else {
                                latest.copy(
                                    remoteTimeline = mapRemoteStepsToTimeline(enriched, latest.remoteTimeline)
                                )
                            }
                        }
                    }
                }
        }
    }

    private fun mergeRemoteBackgroundTasks(
        existing: List<RemoteBackgroundTask>,
        batch: RemoteStepsBatch,
        useIncrementalTail: Boolean,
        isSessionRunning: Boolean
    ): List<RemoteBackgroundTask> {
        val completedIds = batch.completedBackgroundTasks.map { it.taskId }.toSet()
        if (!useIncrementalTail) {
            return batch.backgroundTasks.filterNot { it.taskId in completedIds }
        }
        val merged = LinkedHashMap<String, RemoteBackgroundTask>()
        for (old in existing) {
            if (old.taskId in completedIds) continue
            // If this step fell inside the newly fetched slice and wasn't reported active anymore, drop it.
            if (old.stepIndex >= batch.windowStartIndex && old.stepIndex < batch.windowEndIndex) continue
            // Keep earlier-launched background tasks alive while still referenced or session running.
            if (isSessionRunning || !old.taskId.startsWith("step-")) {
                merged[old.taskId] = old
            }
        }
        for (inc in batch.backgroundTasks) {
            if (inc.taskId in completedIds) continue
            merged[inc.taskId] = inc
        }
        return merged.values.toList()
    }

    private fun loadRemoteSteps(
        instanceUuid: String,
        cascadeId: String,
        showSpinner: Boolean,
        incremental: Boolean = true
    ) {
        if (!showSpinner && remoteStepsJob?.isActive == true) return
        if (showSpinner) {
            remoteStepsJob?.cancel()
        }
        val curSnap = _state.value
        val selectedSess = curSnap.remoteSessions.firstOrNull { it.cascadeId == cascadeId }
        val totalSteps = selectedSess?.stepCount ?: 0
        val trajId = selectedSess?.trajectoryId?.ifBlank { cascadeId } ?: cascadeId
        val targetBucket = peekBucket(instanceUuid, cascadeId)
        val prevEnd = targetBucket?.windowEndIndex ?: 0
        val useIncrementalTail = incremental &&
            !showSpinner &&
            prevEnd > 0 &&
            targetBucket?.stepsByIndex?.isNotEmpty() == true &&
            (totalSteps == 0 || totalSteps - prevEnd <= 120)

        remoteStepsJob = scope.launch {
            if (showSpinner) {
                _state.update {
                    it.copy(
                        remoteIsLoadingSteps = true,
                        remoteIsLoading = true,
                        remoteIsSyncing = true,
                        remoteError = null
                    )
                }
            } else {
                _state.update { it.copy(remoteIsSyncing = true) }
            }
            val fetchResult = if (useIncrementalTail) {
                val tailStart = (prevEnd - 8).coerceAtLeast(0)
                val tailEnd = maxOf(totalSteps, prevEnd) + 64
                AntigravityRemoteClient.getSessionStepsRange(
                    instanceUuid = instanceUuid,
                    cascadeId = cascadeId,
                    startIndex = tailStart,
                    endIndex = tailEnd,
                    trajectoryId = trajId
                )
            } else {
                AntigravityRemoteClient.getSessionSteps(
                    instanceUuid = instanceUuid,
                    cascadeId = cascadeId,
                    totalSteps = totalSteps,
                    trajectoryId = trajId
                )
            }

            fetchResult
                .onSuccess { batch ->
                    val syncTime = System.currentTimeMillis()
                    val bucket = bucketFor(instanceUuid, cascadeId)
                    val merged = AgydReducer.mergeRemoteStepWindow(
                        existing = bucket.stepsByIndex,
                        batch = batch,
                        prevWindowStart = bucket.windowStartIndex,
                        prevWindowEnd = bucket.windowEndIndex
                    )
                    bucket.stepsByIndex.clear()
                    bucket.stepsByIndex.putAll(merged.stepsByIndex)
                    bucket.windowStartIndex = merged.windowStartIndex
                    bucket.windowEndIndex = merged.windowEndIndex
                    if (merged.changed && useIncrementalTail) {
                        remoteLastActivityAtMs = syncTime
                    }
                    val hasUnenrichedEdit = bucket.stepsByIndex.values.any { st ->
                        !st.fileEditPath.isNullOrBlank() &&
                            enrichStepWithTrajectoryDiff(st, bucket.fileDiffsByPath).fileEditDiffLines.isEmpty()
                    }
                    if (hasUnenrichedEdit && (merged.changed || !useIncrementalTail)) {
                        loadRemoteTrajectoryFileDiffs(instanceUuid, cascadeId)
                    }
                    val orderedSteps = bucket.stepsByIndex.values.map {
                        enrichStepWithTrajectoryDiff(it, bucket.fileDiffsByPath)
                    }
                    _state.update { cur ->
                        val activeSess = cur.remoteSessions.firstOrNull { it.cascadeId == cascadeId }
                        val sessWaiting = activeSess?.waitingInteractions.orEmpty()
                        val combinedWaiting = (batch.pendingInteractions + sessWaiting)
                            .distinctBy { it.approval.approvalId }
                        val approvals = syncRemotePendingInteractions(cascadeId, combinedWaiting)
                        val mergedBgTasks = mergeRemoteBackgroundTasks(
                            existing = bucket.backgroundTasks,
                            batch = batch,
                            useIncrementalTail = useIncrementalTail,
                            isSessionRunning = activeSess?.isRunning == true || cur.remoteIsSending
                        )
                        val isCurrentView = cur.remoteSelectedInstanceUuid == instanceUuid &&
                            cur.remoteSelectedCascadeId == cascadeId
                        val serverTimeline = mapRemoteStepsToTimeline(
                            orderedSteps,
                            if (isCurrentView) cur.remoteTimeline else bucket.timeline
                        )
                        val reconciled = AgydReducer.reconcilePendingRemoteUserMessages(
                            serverTimeline = serverTimeline,
                            pending = bucket.pendingUserMessages,
                            nowMs = syncTime
                        )
                        bucket.pendingUserMessages.clear()
                        bucket.pendingUserMessages.addAll(reconciled.remainingPending)
                        val nextTimeline = reconciled.timeline
                        bucket.timeline = nextTimeline
                        bucket.pendingApprovals = approvals
                        bucket.backgroundTasks = mergedBgTasks

                        if (!isCurrentView) {
                            cur.copy(remoteIsSyncing = false)
                        } else {
                            cur.copy(
                                remoteTimeline = nextTimeline,
                                remotePendingApprovals = approvals,
                                remoteBackgroundTasks = mergedBgTasks,
                                remoteWindowStartIndex = merged.windowStartIndex,
                                remoteWindowEndIndex = merged.windowEndIndex,
                                remoteIsLoadingSteps = false,
                                remoteIsLoading = cur.remoteIsLoadingHosts || cur.remoteIsLoadingSessions,
                                remoteIsSyncing = false,
                                remoteLastSyncedAtMs = syncTime,
                                remoteConsecutiveSyncFailures = 0,
                                remoteError = null
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        val isCurrentView = it.remoteSelectedInstanceUuid == instanceUuid &&
                            it.remoteSelectedCascadeId == cascadeId
                        it.copy(
                            remoteIsLoadingSteps = if (isCurrentView) false else it.remoteIsLoadingSteps,
                            remoteIsLoading = it.remoteIsLoadingHosts || it.remoteIsLoadingSessions ||
                                (if (isCurrentView) false else it.remoteIsLoadingSteps),
                            remoteIsSyncing = false,
                            remoteConsecutiveSyncFailures = it.remoteConsecutiveSyncFailures + 1,
                            remoteError = if (showSpinner && isCurrentView) (err.message ?: "加载远程消息失败") else it.remoteError
                        )
                    }
                }
        }
    }

    private fun loadOlderRemoteSteps() {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid ?: return
        val cid = cur.remoteSelectedCascadeId ?: return
        if (cur.remoteIsLoadingOlderSteps || cur.remoteWindowStartIndex <= 0) return
        if (remoteOlderStepsJob?.isActive == true) return
        val selectedSess = cur.remoteSessions.firstOrNull { it.cascadeId == cid }
        val trajId = selectedSess?.trajectoryId?.ifBlank { cid } ?: cid
        val beforeIdx = cur.remoteWindowStartIndex

        remoteOlderStepsJob = scope.launch {
            _state.update { it.copy(remoteIsLoadingOlderSteps = true, remoteOlderLoadError = null) }
            AntigravityRemoteClient.getOlderSessionSteps(
                instanceUuid = uuid,
                cascadeId = cid,
                beforeStepIndex = beforeIdx,
                trajectoryId = trajId
            )
                .onSuccess { batch ->
                    val bucket = bucketFor(uuid, cid)
                    val merged = AgydReducer.mergeRemoteStepWindow(
                        existing = bucket.stepsByIndex,
                        batch = batch,
                        prevWindowStart = bucket.windowStartIndex,
                        prevWindowEnd = bucket.windowEndIndex
                    )
                    bucket.stepsByIndex.clear()
                    bucket.stepsByIndex.putAll(merged.stepsByIndex)
                    bucket.windowStartIndex = merged.windowStartIndex
                    bucket.windowEndIndex = merged.windowEndIndex
                    val orderedSteps = bucket.stepsByIndex.values.map {
                        enrichStepWithTrajectoryDiff(it, bucket.fileDiffsByPath)
                    }
                    _state.update { latest ->
                        val isCurrentView = latest.remoteSelectedInstanceUuid == uuid &&
                            latest.remoteSelectedCascadeId == cid
                        val serverTimeline = mapRemoteStepsToTimeline(
                            orderedSteps,
                            if (isCurrentView) latest.remoteTimeline else bucket.timeline
                        )
                        val reconciled = AgydReducer.reconcilePendingRemoteUserMessages(
                            serverTimeline = serverTimeline,
                            pending = bucket.pendingUserMessages
                        )
                        bucket.pendingUserMessages.clear()
                        bucket.pendingUserMessages.addAll(reconciled.remainingPending)
                        val nextTimeline = reconciled.timeline
                        bucket.timeline = nextTimeline
                        if (!isCurrentView) {
                            latest
                        } else {
                            latest.copy(
                                remoteTimeline = nextTimeline,
                                remoteWindowStartIndex = merged.windowStartIndex,
                                remoteWindowEndIndex = merged.windowEndIndex,
                                remoteIsLoadingOlderSteps = false,
                                remoteOlderLoadError = null
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _state.update {
                        if (it.remoteSelectedInstanceUuid != uuid || it.remoteSelectedCascadeId != cid) it
                        else it.copy(
                            remoteIsLoadingOlderSteps = false,
                            remoteOlderLoadError = err.message ?: "加载更早消息失败"
                        )
                    }
                }
        }
    }

    private fun hasAnyActiveRemoteWork(st: AgydUiState): Boolean {
        return st.remoteIsSending ||
            st.remotePendingApprovals.isNotEmpty() ||
            st.remoteBackgroundTasks.isNotEmpty() ||
            st.remoteSessions.any {
                it.isRunning || it.status.contains("WAITING", ignoreCase = true)
            }
    }

    private fun dispatchLocalPromptNow(
        rawText: String,
        attachments: List<StagedAttachment>,
        targetSessionId: String?
    ) {
        val cur = _state.value
        val promptToSend = if (attachments.isEmpty()) {
            rawText
        } else {
            buildString {
                append("[Attached files]\n")
                attachments.forEach { att ->
                    append("- ${att.displayName} (path: ${att.stagedPath}, type: ${att.mimeType}, size: ${att.sizeBytes} bytes)\n")
                }
                append("\n")
                append(rawText.ifBlank { "请查看并分析以上传入的文件。" })
            }
        }
        val displayBubbleText = if (attachments.isEmpty()) {
            rawText
        } else {
            val header = attachments.joinToString("  ") { "📎 ${it.displayName}" }
            if (rawText.isBlank()) header else "$header\n\n$rawText"
        }

        val localBubbleId = "usr-${UUID.randomUUID()}"
        // Append the user bubble BEFORE sending over WebSocket so rapid TurnStatusUpdated
        // or session/new responses can never observe a timeline missing the user turn.
        _state.update {
            val isViewingTarget = targetSessionId == null || targetSessionId == it.currentSessionId
            val baseTimeline = if (isViewingTarget) it.timeline else it.sessionTimelines[targetSessionId].orEmpty()
            val newTimeline = baseTimeline + ChatTimelineItem.UserParagraph(
                id = localBubbleId,
                text = displayBubbleText,
                deliveryState = UserMessageDeliveryState.SENT,
                rawText = rawText,
                rawAttachments = attachments
            )
            val nextTimelines = if (!targetSessionId.isNullOrBlank()) {
                it.sessionTimelines + (targetSessionId to newTimeline)
            } else {
                it.sessionTimelines
            }
            it.copy(
                timeline = if (isViewingTarget) newTimeline else it.timeline,
                sessionTimelines = nextTimelines,
                awaitingNewSessionId = if (targetSessionId.isNullOrBlank()) true else it.awaitingNewSessionId,
                activeTurnStartedAtMs = System.currentTimeMillis(),
                bannerMessage = null
            )
        }
        wsClient.sendSetPolicyMode(
            mode = cur.preferences.riskPolicyMode.toDaemonWireValue(),
            sessionId = targetSessionId
        )
        val desiredModel = cur.sessionConfig.currentModelValue
            ?.trim()?.takeIf { it.isNotEmpty() }
            ?: cur.preferences.preferredModelValue.trim().takeIf { it.isNotEmpty() }
        val desiredThought = cur.sessionConfig.currentThoughtLevel
            ?.trim()?.takeIf { it.isNotEmpty() }
            ?: cur.preferences.preferredThoughtLevel.trim().takeIf { it.isNotEmpty() }
        val sent = wsClient.sendPromptText(
            sessionId = targetSessionId,
            text = promptToSend,
            workDir = cur.preferences.effectiveLocalWorkDir,
            model = desiredModel,
            thoughtLevel = desiredThought
        )
        if (sent) {
            localPromptDispatchInFlight = true
        } else {
            localPromptDispatchInFlight = false
            fun markFailed(list: List<ChatTimelineItem>): List<ChatTimelineItem> = list.map { item ->
                if (item is ChatTimelineItem.UserParagraph && item.id == localBubbleId) {
                    item.copy(
                        deliveryState = UserMessageDeliveryState.FAILED,
                        deliveryError = "本地服务未连接"
                    )
                } else item
            }
            _state.update { s ->
                val isViewingTarget = targetSessionId == null || targetSessionId == s.currentSessionId
                val updatedMap = if (!targetSessionId.isNullOrBlank()) {
                    s.sessionTimelines[targetSessionId]?.let { tl ->
                        s.sessionTimelines + (targetSessionId to markFailed(tl))
                    } ?: s.sessionTimelines
                } else s.sessionTimelines
                s.copy(
                    timeline = if (isViewingTarget) markFailed(s.timeline) else s.timeline,
                    sessionTimelines = updatedMap,
                    awaitingNewSessionId = if (targetSessionId.isNullOrBlank()) false else s.awaitingNewSessionId,
                    activeTurnStartedAtMs = null,
                    bannerMessage = "本地服务未连接，可点消息下方重试或编辑。"
                )
            }
        }
    }

    private fun drainNextQueuedLocalPrompt(sessionId: String?) {
        val cur = _state.value
        if (cur.activeTurn.isActive || cur.connectionState != DaemonConnectionState.CONNECTED) return
        val next = cur.queuedPrompts.firstOrNull {
            it.mode == ControlMode.LOCAL && (it.sessionId == null || it.sessionId == sessionId)
        } ?: return
        _state.update { it.copy(queuedPrompts = it.queuedPrompts.filterNot { q -> q.id == next.id }) }
        dispatchLocalPromptNow(
            rawText = next.text,
            attachments = next.attachments,
            targetSessionId = next.sessionId ?: sessionId
        )
    }

    private fun drainNextQueuedRemotePrompt(cascadeId: String) {
        val cur = _state.value
        if (cur.remoteIsSending) return
        val next = cur.queuedPrompts.firstOrNull {
            it.mode == ControlMode.REMOTE && (it.sessionId == null || it.sessionId == cascadeId)
        } ?: return
        _state.update { it.copy(queuedPrompts = it.queuedPrompts.filterNot { q -> q.id == next.id }) }
        sendRemotePrompt(
            overrideText = next.text,
            overrideAttachments = next.attachments,
            targetCascadeId = next.sessionId ?: cascadeId
        )
    }

    private fun sendRemotePrompt(
        overrideText: String? = null,
        overrideAttachments: List<StagedAttachment>? = null,
        targetCascadeId: String? = null,
        forceImmediate: Boolean = false
    ) {
        val cur = _state.value
        val text = (overrideText ?: cur.inputDraft).trim()
        val attachments = overrideAttachments ?: cur.remotePendingAttachments
        if (text.isEmpty() && attachments.isEmpty()) return
        val uuid = cur.remoteSelectedInstanceUuid
        if (uuid.isNullOrBlank()) {
            _state.update { it.copy(remoteError = "请先在侧栏登录并选择在线远程主机") }
            return
        }
        val existingCid = targetCascadeId ?: cur.remoteSelectedCascadeId
        val selectedSess = cur.remoteSessions.firstOrNull { it.cascadeId == existingCid }
        val isFollowUp = existingCid != null && (selectedSess?.isRunning == true || cur.remoteIsSending)

        // When the remote cascade is actively running and the user presses Send normally,
        // dock the message in the follow-up queue above the input bar (with 立即发送 / 编辑 / 撤回),
        // and auto-dispatch when the current turn ends unless the user taps 立即发送.
        if (isFollowUp && !forceImmediate) {
            val queued = QueuedFollowUpPrompt(
                id = "q-${UUID.randomUUID()}",
                text = text,
                attachments = attachments,
                mode = ControlMode.REMOTE,
                sessionId = existingCid
            )
            _state.update {
                it.copy(
                    inputDraft = if (overrideText == null) "" else it.inputDraft,
                    remotePendingAttachments = if (overrideAttachments == null) emptyList() else it.remotePendingAttachments,
                    queuedPrompts = it.queuedPrompts + queued,
                    remoteError = null
                )
            }
            startRemotePolling()
            return
        }
        val sendStartedAt = System.currentTimeMillis()
        remoteLastActivityAtMs = sendStartedAt
        val draftSendToken = if (existingCid == null) {
            UUID.randomUUID().toString().also { pendingRemoteDraftSendToken = it }
        } else {
            null
        }
        val displayBubbleText = if (attachments.isEmpty()) {
            text
        } else {
            val header = attachments.joinToString("  ") { "📎 ${it.displayName}" }
            if (text.isBlank()) header else "$header\n\n$text"
        }
        val optimisticBubbleId = "remote-opt-${UUID.randomUUID()}"
        val serverUserCountBeforeSend = existingCid?.let { cid ->
            peekBucket(uuid, cid)?.stepsByIndex?.values?.count {
                it.role == RemoteStepRole.USER && it.text.isNotBlank()
            }
        } ?: cur.remoteTimeline.count {
            it is ChatTimelineItem.UserParagraph && !it.id.startsWith("remote-opt-")
        }
        val pendingRecord = PendingRemoteUserMessage(
            id = optimisticBubbleId,
            rawText = text,
            displayText = displayBubbleText,
            attachments = attachments,
            createdAtMs = sendStartedAt,
            serverUserCountBeforeSend = serverUserCountBeforeSend,
            deliveryState = UserMessageDeliveryState.SENDING,
            awaitingServerEcho = false,
            deliveryError = null
        )
        val optimisticBubble = ChatTimelineItem.UserParagraph(
            id = optimisticBubbleId,
            text = displayBubbleText,
            deliveryState = UserMessageDeliveryState.SENDING,
            rawText = text,
            rawAttachments = attachments
        )
        if (existingCid != null) {
            val targetBucket = bucketFor(uuid, existingCid)
            targetBucket.pendingUserMessages += pendingRecord
            targetBucket.timeline = targetBucket.timeline + optimisticBubble
        }

        fun updateOptimisticInBucketAndUi(
            boundCid: String?,
            transformPending: (PendingRemoteUserMessage) -> PendingRemoteUserMessage?,
            transformBubble: (ChatTimelineItem.UserParagraph) -> ChatTimelineItem.UserParagraph?
        ) {
            if (boundCid != null) {
                peekBucket(uuid, boundCid)?.let { b ->
                    val idx = b.pendingUserMessages.indexOfFirst { it.id == optimisticBubbleId }
                    if (idx >= 0) {
                        val updated = transformPending(b.pendingUserMessages[idx])
                        if (updated == null) b.pendingUserMessages.removeAt(idx)
                        else b.pendingUserMessages[idx] = updated
                    }
                    b.timeline = b.timeline.mapNotNull { item ->
                        if (item is ChatTimelineItem.UserParagraph && item.id == optimisticBubbleId) {
                            transformBubble(item)
                        } else item
                    }
                }
            }
            _state.update { s ->
                val matchesTarget = s.remoteSelectedInstanceUuid == uuid &&
                    (boundCid == null || s.remoteSelectedCascadeId == boundCid || s.remoteSelectedCascadeId == null)
                if (!matchesTarget) s else s.copy(
                    remoteTimeline = s.remoteTimeline.mapNotNull { item ->
                        if (item is ChatTimelineItem.UserParagraph && item.id == optimisticBubbleId) {
                            transformBubble(item)
                        } else item
                    }
                )
            }
        }

        _state.update {
            val isViewingTarget = it.remoteSelectedInstanceUuid == uuid &&
                it.remoteSelectedCascadeId == existingCid
            it.copy(
                inputDraft = if (overrideText == null) "" else it.inputDraft,
                remotePendingAttachments = if (overrideAttachments == null) emptyList() else it.remotePendingAttachments,
                remoteIsSending = true,
                remotePollingParked = false,
                remoteActiveTurnStartedAtMs = if (isFollowUp && it.remoteActiveTurnStartedAtMs != null) {
                    it.remoteActiveTurnStartedAtMs
                } else {
                    sendStartedAt
                },
                remoteError = null,
                remoteTimeline = if (isViewingTarget) it.remoteTimeline + optimisticBubble else it.remoteTimeline
            )
        }
        scope.launch {
            val mediaList = mutableListOf<io.github.comicfly.agyd.data.remote.RemoteMediaAttachment>()
            for (att in attachments) {
                val readRes = runtimeManager.readRemoteAttachmentMedia(att)
                if (readRes.isFailure) {
                    val errMsg = readRes.exceptionOrNull()?.message ?: "读取上传文件失败"
                    if (draftSendToken != null && pendingRemoteDraftSendToken == draftSendToken) {
                        pendingRemoteDraftSendToken = null
                    }
                    updateOptimisticInBucketAndUi(
                        boundCid = existingCid,
                        transformPending = {
                            it.copy(
                                deliveryState = UserMessageDeliveryState.FAILED,
                                awaitingServerEcho = false,
                                deliveryError = errMsg
                            )
                        },
                        transformBubble = {
                            it.copy(
                                deliveryState = UserMessageDeliveryState.FAILED,
                                deliveryError = errMsg
                            )
                        }
                    )
                    _state.update {
                        it.copy(
                            remoteIsSending = false,
                            remoteActiveTurnStartedAtMs = if (isFollowUp) it.remoteActiveTurnStartedAtMs else null,
                            remoteError = errMsg
                        )
                    }
                    return@launch
                }
                mediaList += readRes.getOrThrow()
            }

            val cid = existingCid ?: AntigravityRemoteClient.startSession(uuid).getOrElse { err ->
                val errMsg = err.message ?: "创建远程会话失败"
                if (draftSendToken != null && pendingRemoteDraftSendToken == draftSendToken) {
                    pendingRemoteDraftSendToken = null
                }
                updateOptimisticInBucketAndUi(
                    boundCid = null,
                    transformPending = {
                        it.copy(
                            deliveryState = UserMessageDeliveryState.FAILED,
                            awaitingServerEcho = false,
                            deliveryError = errMsg
                        )
                    },
                    transformBubble = {
                        it.copy(
                            deliveryState = UserMessageDeliveryState.FAILED,
                            deliveryError = errMsg
                        )
                    }
                )
                _state.update {
                    it.copy(
                        remoteIsSending = false,
                        remoteActiveTurnStartedAtMs = null,
                        remoteError = errMsg
                    )
                }
                return@launch
            }
            if (existingCid == null) {
                val newBucket = bucketFor(uuid, cid)
                newBucket.pendingUserMessages += pendingRecord.copy(serverUserCountBeforeSend = 0)
                newBucket.timeline = listOf(optimisticBubble)
                // Only bind the new cascade to the active screen if the user is STILL on this exact draft!
                // Never hijack the user away if they switched to another session while StartCascade was in flight.
                _state.update { s ->
                    val stillOnThisDraft = s.remoteSelectedInstanceUuid == uuid &&
                        s.remoteSelectedCascadeId == null &&
                        pendingRemoteDraftSendToken == draftSendToken
                    if (stillOnThisDraft) {
                        pendingRemoteDraftSendToken = null
                        s.copy(remoteSelectedCascadeId = cid)
                    } else {
                        s
                    }
                }
            }
            val resolvedRemoteModel = cur.remoteSelectedModelOverride
                ?: remoteModelCatalog?.resolveConfig(
                    rawModelOrFamilyKey = cur.remoteSessionConfig.currentModelValue,
                    preferredEffort = cur.remoteSessionConfig.currentThoughtLevel
                )?.second
            AntigravityRemoteClient.sendMessage(
                instanceUuid = uuid,
                cascadeId = cid,
                text = text,
                requestedModel = resolvedRemoteModel,
                approvalMode = cur.remoteApprovalMode,
                mediaList = mediaList
            )
                .onSuccess {
                    attachments.forEach { runtimeManager.deleteStagedRemoteAttachmentFiles(it) }
                    remoteLastActivityAtMs = System.currentTimeMillis()
                    // Keep optimistic bubble protected until GetCascadeTrajectorySteps actually echoes
                    // the committed USER_INPUT step, preventing lagging polls from swallowing it.
                    updateOptimisticInBucketAndUi(
                        boundCid = cid,
                        transformPending = {
                            it.copy(
                                deliveryState = UserMessageDeliveryState.SENT,
                                awaitingServerEcho = true,
                                deliveryError = null
                            )
                        },
                        transformBubble = {
                            it.copy(
                                deliveryState = UserMessageDeliveryState.SENT,
                                deliveryError = null
                            )
                        }
                    )
                    _state.update { s ->
                        s.copy(
                            remoteIsSending = false,
                            // Optimistically mark the target cascade as RUNNING immediately so live
                            // notifications never drop or fire a false completion before the next poll.
                            remoteSessions = s.remoteSessions.map { sess ->
                                if (sess.cascadeId == cid && !sess.isRunning) {
                                    sess.copy(status = "CASCADE_RUN_STATUS_RUNNING")
                                } else {
                                    sess
                                }
                            }
                        )
                    }
                    loadRemoteSteps(uuid, cid, showSpinner = false)
                    loadRemoteSessionUsage(uuid, cid, force = false)
                    refreshRemoteSessionsSilent(uuid)
                    startRemotePolling()
                }
                .onFailure { err ->
                    if (isFollowUp) {
                        updateOptimisticInBucketAndUi(
                            boundCid = cid,
                            transformPending = { null },
                            transformBubble = { null }
                        )
                        // Graceful fallback if remote host rejects mid-turn SendUserCascadeMessage:
                        // place into follow-up queue and auto-send as soon as the active run completes.
                        val queued = QueuedFollowUpPrompt(
                            id = "q-${UUID.randomUUID()}",
                            text = text,
                            attachments = attachments,
                            mode = ControlMode.REMOTE,
                            sessionId = cid
                        )
                        _state.update { s ->
                            s.copy(
                                remoteIsSending = false,
                                queuedPrompts = s.queuedPrompts + queued,
                                bannerMessage = "当前轮次执行中，已加入待发送队列并在结束后自动发送"
                            )
                        }
                        startRemotePolling()
                    } else {
                        val errMsg = err.message ?: "发送远程消息失败"
                        // Keep the failed bubble visible in-place (with Retry / Edit / Delete)
                        // so network instability NEVER silently swallows the user's message.
                        updateOptimisticInBucketAndUi(
                            boundCid = cid,
                            transformPending = {
                                it.copy(
                                    deliveryState = UserMessageDeliveryState.FAILED,
                                    awaitingServerEcho = false,
                                    deliveryError = errMsg
                                )
                            },
                            transformBubble = {
                                it.copy(
                                    deliveryState = UserMessageDeliveryState.FAILED,
                                    deliveryError = errMsg
                                )
                            }
                        )
                        _state.update {
                            it.copy(
                                remoteIsSending = false,
                                remoteActiveTurnStartedAtMs = null,
                                remoteError = errMsg
                            )
                        }
                    }
                }
        }
    }

    private fun removeFailedUserMessageFromState(itemId: String): Pair<ChatTimelineItem.UserParagraph?, ControlMode> {
        val cur = _state.value
        if (cur.controlMode == ControlMode.REMOTE) {
            val found = cur.remoteTimeline
                .filterIsInstance<ChatTimelineItem.UserParagraph>()
                .firstOrNull { it.id == itemId }
            val uuid = cur.remoteSelectedInstanceUuid
            val cid = cur.remoteSelectedCascadeId
            if (!uuid.isNullOrBlank() && !cid.isNullOrBlank()) {
                peekBucket(uuid, cid)?.let { b ->
                    b.pendingUserMessages.removeAll { it.id == itemId }
                    b.timeline = b.timeline.filterNot { it.id == itemId }
                }
            }
            _state.update { s ->
                s.copy(
                    remoteTimeline = s.remoteTimeline.filterNot { it.id == itemId },
                    remoteError = null
                )
            }
            return found to ControlMode.REMOTE
        } else {
            val found = cur.timeline
                .filterIsInstance<ChatTimelineItem.UserParagraph>()
                .firstOrNull { it.id == itemId }
            val sid = cur.currentSessionId
            _state.update { s ->
                val nextTl = s.timeline.filterNot { it.id == itemId }
                val nextMap = if (!sid.isNullOrBlank()) {
                    s.sessionTimelines + (sid to nextTl)
                } else s.sessionTimelines
                s.copy(
                    timeline = nextTl,
                    sessionTimelines = nextMap,
                    bannerMessage = null
                )
            }
            return found to ControlMode.LOCAL
        }
    }

    private fun handleRetryFailedUserMessage(itemId: String) {
        val (target, mode) = removeFailedUserMessageFromState(itemId)
        if (target == null) return
        if (mode == ControlMode.REMOTE) {
            sendRemotePrompt(
                overrideText = target.rawText,
                overrideAttachments = target.rawAttachments,
                targetCascadeId = _state.value.remoteSelectedCascadeId,
                forceImmediate = true
            )
        } else {
            if (_state.value.connectionState != DaemonConnectionState.CONNECTED) {
                dispatch(AgydIntent.EnsureConnected)
            }
            dispatchLocalPromptNow(
                rawText = target.rawText,
                attachments = target.rawAttachments,
                targetSessionId = _state.value.currentSessionId
            )
        }
    }

    private fun handleEditFailedUserMessage(itemId: String) {
        val (target, mode) = removeFailedUserMessageFromState(itemId)
        if (target == null) return
        _state.update { s ->
            val mergedDraft = if (s.inputDraft.isBlank()) target.rawText else "${target.rawText}\n${s.inputDraft}"
            s.copy(
                inputDraft = mergedDraft,
                pendingAttachments = if (mode == ControlMode.LOCAL) {
                    target.rawAttachments + s.pendingAttachments
                } else s.pendingAttachments,
                remotePendingAttachments = if (mode == ControlMode.REMOTE) {
                    target.rawAttachments + s.remotePendingAttachments
                } else s.remotePendingAttachments
            )
        }
    }

    private fun handleDismissFailedUserMessage(itemId: String) {
        removeFailedUserMessageFromState(itemId)
    }

    private fun cancelRemoteSession() {
        val cur = _state.value
        val uuid = cur.remoteSelectedInstanceUuid ?: return
        val cid = cur.remoteSelectedCascadeId ?: return
        scope.launch {
            AntigravityRemoteClient.cancelSession(uuid, cid)
                .onSuccess {
                    _state.update { s ->
                        s.copy(
                            remoteIsSending = false,
                            remoteActiveTurnStartedAtMs = null,
                            remoteSessions = s.remoteSessions.map { sess ->
                                if (sess.cascadeId == cid) sess.copy(status = "CASCADE_RUN_STATUS_IDLE") else sess
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _state.update { it.copy(remoteError = err.message ?: "停止远程任务失败") }
                }
            refreshRemoteSessionsSilent(uuid)
            loadRemoteSteps(uuid, cid, showSpinner = false)
            loadRemoteSessionUsage(uuid, cid, force = false)
        }
    }

    private fun applyRemoteSessionsList(instanceUuid: String, list: List<RemoteSession>) {
        var finishedCascadeId: String? = null
        _state.update { cur ->
            if (cur.remoteSelectedInstanceUuid != instanceUuid) {
                cur
            } else {
                val prevSelected = cur.remoteSessions.firstOrNull { it.cascadeId == cur.remoteSelectedCascadeId }
                val activeSess = list.firstOrNull { it.cascadeId == cur.remoteSelectedCascadeId }
                val wasRunning = prevSelected?.isRunning == true
                val stillRunning = activeSess?.isRunning == true || cur.remoteIsSending
                if (wasRunning && !stillRunning && activeSess != null) {
                    finishedCascadeId = activeSess.cascadeId
                }
                val sessionApprovals = if (activeSess != null && activeSess.waitingInteractions.isNotEmpty()) {
                    syncRemotePendingInteractions(activeSess.cascadeId, activeSess.waitingInteractions)
                } else {
                    cur.remotePendingApprovals
                }
                cur.copy(
                    remoteSessions = list,
                    remotePendingApprovals = sessionApprovals,
                    remoteActiveTurnStartedAtMs = if (stillRunning) {
                        cur.remoteActiveTurnStartedAtMs ?: System.currentTimeMillis()
                    } else {
                        null
                    }
                )
            }
        }
        val doneCid = finishedCascadeId
        if (doneCid != null) {
            if (suppressAutoQueueDrain) {
                suppressAutoQueueDrain = false
            } else {
                drainNextQueuedRemotePrompt(doneCid)
            }
        }
    }

    private fun refreshRemoteSessionsSilent(instanceUuid: String) {
        if (remoteSilentSessionsJob?.isActive == true) return
        remoteSilentSessionsJob = scope.launch {
            AntigravityRemoteClient.listSessions(instanceUuid, readTimeoutMs = 15_000)
                .onSuccess { list ->
                    applyRemoteSessionsList(instanceUuid, list)
                }
        }
    }

    private fun startRemotePolling() {
        if (remotePollJob?.isActive == true) return
        // Run polling timer and network RPCs on Dispatchers.IO (never on Android Main Looper)
        // with bounded 15s read timeouts so background & lock-screen updates never stall.
        remotePollJob = scope.launch(Dispatchers.IO) {
            var pollCycle = 0
            while (true) {
                val snap = _state.value
                val selectedSess = snap.remoteSessions.firstOrNull { it.cascadeId == snap.remoteSelectedCascadeId }
                val anySessionRunning = snap.remoteSessions.any {
                    it.isRunning || it.status.contains("WAITING", ignoreCase = true)
                }
                val isRecentlyActive = (System.currentTimeMillis() - remoteLastActivityAtMs) < 20_000L
                val isSessionActive = snap.remoteIsSending ||
                    snap.remotePendingApprovals.isNotEmpty() ||
                    snap.remoteBackgroundTasks.isNotEmpty() ||
                    selectedSess?.isRunning == true ||
                    anySessionRunning ||
                    isRecentlyActive
                val delayMs = if (isSessionActive) 1_600L else 4_500L
                val parked = !isSessionActive
                if (snap.remotePollingParked != parked) {
                    withContext(Dispatchers.Main.immediate) {
                        _state.update { it.copy(remotePollingParked = parked) }
                    }
                }
                kotlinx.coroutines.delay(delayMs)
                val cur = _state.value
                val keepAliveForRemote = cur.remoteHasCredentials &&
                    (cur.controlMode == ControlMode.REMOTE || hasAnyActiveRemoteWork(cur))
                if (!keepAliveForRemote) {
                    withContext(Dispatchers.Main.immediate) {
                        _state.update { it.copy(remoteIsSyncing = false) }
                    }
                    remotePollJob = null
                    return@launch
                }
                pollCycle++
                val uuid = cur.remoteSelectedInstanceUuid
                val cid = cur.remoteSelectedCascadeId
                if (!uuid.isNullOrBlank()) {
                    withContext(Dispatchers.Main.immediate) {
                        _state.update { it.copy(remoteIsSyncing = true) }
                    }
                    var tickSucceeded = false
                    var stepsChanged = false
                    var catchUpTotalSteps: Int? = null
                    try {
                        val completedInTime = withTimeoutOrNull(18_000L) {
                            coroutineScope {
                                val sessionsDeferred = async {
                                    AntigravityRemoteClient.listSessions(uuid, readTimeoutMs = 14_000)
                                }
                                val (prevEnd, hasCachedWindow) = withContext(Dispatchers.Main.immediate) {
                                    val b = peekBucket(uuid, cid)
                                    (b?.windowEndIndex ?: 0) to (b?.stepsByIndex?.isNotEmpty() == true)
                                }
                                val stepsDeferred = if (!cid.isNullOrBlank()) {
                                    val sel = cur.remoteSessions.firstOrNull { it.cascadeId == cid }
                                    val totalSteps = sel?.stepCount ?: 0
                                    val trajId = sel?.trajectoryId?.ifBlank { cid } ?: cid
                                    val useIncremental = prevEnd > 0 && hasCachedWindow && (totalSteps == 0 || totalSteps - prevEnd <= 120)
                                    async {
                                        useIncremental to if (useIncremental) {
                                            val tailStart = (prevEnd - 8).coerceAtLeast(0)
                                            val tailEnd = maxOf(totalSteps, prevEnd) + 64
                                            AntigravityRemoteClient.getSessionStepsRange(
                                                instanceUuid = uuid,
                                                cascadeId = cid,
                                                startIndex = tailStart,
                                                endIndex = tailEnd,
                                                trajectoryId = trajId,
                                                readTimeoutMs = 14_000
                                            )
                                        } else {
                                            AntigravityRemoteClient.getSessionSteps(
                                                instanceUuid = uuid,
                                                cascadeId = cid,
                                                totalSteps = totalSteps,
                                                trajectoryId = trajId
                                            )
                                        }
                                    }
                                } else {
                                    null
                                }

                                // Await steps FIRST so timeline updates appear immediately without waiting for
                                // GetAllCascadeTrajectories across all sessions.
                                if (!cid.isNullOrBlank() && stepsDeferred != null) {
                                    val (useIncremental, stepsRes) = stepsDeferred.await()
                                    stepsRes.onSuccess { batch ->
                                        tickSucceeded = true
                                        stepsChanged = withContext(Dispatchers.Main.immediate) {
                                            applyRemoteStepsBatch(
                                                instanceUuid = uuid,
                                                cascadeId = cid,
                                                batch = batch,
                                                useIncrementalTail = useIncremental
                                            )
                                        }
                                    }
                                }

                                sessionsDeferred.await().onSuccess { list ->
                                    tickSucceeded = true
                                    val newStepCount = cid?.let { id ->
                                        list.firstOrNull { it.cascadeId == id }?.stepCount
                                    }
                                    if (newStepCount != null && prevEnd > 0 && newStepCount > prevEnd + 64) {
                                        catchUpTotalSteps = newStepCount
                                    }
                                    withContext(Dispatchers.Main.immediate) {
                                        applyRemoteSessionsList(uuid, list)
                                    }
                                }
                            }
                            true
                        }
                        if (completedInTime == null) {
                            tickSucceeded = false
                        }
                    } finally {
                        val nowMs = System.currentTimeMillis()
                        withContext(Dispatchers.Main.immediate) {
                            _state.update { s ->
                                if (tickSucceeded) {
                                    s.copy(
                                        remoteIsSyncing = false,
                                        remoteLastSyncedAtMs = nowMs,
                                        remoteConsecutiveSyncFailures = 0
                                    )
                                } else {
                                    s.copy(
                                        remoteIsSyncing = false,
                                        remoteConsecutiveSyncFailures = s.remoteConsecutiveSyncFailures + 1
                                    )
                                }
                            }
                        }
                    }

                    // If session list reported a large burst of new steps beyond our tail slice, catch up immediately.
                    if (!cid.isNullOrBlank() && catchUpTotalSteps != null) {
                        withContext(Dispatchers.Main.immediate) {
                            loadRemoteSteps(uuid, cid, showSpinner = false, incremental = false)
                        }
                    }

                    // Refresh session usage out-of-band so slow usage RPCs never stall or time out step polling.
                    if (!cid.isNullOrBlank() && tickSucceeded && (stepsChanged || pollCycle % 3 == 0)) {
                        withContext(Dispatchers.Main.immediate) {
                            loadRemoteSessionUsage(uuid, cid, force = false)
                        }
                    }
                }
            }
        }
    }

    private fun applyRemoteStepsBatch(
        instanceUuid: String,
        cascadeId: String,
        batch: RemoteStepsBatch,
        useIncrementalTail: Boolean
    ): Boolean {
        var didChange = false
        val nowMs = System.currentTimeMillis()
        val bucket = bucketFor(instanceUuid, cascadeId)
        val merged = AgydReducer.mergeRemoteStepWindow(
            existing = bucket.stepsByIndex,
            batch = batch,
            prevWindowStart = bucket.windowStartIndex,
            prevWindowEnd = bucket.windowEndIndex
        )
        didChange = merged.changed
        bucket.stepsByIndex.clear()
        bucket.stepsByIndex.putAll(merged.stepsByIndex)
        bucket.windowStartIndex = merged.windowStartIndex
        bucket.windowEndIndex = merged.windowEndIndex
        if (merged.changed && useIncrementalTail) {
            remoteLastActivityAtMs = nowMs
            val hasUnenrichedEdit = batch.steps.any { st ->
                !st.fileEditPath.isNullOrBlank() &&
                    (st.fileEditDiffLines.isEmpty() ||
                        (st.fileEditAddedLines == 0 && st.fileEditRemovedLines == 0))
            }
            if (hasUnenrichedEdit) {
                loadRemoteTrajectoryFileDiffs(instanceUuid, cascadeId)
            }
        }
        val orderedSteps = bucket.stepsByIndex.values.map {
            enrichStepWithTrajectoryDiff(it, bucket.fileDiffsByPath)
        }
        _state.update { cur ->
            val activeSess = cur.remoteSessions.firstOrNull { it.cascadeId == cascadeId }
            val sessWaiting = activeSess?.waitingInteractions.orEmpty()
            val combinedWaiting = (batch.pendingInteractions + sessWaiting)
                .distinctBy { it.approval.approvalId }
            val approvals = syncRemotePendingInteractions(cascadeId, combinedWaiting)
            val mergedBgTasks = mergeRemoteBackgroundTasks(
                existing = bucket.backgroundTasks,
                batch = batch,
                useIncrementalTail = useIncrementalTail,
                isSessionRunning = activeSess?.isRunning == true || cur.remoteIsSending
            )
            val isCurrentView = cur.remoteSelectedInstanceUuid == instanceUuid &&
                cur.remoteSelectedCascadeId == cascadeId
            val nextTimeline = mapRemoteStepsToTimeline(
                orderedSteps,
                if (isCurrentView) cur.remoteTimeline else bucket.timeline
            )
            bucket.timeline = nextTimeline
            bucket.pendingApprovals = approvals
            bucket.backgroundTasks = mergedBgTasks

            if (!isCurrentView) {
                cur
            } else {
                cur.copy(
                    remoteTimeline = nextTimeline,
                    remotePendingApprovals = approvals,
                    remoteBackgroundTasks = mergedBgTasks,
                    remoteWindowStartIndex = merged.windowStartIndex,
                    remoteWindowEndIndex = merged.windowEndIndex,
                    remoteIsLoadingSteps = false,
                    remoteIsLoading = cur.remoteIsLoadingHosts || cur.remoteIsLoadingSessions,
                    remoteLastSyncedAtMs = nowMs,
                    remoteConsecutiveSyncFailures = 0,
                    remoteError = null
                )
            }
        }
        return didChange
    }

    private fun applyRemoteUsageSnapshot(
        instanceUuid: String,
        cascadeId: String,
        snap: io.github.comicfly.agyd.data.remote.RemoteSessionUsageSnapshot
    ) {
        _state.update { cur ->
            if (cur.remoteSelectedInstanceUuid != instanceUuid ||
                cur.remoteSelectedCascadeId != cascadeId
            ) {
                cur
            } else {
                val catalog = remoteModelCatalog
                val updatedConfig = if (cur.remoteSelectedModelOverride == null &&
                    (!snap.latestModelValue.isNullOrBlank() || !snap.latestModelDisplayName.isNullOrBlank())
                ) {
                    if (catalog != null && catalog.families.isNotEmpty()) {
                        catalog.resolveConfig(rawModelOrFamilyKey = snap.latestModelValue).first
                    } else {
                        val resolvedVal = snap.latestModelValue ?: cur.remoteSessionConfig.currentModelValue
                        val matchedChoice = cur.remoteSessionConfig.availableModels
                            .firstOrNull { it.value == resolvedVal }
                        val resolvedName = matchedChoice?.name
                            ?: snap.latestModelDisplayName?.takeIf { it.isNotBlank() }
                            ?: cur.remoteSessionConfig.currentModelName
                        cur.remoteSessionConfig.copy(
                            currentModelValue = resolvedVal,
                            currentModelName = resolvedName
                        )
                    }
                } else {
                    cur.remoteSessionConfig
                }
                val isCurrentlyRunning = cur.remoteSessions
                    .firstOrNull { it.cascadeId == cascadeId }
                    ?.isRunning == true
                val nextRemoteStartedAt = when {
                    !isCurrentlyRunning && !cur.remoteIsSending -> null
                    cur.remoteActiveTurnStartedAtMs != null -> cur.remoteActiveTurnStartedAtMs
                    snap.latestTurnStartedAtMs != null &&
                        (System.currentTimeMillis() - snap.latestTurnStartedAtMs) in 0L..3_600_000L ->
                        snap.latestTurnStartedAtMs
                    else -> System.currentTimeMillis()
                }
                val mergedCw = when {
                    snap.contextWindow == null -> cur.remoteContextWindow
                    snap.contextWindow.tokenGroups.isEmpty() && cur.remoteContextWindow?.tokenGroups?.isNotEmpty() == true ->
                        snap.contextWindow.copy(
                            tokenGroups = cur.remoteContextWindow.tokenGroups,
                            breakdownTotalTokens = cur.remoteContextWindow.breakdownTotalTokens
                        )
                    else -> snap.contextWindow
                }
                cur.copy(
                    remoteContextWindow = mergedCw,
                    remoteTurnUsage = snap.turnUsage ?: cur.remoteTurnUsage,
                    remoteSessionUsage = snap.sessionUsage ?: cur.remoteSessionUsage,
                    remoteSessionConfig = updatedConfig,
                    remoteActiveTurnStartedAtMs = nextRemoteStartedAt
                )
            }
        }
    }

    private fun mapRemoteStepsToTimeline(
        steps: List<RemoteMessageStep>,
        existing: List<ChatTimelineItem>
    ): List<ChatTimelineItem> {
        val expandedThinking = existing
            .filterIsInstance<ChatTimelineItem.ThinkingBlock>()
            .filter { it.expanded }
            .map { it.id }
            .toSet()
        val expandedTools = existing
            .filterIsInstance<ChatTimelineItem.ToolCard>()
            .filter { it.expanded }
            .map { it.id }
            .toSet()

        val out = mutableListOf<ChatTimelineItem>()
        fun upsertTurnTodoCard(stepIndex: Int, title: String, steps: List<io.github.comicfly.agyd.data.protocol.TodoStepItem>) {
            if (steps.isEmpty()) return
            val lastUserIdx = out.indexOfLast { it is ChatTimelineItem.UserParagraph }
            val existingIdx = out.indices.lastOrNull { idx ->
                idx > lastUserIdx && out[idx] is ChatTimelineItem.TodoChecklistCard
            } ?: -1
            if (existingIdx >= 0) {
                val old = out[existingIdx] as ChatTimelineItem.TodoChecklistCard
                val updated = old.copy(
                    title = title.ifBlank { old.title },
                    steps = steps
                )
                if (old.steps != steps && existingIdx < out.lastIndex) {
                    out.removeAt(existingIdx)
                    out += updated
                } else {
                    out[existingIdx] = updated
                }
            } else {
                out += ChatTimelineItem.TodoChecklistCard(
                    id = "remote-todo-$stepIndex",
                    callId = "remote-todo-$stepIndex",
                    title = title.ifBlank { "任务清单" },
                    steps = steps
                )
            }
        }
        for (step in steps) {
            when (step.role) {
                RemoteStepRole.USER -> {
                    out += ChatTimelineItem.UserParagraph(
                        id = "remote-u-${step.index}",
                        text = step.text
                    )
                }
                RemoteStepRole.ASSISTANT -> {
                    if (step.thinking.isNotBlank()) {
                        val tid = "remote-t-${step.index}"
                        out += ChatTimelineItem.ThinkingBlock(
                            id = tid,
                            text = step.thinking,
                            isThinking = false,
                            durationMs = step.durationMs,
                            expanded = tid in expandedThinking
                        )
                    }
                    if (step.todoSteps.isNotEmpty()) {
                        upsertTurnTodoCard(step.index, "任务清单", step.todoSteps)
                    }
                    if (step.text.isNotBlank()) {
                        out += ChatTimelineItem.AssistantParagraph(
                            id = "remote-a-${step.index}",
                            text = step.text,
                            isStreaming = false
                        )
                    }
                }
                RemoteStepRole.SYSTEM -> {
                    val noticeText = step.text.ifBlank { step.toolDetail }.trim()
                    if (noticeText.isNotBlank()) {
                        out += ChatTimelineItem.SystemNotice(
                            id = "remote-sys-${step.index}",
                            text = noticeText,
                            isError = step.type.contains("ERROR", ignoreCase = true) ||
                                step.status.contains("ERROR", ignoreCase = true)
                        )
                    }
                }
                RemoteStepRole.TOOL -> {
                    if (step.todoSteps.isNotEmpty()) {
                        upsertTurnTodoCard(step.index, step.toolTitle.ifBlank { "任务清单" }, step.todoSteps)
                        continue
                    }
                    val cid = "remote-c-${step.index}"
                    val displayTitle = step.toolTitle.ifBlank { step.type.ifBlank { "Tool" } }
                    val diffLines = step.fileEditDiffLines.map { dl ->
                        val kind = when (dl.kind) {
                            "added" -> DiffLineKind.ADDED
                            "removed" -> DiffLineKind.REMOVED
                            "hunk" -> DiffLineKind.HUNK
                            else -> DiffLineKind.CONTEXT
                        }
                        FileDiffLine(kind = kind, text = dl.text)
                    }
                    val locs = step.fileEditPath?.let { listOf(it) } ?: emptyList()
                    out += ChatTimelineItem.ToolCard(
                        id = cid,
                        callId = "remote-${step.index}",
                        toolName = displayTitle,
                        stage = step.status.removePrefix("CORTEX_STEP_STATUS_").lowercase().ifBlank { "completed" },
                        title = displayTitle,
                        kind = if (!step.fileEditPath.isNullOrBlank()) {
                            if (step.fileEditIsCreate) "write" else "edit"
                        } else {
                            step.type.lowercase()
                        },
                        outputText = step.toolDetail,
                        locations = locs,
                        expanded = cid in expandedTools,
                        fileEditPath = step.fileEditPath,
                        fileEditIsCreate = step.fileEditIsCreate,
                        fileEditAddedLines = step.fileEditAddedLines,
                        fileEditRemovedLines = step.fileEditRemovedLines,
                        fileEditDiffLines = diffLines,
                        fileEditDiffIsCumulative = step.fileEditDiffIsCumulative,
                        backgroundLogPath = step.backgroundLogPath,
                        backgroundStepIndex = step.index,
                        durationMs = step.durationMs
                    )
                }
            }
        }
        return out
    }

    private fun resolveDefaultHeatmapDate(
        summary: TokenHeatmapSummary?,
        preferredDateIso: String?
    ): String? {
        if (summary == null) return null
        val todayIso = LocalDate.ofEpochDay(summary.endEpochDay).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val prevEpochDay = preferredDateIso?.let {
            runCatching { LocalDate.parse(it).toEpochDay() }.getOrNull()
        }
        val keepPrev = preferredDateIso != null &&
            prevEpochDay != null &&
            prevEpochDay in summary.startEpochDay..summary.endEpochDay &&
            (summary.daysByIso.containsKey(preferredDateIso) || summary.daysByIso.isEmpty())
        return when {
            keepPrev -> preferredDateIso
            summary.daysByIso.containsKey(todayIso) -> todayIso
            summary.daysByIso.isNotEmpty() -> summary.daysByIso.values.maxByOrNull { it.epochDay }?.dateIso
            else -> todayIso
        }
    }

    private fun loadTokenHeatmap(
        source: TokenHeatmapSource,
        range: TokenHeatmapRange,
        force: Boolean
    ) {
        tokenHeatmapJob?.cancel()
        val reqSeq = tokenHeatmapRequestSeq.incrementAndGet()
        tokenHeatmapJob = scope.launch(Dispatchers.Default) {
            _state.update { cur ->
                if (cur.tokenHeatmapSource != source || cur.tokenHeatmapRange != range) cur
                else cur.copy(
                    isLoadingTokenHeatmap = true,
                    tokenHeatmapError = null,
                    tokenHeatmapProgressText = if (source == TokenHeatmapSource.LOCAL) null else "正在准备远程数据…"
                )
            }

            val prefs = _state.value.preferences
            val today = LocalDate.now()
            val localBySessionRef = AtomicReference<Map<String, Map<String, DailyTokenBucket>>>(emptyMap())
            val localScannedRef = AtomicInteger(0)
            val remotePcBySessionRef = AtomicReference<Map<String, Map<String, DailyTokenBucket>>>(emptyMap())
            val remotePcScannedRef = AtomicInteger(0)
            val remoteBySessionRef = AtomicReference<Map<String, Map<String, DailyTokenBucket>>>(emptyMap())
            val remoteScannedRef = AtomicInteger(0)
            val lastUiEmitMs = AtomicLong(0L)

            fun emitSummary(
                finalizing: Boolean,
                progressText: String? = null,
                errorText: String? = null,
                forceEmit: Boolean = false
            ) {
                if (tokenHeatmapRequestSeq.get() != reqSeq) return
                val now = System.currentTimeMillis()
                if (!finalizing && !forceEmit && (now - lastUiEmitMs.get()) < 450L) {
                    if (progressText != null) {
                        _state.update { cur ->
                            if (tokenHeatmapRequestSeq.get() != reqSeq ||
                                cur.tokenHeatmapSource != source ||
                                cur.tokenHeatmapRange != range
                            ) cur else cur.copy(tokenHeatmapProgressText = progressText)
                        }
                    }
                    return
                }
                lastUiEmitMs.set(now)
                val combinedSessionMaps = buildList {
                    if (source == TokenHeatmapSource.LOCAL || source == TokenHeatmapSource.ALL) {
                        localBySessionRef.get().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                    if (source == TokenHeatmapSource.REMOTE_PC || source == TokenHeatmapSource.ALL) {
                        remotePcBySessionRef.get().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                    if (source == TokenHeatmapSource.REMOTE || source == TokenHeatmapSource.ALL) {
                        remoteBySessionRef.get().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
                val (merged, dedupedSessionCount) = TokenHeatmapAggregator.mergeSessionBucketMapsDeduplicated(combinedSessionMaps)
                val totalScanned = when (source) {
                    TokenHeatmapSource.LOCAL -> localScannedRef.get().coerceAtLeast(dedupedSessionCount)
                    TokenHeatmapSource.REMOTE_PC -> remotePcScannedRef.get().coerceAtLeast(dedupedSessionCount)
                    TokenHeatmapSource.REMOTE -> remoteScannedRef.get().coerceAtLeast(dedupedSessionCount)
                    TokenHeatmapSource.ALL -> dedupedSessionCount
                }
                val failedWithNoData = finalizing && errorText != null && merged.isEmpty()
                val summary = if (failedWithNoData) {
                    null
                } else {
                    TokenHeatmapAggregator.buildSummary(
                        mergedDays = merged,
                        rangeDays = range.days,
                        scannedSessions = totalScanned,
                        today = today
                    )
                }
                if (finalizing && summary != null && (errorText == null || summary.activeDays > 0)) {
                    tokenHeatmapSummaryCache[source to range] = summary
                }
                _state.update { cur ->
                    if (tokenHeatmapRequestSeq.get() != reqSeq ||
                        cur.tokenHeatmapSource != source ||
                        cur.tokenHeatmapRange != range
                    ) {
                        cur
                    } else {
                        cur.copy(
                            tokenHeatmapSummary = summary,
                            tokenHeatmapSelectedDate = resolveDefaultHeatmapDate(summary, cur.tokenHeatmapSelectedDate),
                            isLoadingTokenHeatmap = !finalizing,
                            tokenHeatmapProgressText = if (finalizing) null else progressText,
                            tokenHeatmapError = errorText
                        )
                    }
                }
            }

            val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
            val hasRemotePcConfig = prefs.remoteDaemonUrl.isNotBlank() && prefs.remoteDaemonToken.isNotBlank()
            try {
                coroutineScope {
                    val localDeferred = if (source == TokenHeatmapSource.LOCAL || source == TokenHeatmapSource.ALL) {
                        async(Dispatchers.IO) {
                            runtimeManager.loadLocalTokenHeatmap(
                                prefs = prefs,
                                rangeDays = range.days,
                                forceRescan = force
                            ).onSuccess { scan ->
                                localBySessionRef.set(scan.bySession)
                                localScannedRef.set(scan.scannedSessions)
                                if (source == TokenHeatmapSource.ALL) {
                                    emitSummary(
                                        finalizing = false,
                                        progressText = "本机已就绪，同步远程中…",
                                        forceEmit = true
                                    )
                                }
                            }.onFailure { err ->
                                errors += (err.message ?: "无法读取本机会话记录")
                            }
                        }
                    } else null

                    val remotePcDeferred = if (source == TokenHeatmapSource.REMOTE_PC || (source == TokenHeatmapSource.ALL && hasRemotePcConfig)) {
                        async(Dispatchers.IO) {
                            if (!hasRemotePcConfig) {
                                errors += "尚未配对远程 PC"
                            } else {
                                wsClient.fetchRemotePcTokenHeatmap(
                                    rawUrl = prefs.remoteDaemonUrl,
                                    bearerToken = prefs.remoteDaemonToken,
                                    rangeDays = range.days
                                ).onSuccess { (bySession, count) ->
                                    remotePcBySessionRef.set(bySession)
                                    remotePcScannedRef.set(count)
                                    if (source == TokenHeatmapSource.ALL) {
                                        emitSummary(
                                            finalizing = false,
                                            progressText = "远程 PC 已就绪，去重合并中…",
                                            forceEmit = true
                                        )
                                    }
                                }.onFailure { err ->
                                    errors += (err.message ?: "无法读取远程 PC 用量")
                                }
                            }
                        }
                    } else null

                    val remoteDeferred = if (source == TokenHeatmapSource.REMOTE || source == TokenHeatmapSource.ALL) {
                        async(Dispatchers.IO) {
                            loadRemoteTokenHeatmap(
                                rangeDays = range.days,
                                force = force,
                                onProgress = { partialBySession, scannedSoFar, doneCount, totalCount, isSeed ->
                                    if (tokenHeatmapRequestSeq.get() != reqSeq) return@loadRemoteTokenHeatmap
                                    remoteBySessionRef.set(partialBySession)
                                    remoteScannedRef.set(scannedSoFar)
                                    val label = if (totalCount > 0) {
                                        "同步官方远程 $doneCount/$totalCount"
                                    } else {
                                        "正在同步官方远程…"
                                    }
                                    emitSummary(
                                        finalizing = false,
                                        progressText = label,
                                        forceEmit = isSeed
                                    )
                                }
                            ).onSuccess { (bySession, count) ->
                                remoteBySessionRef.set(bySession)
                                remoteScannedRef.set(count)
                            }.onFailure { err ->
                                errors += (err.message ?: "无法读取官方远程主机用量")
                            }
                        }
                    } else null

                    localDeferred?.await()
                    remotePcDeferred?.await()
                    remoteDeferred?.await()
                }

                val hasAnyData = localBySessionRef.get().isNotEmpty() ||
                    remotePcBySessionRef.get().isNotEmpty() ||
                    remoteBySessionRef.get().isNotEmpty()
                val effectiveError = if (!hasAnyData && errors.isNotEmpty()) {
                    errors.distinct().joinToString("；")
                } else null
                emitSummary(finalizing = true, errorText = effectiveError, forceEmit = true)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (tokenHeatmapRequestSeq.get() == reqSeq) {
                    _state.update { cur ->
                        if (cur.tokenHeatmapSource != source || cur.tokenHeatmapRange != range) cur
                        else cur.copy(
                            isLoadingTokenHeatmap = false,
                            tokenHeatmapProgressText = null,
                            tokenHeatmapError = t.message ?: "统计 Token 用量失败"
                        )
                    }
                }
            }
        }
    }

    private suspend fun loadRemoteTokenHeatmap(
        rangeDays: Int,
        force: Boolean,
        onProgress: (Map<String, Map<String, DailyTokenBucket>>, Int, Int, Int, Boolean) -> Unit
    ): Result<Pair<Map<String, Map<String, DailyTokenBucket>>, Int>> {
        hydrateRemoteHeatmapDiskCacheIfNeeded()
        val discoveryRes = ensureRemoteDiscoverySingleFlight(force = force)
        val (targetUuid, sessions) = discoveryRes.getOrElse { return Result.failure(it) }

        if (sessions.isEmpty()) {
            return Result.success(emptyMap<String, Map<String, DailyTokenBucket>>() to 0)
        }

        val cutoffMs = System.currentTimeMillis() - ((rangeDays.coerceAtLeast(7) + 2L) * 86_400_000L)
        val maxSessions = when {
            rangeDays <= 90 -> 28
            rangeDays <= 180 -> 36
            else -> 48
        }
        val candidates = sessions
            .asSequence()
            .filter { it.stepCount > 0 }
            .filter { s ->
                val modMs = TokenHeatmapAggregator.parseTimestampStringMs(s.lastModifiedTime)
                modMs == null || modMs >= cutoffMs
            }
            .sortedByDescending { s ->
                TokenHeatmapAggregator.parseTimestampStringMs(s.lastModifiedTime) ?: 0L
            }
            .take(maxSessions)
            .toList()

        if (candidates.isEmpty()) {
            return Result.success(emptyMap<String, Map<String, DailyTokenBucket>>() to 0)
        }

        val totalCount = candidates.size
        val bucketBySession = ConcurrentHashMap<String, Map<String, DailyTokenBucket>>()
        val completedCount = AtomicInteger(0)
        val succeededCount = AtomicInteger(0)
        val firstErrorRef = AtomicReference<String?>(null)
        val pendingFetch = mutableListOf<RemoteSession>()

        // 1. Seed immediately from memory + disk read-through cache so known sessions render in < 20ms.
        for (sess in candidates) {
            val key = RemoteSessionKey(targetUuid, sess.cascadeId)
            val cached = if (!force) remoteSessionHeatmapCache[key] else null
            if (cached != null && cached.lastModifiedTime == sess.lastModifiedTime) {
                if (cached.buckets.isNotEmpty()) {
                    bucketBySession[sess.cascadeId] = cached.buckets
                }
                completedCount.incrementAndGet()
                succeededCount.incrementAndGet()
            } else {
                pendingFetch += sess
            }
        }

        if (completedCount.get() > 0 || pendingFetch.isNotEmpty()) {
            onProgress(bucketBySession.toMap(), succeededCount.get(), completedCount.get(), totalCount, true)
        }

        // 2. Fetch remaining uncached/modified sessions concurrently (6 workers, bounded 25s timeout)
        //    and throttle UI emissions cleanly off the main thread.
        var fetchedAnyNew = false
        if (pendingFetch.isNotEmpty()) {
            val semaphore = Semaphore(6)
            val lastProgressMergeMs = AtomicLong(0L)
            coroutineScope {
                pendingFetch.map { sess ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val res = AntigravityRemoteClient.getSessionUsage(
                                instanceUuid = targetUuid,
                                cascadeId = sess.cascadeId,
                                readTimeoutMs = 25_000,
                                includeTokenBaseFallback = false,
                                fallbackModifiedTime = sess.lastModifiedTime
                            )
                            res.onSuccess { snap ->
                                succeededCount.incrementAndGet()
                                if (remoteSessionHeatmapCache.size > 256) {
                                    remoteSessionHeatmapCache.clear()
                                }
                                remoteSessionHeatmapCache[RemoteSessionKey(targetUuid, sess.cascadeId)] =
                                    CachedRemoteSessionHeatmap(
                                        lastModifiedTime = sess.lastModifiedTime,
                                        buckets = snap.dailyBuckets
                                    )
                                fetchedAnyNew = true
                                if (snap.dailyBuckets.isNotEmpty()) {
                                    bucketBySession[sess.cascadeId] = snap.dailyBuckets
                                }
                            }.onFailure { err ->
                                firstErrorRef.compareAndSet(null, err.message ?: "读取远程会话用量失败")
                            }
                            val doneNow = completedCount.incrementAndGet()
                            val now = System.currentTimeMillis()
                            val prev = lastProgressMergeMs.get()
                            if ((now - prev) >= 450L && lastProgressMergeMs.compareAndSet(prev, now)) {
                                onProgress(bucketBySession.toMap(), succeededCount.get(), doneNow, totalCount, false)
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        if (fetchedAnyNew) {
            persistRemoteHeatmapCacheAsync()
        }

        if (succeededCount.get() == 0 && firstErrorRef.get() != null) {
            return Result.failure(IllegalStateException(firstErrorRef.get()!!))
        }

        return Result.success(bucketBySession.toMap() to succeededCount.get())
    }
}


private fun parseRemotePairingUri(raw: String): Triple<String, String, String>? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("agyd://pair", ignoreCase = true)) return null
    val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
    val url = uri.getQueryParameter("url")?.trim().orEmpty()
    val token = uri.getQueryParameter("token")?.trim().orEmpty()
    val cwd = uri.getQueryParameter("cwd")?.trim().orEmpty()
    if (url.isEmpty() || token.isEmpty()) return null
    return Triple(url, token, cwd)
}
