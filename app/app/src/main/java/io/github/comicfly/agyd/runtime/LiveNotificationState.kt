package io.github.comicfly.agyd.runtime

import io.github.comicfly.agyd.data.protocol.ApprovalOption
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.remote.RemoteSession
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.ChatTimelineItem
import io.github.comicfly.agyd.state.ControlMode
import io.github.comicfly.agyd.state.DaemonConnectionState
import io.github.comicfly.agyd.state.ModelActivityPhase

/**
 * Pure Kotlin state projection for agyd's minimalist Live Monitor Panel (Android 16+ Promoted
 * Ongoing Live Updates + supplemental HyperOS Focus / Super Island protocol 3).
 *
 * Design priorities:
 * - Zero top-right decorative logo/badge; full horizontal width reserved for compact telemetry.
 * - Middle area strictly compressed to 1–2 single-line high-signal rows (no prose walls).
 * - Dedicated bottom status telemetry footer (step count, context window %, queued follow-ups,
 *   file edit summary, elapsed time) paired with actionable quick controls.
 */
enum class LiveProgressStage(
    val chipText: String,
    val accentColorInt: Int,
    val accentHex: String
) {
    WAITING("等待中", 0xFF60A5FA.toInt(), "#60A5FA"),
    THINKING("思考中", 0xFF8B5CF6.toInt(), "#8B5CF6"),
    TOOL_CALLING("执行中", 0xFF0EA5E9.toInt(), "#0EA5E9"),
    FILE_EDITING("编辑中", 0xFF38BDF8.toInt(), "#38BDF8"),
    COMPACTING("压缩中", 0xFFA855F7.toInt(), "#A855F7"),
    RESPONDING("生成中", 0xFF6366F1.toInt(), "#6366F1")
}

data class LiveApprovalChoice(
    val optionId: String,
    val label: String,
    val isReject: Boolean,
    val isPrimaryAllow: Boolean = false
)

data class LiveDetailLine(
    val tag: String?,
    val content: String,
    val addedLines: Int = 0,
    val removedLines: Int = 0,
    val muted: Boolean = false
)

data class LiveNotificationCapabilities(
    val sdkInt: Int = 0,
    val notificationsEnabled: Boolean = true,
    val postNotificationsGranted: Boolean = true,
    val android16Supported: Boolean = false,
    val canPostPromotedNotifications: Boolean = false,
    val samplePromotableVerified: Boolean = false,
    val hyperOsFocusPermitted: Boolean = false
) {
    fun statusSummary(): String = when {
        !notificationsEnabled || !postNotificationsGranted ->
            "通知权限未开启 · 点击前往系统设置"
        android16Supported && canPostPromotedNotifications && hyperOsFocusPermitted ->
            "Android 16 实时更新与焦点通知均已开启"
        android16Supported && canPostPromotedNotifications ->
            "Android 16 实时更新已开启"
        android16Supported && hyperOsFocusPermitted ->
            "焦点通知已授权 · 点击可开启 Android 16 实时更新"
        android16Supported ->
            "未开启实时更新权限 · 点击前往系统设置"
        hyperOsFocusPermitted ->
            "已支持通知与焦点通知"
        else ->
            "基础通知权限已开启（Android 16+ 支持状态栏实时更新）"
    }
}

sealed interface LiveNotificationModel {
    data object Idle : LiveNotificationModel

    data class Running(
        val mode: ControlMode,
        val turnKey: String,
        val stage: LiveProgressStage,
        val title: String,
        val collapsedText: String,
        val primaryContent: String,
        val secondaryContent: String? = null,
        val footerStatus: String = "",
        val islandRightText: String = "",
        val expandedText: String,
        val detailLines: List<LiveDetailLine> = emptyList(),
        val subText: String,
        val chipText: String,
        val startedAtMs: Long,
        val stepCount: Long? = null,
        val queuedPromptCount: Int = 0,
        val firstQueuedPromptId: String? = null,
        val isDemo: Boolean = false
    ) : LiveNotificationModel

    data class Approval(
        val mode: ControlMode,
        val approvalId: String,
        val toolName: String,
        val title: String,
        val collapsedText: String,
        val primaryContent: String,
        val secondaryContent: String? = null,
        val footerStatus: String = "",
        val islandRightText: String = "",
        val expandedText: String,
        val detailLines: List<LiveDetailLine> = emptyList(),
        val subText: String,
        val chipText: String,
        val isQuestion: Boolean,
        val riskLevel: String,
        val pendingCount: Int,
        val choices: List<LiveApprovalChoice> = emptyList(),
        val rejectOptionId: String? = null,
        val isDemo: Boolean = false
    ) : LiveNotificationModel

    data class Completed(
        val mode: ControlMode,
        val title: String,
        val collapsedText: String,
        val primaryContent: String,
        val secondaryContent: String? = null,
        val footerStatus: String = "",
        val islandRightText: String = "",
        val expandedText: String,
        val detailLines: List<LiveDetailLine> = emptyList(),
        val subText: String,
        val isError: Boolean,
        val completedAtMs: Long,
        val isDemo: Boolean = false
    ) : LiveNotificationModel
}

private data class EditedFilesAggregate(
    val files: List<String>,
    val totalAdded: Int,
    val totalRemoved: Int
) {
    val isNotEmpty: Boolean get() = files.isNotEmpty()

    fun compactSummary(): String {
        if (files.isEmpty()) return ""
        val head = files.last()
        return if (files.size == 1) head else "$head 等 ${files.size} 文件"
    }
}

private data class ToolPresentation(
    val stage: LiveProgressStage,
    val verb: String,
    val chipText: String,
    val subtitle: String,
    val detailTag: String?,
    val detailContent: String?,
    val addedLines: Int = 0,
    val removedLines: Int = 0,
    val extraTag: String? = null,
    val extraContent: String? = null
)

class LiveNotificationTracker {
    private var anchoredTurnKey: String? = null
    private var anchoredStartedAtMs: Long? = null
    private var lastRunning: LiveNotificationModel.Running? = null
    private var lastEditedAggregate: EditedFilesAggregate = EditedFilesAggregate(emptyList(), 0, 0)
    private var hadActiveWork: Boolean = false

    fun reset() {
        anchoredTurnKey = null
        anchoredStartedAtMs = null
        lastRunning = null
        lastEditedAggregate = EditedFilesAggregate(emptyList(), 0, 0)
        hadActiveWork = false
    }

