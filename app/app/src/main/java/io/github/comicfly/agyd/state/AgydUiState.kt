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


enum class AppDestination {
    ONBOARDING,
    CHAT,
    SETTINGS,
    UPDATES,
    ABOUT,
    EXTENSIONS,
    TOKEN_HEATMAP,
    REMOTE_WEB
}

enum class ControlMode {
    LOCAL,
    REMOTE
}

enum class DaemonConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

enum class ModelActivityPhase {
    IDLE,
    WAITING,
    THINKING,
    TOOL_CALLING,
    COMPACTING,
    RESPONDING
}

/**
 * Paragraph-split chat items rendered inside LazyColumn (ephemeral view over daemon stream
 * and native `agy` `session/list` / `transcript_full.jsonl` — zero local DB duplication).
 */
enum class DiffLineKind {
    CONTEXT,
    ADDED,
    REMOVED,
    HUNK
}

data class FileDiffLine(
    val kind: DiffLineKind,
    val text: String
)

data class QueuedFollowUpPrompt(
    val id: String,
    val text: String,
    val attachments: List<StagedAttachment> = emptyList(),
    val mode: ControlMode,
    val sessionId: String? = null
)

enum class UserMessageDeliveryState {
    SENT,
    SENDING,
    FAILED
}

data class PendingRemoteUserMessage(
    val id: String,
    val rawText: String,
    val displayText: String,
    val attachments: List<StagedAttachment> = emptyList(),
    val createdAtMs: Long,
    val serverUserCountBeforeSend: Int,
    val deliveryState: UserMessageDeliveryState = UserMessageDeliveryState.SENDING,
    val awaitingServerEcho: Boolean = false,
    val deliveryError: String? = null
)

sealed interface ChatTimelineItem {
    val id: String

    data class UserParagraph(
        override val id: String,
        val text: String,
        val deliveryState: UserMessageDeliveryState = UserMessageDeliveryState.SENT,
        val deliveryError: String? = null,
        val rawText: String = text,
        val rawAttachments: List<StagedAttachment> = emptyList()
    ) : ChatTimelineItem

    data class ThinkingBlock(
        override val id: String,
        val text: String,
        val isThinking: Boolean = true,
        val startedAtMs: Long = System.currentTimeMillis(),
        val durationMs: Long? = null,
        val expanded: Boolean = false
    ) : ChatTimelineItem

    data class AssistantParagraph(
        override val id: String,
        val text: String,
        val isStreaming: Boolean = false
    ) : ChatTimelineItem

    data class ToolCard(
        override val id: String,
        val callId: String,
        val toolName: String,
        val stage: String,
        val title: String = toolName,
        val kind: String? = null,
        val inputText: String = "",
        val outputText: String = "",
        val locations: List<String> = emptyList(),
        val startedAtMs: Long = System.currentTimeMillis(),
        val finishedAtMs: Long? = null,
        val defaultCollapsed: Boolean = toolName == "ui_tree" || toolName == "root_shell",
        val expanded: Boolean = !defaultCollapsed,
        val imageBase64: String? = null,
        val origWidth: Int? = null,
        val origHeight: Int? = null,
        val scaledWidth: Int? = null,
        val scaledHeight: Int? = null,
        val overlays: List<InputOverlayEvent> = emptyList(),
        val fileEditPath: String? = null,
        val fileEditIsCreate: Boolean = false,
        val fileEditAddedLines: Int = 0,
        val fileEditRemovedLines: Int = 0,
        val fileEditDiffLines: List<FileDiffLine> = emptyList(),
        val fileEditDiffIsCumulative: Boolean = false,
        val backgroundLogPath: String? = null,
        val backgroundStepIndex: Int? = null,
        val durationMs: Long? = null
    ) : ChatTimelineItem

    data class CompactionNotice(
        override val id: String,
        val phase: String,
        val summary: String? = null,
        val beforeTokens: Long? = null,
        val afterTokens: Long? = null
    ) : ChatTimelineItem

    data class TodoChecklistCard(
        override val id: String,
        val callId: String,
        val title: String,
        val steps: List<TodoStepItem>
    ) : ChatTimelineItem

