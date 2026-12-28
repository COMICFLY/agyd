package io.github.comicfly.agyd.state

import android.net.Uri
import io.github.comicfly.agyd.data.prefs.AppPreferencesRepository
import io.github.comicfly.agyd.data.prefs.DEFAULT_WORK_DIR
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
    val tokenHeatmapError: String? = null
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
            val isBrandNewSession = explicitSid !in state.sessionTimelines &&
                state.sessions.none { it.sessionId == explicitSid }
            val hasPendingDraft = state.awaitingNewSessionId || state.timeline.isNotEmpty()
            if (allowBindNewSession &&
                state.currentSessionId == null &&
                hasPendingDraft &&
                isBrandNewSession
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
                        workDir = state.preferences.workDir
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

        is DaemonEvent.ErrorNotice -> {
            val resolved = resolveLocalTarget(state, null)
            val targetSid = resolved.sessionId
            val notice = ChatTimelineItem.SystemNotice(
                id = "err-${UUID.randomUUID()}",
                text = "[${event.code}] ${event.message}",
                isError = true
            )
            if (resolved.isCurrentView) {
                val updated = state.timeline + notice
                state.copy(
                    timeline = updated,
                    sessionTimelines = if (!targetSid.isNullOrBlank()) state.sessionTimelines + (targetSid to updated) else state.sessionTimelines,
                    bannerMessage = event.message
                )
            } else if (!targetSid.isNullOrBlank()) {
                val updated = state.sessionTimelines[targetSid].orEmpty() + notice
                state.copy(
                    sessionTimelines = state.sessionTimelines + (targetSid to updated),
                    bannerMessage = event.message
                )
            } else {
                state.copy(bannerMessage = event.message)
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
                            workDir = next.preferences.workDir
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
                        workDir = state.preferences.workDir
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
        workDir: String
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
        val updated = SessionSummary(
            sessionId = sessionId,
            title = title,
            workDir = workDir,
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
                val effectivePrefs = prefs.copy(riskPolicyMode = activePolicyMode)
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
                var targetWorkDir = _state.value.preferences.workDir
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
                        ?: cur.preferences.workDir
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
                } else {
                    wsClient.requestSessionUsage(intent.sessionId)
                }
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
                val items = runCatching {
                    runtimeManager.listWorkspaceArtifacts(cur.preferences.workDir, touchedPaths)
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
                // while a turn is active and auto-dispatch them as soon as the turn finishes.
                if (cur.activeTurn.isActive) {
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
                } else if (cur.activeTurn.isActive) {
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
                } else if (cur.activeTurn.isActive && intent.queueIfBusy) {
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
                val normalized = normalizeWorkDirPath(intent.path)
                val check = runtimeManager.ensureWorkDirExists(normalized, _state.value.preferences.tmpDir)
                check.onSuccess { validPath ->
                    preferencesRepository.setWorkDir(validPath)
                    dispatch(AgydIntent.RefreshMentionFiles)
                }.onFailure { err ->
                    _state.update { it.copy(bannerMessage = err.message ?: "工作目录无效") }
                }
            }
            is AgydIntent.AddWorkDir -> scope.launch {
                val normalized = normalizeWorkDirPath(intent.path)
                val check = runtimeManager.ensureWorkDirExists(normalized, _state.value.preferences.tmpDir)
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
                val target = intent.path.trim().let { if (it.length > 1) it.trimEnd('/') else it }.ifBlank { "/" }
                _state.update { it.copy(browsingDirPath = target, isLoadingBrowserDirs = true) }
                val children = runCatching { runtimeManager.listChildDirectories(target) }.getOrDefault(emptyList())
                _state.update {
                    it.copy(
                        browsingDirPath = target,
                        browsingChildDirs = children,
                        isLoadingBrowserDirs = false
                    )
                }
            }
            is AgydIntent.CreateSubdirectoryAndBrowse -> scope.launch {
                val res = runtimeManager.createSubdirectory(
                    parentPath = intent.parentPath,
                    folderName = intent.folderName,
                    tmpDir = _state.value.preferences.tmpDir
                )
                res.onSuccess { newDir ->
                    dispatch(AgydIntent.BrowseDirectory(newDir))
                }.onFailure { err ->
                    _state.update { it.copy(bannerMessage = err.message ?: "新建文件夹失败") }
                }
            }
            is AgydIntent.ToggleWorkDirGroupCollapsed -> scope.launch {
                preferencesRepository.toggleWorkDirGroupCollapsed(intent.groupKey)
            }
            is AgydIntent.NewSessionInWorkDir -> scope.launch {
                val targetDir = normalizeWorkDirPath(intent.workDir.ifBlank { DEFAULT_WORK_DIR })
                val check = runtimeManager.ensureWorkDirExists(targetDir, _state.value.preferences.tmpDir)
                check.onSuccess { validPath ->
                    preferencesRepository.setWorkDir(validPath)
                    dispatch(AgydIntent.NewSession)
                    dispatch(AgydIntent.RefreshMentionFiles)
                }.onFailure { err ->
                    _state.update { it.copy(bannerMessage = err.message ?: "切换工作目录失败") }
                }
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
                val workDir = _state.value.preferences.workDir
                _state.update { it.copy(isLoadingMentions = true) }
                val entries = runCatching { runtimeManager.listMentionableWorkspaceFiles(workDir) }
                    .getOrDefault(emptyList())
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
                val probe = wsClient.probeRunningDaemonStatus(timeoutMs = 1_500L)
                if (probe.isSuccess) {
                    _state.update { it.copy(connectionState = DaemonConnectionState.CONNECTING) }
                    wsClient.connect()
                    return@launch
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
            val cleanedPath = AntigravityRemoteClient.decodeFileUriToPath(path).trim()
            val resolvedPath = if (cleanedPath.startsWith("/") || (cleanedPath.length >= 2 && cleanedPath[1] == ':')) {
                cleanedPath
            } else {
                // Prefer matching an absolute path already seen in the current session's tool cards,
                // then active session's workDir, then global preferences.workDir.
                val fromToolCard = curState.timeline
                    .filterIsInstance<ChatTimelineItem.ToolCard>()
                    .asReversed()
                    .firstNotNullOfOrNull { card ->
                        val cands = buildList {
                            card.fileEditPath?.let { add(it) }
                            addAll(card.locations)
                        }
                        cands.map { AntigravityRemoteClient.decodeFileUriToPath(it) }
                            .firstOrNull { cand ->
                                cand.startsWith("/") &&
                                    (cand.endsWith("/$cleanedPath") || cand.substringAfterLast('/') == cleanedPath)
                            }
                    }
                if (fromToolCard != null) {
                    fromToolCard
                } else {
                    val sessionWd = curState.currentSessionId?.let { sid ->
                        curState.sessions.firstOrNull { it.sessionId == sid }?.workDir?.takeIf { it.isNotBlank() }
                    }
                    val wd = (sessionWd ?: curState.preferences.workDir).trimEnd('/')
                    if (wd.isNotBlank()) "$wd/$cleanedPath" else cleanedPath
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
            workDir = cur.preferences.workDir,
            model = desiredModel,
            thoughtLevel = desiredThought
        )
        if (!sent) {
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
            val localDaysRef = AtomicReference<Map<String, DailyTokenBucket>>(emptyMap())
            val localScannedRef = AtomicInteger(0)
            val remoteDaysRef = AtomicReference<Map<String, DailyTokenBucket>>(emptyMap())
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
                    // Only refresh lightweight progress text without rebuilding summary & canvas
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
                val combinedMaps = buildList {
                    if (source == TokenHeatmapSource.LOCAL || source == TokenHeatmapSource.ALL) {
                        localDaysRef.get().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                    if (source == TokenHeatmapSource.REMOTE || source == TokenHeatmapSource.ALL) {
                        remoteDaysRef.get().takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                }
                val totalScanned =
                    (if (source == TokenHeatmapSource.LOCAL || source == TokenHeatmapSource.ALL) localScannedRef.get() else 0) +
                        (if (source == TokenHeatmapSource.REMOTE || source == TokenHeatmapSource.ALL) remoteScannedRef.get() else 0)
                val merged = TokenHeatmapAggregator.mergeDailyBucketMaps(combinedMaps)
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
            try {
                coroutineScope {
                    val localDeferred = if (source == TokenHeatmapSource.LOCAL || source == TokenHeatmapSource.ALL) {
                        async(Dispatchers.IO) {
                            runtimeManager.loadLocalTokenHeatmap(
                                prefs = prefs,
                                rangeDays = range.days,
                                forceRescan = force
                            ).onSuccess { scan ->
                                localDaysRef.set(scan.daysByIso)
                                localScannedRef.set(scan.scannedSessions)
                                if (source == TokenHeatmapSource.ALL) {
                                    emitSummary(
                                        finalizing = false,
                                        progressText = "本地已就绪，同步远程中…",
                                        forceEmit = true
                                    )
                                }
                            }.onFailure { err ->
                                errors += (err.message ?: "无法读取本地会话记录")
                            }
                        }
                    } else null

                    val remoteDeferred = if (source == TokenHeatmapSource.REMOTE || source == TokenHeatmapSource.ALL) {
                        async(Dispatchers.IO) {
                            loadRemoteTokenHeatmap(
                                rangeDays = range.days,
                                force = force,
                                onProgress = { partialDays, scannedSoFar, doneCount, totalCount, isSeed ->
                                    if (tokenHeatmapRequestSeq.get() != reqSeq) return@loadRemoteTokenHeatmap
                                    remoteDaysRef.set(partialDays)
                                    remoteScannedRef.set(scannedSoFar)
                                    val label = if (totalCount > 0) {
                                        "同步远程 $doneCount/$totalCount"
                                    } else {
                                        "正在同步远程…"
                                    }
                                    emitSummary(
                                        finalizing = false,
                                        progressText = label,
                                        forceEmit = isSeed
                                    )
                                }
                            ).onSuccess { (daysMap, count) ->
                                remoteDaysRef.set(daysMap)
                                remoteScannedRef.set(count)
                            }.onFailure { err ->
                                errors += (err.message ?: "无法读取远程主机用量")
                            }
                        }
                    } else null

                    localDeferred?.await()
                    remoteDeferred?.await()
                }

                val hasAnyData = localDaysRef.get().isNotEmpty() || remoteDaysRef.get().isNotEmpty()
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
        onProgress: (Map<String, DailyTokenBucket>, Int, Int, Int, Boolean) -> Unit
    ): Result<Pair<Map<String, DailyTokenBucket>, Int>> {
        hydrateRemoteHeatmapDiskCacheIfNeeded()
        val discoveryRes = ensureRemoteDiscoverySingleFlight(force = force)
        val (targetUuid, sessions) = discoveryRes.getOrElse { return Result.failure(it) }

        if (sessions.isEmpty()) {
            return Result.success(emptyMap<String, DailyTokenBucket>() to 0)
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
            return Result.success(emptyMap<String, DailyTokenBucket>() to 0)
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
            val seedMerged = TokenHeatmapAggregator.mergeDailyBucketMaps(bucketBySession.values)
            onProgress(seedMerged, succeededCount.get(), completedCount.get(), totalCount, true)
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
                                val liveMerged = TokenHeatmapAggregator.mergeDailyBucketMaps(bucketBySession.values)
                                onProgress(liveMerged, succeededCount.get(), doneNow, totalCount, false)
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

        return Result.success(
            TokenHeatmapAggregator.mergeDailyBucketMaps(bucketBySession.values) to succeededCount.get()
        )
    }
}