    fun project(
        state: AgydUiState,
        isAppInForeground: Boolean,
        nowMs: Long
    ): LiveNotificationModel {
        if (!state.preferences.liveNotificationEnabled) {
            reset()
            return LiveNotificationModel.Idle
        }

        // Priority 1: Pending approvals / Agent questions
        val approvalMatch = selectPriorityApproval(state)
        if (approvalMatch != null) {
            hadActiveWork = true
            return buildApprovalModel(state, approvalMatch.first, approvalMatch.second, approvalMatch.third)
        }

        // Priority 2: Active running or waiting turns
        val runningModel = selectPriorityRunning(state, nowMs)
        if (runningModel != null) {
            hadActiveWork = true
            lastRunning = runningModel
            return runningModel
        }

        // Priority 3: Active -> Idle transition (proactive background completion alert)
        if (hadActiveWork) {
            val finished = lastRunning
            val edited = lastEditedAggregate
            reset()
            if (!isAppInForeground && finished != null) {
                val isError = detectFinishedError(state, finished.mode)
                val title = if (isError) "任务已中断" else "任务已完成"
                val replyPreview = if (!isError) {
                    val timeline = if (finished.mode == ControlMode.REMOTE) state.remoteTimeline else state.timeline
                    latestAssistantPreview(currentTurnItems(timeline), maxChars = 68)
                } else {
                    null
                }
                val primaryText = when {
                    isError -> "执行异常或连接中断，点击查看"
                    replyPreview != null -> replyPreview
                    edited.isNotEmpty -> "已修改 ${edited.compactSummary()}"
                    else -> "本轮已完成，点击查看完整回复"
                }
                val secondaryText = if (!isError && replyPreview != null && edited.isNotEmpty) {
                    "变更  ${edited.compactSummary()}" + formatInlineDiffSuffix(edited.totalAdded, edited.totalRemoved)
                } else {
                    null
                }
                val elapsedSec = ((nowMs - finished.startedAtMs).coerceAtLeast(0L) / 1000L)
                val cwPct = formatContextPercent(
                    if (finished.mode == ControlMode.REMOTE) state.remoteContextWindow else state.contextWindow
                )
                val footer = buildList {
                    if (elapsedSec > 0L) add("耗时 ${formatDurationShort(elapsedSec)}")
                    finished.stepCount?.takeIf { it > 0L }?.let { add("第 $it 步") }
                    cwPct?.let { add(it) }
                    add(finished.subText)
                }.joinToString(" · ")

                val lines = buildList {
                    add(LiveDetailLine(if (isError) "异常" else "结果", primaryText))
                    if (edited.isNotEmpty && !primaryText.contains(edited.files.last())) {
                        add(
                            LiveDetailLine(
                                tag = "变更",
                                content = edited.compactSummary(),
                                addedLines = edited.totalAdded,
                                removedLines = edited.totalRemoved
                            )
                        )
                    }
                    if (footer.isNotBlank()) {
                        add(LiveDetailLine(null, footer, muted = true))
                    }
                }
                return LiveNotificationModel.Completed(
                    mode = finished.mode,
                    title = title,
                    collapsedText = primaryText.take(64),
                    primaryContent = primaryText,
                    secondaryContent = secondaryText,
                    footerStatus = footer,
                    islandRightText = if (elapsedSec > 0L) "耗时 ${formatDurationShort(elapsedSec)}" else if (isError) "已中断" else "已完成",
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = finished.subText,
                    isError = isError,
                    completedAtMs = nowMs
                )
            }
        }

        return LiveNotificationModel.Idle
    }

    private fun selectPriorityApproval(
        state: AgydUiState
    ): Triple<ControlMode, ApprovalPayload, Int>? {
        val primaryMode = state.controlMode
        val secondaryMode = if (primaryMode == ControlMode.LOCAL) ControlMode.REMOTE else ControlMode.LOCAL

        fun approvalsFor(mode: ControlMode): List<ApprovalPayload> = when (mode) {
            ControlMode.LOCAL -> state.pendingApprovals
            ControlMode.REMOTE -> state.remotePendingApprovals
        }

        val primary = approvalsFor(primaryMode)
        if (primary.isNotEmpty()) return Triple(primaryMode, primary.first(), primary.size)
        val secondary = approvalsFor(secondaryMode)
        if (secondary.isNotEmpty()) return Triple(secondaryMode, secondary.first(), secondary.size)
        return null
    }

    private fun buildApprovalModel(
        state: AgydUiState,
        mode: ControlMode,
        approval: ApprovalPayload,
        pendingCount: Int
    ): LiveNotificationModel.Approval {
        val toolLabel = sanitizeToolLabel(approval.toolName)
        val subText = modeSubText(state, mode)
        val countSuffix = if (pendingCount > 1) " ($pendingCount)" else ""
        val title = if (approval.isQuestion) {
            "待回复 · Agent 提问$countSuffix"
        } else {
            "待批准 · $toolLabel$countSuffix"
        }

        val cleanSummary = cleanInlineText(approval.summary, maxChars = 76)
        val commandLine = approval.argv
            ?.filter { it.isNotBlank() }
            ?.joinToString(" ")
            ?.let { compressCommandSnippet(it, maxChars = 64) }
            ?.takeIf { it.isNotBlank() }
        val targetApp = approval.targetPackage?.trim()?.takeIf { it.isNotBlank() }

        val mappedChoices = mapApprovalChoices(approval.options, approval.isQuestion)
        val rejectOptionId = mappedChoices.firstOrNull { it.isReject }?.optionId

        val primaryText = when {
            cleanSummary.isNotBlank() -> cleanSummary
            commandLine != null -> commandLine
            approval.isQuestion -> "等待你的回复，可直接点选或输入"
            else -> "敏感操作等待确认"
        }

        val secondaryLine: LiveDetailLine? = when {
            commandLine != null && !primaryText.contains(commandLine) ->
                LiveDetailLine("命令", commandLine)
            targetApp != null && !primaryText.contains(targetApp) ->
                LiveDetailLine("应用", targetApp)
            else -> null
        }

        val riskBadge = when {
            approval.isQuestion -> "需人工回答"
            approval.riskLevel.equals("high", ignoreCase = true) -> "高危操作"
            approval.riskLevel.equals("medium", ignoreCase = true) -> "需确认"
            else -> "待确认"
        }
        val footer = buildList {
            add(riskBadge)
            if (pendingCount > 1) add("共 $pendingCount 项")
            add(subText)
        }.joinToString(" · ")

        val lines = buildList {
            add(LiveDetailLine(if (approval.isQuestion) "问题" else "操作", primaryText))
            if (secondaryLine != null) add(secondaryLine)
            add(LiveDetailLine(null, footer, muted = true))
        }

        return LiveNotificationModel.Approval(
            mode = mode,
            approvalId = approval.approvalId,
            toolName = toolLabel,
            title = title,
            collapsedText = primaryText.take(64),
            primaryContent = primaryText,
            secondaryContent = secondaryLine?.let { "${it.tag}  ${it.content}" },
            footerStatus = footer,
            islandRightText = if (pendingCount > 1) "${pendingCount} 项待处理" else riskBadge,
            expandedText = formatPlainLines(lines),
            detailLines = lines,
            subText = subText,
            chipText = if (approval.isQuestion) "待回复" else "待批准",
            isQuestion = approval.isQuestion,
            riskLevel = approval.riskLevel,
            pendingCount = pendingCount,
            choices = mappedChoices,
            rejectOptionId = rejectOptionId
        )
    }