    data class SystemNotice(
        override val id: String,
        val text: String,
        val isError: Boolean = false
    ) : ChatTimelineItem
}

val DEFAULT_OFFICIAL_SLASH_COMMANDS: List<SlashCommandInfo> = listOf(
    SlashCommandInfo("plan", "先拆解方案与步骤，再开始执行任务", "builtin"),
    SlashCommandInfo("compact", "立即压缩当前会话上下文，释放窗口空间", "builtin"),
    SlashCommandInfo("goal", "持续推进直到指定目标完整达成", "builtin"),
    SlashCommandInfo("grill-me", "通过交互提问对齐需求与设计决策", "builtin"),
    SlashCommandInfo("boost", "启用多视角深度规划与严格验证模式", "builtin"),
    SlashCommandInfo("teamwork", "调用自主子代理团队协同处理大型任务", "builtin"),
    SlashCommandInfo("learn", "沉淀本次纠偏或经验为可复用的技能与规则", "builtin"),
    SlashCommandInfo("schedule", "创建定时或周期性后台自动化任务", "builtin"),
    SlashCommandInfo("browser", "调用内置浏览器代理执行网页操作", "builtin"),
    SlashCommandInfo("swarm", "启动多代理并行协作（预览版，额度消耗较高）", "builtin")
)