    private fun selectPriorityRunning(
        state: AgydUiState,
        nowMs: Long
    ): LiveNotificationModel.Running? {
        return if (state.controlMode == ControlMode.REMOTE) {
            buildRemoteRunning(state, nowMs) ?: buildLocalRunning(state, nowMs)
        } else {
            buildLocalRunning(state, nowMs) ?: buildRemoteRunning(state, nowMs)
        }
    }

    private fun buildLocalRunning(
        state: AgydUiState,
        nowMs: Long
    ): LiveNotificationModel.Running? {
        if (!state.activeTurn.isActive) return null
        val sid = state.activeTurn.sessionId?.takeIf { it.isNotBlank() }
            ?: state.currentSessionId?.takeIf { it.isNotBlank() }
            ?: "default"
        val tid = state.activeTurn.turnId?.takeIf { it.isNotBlank() } ?: "turn"
        val turnKey = "local:$sid:$tid"
        val startedAt = anchorStartTime(
            turnKey = turnKey,
            explicitStartedAt = state.activeTurn.startedAtMs ?: state.activeTurnStartedAtMs,
            nowMs = nowMs
        )

        val turnTimeline = currentTurnItems(
            if (sid == state.currentSessionId || state.currentSessionId == null) {
                state.timeline
            } else {
                state.sessionTimelines[sid].orEmpty()
            }
        )
        val edited = extractEditedFilesAggregate(turnTimeline)
        lastEditedAggregate = edited

        val modelLabel = formatShortModelLabel(
            state.sessionConfig.currentModelName ?: state.sessionConfig.currentModelValue
        )
        val stepCount = state.activeTurn.stepCount?.takeIf { it > 0L }
            ?: inferTurnStepCount(turnTimeline)
        val contextWindow = if (sid == state.currentSessionId || state.currentSessionId == null) {
            state.contextWindow
        } else {
            state.sessionContextWindows[sid] ?: state.contextWindow
        }
        val queued = state.queuedPrompts.filter {
            it.mode == ControlMode.LOCAL && (it.sessionId == null || it.sessionId == sid)
        }

        val activeTool = latestActiveOrRecentTool(turnTimeline)
        val stage = when {
            state.modelPhase == ModelActivityPhase.WAITING -> LiveProgressStage.WAITING
            state.modelPhase == ModelActivityPhase.TOOL_CALLING && isToolCardSuspendedOrWaiting(activeTool) ->
                LiveProgressStage.WAITING
            state.modelPhase == ModelActivityPhase.THINKING -> LiveProgressStage.THINKING
            state.modelPhase == ModelActivityPhase.TOOL_CALLING -> LiveProgressStage.TOOL_CALLING
            state.modelPhase == ModelActivityPhase.COMPACTING -> LiveProgressStage.COMPACTING
            state.modelPhase == ModelActivityPhase.RESPONDING -> LiveProgressStage.RESPONDING
            else -> LiveProgressStage.WAITING
        }

        return composeRunningModel(
            mode = ControlMode.LOCAL,
            turnKey = turnKey,
            stage = stage,
            subText = "本地",
            contextLabel = modelLabel,
            modelLabel = modelLabel,
            contextWindow = contextWindow,
            turnTimeline = turnTimeline,
            edited = edited,
            fallbackToolName = state.activeToolTitle ?: state.activeTurn.activeTool,
            bgTaskLabel = if (isToolCardSuspendedOrWaiting(activeTool)) activeTool?.title else null,
            startedAtMs = startedAt,
            stepCount = stepCount,
            queuedPromptCount = queued.size,
            firstQueuedPromptId = queued.firstOrNull()?.id
        )
    }

    private fun buildRemoteRunning(
        state: AgydUiState,
        nowMs: Long
    ): LiveNotificationModel.Running? {
        val selectedSession = state.remoteSessions.firstOrNull {
            it.cascadeId == state.remoteSelectedCascadeId
        }
        val runningSession: RemoteSession? = when {
            selectedSession?.isRunning == true -> selectedSession
            selectedSession?.status?.contains("WAITING", ignoreCase = true) == true -> selectedSession
            state.remoteIsSending -> selectedSession
            else -> state.remoteSessions.firstOrNull {
                it.isRunning || it.status.contains("WAITING", ignoreCase = true)
            }
        }
        val bgTask = state.remoteBackgroundTasks.firstOrNull()
        val isWaitingStatus = runningSession?.status?.contains("WAITING", ignoreCase = true) == true
        val isRunning = state.remoteIsSending || runningSession?.isRunning == true || isWaitingStatus || bgTask != null
        if (!isRunning) return null

        val cascadeId = runningSession?.cascadeId
            ?: state.remoteSelectedCascadeId
            ?: "remote"
        val turnKey = "remote:$cascadeId"
        val startedAt = anchorStartTime(
            turnKey = turnKey,
            explicitStartedAt = state.remoteActiveTurnStartedAtMs,
            nowMs = nowMs
        )

        val isViewingRunningSession = runningSession == null ||
            runningSession.cascadeId == state.remoteSelectedCascadeId
        val turnTimeline = if (isViewingRunningSession) {
            currentTurnItems(state.remoteTimeline)
        } else {
            emptyList()
        }
        val edited = extractEditedFilesAggregate(turnTimeline)
        lastEditedAggregate = edited

        val stage = inferRemoteStage(
            turnTimeline = turnTimeline,
            hasBgTask = bgTask != null,
            isWaitingStatus = isWaitingStatus,
            isSending = state.remoteIsSending
        )

        val subText = modeSubText(state, ControlMode.REMOTE)
        val sessionTitle = runningSession?.title
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "未命名会话" }
            ?.take(20)
        val modelLabel = formatShortModelLabel(
            state.remoteSessionConfig.currentModelName
                ?: state.remoteSessionConfig.currentModelValue
        )
        val contextLabel = sessionTitle ?: modelLabel
        val stepCount = state.remoteTurnUsage?.stepCount?.takeIf { it > 0L }
            ?: inferTurnStepCount(turnTimeline)
        val queued = state.queuedPrompts.filter {
            it.mode == ControlMode.REMOTE && (it.sessionId == null || it.sessionId == cascadeId)
        }

        return composeRunningModel(
            mode = ControlMode.REMOTE,
            turnKey = turnKey,
            stage = stage,
            subText = subText,
            contextLabel = contextLabel,
            modelLabel = modelLabel,
            contextWindow = if (isViewingRunningSession) state.remoteContextWindow else null,
            turnTimeline = turnTimeline,
            edited = edited,
            fallbackToolName = bgTask?.label,
            bgTaskLabel = bgTask?.label,
            startedAtMs = startedAt,
            stepCount = stepCount,
            queuedPromptCount = queued.size,
            firstQueuedPromptId = queued.firstOrNull()?.id
        )
    }

    private fun composeRunningModel(
        mode: ControlMode,
        turnKey: String,
        stage: LiveProgressStage,
        subText: String,
        contextLabel: String,
        modelLabel: String,
        contextWindow: ContextWindowUsage?,
        turnTimeline: List<ChatTimelineItem>,
        edited: EditedFilesAggregate,
        fallbackToolName: String?,
        bgTaskLabel: String?,
        startedAtMs: Long,
        stepCount: Long?,
        queuedPromptCount: Int,
        firstQueuedPromptId: String?
    ): LiveNotificationModel.Running {
        val activeTool = latestActiveOrRecentTool(turnTimeline)
        val thinkingPreview = latestThinkingPreview(turnTimeline, maxChars = 64)
        val replyPreview = latestAssistantPreview(turnTimeline, maxChars = 64)
        val cwPct = formatContextPercent(contextWindow)

        fun buildFooter(finalStage: LiveProgressStage): String {
            return buildList {
                if (finalStage == LiveProgressStage.WAITING) {
                    add("挂起等待")
                } else if (stepCount != null && stepCount > 0L) {
                    add("第 $stepCount 步")
                }
                cwPct?.let { add(it) }
                if (queuedPromptCount > 0) add("待发 $queuedPromptCount 条")
                if (modelLabel != "agyd" && !contextLabel.equals(modelLabel, ignoreCase = true)) {
                    add(modelLabel)
                } else if (isEmpty()) {
                    add(modelLabel)
                }
            }.joinToString(" · ")
        }

        fun buildIslandRight(finalStage: LiveProgressStage, focusHint: String?): String {
            if (queuedPromptCount > 0) return "待发 $queuedPromptCount 条"
            if (finalStage == LiveProgressStage.WAITING && !focusHint.isNullOrBlank()) {
                return focusHint.take(10)
            }
            val pctNum = cwPct?.removePrefix("上下文 ")
            return when {
                stepCount != null && stepCount > 0L && pctNum != null -> "第${stepCount}步 · $pctNum"
                stepCount != null && stepCount > 0L -> "第 $stepCount 步"
                pctNum != null -> "上下文 $pctNum"
                !focusHint.isNullOrBlank() -> focusHint.take(10)
                else -> contextLabel.take(10)
            }
        }

        return when (stage) {
            LiveProgressStage.WAITING -> {
                val waitTarget = bgTaskLabel?.trim()?.takeIf { it.isNotBlank() }
                    ?: activeTool?.takeIf { isToolCardSuspendedOrWaiting(it) }?.let {
                        it.title.trim().takeIf { t -> t.isNotBlank() && !isGenericToolName(t) }
                            ?: sanitizeToolLabel(it.toolName)
                    }
                val title = if (waitTarget != null) {
                    "等待中 · ${waitTarget.take(20)}"
                } else {
                    "等待中 · $contextLabel"
                }
                val primaryText = waitTarget
                    ?: if (mode == ControlMode.REMOTE) "等待远程主机响应" else "等待后台任务完成"
                val secondaryLine = when {
                    edited.isNotEmpty -> LiveDetailLine(
                        tag = "变更",
                        content = edited.compactSummary(),
                        addedLines = edited.totalAdded,
                        removedLines = edited.totalRemoved
                    )
                    thinkingPreview != null -> LiveDetailLine("思考", thinkingPreview)
                    else -> null
                }
                val footer = buildFooter(LiveProgressStage.WAITING)
                val lines = buildList {
                    add(LiveDetailLine("挂起", primaryText))
                    if (secondaryLine != null) add(secondaryLine)
                    if (footer.isNotBlank()) add(LiveDetailLine(null, footer, muted = true))
                }
                LiveNotificationModel.Running(
                    mode = mode,
                    turnKey = turnKey,
                    stage = LiveProgressStage.WAITING,
                    title = title,
                    collapsedText = primaryText.take(60),
                    primaryContent = "挂起  $primaryText",
                    secondaryContent = secondaryLine?.let { formatSingleDetailPlain(it) },
                    footerStatus = footer,
                    islandRightText = buildIslandRight(LiveProgressStage.WAITING, waitTarget),
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = subText,
                    chipText = LiveProgressStage.WAITING.chipText,
                    startedAtMs = startedAtMs,
                    stepCount = stepCount,
                    queuedPromptCount = queuedPromptCount,
                    firstQueuedPromptId = firstQueuedPromptId
                )
            }

            LiveProgressStage.TOOL_CALLING, LiveProgressStage.FILE_EDITING -> {
                val pres = presentTool(activeTool, fallbackToolName ?: bgTaskLabel)
                val title = if (pres.subtitle.isNotBlank()) {
                    "${pres.verb} · ${pres.subtitle}"
                } else {
                    "${pres.verb} · $contextLabel"
                }
                val primaryLine = if (pres.detailContent != null) {
                    LiveDetailLine(
                        tag = pres.detailTag,
                        content = pres.detailContent,
                        addedLines = pres.addedLines,
                        removedLines = pres.removedLines
                    )
                } else if (pres.extraContent != null) {
                    LiveDetailLine(pres.extraTag, pres.extraContent)
                } else {
                    LiveDetailLine("状态", "正在执行操作")
                }
                val secondaryLine: LiveDetailLine? = when {
                    pres.stage == LiveProgressStage.FILE_EDITING && edited.files.size > 1 ->
                        LiveDetailLine(
                            tag = "累计",
                            content = "${edited.files.size} 个文件已修改",
                            addedLines = edited.totalAdded,
                            removedLines = edited.totalRemoved
                        )
                    pres.stage != LiveProgressStage.FILE_EDITING && edited.isNotEmpty ->
                        LiveDetailLine(
                            tag = "变更",
                            content = edited.compactSummary(),
                            addedLines = edited.totalAdded,
                            removedLines = edited.totalRemoved
                        )
                    pres.detailContent != null && pres.extraContent != null ->
                        LiveDetailLine(pres.extraTag, pres.extraContent)
                    thinkingPreview != null ->
                        LiveDetailLine("思考", thinkingPreview)
                    else -> null
                }
                val footer = buildFooter(pres.stage)
                val lines = buildList {
                    add(primaryLine)
                    if (secondaryLine != null) add(secondaryLine)
                    if (footer.isNotBlank()) add(LiveDetailLine(null, footer, muted = true))
                }
                val primaryPlain = formatSingleDetailPlain(primaryLine)
                LiveNotificationModel.Running(
                    mode = mode,
                    turnKey = turnKey,
                    stage = pres.stage,
                    title = title,
                    collapsedText = primaryPlain.take(64),
                    primaryContent = primaryPlain,
                    secondaryContent = secondaryLine?.let { formatSingleDetailPlain(it) },
                    footerStatus = footer,
                    islandRightText = buildIslandRight(pres.stage, pres.subtitle),
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = subText,
                    chipText = pres.chipText,
                    startedAtMs = startedAtMs,
                    stepCount = stepCount,
                    queuedPromptCount = queuedPromptCount,
                    firstQueuedPromptId = firstQueuedPromptId
                )
            }

            LiveProgressStage.THINKING -> {
                val title = "思考中 · $contextLabel"
                val thought = thinkingPreview ?: "正在分析上下文并规划步骤…"
                val secondaryLine: LiveDetailLine? = when {
                    edited.isNotEmpty -> LiveDetailLine(
                        tag = "变更",
                        content = edited.compactSummary(),
                        addedLines = edited.totalAdded,
                        removedLines = edited.totalRemoved
                    )
                    activeTool != null -> {
                        val prev = presentTool(activeTool, null)
                        val prevLabel = if (prev.subtitle.isNotBlank()) "${prev.verb} ${prev.subtitle}" else prev.verb
                        LiveDetailLine("上步", prevLabel.take(44), muted = true)
                    }
                    else -> null
                }
                val footer = buildFooter(LiveProgressStage.THINKING)
                val lines = buildList {
                    add(LiveDetailLine("思考", thought))
                    if (secondaryLine != null) add(secondaryLine)
                    if (footer.isNotBlank()) add(LiveDetailLine(null, footer, muted = true))
                }
                LiveNotificationModel.Running(
                    mode = mode,
                    turnKey = turnKey,
                    stage = LiveProgressStage.THINKING,
                    title = title,
                    collapsedText = thought.take(60),
                    primaryContent = "思考  $thought",
                    secondaryContent = secondaryLine?.let { formatSingleDetailPlain(it) },
                    footerStatus = footer,
                    islandRightText = buildIslandRight(LiveProgressStage.THINKING, null),
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = subText,
                    chipText = LiveProgressStage.THINKING.chipText,
                    startedAtMs = startedAtMs,
                    stepCount = stepCount,
                    queuedPromptCount = queuedPromptCount,
                    firstQueuedPromptId = firstQueuedPromptId
                )
            }

            LiveProgressStage.RESPONDING -> {
                val title = "生成回复 · $contextLabel"
                val reply = replyPreview ?: "正在输出回复内容…"
                val secondaryLine = if (edited.isNotEmpty) {
                    LiveDetailLine(
                        tag = "变更",
                        content = edited.compactSummary(),
                        addedLines = edited.totalAdded,
                        removedLines = edited.totalRemoved
                    )
                } else {
                    null
                }
                val footer = buildFooter(LiveProgressStage.RESPONDING)
                val lines = buildList {
                    add(LiveDetailLine("输出", reply))
                    if (secondaryLine != null) add(secondaryLine)
                    if (footer.isNotBlank()) add(LiveDetailLine(null, footer, muted = true))
                }
                LiveNotificationModel.Running(
                    mode = mode,
                    turnKey = turnKey,
                    stage = LiveProgressStage.RESPONDING,
                    title = title,
                    collapsedText = reply.take(60),
                    primaryContent = "输出  $reply",
                    secondaryContent = secondaryLine?.let { formatSingleDetailPlain(it) },
                    footerStatus = footer,
                    islandRightText = buildIslandRight(LiveProgressStage.RESPONDING, null),
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = subText,
                    chipText = LiveProgressStage.RESPONDING.chipText,
                    startedAtMs = startedAtMs,
                    stepCount = stepCount,
                    queuedPromptCount = queuedPromptCount,
                    firstQueuedPromptId = firstQueuedPromptId
                )
            }

            LiveProgressStage.COMPACTING -> {
                val title = "整理上下文 · $contextLabel"
                val text = "正在压缩历史对话以释放窗口空间"
                val footer = buildFooter(LiveProgressStage.COMPACTING)
                val lines = buildList {
                    add(LiveDetailLine("状态", text))
                    if (footer.isNotBlank()) add(LiveDetailLine(null, footer, muted = true))
                }
                LiveNotificationModel.Running(
                    mode = mode,
                    turnKey = turnKey,
                    stage = LiveProgressStage.COMPACTING,
                    title = title,
                    collapsedText = text,
                    primaryContent = text,
                    secondaryContent = null,
                    footerStatus = footer,
                    islandRightText = buildIslandRight(LiveProgressStage.COMPACTING, null),
                    expandedText = formatPlainLines(lines),
                    detailLines = lines,
                    subText = subText,
                    chipText = LiveProgressStage.COMPACTING.chipText,
                    startedAtMs = startedAtMs,
                    stepCount = stepCount,
                    queuedPromptCount = queuedPromptCount,
                    firstQueuedPromptId = firstQueuedPromptId
                )
            }
        }
    }

    private fun inferRemoteStage(
        turnTimeline: List<ChatTimelineItem>,
        hasBgTask: Boolean,
        isWaitingStatus: Boolean,
        isSending: Boolean
    ): LiveProgressStage {
        val tail = turnTimeline.lastOrNull()
        when (tail) {
            is ChatTimelineItem.ToolCard -> {
                if (isToolCardSuspendedOrWaiting(tail)) {
                    return LiveProgressStage.WAITING
                }
                if (isToolCardRunning(tail)) {
                    return if (!tail.fileEditPath.isNullOrBlank() ||
                        tail.kind.equals("edit", ignoreCase = true) ||
                        tail.kind.equals("write", ignoreCase = true)
                    ) {
                        LiveProgressStage.FILE_EDITING
                    } else {
                        LiveProgressStage.TOOL_CALLING
                    }
                }
            }
            is ChatTimelineItem.ThinkingBlock -> {
                if (!hasBgTask && !isWaitingStatus) {
                    return LiveProgressStage.THINKING
                }
            }
            is ChatTimelineItem.AssistantParagraph -> {
                if (tail.isStreaming) {
                    return LiveProgressStage.RESPONDING
                }
                if (!hasBgTask && !isWaitingStatus && !isSending) {
                    return LiveProgressStage.RESPONDING
                }
            }
            else -> Unit
        }
        if (hasBgTask || isWaitingStatus || isSending) {
            return LiveProgressStage.WAITING
        }
        return LiveProgressStage.THINKING
    }

    private fun anchorStartTime(
        turnKey: String,
        explicitStartedAt: Long?,
        nowMs: Long
    ): Long {
        if (explicitStartedAt != null && explicitStartedAt > 0L) {
            anchoredTurnKey = turnKey
            anchoredStartedAtMs = explicitStartedAt
            return explicitStartedAt
        }
        if (anchoredTurnKey == turnKey && anchoredStartedAtMs != null) {
            return anchoredStartedAtMs!!
        }
        anchoredTurnKey = turnKey
        anchoredStartedAtMs = nowMs
        return nowMs
    }

    private fun detectFinishedError(state: AgydUiState, mode: ControlMode): Boolean {
        return when (mode) {
            ControlMode.LOCAL -> {
                if (state.connectionState == DaemonConnectionState.DISCONNECTED) return true
                val last = state.timeline.lastOrNull()
                last is ChatTimelineItem.SystemNotice && last.isError
            }
            ControlMode.REMOTE -> !state.remoteError.isNullOrBlank()
        }
    }

    private fun modeSubText(state: AgydUiState, mode: ControlMode): String {
        if (mode == ControlMode.LOCAL) return "本地"
        val host = state.remoteInstances
            .firstOrNull { it.uuid == state.remoteSelectedInstanceUuid }
            ?.name
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        return if (host != null) "远程 · $host" else "远程"
    }
}