data class AgydUiState(
    val destination: AppDestination = AppDestination.ONBOARDING,
    val preferences: UserPreferences = UserPreferences(),
    val connectionState: DaemonConnectionState = DaemonConnectionState.DISCONNECTED,
    val daemonVersion: String? = null,
    val agyVersion: String? = null,
    val activeTurn: ActiveTurnStatus = ActiveTurnStatus(),
    val modelPhase: ModelActivityPhase = ModelActivityPhase.IDLE,
    val activeToolTitle: String? = null,
    val contextWindow: ContextWindowUsage? = null,
    val turnUsage: TurnUsage? = null,
    val sessionUsage: SessionUsage? = null,
    val sessionContextWindows: Map<String, ContextWindowUsage> = emptyMap(),
    val sessionTurnUsages: Map<String, TurnUsage> = emptyMap(),
    val sessionUsages: Map<String, SessionUsage> = emptyMap(),
    val sessionConfig: SessionConfigState = SessionConfigState(),
    val accountQuota: AccountQuotaState? = null,
    val accountQuotaLoading: Boolean = false,
    val accountQuotaError: String? = null,
    val sessions: List<SessionSummary> = emptyList(),
    val isLoadingLocalSessions: Boolean = true,
    val loadingLocalSessionId: String? = null,
    val awaitingNewSessionId: Boolean = false,
    val currentSessionId: String? = null,
    val sessionTimelines: Map<String, List<ChatTimelineItem>> = emptyMap(),
    val timeline: List<ChatTimelineItem> = emptyList(),
    val pendingApprovals: List<ApprovalPayload> = emptyList(),
    val pendingAttachments: List<StagedAttachment> = emptyList(),
    val isStagingAttachment: Boolean = false,
    val queuedPrompts: List<QueuedFollowUpPrompt> = emptyList(),
    val inputDraft: String = "",
    val drawerOpen: Boolean = false,
    val fullScreenScreenshot: ChatTimelineItem.ToolCard? = null,
    val workspaceArtifacts: List<WorkspaceArtifactItem> = emptyList(),
    val isLoadingArtifacts: Boolean = false,
    val previewArtifactPath: String? = null,
    val previewArtifactTitle: String? = null,
    val previewArtifactContent: String? = null,
    val previewArtifactImageBytes: ByteArray? = null,
    val previewArtifactDiffLines: List<FileDiffLine> = emptyList(),
    val previewArtifactAddedLines: Int = 0,
    val previewArtifactRemovedLines: Int = 0,
    val previewBackgroundStepIndex: Int? = null,
    val previewIsLiveActive: Boolean = false,
    val previewIsLiveRefreshing: Boolean = false,
    val previewLastUpdatedAtMs: Long? = null,
    val inspectingSubagentId: String? = null,
    val backgroundModelProbeSessionId: String? = null,
    val inspectingSubagentTitle: String? = null,
    val inspectingSubagentPrompt: String? = null,
    val inspectingSubagentRawOutput: String? = null,
    val isLoadingSubagentOutput: Boolean = false,
    val showScreenPrivacyDialog: Boolean = false,
    // Official agy extensions, slash commands & @ mentions
    val extensionsTab: io.github.comicfly.agyd.ui.screens.ExtensionsHubTab =
        io.github.comicfly.agyd.ui.screens.ExtensionsHubTab.MCP,
    val availableCommands: List<SlashCommandInfo> = DEFAULT_OFFICIAL_SLASH_COMMANDS,
    val installedPlugins: List<InstalledPluginInfo> = emptyList(),
    val mcpServers: List<ConfiguredMcpServerInfo> = emptyList(),
    val localSkills: List<LocalSkillInfo> = emptyList(),
    val isLoadingExtensions: Boolean = false,
    val extensionActionMessage: String? = null,
    val isTestingMcpConnection: Boolean = false,
    val mcpTestResult: McpProbeResult? = null,
    val mentionEntries: List<WorkspaceMentionEntry> = emptyList(),
    val isLoadingMentions: Boolean = false,
    // Interactive workspace directory browser state
    val browsingDirPath: String = "/storage/emulated/0",
    val browsingChildDirs: List<DirectoryEntry> = emptyList(),
    val isLoadingBrowserDirs: Boolean = false,
    // Onboarding & runtime status
    val rootCheck: RootCheckResult? = null,
    val deployResult: DaemonDeployResult? = null,
    val agyProbe: AgyProbeResult? = null,
    val agyDownloadProgress: String? = null,
    val isDownloadingAgy: Boolean = false,
    val loginAuthUrl: String? = null,
    val loginStatusText: String? = null,
    val diagnosticsPreview: String? = null,
    val keepAliveStatus: String? = null,
    val bannerMessage: String? = null,
    // App & official agy update checker state
    val isCheckingUpdates: Boolean = false,
    val appUpdateInfo: AppUpdateInfo? = null,
    val agyUpdateInfo: AgyUpdateInfo? = null,
    val isDownloadingAppUpdate: Boolean = false,
    val appUpdateProgress: String? = null,
    val isUpdatingAgy: Boolean = false,
    val agyUpdateProgress: String? = null,
    val updateError: String? = null,
    // Unified Remote Control (official Google Antigravity Remote Control API)
    val controlMode: ControlMode = ControlMode.LOCAL,
    val remoteHasCredentials: Boolean = false,
    val remoteInstances: List<RemoteInstance> = emptyList(),
    val remoteSelectedInstanceUuid: String? = null,
    val remoteSessions: List<RemoteSession> = emptyList(),
    val remoteSelectedCascadeId: String? = null,
    val remoteTimeline: List<ChatTimelineItem> = emptyList(),
    val remoteIsLoading: Boolean = false,
    val remoteIsLoadingHosts: Boolean = false,
    val remoteIsLoadingSessions: Boolean = false,
    val remoteIsLoadingSteps: Boolean = false,
    val remoteIsSending: Boolean = false,
    val remoteError: String? = null,
    val showRemoteLoginDialog: Boolean = false,
    val remoteContextWindow: ContextWindowUsage? = null,
    val remoteTurnUsage: TurnUsage? = null,
    val remoteSessionUsage: SessionUsage? = null,
    val remoteSessionConfig: SessionConfigState = SessionConfigState(),
    val remoteSelectedModelOverride: String? = null,
    val remoteAccountQuota: AccountQuotaState? = null,
    val remoteAccountQuotaLoading: Boolean = false,
    val remoteAccountQuotaError: String? = null,
    val remotePendingAttachments: List<StagedAttachment> = emptyList(),
    val isStagingRemoteAttachment: Boolean = false,
    val remoteWorkspaceArtifacts: List<WorkspaceArtifactItem> = emptyList(),
    val remoteIsLoadingArtifacts: Boolean = false,
    val remoteApprovalMode: RiskPolicyMode = RiskPolicyMode.AUTO_INTERACTIVE,
    val remotePendingApprovals: List<ApprovalPayload> = emptyList(),
    val remoteBackgroundTasks: List<RemoteBackgroundTask> = emptyList(),
    val remoteWindowStartIndex: Int = 0,
    val remoteWindowEndIndex: Int = 0,
    val remoteIsLoadingOlderSteps: Boolean = false,
    val remoteOlderLoadError: String? = null,
    val remotePollingParked: Boolean = false,
    val remoteIsSyncing: Boolean = false,
    val remoteLastSyncedAtMs: Long? = null,
    val remoteConsecutiveSyncFailures: Int = 0,
    val activeTurnStartedAtMs: Long? = null,
    val remoteActiveTurnStartedAtMs: Long? = null,
    val localTurnDurationsMs: Map<String, Map<Int, Long>> = emptyMap(),
    // Token consumption heatmap state (reconciled from native local transcripts & remote RPCs)
    val tokenHeatmapSource: TokenHeatmapSource = TokenHeatmapSource.LOCAL,
    val tokenHeatmapRange: TokenHeatmapRange = TokenHeatmapRange.DAYS_180,
    val tokenHeatmapSummary: TokenHeatmapSummary? = null,
    val tokenHeatmapSelectedDate: String? = null,
    val isLoadingTokenHeatmap: Boolean = false,
    val tokenHeatmapProgressText: String? = null,
    val tokenHeatmapError: String? = null,
    // Remote PC agyd WS/ACP daemon connection test state
    val isTestingRemoteDaemon: Boolean = false,
    val remoteDaemonTestStatus: String? = null
)