fun formatSingleDetailPlain(line: LiveDetailLine): String {
    return buildString {
        if (!line.tag.isNullOrBlank()) {
            append(line.tag)
            append("  ")
        }
        append(line.content)
        append(formatInlineDiffSuffix(line.addedLines, line.removedLines))
    }
}

private fun formatInlineDiffSuffix(added: Int, removed: Int): String {
    if (added <= 0 && removed <= 0) return ""
    return " (+$added / -$removed)"
}

fun formatPlainLines(lines: List<LiveDetailLine>): String {
    return lines.joinToString("\n") { formatSingleDetailPlain(it) }
}

private fun formatContextPercent(cw: ContextWindowUsage?): String? {
    if (cw == null) return null
    val ratio = cw.fillRatio?.takeIf { it.isFinite() && it >= 0.0 }
        ?: if (cw.usedTokens != null && cw.maxTokens != null && cw.maxTokens > 0L) {
            cw.usedTokens.toDouble() / cw.maxTokens.toDouble()
        } else {
            null
        }
        ?: return null
    val pct = (ratio * 100.0).toInt().coerceIn(0, 100)
    return "上下文 $pct%"
}

private fun formatDurationShort(totalSec: Long): String {
    val s = totalSec.coerceAtLeast(1L)
    return if (s < 60L) "${s}s" else "${s / 60L}m${s % 60L}s"
}

private fun inferTurnStepCount(turnTimeline: List<ChatTimelineItem>): Long? {
    val count = turnTimeline.count {
        it is ChatTimelineItem.ToolCard || it is ChatTimelineItem.ThinkingBlock
    }.toLong()
    return count.takeIf { it > 0L }
}

fun mapApprovalChoices(
    options: List<ApprovalOption>,
    isQuestion: Boolean
): List<LiveApprovalChoice> {
    if (options.isEmpty()) return emptyList()
    return options.map { opt ->
        val kind = opt.kind?.lowercase().orEmpty()
        val isReject = !isQuestion && (kind.contains("reject") || kind.contains("deny") || kind.contains("cancel"))
        val isPrimaryAllow = !isQuestion && (kind == "allow_once" || kind == "allow")
        LiveApprovalChoice(
            optionId = opt.optionId,
            label = formatNotificationApprovalLabel(opt, isQuestion),
            isReject = isReject,
            isPrimaryAllow = isPrimaryAllow
        )
    }
}

fun formatNotificationApprovalLabel(option: ApprovalOption, isQuestion: Boolean): String {
    val raw = option.label.trim()
    if (isQuestion && raw.isNotEmpty()) return raw.take(16)
    val kind = option.kind?.lowercase().orEmpty()
    val norm = raw.lowercase()
    val isGeneric = norm.isEmpty() ||
        norm == kind ||
        norm in setOf(
            "allow", "allow once", "approve", "allow always", "always allow",
            "allow session", "allow for session", "reject", "reject once",
            "deny", "reject always", "always reject", "cancel"
        )
    if (!isGeneric && raw.isNotEmpty()) return raw.take(14)
    return when {
        kind == "allow_once" || norm == "allow once" || norm == "allow" || norm == "approve" -> "允许一次"
        kind.contains("session") || norm.contains("session") -> "本会话允许"
        kind == "allow_always" || norm.contains("always allow") || norm.contains("allow always") -> "始终允许"
        kind == "reject_always" || norm.contains("always reject") || norm.contains("reject always") -> "始终拒绝"
        kind.contains("reject") || kind.contains("deny") || kind.contains("cancel") ||
            norm.contains("reject") || norm.contains("deny") || norm.contains("cancel") -> "拒绝"
        else -> raw.ifBlank { "确认" }.take(14)
    }
}

private fun currentTurnItems(timeline: List<ChatTimelineItem>): List<ChatTimelineItem> {
    if (timeline.isEmpty()) return emptyList()
    val lastUserIdx = timeline.indexOfLast { it is ChatTimelineItem.UserParagraph }
    return if (lastUserIdx >= 0 && lastUserIdx + 1 < timeline.size) {
        timeline.subList(lastUserIdx + 1, timeline.size)
    } else if (lastUserIdx == timeline.lastIndex) {
        emptyList()
    } else {
        timeline
    }
}

private fun isToolCardRunning(card: ChatTimelineItem.ToolCard): Boolean {
    val s = card.stage.lowercase()
    return s == "running" || s == "in_progress" || s == "pending" || s == "started"
}

private fun isToolCardSuspendedOrWaiting(card: ChatTimelineItem.ToolCard?): Boolean {
    if (card == null) return false
    val s = card.stage.lowercase()
    if (s == "waiting" || s == "paused" || s == "suspended" || s == "background") return true
    val nameLower = card.toolName.lowercase()
    if (nameLower in setOf("schedule", "wait_for_task", "sleep")) return true
    val out = card.outputText
    return out.contains("running as a background task", ignoreCase = true) ||
        out.contains("in the background", ignoreCase = true) ||
        out.contains("等待任务完成") ||
        out.contains("已挂起")
}

private fun latestActiveOrRecentTool(turnTimeline: List<ChatTimelineItem>): ChatTimelineItem.ToolCard? {
    val tools = turnTimeline.filterIsInstance<ChatTimelineItem.ToolCard>()
    return tools.lastOrNull { isToolCardRunning(it) || isToolCardSuspendedOrWaiting(it) }
        ?: tools.lastOrNull()
}

private fun extractEditedFilesAggregate(turnTimeline: List<ChatTimelineItem>): EditedFilesAggregate {
    val seen = LinkedHashSet<String>()
    var totalAdded = 0
    var totalRemoved = 0
    for (item in turnTimeline) {
        if (item !is ChatTimelineItem.ToolCard) continue
        val editPath = item.fileEditPath?.takeIf { it.isNotBlank() }
            ?: if (item.kind.equals("edit", ignoreCase = true) || item.kind.equals("write", ignoreCase = true)) {
                item.locations.firstOrNull { it.isNotBlank() }
            } else {
                null
            }
        if (editPath != null) {
            val name = extractFileBasename(editPath)
            if (name.isNotBlank()) seen.add(name)
            totalAdded += item.fileEditAddedLines.coerceAtLeast(0)
            totalRemoved += item.fileEditRemovedLines.coerceAtLeast(0)
        }
    }
    return EditedFilesAggregate(seen.toList(), totalAdded, totalRemoved)
}

private fun latestThinkingPreview(turnTimeline: List<ChatTimelineItem>, maxChars: Int): String? {
    val thinking = turnTimeline
        .filterIsInstance<ChatTimelineItem.ThinkingBlock>()
        .lastOrNull { it.text.isNotBlank() }
        ?: return null
    return extractCleanPreview(thinking.text, maxChars = maxChars, preferTail = true)
        .takeIf { it.isNotBlank() }
}

private fun latestAssistantPreview(turnTimeline: List<ChatTimelineItem>, maxChars: Int): String? {
    val assistant = turnTimeline
        .filterIsInstance<ChatTimelineItem.AssistantParagraph>()
        .lastOrNull { it.text.isNotBlank() }
        ?: return null
    return extractCleanPreview(assistant.text, maxChars = maxChars, preferTail = true)
        .takeIf { it.isNotBlank() }
}