sealed interface AgydIntent {
    data class Navigate(val destination: AppDestination) : AgydIntent
    data class OpenExtensions(val tab: io.github.comicfly.agyd.ui.screens.ExtensionsHubTab) : AgydIntent
    data object OpenTokenHeatmap : AgydIntent
    data class RefreshTokenHeatmap(val force: Boolean = false) : AgydIntent
    data class SetTokenHeatmapSource(val source: TokenHeatmapSource) : AgydIntent
    data class SetTokenHeatmapRange(val range: TokenHeatmapRange) : AgydIntent
    data class SelectTokenHeatmapDate(val dateIso: String) : AgydIntent
    data class SetControlMode(val mode: ControlMode) : AgydIntent
    data class SetDaemonEndpointMode(val mode: DaemonEndpointMode) : AgydIntent
    data class SaveRemoteDaemonConfig(val url: String, val token: String, val workDir: String) : AgydIntent
    data class TestRemoteDaemonConnection(val url: String, val token: String) : AgydIntent
    data class ApplyRemotePairingUri(val rawUri: String, val autoSwitchToRemotePc: Boolean = true) : AgydIntent
    data object RefreshRemoteInstances : AgydIntent
    data class SelectRemoteInstance(val uuid: String) : AgydIntent
    data class SelectRemoteSession(val cascadeId: String) : AgydIntent
    data object LoadOlderRemoteMessages : AgydIntent
    data class DeleteRemoteSession(val cascadeId: String) : AgydIntent
    data object RefreshRemoteUsage : AgydIntent
    data object ForceRefreshRemoteUsage : AgydIntent
    data class SelectRemoteModel(val modelValue: String) : AgydIntent
    data class SelectRemoteThoughtLevel(val levelValue: String) : AgydIntent
    data class SetRemoteApprovalMode(val mode: RiskPolicyMode) : AgydIntent
    data object RefreshRemoteWorkspaceArtifacts : AgydIntent
    data class OpenRemoteArtifactPreview(
        val path: String,
        val name: String,
        val sourceCardId: String? = null
    ) : AgydIntent
    data class SetShowRemoteLoginDialog(val show: Boolean) : AgydIntent
    data object OnRemoteCredentialsCaptured : AgydIntent
    data object SignOutRemote : AgydIntent
    data class SetDrawerOpen(val open: Boolean) : AgydIntent
    data class UpdateInputDraft(val text: String) : AgydIntent
    data class AttachFiles(val uris: List<Uri>) : AgydIntent
    data class RemoveAttachment(val id: String) : AgydIntent
    data object SendPrompt : AgydIntent
    data class SendCustomPrompt(val text: String) : AgydIntent
    data class SendPromptForMode(
        val mode: ControlMode,
        val text: String,
        val queueIfBusy: Boolean = true
    ) : AgydIntent
    data object RefreshRemoteNow : AgydIntent
    data class SendQueuedPromptNow(val id: String) : AgydIntent
    data class EditQueuedPrompt(val id: String) : AgydIntent
    data class RemoveQueuedPrompt(val id: String) : AgydIntent
    data object ClearQueuedPrompts : AgydIntent
    data class RecallUserMessage(
        val itemId: String,
        val text: String,
        val isLatestUserMessage: Boolean
    ) : AgydIntent
    data class EditAndResendUserMessage(
        val itemId: String,
        val originalText: String,
        val editedText: String,
        val isLatestUserMessage: Boolean
    ) : AgydIntent
    data class RetryFailedUserMessage(val itemId: String) : AgydIntent
    data class EditFailedUserMessage(val itemId: String) : AgydIntent
    data class DismissFailedUserMessage(val itemId: String) : AgydIntent
    data object EmergencyStop : AgydIntent
    data class StopTaskForMode(val mode: ControlMode) : AgydIntent
    data class ForceKillProcessGroup(val confirm: Boolean = true) : AgydIntent
    data class ResolveApproval(
        val approvalId: String,
        val approve: Boolean,
        val selectedOptionId: String? = null,
        val reason: String? = null
    ) : AgydIntent
    data class ToggleToolCard(val cardId: String) : AgydIntent
    data class ToggleThinkingBlock(val blockId: String) : AgydIntent
    data class OpenFullScreenImage(val card: ChatTimelineItem.ToolCard?) : AgydIntent
    data class SelectSession(val sessionId: String) : AgydIntent
    data object NewSession : AgydIntent
    data class RenameSession(val sessionId: String, val newTitle: String) : AgydIntent
    data class ToggleArchiveSession(val sessionId: String, val archived: Boolean) : AgydIntent
    data class DeleteSession(val sessionId: String) : AgydIntent
    data class SetSessionConfig(val configId: String, val value: String) : AgydIntent
    data object RefreshAccountUsage : AgydIntent
    data object ForceRefreshAccountUsage : AgydIntent
    data object RefreshSessionUsage : AgydIntent
    data object RefreshLocalModels : AgydIntent
    data object RefreshWorkspaceArtifacts : AgydIntent
    data class OpenArtifactPreview(
        val path: String,
        val name: String,
        val sourceCardId: String? = null
    ) : AgydIntent
    data object RefreshArtifactPreview : AgydIntent
    data class OpenBackgroundTaskOutput(
        val title: String,
        val logPath: String? = null,
        val fallbackOutput: String = "",
        val isRemote: Boolean = false,
        val stepIndex: Int? = null
    ) : AgydIntent
    data object CloseArtifactPreview : AgydIntent
    data class OpenSubagentOutput(
        val conversationId: String?,
        val callId: String? = null,
        val title: String,
        val prompt: String? = null,
        val rawOutput: String? = null
    ) : AgydIntent
    data object RefreshSubagentOutput : AgydIntent
    data object CloseSubagentOutput : AgydIntent
    // Onboarding / Runtime
    data object RunRootCheck : AgydIntent
    data object DeployDaemon : AgydIntent
    data object ProbeAgy : AgydIntent
    data object DownloadLatestOfficialAgy : AgydIntent
    data object StartOfficialLogin : AgydIntent
    data class SubmitManualAuthCode(val code: String) : AgydIntent
    data class SaveGeminiApiKeyMode(val enabled: Boolean) : AgydIntent
    data class SaveGeminiApiKey(val apiKey: String) : AgydIntent
    data object StartAndConnectDaemon : AgydIntent
    data object EnsureConnected : AgydIntent
    data object ApplyRootKeepAlive : AgydIntent
    data object OnAppBackgrounded : AgydIntent
    data object RequestEnableScreenControl : AgydIntent
    data object AcceptScreenControlPrivacy : AgydIntent
    data object DismissScreenPrivacyDialog : AgydIntent
    data object CompleteOnboarding : AgydIntent
    // Preferences
    data class SetGlassOverride(val override: GlassTierOverride) : AgydIntent
    data class SetPowerSaveDegrade(val enabled: Boolean) : AgydIntent
    data class SetTopBarProgressiveBlur(val enabled: Boolean) : AgydIntent
    data class SetGlassRefraction(val enabled: Boolean) : AgydIntent
    data class SetWorkDir(val path: String) : AgydIntent
    data class AddWorkDir(val path: String, val selectImmediately: Boolean = true) : AgydIntent
    data class AddWorkDirFromTreeUri(val uri: Uri, val selectImmediately: Boolean = true) : AgydIntent
    data class RemoveWorkDir(val path: String) : AgydIntent
    data class BrowseDirectory(val path: String) : AgydIntent
    data class CreateSubdirectoryAndBrowse(val parentPath: String, val folderName: String) : AgydIntent
    data class ToggleWorkDirGroupCollapsed(val groupKey: String) : AgydIntent
    data class NewSessionInWorkDir(val workDir: String) : AgydIntent
    data object RefreshExtensions : AgydIntent
    data class RunPluginAction(val action: String, val target: String) : AgydIntent
    data class RunMcpAction(
        val action: String,
        val name: String,
        val serverType: String = "stdio",
        val commandOrUrl: String = "",
        val args: List<String> = emptyList(),
        val headers: Map<String, String> = emptyMap()
    ) : AgydIntent
    data class TestMcpConnection(
        val serverType: String = "http",
        val commandOrUrl: String,
        val args: List<String> = emptyList(),
        val headers: Map<String, String> = emptyMap()
    ) : AgydIntent
    data object ClearMcpTestResult : AgydIntent
    data object SyncBuiltinAgydMcp : AgydIntent
    data object RefreshMentionFiles : AgydIntent
    data class SetDropTargetMode(val mode: DropTargetMode) : AgydIntent
    data class SetExtraPath(val path: String) : AgydIntent
    data class SetProxy(val http: String, val https: String, val all: String) : AgydIntent
    data class SetRiskPolicyMode(val mode: RiskPolicyMode) : AgydIntent
    data class SetReadOnlyAutoAllow(val enabled: Boolean) : AgydIntent
    data class SetCustomBlacklist(val packages: Set<String>) : AgydIntent
    data class SetWireLog(val enabled: Boolean) : AgydIntent
    data class SetBackgroundKeepAliveEnabled(val enabled: Boolean) : AgydIntent
    data class SetLiveNotificationEnabled(val enabled: Boolean) : AgydIntent
    data object ExportDiagnostics : AgydIntent
    data object CheckAllUpdates : AgydIntent
    data class SetUpdateChannel(val channel: UpdateChannel) : AgydIntent
    data class SetAgyUpdateChannel(val channel: UpdateChannel) : AgydIntent
    data class SetAutoCheckUpdatesOnLaunch(val enabled: Boolean) : AgydIntent
    data class DownloadAndInstallAppUpdate(val forceRedownload: Boolean = false) : AgydIntent
    data class UpdateOfficialAgy(val forceRedownload: Boolean = false) : AgydIntent
    data object ClearAppUpdateCache : AgydIntent
    data object ClearAgyUpdateCache : AgydIntent
    data class OpenExternalUrl(val url: String) : AgydIntent
    data object DismissBanner : AgydIntent
}

sealed interface AgydEffect {
    data class OpenCustomTab(val url: String) : AgydEffect
    data class ToggleKeepAliveService(val enabled: Boolean) : AgydEffect
    data class ShareDiagnostics(val jsonPayload: String) : AgydEffect
    data class InstallApkFile(val filePath: String) : AgydEffect
}

/**
 * Pure MVI reducer function — kept completely free of Android framework dependencies
 * so state transitions can be thoroughly unit-tested on the JVM.
 */