private fun presentTool(
    tool: ChatTimelineItem.ToolCard?,
    fallbackToolName: String?
): ToolPresentation {
    if (tool == null) {
        val label = sanitizeToolLabel(fallbackToolName ?: "工具")
        return ToolPresentation(
            stage = LiveProgressStage.TOOL_CALLING,
            verb = "执行工具",
            chipText = "执行中",
            subtitle = label,
            detailTag = null,
            detailContent = null
        )
    }

    val nameLower = tool.toolName.lowercase()
    val kindLower = tool.kind?.lowercase().orEmpty()
    val rawTitle = tool.title.trim()

    // 1. File edit / create
    val editPath = tool.fileEditPath?.takeIf { it.isNotBlank() }
        ?: if (kindLower == "edit" || kindLower == "write" ||
            nameLower.contains("edit_file") || nameLower.contains("write_file") ||
            nameLower.contains("replace_file") || nameLower.contains("multi_replace")
        ) {
            tool.locations.firstOrNull { it.isNotBlank() }
                ?: extractJsonFieldValue(tool.inputText, listOf("Path", "path", "TargetFile", "file_path"))
        } else {
            null
        }
    if (editPath != null) {
        val fileName = extractFileBasename(editPath)
        val verb = if (tool.fileEditIsCreate || kindLower == "write" || nameLower.contains("write_file")) {
            "新建文件"
        } else {
            "编辑文件"
        }
        val parentDir = extractParentDirHint(editPath)
        return ToolPresentation(
            stage = LiveProgressStage.FILE_EDITING,
            verb = verb,
            chipText = "编辑中",
            subtitle = fileName.take(24),
            detailTag = "文件",
            detailContent = fileName,
            addedLines = tool.fileEditAddedLines,
            removedLines = tool.fileEditRemovedLines,
            extraTag = if (parentDir != null) "路径" else null,
            extraContent = parentDir
        )
    }

    // 2. Command / Shell execution
    val isCommand = kindLower == "execute" || kindLower.contains("command") ||
        nameLower in setOf("run_command", "root_shell", "shell", "bash", "execute_command") ||
        rawTitle.contains("命令") || rawTitle.contains("终端")
    if (isCommand) {
        val summaryFromInput = extractJsonFieldValue(tool.inputText, listOf("toolSummary", "summary", "description"))
        val cmdFromInput = extractJsonFieldValue(tool.inputText, listOf("CommandLine", "command", "cmd"))
            ?: cleanCommandSnippet(tool.inputText)
        val cmdFromOutput = cleanCommandSnippet(tool.outputText)
        val commandLine = (cmdFromInput?.takeIf { it.isNotBlank() } ?: cmdFromOutput)
            ?.let { compressCommandSnippet(it, maxChars = 58) }

        val titleSubtitle = when {
            !summaryFromInput.isNullOrBlank() -> summaryFromInput
            rawTitle.isNotBlank() && !isGenericToolName(rawTitle) -> rawTitle
            !commandLine.isNullOrBlank() -> commandLine
            else -> ""
        }.take(22)

        val extraOut = if (cmdFromInput != null && cmdFromOutput != null && cmdFromOutput != cmdFromInput) {
            cleanInlineText(cmdFromOutput, 52)
        } else {
            null
        }
        return ToolPresentation(
            stage = LiveProgressStage.TOOL_CALLING,
            verb = "执行命令",
            chipText = "执行中",
            subtitle = titleSubtitle,
            detailTag = if (commandLine != null) "命令" else null,
            detailContent = commandLine,
            extraTag = if (extraOut != null) "输出" else null,
            extraContent = extraOut
        )
    }

    // 3. File read / inspect / search in codebase
    val isReadOrLocate = kindLower == "read" || kindLower == "search" ||
        nameLower in setOf("read_file", "view_file", "grep_search", "find_by_name", "list_dir", "view_file_outline")
    if (isReadOrLocate) {
        val targetPath = tool.locations.firstOrNull { it.isNotBlank() }
            ?: extractJsonFieldValue(tool.inputText, listOf("Path", "path", "AbsolutePath", "SearchPath", "DirectoryPath"))
        val query = extractJsonFieldValue(tool.inputText, listOf("Query", "query", "Pattern", "pattern"))
        val targetLabel = when {
            !targetPath.isNullOrBlank() -> extractFileBasename(targetPath)
            !query.isNullOrBlank() -> query
            rawTitle.isNotBlank() && !isGenericToolName(rawTitle) -> rawTitle
            else -> sanitizeToolLabel(tool.toolName)
        }.take(22)
        val isSearch = kindLower == "search" || nameLower.contains("grep") || nameLower.contains("find")
        val detail = when {
            !query.isNullOrBlank() && !targetPath.isNullOrBlank() ->
                "${query.take(32)} · ${extractFileBasename(targetPath)}"
            !query.isNullOrBlank() -> query.take(54)
            !targetPath.isNullOrBlank() -> abbreviatePath(targetPath, 50)
            else -> cleanInlineText(tool.outputText, 54).takeIf { it.isNotBlank() }
        }
        return ToolPresentation(
            stage = LiveProgressStage.TOOL_CALLING,
            verb = if (isSearch) "检索代码" else "读取文件",
            chipText = if (isSearch) "检索中" else "读取中",
            subtitle = targetLabel,
            detailTag = if (isSearch) "检索" else "文件",
            detailContent = detail
        )
    }

    // 4. Web search / browser
    val isWeb = nameLower.contains("search_web") || nameLower.contains("web_search") ||
        nameLower.contains("browser") || nameLower.contains("read_url") ||
        rawTitle.contains("搜索") || rawTitle.contains("网页")
    if (isWeb) {
        val query = extractJsonFieldValue(tool.inputText, listOf("query", "Query", "url", "Url"))
            ?: cleanInlineText(tool.outputText, 56).takeIf { it.isNotBlank() }
        val subtitle = (query ?: rawTitle.takeIf { !isGenericToolName(it) } ?: "网页信息").take(22)
        return ToolPresentation(
            stage = LiveProgressStage.TOOL_CALLING,
            verb = "网页检索",
            chipText = "搜索中",
            subtitle = subtitle,
            detailTag = if (query != null) "检索" else null,
            detailContent = query?.take(58)
        )
    }

    // 5. Default / Screen / MCP tools
    val cleanTitle = if (rawTitle.isNotBlank() && !isGenericToolName(rawTitle)) {
        rawTitle
    } else {
        sanitizeToolLabel(tool.toolName)
    }
    val detailText = extractJsonFieldValue(tool.inputText, listOf("CommandLine", "Path", "query", "summary"))
        ?.let { compressCommandSnippet(it, 56) }
        ?: cleanInlineText(tool.outputText.ifBlank { tool.inputText }, 56).takeIf { it.isNotBlank() }
    return ToolPresentation(
        stage = LiveProgressStage.TOOL_CALLING,
        verb = "调用工具",
        chipText = "执行中",
        subtitle = cleanTitle.take(22),
        detailTag = if (detailText != null) "详情" else null,
        detailContent = detailText
    )
}

private fun isGenericToolName(name: String): Boolean {
    return name.lowercase() in setOf(
        "tool", "other", "run_command", "root_shell", "shell", "bash",
        "edit_file", "write_file", "read_file", "view_file",
        "search_web", "web_search", "grep_search", "find_by_name"
    )
}

fun extractFileBasename(path: String): String {
    val trimmed = path.trim().removePrefix("file://").trimEnd('/', '\\')
    if (trimmed.isEmpty()) return ""
    val slashIdx = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return if (slashIdx >= 0 && slashIdx + 1 < trimmed.length) {
        trimmed.substring(slashIdx + 1)
    } else {
        trimmed
    }
}

private fun extractParentDirHint(path: String): String? {
    val normalized = path.trim().removePrefix("file://").replace('\\', '/').trimEnd('/')
    val slash = normalized.lastIndexOf('/')
    if (slash <= 0) return null
    val parent = normalized.substring(0, slash)
    val parts = parent.split('/').filter { it.isNotBlank() }
    if (parts.isEmpty()) return null
    val tail = parts.takeLast(2).joinToString("/")
    return if (parts.size > 2) "…/$tail" else tail
}

private fun abbreviatePath(path: String, maxChars: Int): String {
    val clean = path.trim().removePrefix("file://").replace('\\', '/')
    if (clean.length <= maxChars) return clean
    return "…" + clean.takeLast(maxChars - 1)
}

/**
 * Compresses noisy shell boilerplate (`Set-Location ...; `, `cd ... && `, `$adb = '...'; & $adb -s ...`)
 * so the monitor card surfaces the actual actionable command instead of directory setup noise.
 */
fun compressCommandSnippet(raw: String, maxChars: Int = 58): String {
    var s = cleanInlineText(raw, 240)
    // Strip leading directory changes
    s = s.replace(Regex("^(?:Set-Location|cd)\\s+[^;&|]+[;&|]+\\s*", RegexOption.IGNORE_CASE), "")
    // Strip PowerShell `$var = '...path...'; & $var -s <serial> ` wrapper
    s = s.replace(Regex("^\\$\\w+\\s*=\\s*['\"][^'\"]+['\"]\\s*;\\s*&\\s*\\$\\w+\\s+(?:-s\\s+\\S+\\s+)?"), "")
    // Shorten Windows full binary paths like C:\...\adb.exe -> adb
    s = s.replace(Regex("[A-Za-z]:\\\\(?:[^\\s\"']+\\\\)+([\\w.-]+)\\.exe"), "$1")
    return cleanInlineText(s.ifBlank { raw }, maxChars)
}

private fun extractJsonFieldValue(raw: String, keys: List<String>): String? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{")) return null
    for (key in keys) {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val match = regex.find(trimmed)
        if (match != null) {
            val unescaped = match.groupValues[1]
                .replace("\\n", " ")
                .replace("\\r", "")
                .replace("\\t", " ")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .trim()
            if (unescaped.isNotBlank()) return cleanInlineText(unescaped, 140)
        }
    }
    return null
}

private fun cleanCommandSnippet(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.startsWith("{")) return null
    val firstLine = trimmed
        .lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        ?: return null
    return cleanInlineText(firstLine, 160).takeIf { it.isNotBlank() }
}

/**
 * Compresses multi-line streaming thinking/reply prose into a single crisp high-signal line
 * suitable for a compact monitor dashboard (no multi-paragraph overflow).
 */
fun extractCleanPreview(raw: String, maxChars: Int, preferTail: Boolean): String {
    if (raw.isBlank()) return ""
    val cleanedLines = raw
        .replace("\r\n", "\n")
        .lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace(Regex("^[-*•]\\s+"), "")
                .replace(Regex("^>\\s+"), "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
        .filter { it.isNotEmpty() && it != "---" && it != "```" }
        .toList()

    if (cleanedLines.isEmpty()) return ""
    // Prefer the latest meaningful non-trivial line when streaming so the card stays 1 line tall.
    val candidate = if (preferTail) {
        cleanedLines.lastOrNull { it.length >= 6 } ?: cleanedLines.last()
    } else {
        cleanedLines.first()
    }
    if (candidate.length <= maxChars) return candidate

    return if (preferTail) {
        val tail = candidate.takeLast(maxChars - 1).trimStart()
        val cutAt = tail.indexOfAny(charArrayOf('。', '.', '，', '；', ' '))
        val tidy = if (cutAt in 1..16) tail.substring(cutAt + 1).trimStart() else tail
        "…$tidy"
    } else {
        candidate.take(maxChars - 1).trimEnd() + "…"
    }
}

private fun cleanInlineText(raw: String, maxChars: Int): String {
    val collapsed = raw
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    if (collapsed.length <= maxChars) return collapsed
    return collapsed.take(maxChars - 1).trimEnd() + "…"
}

fun sanitizeToolLabel(raw: String): String {
    val cleaned = raw.trim().ifBlank { "工具" }
    return when (cleaned.lowercase()) {
        "root_shell", "run_command", "shell", "bash" -> "终端命令"
        "screen_capture" -> "屏幕截图"
        "ui_tree" -> "界面结构"
        "input_action" -> "屏幕操作"
        "read_file", "view_file" -> "读取文件"
        "write_file", "edit_file", "replace_file_content", "multi_replace_file_content" -> "编辑文件"
        "search_web", "web_search" -> "网页搜索"
        "grep_search", "find_by_name" -> "检索代码"
        else -> cleaned.take(20)
    }
}

fun formatShortModelLabel(raw: String?): String {
    val cleaned = raw?.trim().orEmpty()
    if (cleaned.isEmpty()) return "agyd"
    return cleaned.take(18)
}

/**
 * Clean, jargon-free keep-alive foreground notification summary covering both Local and Remote modes.
 */
fun formatKeepAliveSummary(state: AgydUiState): String {
    val pendingCount = state.pendingApprovals.size + state.remotePendingApprovals.size
    if (pendingCount > 0) {
        val first = state.pendingApprovals.firstOrNull() ?: state.remotePendingApprovals.first()
        return if (first.isQuestion) {
            "等待回复"
        } else {
            "等待批准 · ${sanitizeToolLabel(first.toolName)}"
        }
    }
    if (state.activeTurn.isActive) {
        return "本地任务运行中"
    }
    val remoteRunning = state.remoteIsSending ||
        state.remoteSessions.any { it.isRunning } ||
        state.remoteBackgroundTasks.isNotEmpty()
    if (remoteRunning) {
        return "远程任务运行中"
    }
    val localConnected = state.connectionState == DaemonConnectionState.CONNECTED
    val remoteOnline = state.remoteHasCredentials && state.remoteInstances.any { it.isOnline }
    return when {
        localConnected && remoteOnline -> "本地与远程均已就绪"
        localConnected -> "本地已连接 · 随时待命"
        state.connectionState == DaemonConnectionState.CONNECTING -> "正在连接本地服务…"
        remoteOnline -> "远程主机在线 · 随时待命"
        else -> "后台保持运行中"
    }
}
