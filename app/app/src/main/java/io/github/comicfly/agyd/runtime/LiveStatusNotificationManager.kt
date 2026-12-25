package io.github.comicfly.agyd.runtime

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import io.github.comicfly.agyd.R
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.ControlMode
import io.github.comicfly.agyd.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decoupled Minimalist Live Monitor Panel manager prioritizing:
 * 1. Android 16+ (API 36+) native Live Updates (`Promoted Ongoing` + `setShortCriticalText` +
 *    logo-free full-width `BigTextStyle` with compressed 1–2 line middle telemetry, bottom status
 *    footer, direct `RemoteInput` follow-up / reply, and quick actions).
 * 2. Proactive high-priority heads-up alerts on approvals and background task completion.
 * 3. Clean HyperOS Focus / Super Island protocol 3 supplement (`baseInfo.type = 2` with ZERO
 *    top-right logo, real `Notification.Action` entries in `miui.focus.actions`, and `hintInfo` /
 *    `textButton` bottom status & quick action bars), attached ONLY when `canShowFocus == true`.
 */
class LiveStatusNotificationManager(
    context: Context,
    private val stateFlowProvider: () -> StateFlow<AgydUiState>
) {
    companion object {
        const val LEGACY_LIVE_CHANNEL_ID = "agyd_live_focus"
        const val LEGACY_OVERLAY_CHANNEL_ID = "agyd_overlay_capsule"
        const val LEGACY_ALERT_CHANNEL_ID = "agyd_live_alert"
        const val LIVE_PROGRESS_CHANNEL_ID = "agyd_live_progress"
        const val LIVE_ALERT_CHANNEL_ID = "agyd_live_alert_v2"

        const val LIVE_PROGRESS_NOTIFICATION_ID = 1044
        const val LIVE_ALERT_NOTIFICATION_ID = 1045
        const val LIVE_SUMMARY_NOTIFICATION_ID = 1046

        private const val PREVIEW_THROTTLE_MS = 1_500L
        private const val SUMMARY_AUTO_DISMISS_MS = 12_000L
        private const val REMOTE_POLL_WAKELOCK_MS = 10 * 60 * 1_000L

        private const val COLOR_DIFF_ADDED = 0xFF10B981.toInt()
        private const val COLOR_DIFF_REMOVED = 0xFFEF4444.toInt()
        private const val COLOR_MUTED_META = 0xFF94A3B8.toInt()

        private const val FOCUS_BTN_PRIMARY_BG = "#2563EB"
        private const val FOCUS_BTN_APPROVE_BG = "#059669"
        private const val FOCUS_BTN_NEUTRAL_BG = "#334155"
        private const val FOCUS_BTN_DANGER_BG = "#DC2626"
        private const val FOCUS_BTN_TEXT_LIGHT = "#FFFFFF"
    }

    private data class FocusActionSpec(
        val label: String,
        val action: Notification.Action,
        val bgColorHex: String = FOCUS_BTN_NEUTRAL_BG,
        val titleColorHex: String = FOCUS_BTN_TEXT_LIGHT
    )

    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val remotePollWakeLock: PowerManager.WakeLock? = runCatching {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "agyd:remote_live_poll").apply {
            setReferenceCounted(false)
        }
    }.getOrNull()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val started = AtomicBoolean(false)
    private val tracker = LiveNotificationTracker()

    private val isAppInForeground = MutableStateFlow(true)
    private val demoModel = MutableStateFlow<LiveNotificationModel?>(null)

    private val _capabilities = MutableStateFlow(LiveNotificationCapabilities(sdkInt = Build.VERSION.SDK_INT))
    val capabilities: StateFlow<LiveNotificationCapabilities> = _capabilities.asStateFlow()

    private var lastPostedModel: LiveNotificationModel? = null
    private var lastProgressPostElapsedMs: Long = 0L
    private var throttleJob: Job? = null
    private var summaryDismissJob: Job? = null
    private var demoJob: Job? = null

    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        ensureChannels()
        refreshCapabilities()
        scope.launch {
            combine(
                stateFlowProvider(),
                isAppInForeground,
                demoModel
            ) { uiState, foreground, demo ->
                if (!uiState.preferences.liveNotificationEnabled) {
                    if (demo != null) {
                        demoJob?.cancel()
                        demoJob = null
                        demoModel.value = null
                    }
                    tracker.reset()
                    LiveNotificationModel.Idle
                } else {
                    demo ?: tracker.project(
                        state = uiState,
                        isAppInForeground = foreground,
                        nowMs = System.currentTimeMillis()
                    )
                }
            }.collect { model ->
                dispatchModel(model)
            }
        }
    }

    fun onAppResumed() {
        isAppInForeground.value = true
        summaryDismissJob?.cancel()
        summaryDismissJob = null
        notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
        syncRemoteBackgroundWakeLock(lastPostedModel)
        refreshCapabilities()
    }

    fun onAppBackgrounded() {
        isAppInForeground.value = false
        syncRemoteBackgroundWakeLock(lastPostedModel)
    }

    fun findCurrentApprovalChoiceByLabel(approvalId: String, label: String): LiveApprovalChoice? {
        val current = lastPostedModel as? LiveNotificationModel.Approval ?: return null
        if (current.approvalId != approvalId) return null
        return current.choices.firstOrNull { it.label.equals(label.trim(), ignoreCase = true) }
    }

    private fun syncRemoteBackgroundWakeLock(model: LiveNotificationModel?) {
        val wl = remotePollWakeLock ?: return
        val needWakeLock = !isAppInForeground.value && (
            (model is LiveNotificationModel.Running && model.mode == ControlMode.REMOTE && !model.isDemo) ||
                (model is LiveNotificationModel.Approval && model.mode == ControlMode.REMOTE && !model.isDemo)
            )
        try {
            if (needWakeLock) {
                wl.acquire(REMOTE_POLL_WAKELOCK_MS)
            } else if (wl.isHeld) {
                wl.release()
            }
        } catch (_: Throwable) {
            // Ignore on devices restricting wake lock operations
        }
    }

    fun refreshCapabilities(): LiveNotificationCapabilities {
        val postGranted = if (Build.VERSION.SDK_INT >= 33) {
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notificationsEnabled = runCatching {
            notificationManager.areNotificationsEnabled()
        }.getOrDefault(true)
        val android16Supported = Build.VERSION.SDK_INT >= 36
        val canPromote = if (Build.VERSION.SDK_INT >= 36) {
            runCatching { notificationManager.canPostPromotedNotifications() }.getOrDefault(false)
        } else {
            false
        }
        val hyperOsPermitted = probeHyperOsFocusPermission()

        val samplePromotable = if (Build.VERSION.SDK_INT >= 36) {
            runCatching {
                val sample = buildRunningNotification(
                    model = LiveNotificationModel.Running(
                        mode = ControlMode.LOCAL,
                        turnKey = "probe",
                        stage = LiveProgressStage.THINKING,
                        title = "思考中 · agyd",
                        collapsedText = "正在分析任务并规划下一步…",
                        primaryContent = "思考  正在分析任务并规划下一步…",
                        footerStatus = "第 1 步 · 上下文 24% · agyd",
                        islandRightText = "第1步 · 24%",
                        expandedText = "思考  正在分析任务并规划下一步…\n第 1 步 · 上下文 24% · agyd",
                        detailLines = listOf(
                            LiveDetailLine("思考", "正在分析任务并规划下一步…"),
                            LiveDetailLine(null, "第 1 步 · 上下文 24% · agyd", muted = true)
                        ),
                        subText = "本地",
                        chipText = "思考中",
                        startedAtMs = System.currentTimeMillis(),
                        stepCount = 1L,
                        isDemo = true
                    ),
                    attachHyperOsExtras = hyperOsPermitted
                )
                sample.hasPromotableCharacteristics()
            }.getOrDefault(false)
        } else {
            false
        }

        val caps = LiveNotificationCapabilities(
            sdkInt = Build.VERSION.SDK_INT,
            notificationsEnabled = notificationsEnabled,
            postNotificationsGranted = postGranted,
            android16Supported = android16Supported,
            canPostPromotedNotifications = canPromote,
            samplePromotableVerified = samplePromotable,
            hyperOsFocusPermitted = hyperOsPermitted
        )
        _capabilities.value = caps
        return caps
    }

    /**
     * Runs a concise live monitor demo showcasing compressed middle telemetry + bottom status &
     * quick controls across Thinking -> Command -> Waiting -> File Edit -> Responding -> Completed.
     */
    fun triggerTestDemo(): String {
        ensureStarted()
        val caps = refreshCapabilities()
        if (!caps.notificationsEnabled || !caps.postNotificationsGranted) {
            return "请先开启系统通知权限后再发送测试通知"
        }

        demoJob?.cancel()
        val startedAt = System.currentTimeMillis()
        demoJob = scope.launch {
            val steps = listOf(
                LiveNotificationModel.Running(
                    mode = ControlMode.LOCAL,
                    turnKey = "demo:$startedAt",
                    stage = LiveProgressStage.THINKING,
                    title = "思考中 · Gemini 4 Neon",
                    collapsedText = "整理极简监视面板排版与底部快捷状态栏…",
                    primaryContent = "思考  整理极简监视面板排版与底部快捷状态栏…",
                    footerStatus = "第 1 步 · 上下文 32% · Gemini 4 Neon",
                    islandRightText = "第1步 · 32%",
                    expandedText = "思考  整理极简监视面板排版与底部快捷状态栏…\n第 1 步 · 上下文 32% · Gemini 4 Neon",
                    detailLines = listOf(
                        LiveDetailLine("思考", "整理极简监视面板排版与底部快捷状态栏…"),
                        LiveDetailLine(null, "第 1 步 · 上下文 32% · Gemini 4 Neon", muted = true)
                    ),
                    subText = "演示",
                    chipText = "思考中",
                    startedAtMs = startedAt,
                    stepCount = 1L,
                    isDemo = true
                ),
                LiveNotificationModel.Running(
                    mode = ControlMode.LOCAL,
                    turnKey = "demo:$startedAt",
                    stage = LiveProgressStage.TOOL_CALLING,
                    title = "执行命令 · 运行单元测试与构建",
                    collapsedText = "./gradlew :app:testDebugUnitTest --no-daemon",
                    primaryContent = "命令  ./gradlew :app:testDebugUnitTest --no-daemon",
                    secondaryContent = "变更  LiveStatusNotificationManager.kt 等 2 文件 (+64 / -21)",
                    footerStatus = "第 2 步 · 上下文 36% · Gemini 4 Neon",
                    islandRightText = "第2步 · 36%",
                    expandedText = "命令  ./gradlew :app:testDebugUnitTest --no-daemon\n变更  LiveStatusNotificationManager.kt 等 2 文件 (+64 / -21)\n第 2 步 · 上下文 36% · Gemini 4 Neon",
                    detailLines = listOf(
                        LiveDetailLine("命令", "./gradlew :app:testDebugUnitTest --no-daemon"),
                        LiveDetailLine("变更", "LiveStatusNotificationManager.kt 等 2 文件", addedLines = 64, removedLines = 21),
                        LiveDetailLine(null, "第 2 步 · 上下文 36% · Gemini 4 Neon", muted = true)
                    ),
                    subText = "演示",
                    chipText = "执行中",
                    startedAtMs = startedAt,
                    stepCount = 2L,
                    isDemo = true
                ),
                LiveNotificationModel.Running(
                    mode = ControlMode.LOCAL,
                    turnKey = "demo:$startedAt",
                    stage = LiveProgressStage.WAITING,
                    title = "等待中 · Gradle 后台编译",
                    collapsedText = "Gradle 后台编译",
                    primaryContent = "挂起  Gradle 后台编译",
                    secondaryContent = "变更  LiveStatusNotificationManager.kt 等 2 文件 (+64 / -21)",
                    footerStatus = "挂起等待 · 上下文 36% · Gemini 4 Neon",
                    islandRightText = "Gradle 编译",
                    expandedText = "挂起  Gradle 后台编译\n变更  LiveStatusNotificationManager.kt 等 2 文件 (+64 / -21)\n挂起等待 · 上下文 36% · Gemini 4 Neon",
                    detailLines = listOf(
                        LiveDetailLine("挂起", "Gradle 后台编译"),
                        LiveDetailLine("变更", "LiveStatusNotificationManager.kt 等 2 文件", addedLines = 64, removedLines = 21),
                        LiveDetailLine(null, "挂起等待 · 上下文 36% · Gemini 4 Neon", muted = true)
                    ),
                    subText = "演示",
                    chipText = "等待中",
                    startedAtMs = startedAt,
                    stepCount = 3L,
                    isDemo = true
                ),
                LiveNotificationModel.Running(
                    mode = ControlMode.LOCAL,
                    turnKey = "demo:$startedAt",
                    stage = LiveProgressStage.FILE_EDITING,
                    title = "编辑文件 · LiveStatusNotificationManager.kt",
                    collapsedText = "文件  LiveStatusNotificationManager.kt (+64 / -21)",
                    primaryContent = "文件  LiveStatusNotificationManager.kt (+64 / -21)",
                    secondaryContent = "累计  2 个文件已修改 (+92 / -30)",
                    footerStatus = "第 4 步 · 上下文 41% · Gemini 4 Neon",
                    islandRightText = "第4步 · 41%",
                    expandedText = "文件  LiveStatusNotificationManager.kt (+64 / -21)\n累计  2 个文件已修改 (+92 / -30)\n第 4 步 · 上下文 41% · Gemini 4 Neon",
                    detailLines = listOf(
                        LiveDetailLine("文件", "LiveStatusNotificationManager.kt", addedLines = 64, removedLines = 21),
                        LiveDetailLine("累计", "2 个文件已修改", addedLines = 92, removedLines = 30),
                        LiveDetailLine(null, "第 4 步 · 上下文 41% · Gemini 4 Neon", muted = true)
                    ),
                    subText = "演示",
                    chipText = "编辑中",
                    startedAtMs = startedAt,
                    stepCount = 4L,
                    isDemo = true
                ),
                LiveNotificationModel.Running(
                    mode = ControlMode.LOCAL,
                    turnKey = "demo:$startedAt",
                    stage = LiveProgressStage.RESPONDING,
                    title = "生成回复 · Gemini 4 Neon",
                    collapsedText = "已切换为无大图标极简监视面板，并强化底部状态与快捷操作。",
                    primaryContent = "输出  已切换为无大图标极简监视面板，并强化底部状态与快捷操作。",
                    secondaryContent = "变更  LiveStatusNotificationManager.kt 等 2 文件 (+92 / -30)",
                    footerStatus = "第 5 步 · 上下文 44% · Gemini 4 Neon",
                    islandRightText = "第5步 · 44%",
                    expandedText = "输出  已切换为无大图标极简监视面板，并强化底部状态与快捷操作。\n变更  LiveStatusNotificationManager.kt 等 2 文件 (+92 / -30)\n第 5 步 · 上下文 44% · Gemini 4 Neon",
                    detailLines = listOf(
                        LiveDetailLine("输出", "已切换为无大图标极简监视面板，并强化底部状态与快捷操作。"),
                        LiveDetailLine("变更", "LiveStatusNotificationManager.kt 等 2 文件", addedLines = 92, removedLines = 30),
                        LiveDetailLine(null, "第 5 步 · 上下文 44% · Gemini 4 Neon", muted = true)
                    ),
                    subText = "演示",
                    chipText = "生成中",
                    startedAtMs = startedAt,
                    stepCount = 5L,
                    isDemo = true
                )
            )
            for (step in steps) {
                demoModel.value = step
                delay(2_200L)
            }
            demoModel.value = LiveNotificationModel.Completed(
                mode = ControlMode.LOCAL,
                title = "任务已完成",
                collapsedText = "极简监视面板演示完成，可直接查看或继续对话",
                primaryContent = "极简监视面板演示完成，可直接查看或继续对话",
                secondaryContent = "变更  LiveStatusNotificationManager.kt 等 2 文件 (+92 / -30)",
                footerStatus = "耗时 11s · 第 5 步 · 上下文 44% · 演示",
                islandRightText = "耗时 11s",
                expandedText = "结果  极简监视面板演示完成，可直接查看或继续对话\n变更  LiveStatusNotificationManager.kt 等 2 文件 (+92 / -30)\n耗时 11s · 第 5 步 · 上下文 44% · 演示",
                detailLines = listOf(
                    LiveDetailLine("结果", "极简监视面板演示完成，可直接查看或继续对话"),
                    LiveDetailLine("变更", "LiveStatusNotificationManager.kt 等 2 文件", addedLines = 92, removedLines = 30),
                    LiveDetailLine(null, "耗时 11s · 第 5 步 · 上下文 44% · 演示", muted = true)
                ),
                subText = "演示",
                isError = false,
                completedAtMs = System.currentTimeMillis(),
                isDemo = true
            )
            delay(5_000L)
            demoModel.value = null
            notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
        }

        return when {
            caps.android16Supported && caps.canPostPromotedNotifications ->
                "已发送测试实时通知（Android 16 实时更新已启用）"
            caps.android16Supported && !caps.canPostPromotedNotifications ->
                "已发送测试通知；如需状态栏胶囊，请先开启上方「实时更新权限」"
            caps.hyperOsFocusPermitted ->
                "已发送测试通知（已附加焦点通知支持）"
            else ->
                "已发送测试通知，可在状态栏与通知栏展开查看"
        }
    }

    fun triggerTestApprovalDemo(): String {
        ensureStarted()
        val caps = refreshCapabilities()
        if (!caps.notificationsEnabled || !caps.postNotificationsGranted) {
            return "请先开启系统通知权限后再测试审批通知"
        }
        demoJob?.cancel()
        val demoChoices = listOf(
            LiveApprovalChoice("allow_once", "允许一次", isReject = false, isPrimaryAllow = true),
            LiveApprovalChoice("allow_session", "本会话允许", isReject = false, isPrimaryAllow = false),
            LiveApprovalChoice("reject_once", "拒绝", isReject = true, isPrimaryAllow = false)
        )
        val lines = listOf(
            LiveDetailLine("操作", "安装最新测试包并重启应用"),
            LiveDetailLine("命令", "adb install -r app-coexist.apk"),
            LiveDetailLine(null, "高危操作 · 审批演示", muted = true)
        )
        demoModel.value = LiveNotificationModel.Approval(
            mode = ControlMode.LOCAL,
            approvalId = "demo:approval:${System.currentTimeMillis()}",
            toolName = "终端命令",
            title = "待批准 · 终端命令",
            collapsedText = "安装最新测试包并重启应用",
            primaryContent = "安装最新测试包并重启应用",
            secondaryContent = "命令  adb install -r app-coexist.apk",
            footerStatus = "高危操作 · 审批演示",
            islandRightText = "高危操作",
            expandedText = formatPlainLines(lines),
            detailLines = lines,
            subText = "审批演示",
            chipText = "待批准",
            isQuestion = false,
            riskLevel = "high",
            pendingCount = 1,
            choices = demoChoices,
            rejectOptionId = "reject_once",
            isDemo = true
        )
        return "已弹出测试审批通知，可直接在通知/岛上点击批准或点「回复」打字输入"
    }

    fun completeDemoApproval(feedback: String) {
        demoJob?.cancel()
        demoJob = scope.launch {
            demoModel.value = LiveNotificationModel.Completed(
                mode = ControlMode.LOCAL,
                title = "审批演示已响应",
                collapsedText = feedback,
                primaryContent = feedback,
                footerStatus = "审批演示",
                islandRightText = "已响应",
                expandedText = feedback,
                detailLines = listOf(LiveDetailLine("结果", feedback)),
                subText = "审批演示",
                isError = false,
                completedAtMs = System.currentTimeMillis(),
                isDemo = true
            )
            delay(3_500L)
            demoModel.value = null
            notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
        }
    }

    fun cancelTestDemo() {
        demoJob?.cancel()
        demoJob = null
        demoModel.value = null
        notificationManager.cancel(LIVE_PROGRESS_NOTIFICATION_ID)
        notificationManager.cancel(LIVE_ALERT_NOTIFICATION_ID)
        notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
    }

    private fun ensureChannels() {
        try {
            notificationManager.deleteNotificationChannel(LEGACY_LIVE_CHANNEL_ID)
            notificationManager.deleteNotificationChannel(LEGACY_OVERLAY_CHANNEL_ID)
            notificationManager.deleteNotificationChannel(LEGACY_ALERT_CHANNEL_ID)
        } catch (_: Throwable) {
            // Ignore on ROMs restricting deleting non-existent channels
        }

        val progressChannel = NotificationChannel(
            LIVE_PROGRESS_CHANNEL_ID,
            "任务实时进度",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "在状态栏与通知栏以极简监视面板展示任务状态、实时遥测与快捷操作"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val alertChannel = NotificationChannel(
            LIVE_ALERT_CHANNEL_ID,
            "批准与完成提醒",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "需要人工批准、模型提问或任务完成时主动弹出提醒，支持直接批准与打字回复"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 120L)
            enableLights(true)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        notificationManager.createNotificationChannel(progressChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun dispatchModel(model: LiveNotificationModel) {
        syncRemoteBackgroundWakeLock(model)
        if (model == lastPostedModel) return

        when (model) {
            LiveNotificationModel.Idle -> {
                throttleJob?.cancel()
                throttleJob = null
                lastPostedModel = model
                notificationManager.cancel(LIVE_PROGRESS_NOTIFICATION_ID)
                notificationManager.cancel(LIVE_ALERT_NOTIFICATION_ID)
            }

            is LiveNotificationModel.Approval -> {
                throttleJob?.cancel()
                throttleJob = null
                summaryDismissJob?.cancel()
                summaryDismissJob = null
                val isNewApproval = (lastPostedModel as? LiveNotificationModel.Approval)?.approvalId != model.approvalId
                lastPostedModel = model
                notificationManager.cancel(LIVE_PROGRESS_NOTIFICATION_ID)
                notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
                val attachHyperOs = _capabilities.value.hyperOsFocusPermitted
                postSafe(
                    LIVE_ALERT_NOTIFICATION_ID,
                    buildApprovalNotification(model, attachHyperOs, alertNow = isNewApproval)
                )
            }

            is LiveNotificationModel.Completed -> {
                throttleJob?.cancel()
                throttleJob = null
                lastPostedModel = model
                notificationManager.cancel(LIVE_PROGRESS_NOTIFICATION_ID)
                notificationManager.cancel(LIVE_ALERT_NOTIFICATION_ID)
                val attachHyperOs = _capabilities.value.hyperOsFocusPermitted
                postSafe(LIVE_SUMMARY_NOTIFICATION_ID, buildCompletedNotification(model, attachHyperOs))
                summaryDismissJob?.cancel()
                summaryDismissJob = scope.launch {
                    delay(SUMMARY_AUTO_DISMISS_MS)
                    notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)
                }
            }

            is LiveNotificationModel.Running -> {
                summaryDismissJob?.cancel()
                summaryDismissJob = null
                notificationManager.cancel(LIVE_ALERT_NOTIFICATION_ID)
                notificationManager.cancel(LIVE_SUMMARY_NOTIFICATION_ID)

                val prev = lastPostedModel as? LiveNotificationModel.Running
                val nowElapsed = SystemClock.elapsedRealtime()
                val elapsedSinceLast = nowElapsed - lastProgressPostElapsedMs
                val urgentUpdate = prev == null ||
                    prev.stage != model.stage ||
                    prev.title != model.title ||
                    prev.chipText != model.chipText ||
                    prev.mode != model.mode ||
                    prev.queuedPromptCount != model.queuedPromptCount ||
                    elapsedSinceLast >= PREVIEW_THROTTLE_MS

                if (urgentUpdate) {
                    throttleJob?.cancel()
                    throttleJob = null
                    commitRunning(model)
                } else {
                    throttleJob?.cancel()
                    val waitMs = (PREVIEW_THROTTLE_MS - elapsedSinceLast).coerceAtLeast(100L)
                    throttleJob = scope.launch {
                        delay(waitMs)
                        commitRunning(model)
                    }
                }
            }
        }
    }

    private fun commitRunning(model: LiveNotificationModel.Running) {
        lastPostedModel = model
        lastProgressPostElapsedMs = SystemClock.elapsedRealtime()
        val attachHyperOs = _capabilities.value.hyperOsFocusPermitted
        postSafe(
            LIVE_PROGRESS_NOTIFICATION_ID,
            buildRunningNotification(model, attachHyperOs)
        )
    }

    private fun postSafe(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            notificationManager.notify(id, notification)
        } catch (_: Throwable) {
            // Avoid crashing if ROM revokes channel or binder fails transiently
        }
    }

    private fun openAppPendingIntent(requestCode: Int = 100): PendingIntent {
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            requestCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun broadcastActionPendingIntent(
        requestCode: Int,
        action: String,
        approvalId: String? = null,
        mode: ControlMode? = null,
        optionId: String? = null,
        optionLabel: String? = null,
        approve: Boolean? = null,
        isQuestion: Boolean = false,
        rejectOptionId: String? = null,
        queuedPromptId: String? = null,
        queueIfBusy: Boolean = true,
        mutableForRemoteInput: Boolean = false
    ): PendingIntent {
        val intent = Intent(appContext, LiveNotificationActionReceiver::class.java).apply {
            this.action = action
            if (approvalId != null) putExtra(LiveNotificationActionReceiver.EXTRA_APPROVAL_ID, approvalId)
            if (mode != null) putExtra(LiveNotificationActionReceiver.EXTRA_CONTROL_MODE, mode.name)
            if (optionId != null) putExtra(LiveNotificationActionReceiver.EXTRA_OPTION_ID, optionId)
            if (optionLabel != null) putExtra(LiveNotificationActionReceiver.EXTRA_OPTION_LABEL, optionLabel)
            if (approve != null) putExtra(LiveNotificationActionReceiver.EXTRA_APPROVE, approve)
            putExtra(LiveNotificationActionReceiver.EXTRA_IS_QUESTION, isQuestion)
            if (rejectOptionId != null) putExtra(LiveNotificationActionReceiver.EXTRA_REJECT_OPTION_ID, rejectOptionId)
            if (queuedPromptId != null) putExtra(LiveNotificationActionReceiver.EXTRA_QUEUED_PROMPT_ID, queuedPromptId)
            putExtra(LiveNotificationActionReceiver.EXTRA_QUEUE_IF_BUSY, queueIfBusy)
        }
        val mutability = if (mutableForRemoteInput) {
            PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutability
        )
    }

    private fun formatRichDetailText(
        detailLines: List<LiveDetailLine>,
        fallbackText: String,
        accentColor: Int
    ): CharSequence {
        if (detailLines.isEmpty()) return fallbackText
        val sb = SpannableStringBuilder()
        detailLines.forEachIndexed { index, line ->
            if (index > 0) sb.append('\n')
            val lineStart = sb.length
            if (!line.tag.isNullOrBlank()) {
                val tagStart = sb.length
                sb.append(line.tag)
                val tagEnd = sb.length
                sb.setSpan(StyleSpan(Typeface.BOLD), tagStart, tagEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(
                    ForegroundColorSpan(if (line.muted) COLOR_MUTED_META else accentColor),
                    tagStart,
                    tagEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.append("  ")
            }
            sb.append(line.content)
            if (line.muted) {
                sb.setSpan(
                    ForegroundColorSpan(COLOR_MUTED_META),
                    lineStart,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            if (line.addedLines > 0 || line.removedLines > 0) {
                sb.append("  ")
                if (line.addedLines > 0) {
                    val addStart = sb.length
                    sb.append("+${line.addedLines}")
                    sb.setSpan(StyleSpan(Typeface.BOLD), addStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(COLOR_DIFF_ADDED), addStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (line.removedLines > 0) {
                    if (line.addedLines > 0) sb.append(" ")
                    val remStart = sb.length
                    sb.append("-${line.removedLines}")
                    sb.setSpan(StyleSpan(Typeface.BOLD), remStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(COLOR_DIFF_REMOVED), remStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        return sb
    }

    private fun buildRunningNotification(
        model: LiveNotificationModel.Running,
        attachHyperOsExtras: Boolean
    ): Notification {
        val stopActionIntent = if (model.isDemo) {
            broadcastActionPendingIntent(
                requestCode = 309,
                action = LiveNotificationActionReceiver.ACTION_CANCEL_DEMO
            )
        } else {
            broadcastActionPendingIntent(
                requestCode = 301 + model.mode.ordinal,
                action = LiveNotificationActionReceiver.ACTION_EMERGENCY_STOP,
                mode = model.mode
            )
        }
        val stopLabel = if (model.isDemo) "结束演示" else "停止"
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(appContext, R.drawable.ic_notif_stop),
            stopLabel,
            stopActionIntent
        ).build()

        val richExpanded = formatRichDetailText(
            detailLines = model.detailLines,
            fallbackText = model.expandedText,
            accentColor = model.stage.accentColorInt
        )

        val bigTextStyle = Notification.BigTextStyle()
            .setBigContentTitle(model.title)
            .bigText(richExpanded)
            .setSummaryText(model.subText)

        // Intentionally omit largeIcon: keeps expanded top-right completely clean and full-width.
        val builder = Notification.Builder(appContext, LIVE_PROGRESS_CHANNEL_ID)
            .setContentTitle(model.title)
            .setContentText(model.collapsedText)
            .setSubText(model.subText)
            .setSmallIcon(R.drawable.ic_stat_agyd)
            .setColor(model.stage.accentColorInt)
            .setColorized(false)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setWhen(model.startedAtMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setStyle(bigTextStyle)

        val focusActions = mutableListOf<FocusActionSpec>()

        if (!model.isDemo) {
            // Action 1: Direct inline follow-up queue ("追加")
            val followUpInput = RemoteInput.Builder(LiveNotificationActionReceiver.KEY_INLINE_REPLY_TEXT)
                .setLabel("追加下一句指令（完成后自动发送）…")
                .setAllowFreeFormInput(true)
                .build()
            val followUpPi = broadcastActionPendingIntent(
                requestCode = 320 + model.mode.ordinal,
                action = LiveNotificationActionReceiver.ACTION_QUICK_PROMPT,
                mode = model.mode,
                queueIfBusy = true,
                mutableForRemoteInput = true
            )
            val followUpAction = Notification.Action.Builder(
                Icon.createWithResource(appContext, R.drawable.ic_notif_reply),
                "追加",
                followUpPi
            )
                .addRemoteInput(followUpInput)
                .setAllowGeneratedReplies(false)
                .build()
            builder.addAction(followUpAction)

            // Action 2: Context-aware quick action (立即发送 when queued, else 刷新 for remote)
            val firstQueuedId = model.firstQueuedPromptId
            if (!firstQueuedId.isNullOrBlank()) {
                val sendNowPi = broadcastActionPendingIntent(
                    requestCode = 330 + model.mode.ordinal,
                    action = LiveNotificationActionReceiver.ACTION_SEND_QUEUED_NOW,
                    queuedPromptId = firstQueuedId
                )
                val sendNowAction = Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_send),
                    "立即发送",
                    sendNowPi
                ).build()
                builder.addAction(sendNowAction)
                focusActions += FocusActionSpec(
                    label = "立即发送",
                    action = sendNowAction,
                    bgColorHex = FOCUS_BTN_PRIMARY_BG
                )
            } else if (model.mode == ControlMode.REMOTE) {
                val refreshPi = broadcastActionPendingIntent(
                    requestCode = 335,
                    action = LiveNotificationActionReceiver.ACTION_REFRESH_REMOTE
                )
                val refreshAction = Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_refresh),
                    "刷新",
                    refreshPi
                ).build()
                builder.addAction(refreshAction)
                focusActions += FocusActionSpec(
                    label = "刷新",
                    action = refreshAction,
                    bgColorHex = FOCUS_BTN_NEUTRAL_BG
                )
            }
        }

        // Final action: Emergency Stop / Cancel Demo
        builder.addAction(stopAction)
        focusActions += FocusActionSpec(
            label = stopLabel,
            action = stopAction,
            bgColorHex = FOCUS_BTN_DANGER_BG
        )

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(model.chipText.take(6))
        }

        if (attachHyperOsExtras) {
            builder.addExtras(
                buildHyperOsFocusExtras(
                    title = model.title,
                    primaryContent = model.primaryContent,
                    secondaryContent = model.secondaryContent,
                    footerStatus = model.footerStatus.ifBlank { model.subText },
                    chipText = model.chipText,
                    islandRightText = model.islandRightText.ifBlank { model.title.take(12) },
                    accentHex = model.stage.accentHex,
                    enableFloat = false,
                    actions = focusActions
                )
            )
        }

        return builder.build()
    }

    private fun buildApprovalNotification(
        model: LiveNotificationModel.Approval,
        attachHyperOsExtras: Boolean,
        alertNow: Boolean
    ): Notification {
        val accentColor = if (model.isQuestion) 0xFF3B82F6.toInt() else 0xFFF59E0B.toInt()
        val accentHex = if (model.isQuestion) "#3B82F6" else "#F59E0B"
        val richExpanded = formatRichDetailText(
            detailLines = model.detailLines,
            fallbackText = model.expandedText,
            accentColor = accentColor
        )

        val bigTextStyle = Notification.BigTextStyle()
            .setBigContentTitle(model.title)
            .bigText(richExpanded)
            .setSummaryText(model.subText)

        // Intentionally omit largeIcon for a clean minimalist monitor layout.
        val builder = Notification.Builder(appContext, LIVE_ALERT_CHANNEL_ID)
            .setContentTitle(model.title)
            .setContentText(model.collapsedText)
            .setSubText(model.subText)
            .setTicker(model.title)
            .setSmallIcon(R.drawable.ic_stat_agyd)
            .setColor(accentColor)
            .setColorized(false)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(!alertNow)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setStyle(bigTextStyle)

        val baseReq = ((model.approvalId.hashCode() and 0x03FF_FFFF) + 100) * 4
        val focusActions = mutableListOf<FocusActionSpec>()

        if (model.isQuestion) {
            val directChoices = model.choices.take(2)
            directChoices.forEachIndexed { idx, choice ->
                val pi = broadcastActionPendingIntent(
                    requestCode = baseReq + idx,
                    action = LiveNotificationActionReceiver.ACTION_SELECT_OPTION,
                    approvalId = model.approvalId,
                    mode = model.mode,
                    optionId = choice.optionId,
                    optionLabel = choice.label,
                    approve = true,
                    isQuestion = true
                )
                val choiceAction = Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_allow),
                    choice.label,
                    pi
                ).build()
                builder.addAction(choiceAction)
                focusActions += FocusActionSpec(
                    label = choice.label,
                    action = choiceAction,
                    bgColorHex = if (idx == 0) FOCUS_BTN_PRIMARY_BG else FOCUS_BTN_NEUTRAL_BG
                )
            }

            val remoteInput = RemoteInput.Builder(LiveNotificationActionReceiver.KEY_INLINE_REPLY_TEXT)
                .setLabel("输入回答…")
                .setAllowFreeFormInput(true)
                .apply {
                    if (model.choices.isNotEmpty()) {
                        setChoices(model.choices.map { it.label }.toTypedArray())
                    }
                }
                .build()
            val replyIntent = broadcastActionPendingIntent(
                requestCode = baseReq + 3,
                action = LiveNotificationActionReceiver.ACTION_INLINE_REPLY,
                approvalId = model.approvalId,
                mode = model.mode,
                isQuestion = true,
                mutableForRemoteInput = true
            )
            val replyAction = Notification.Action.Builder(
                Icon.createWithResource(appContext, R.drawable.ic_notif_reply),
                "回复",
                replyIntent
            )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(false)
                .build()
            builder.addAction(replyAction)
            if (focusActions.isEmpty()) {
                val viewAction = Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_reply),
                    "前往回复",
                    openAppPendingIntent(requestCode = 102)
                ).build()
                focusActions += FocusActionSpec(
                    label = "前往回复",
                    action = viewAction,
                    bgColorHex = FOCUS_BTN_PRIMARY_BG
                )
            }
        } else {
            val primaryReject = model.choices.firstOrNull { it.isReject }
            val primaryAllow = model.choices.firstOrNull { it.isPrimaryAllow }
                ?: model.choices.firstOrNull { !it.isReject }
            val extraChoices = model.choices.filter { it != primaryAllow && it != primaryReject }

            val allowLabel = primaryAllow?.label ?: "允许一次"
            val allowPi = if (primaryAllow != null) {
                broadcastActionPendingIntent(
                    requestCode = baseReq,
                    action = LiveNotificationActionReceiver.ACTION_SELECT_OPTION,
                    approvalId = model.approvalId,
                    mode = model.mode,
                    optionId = primaryAllow.optionId,
                    optionLabel = primaryAllow.label,
                    approve = true
                )
            } else {
                broadcastActionPendingIntent(
                    requestCode = baseReq,
                    action = LiveNotificationActionReceiver.ACTION_APPROVE,
                    approvalId = model.approvalId,
                    mode = model.mode
                )
            }
            val allowAction = Notification.Action.Builder(
                Icon.createWithResource(appContext, R.drawable.ic_notif_allow),
                allowLabel,
                allowPi
            ).build()
            builder.addAction(allowAction)
            focusActions += FocusActionSpec(
                label = allowLabel,
                action = allowAction,
                bgColorHex = FOCUS_BTN_APPROVE_BG
            )

            val rejectLabel = primaryReject?.label ?: "拒绝"
            val rejectPi = if (primaryReject != null) {
                broadcastActionPendingIntent(
                    requestCode = baseReq + 1,
                    action = LiveNotificationActionReceiver.ACTION_SELECT_OPTION,
                    approvalId = model.approvalId,
                    mode = model.mode,
                    optionId = primaryReject.optionId,
                    optionLabel = primaryReject.label,
                    approve = false
                )
            } else {
                broadcastActionPendingIntent(
                    requestCode = baseReq + 1,
                    action = LiveNotificationActionReceiver.ACTION_DENY,
                    approvalId = model.approvalId,
                    mode = model.mode
                )
            }
            val rejectAction = Notification.Action.Builder(
                Icon.createWithResource(appContext, R.drawable.ic_notif_deny),
                rejectLabel,
                rejectPi
            ).build()
            builder.addAction(rejectAction)
            focusActions += FocusActionSpec(
                label = rejectLabel,
                action = rejectAction,
                bgColorHex = FOCUS_BTN_DANGER_BG
            )

            val remoteInput = RemoteInput.Builder(LiveNotificationActionReceiver.KEY_INLINE_REPLY_TEXT)
                .setLabel(if (extraChoices.isNotEmpty()) "输入指令，或点选快捷项…" else "告诉 Agent 改怎么做…")
                .setAllowFreeFormInput(true)
                .apply {
                    if (extraChoices.isNotEmpty()) {
                        setChoices(extraChoices.map { it.label }.toTypedArray())
                    }
                }
                .build()
            val replyPi = broadcastActionPendingIntent(
                requestCode = baseReq + 3,
                action = LiveNotificationActionReceiver.ACTION_INLINE_REPLY,
                approvalId = model.approvalId,
                mode = model.mode,
                isQuestion = false,
                rejectOptionId = model.rejectOptionId,
                mutableForRemoteInput = true
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_reply),
                    if (extraChoices.isNotEmpty()) "更多/回复" else "回复",
                    replyPi
                )
                    .addRemoteInput(remoteInput)
                    .setAllowGeneratedReplies(false)
                    .build()
            )
        }

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setRequestPromotedOngoing(true)
            builder.setShortCriticalText(model.chipText.take(6))
        }

        if (attachHyperOsExtras) {
            builder.addExtras(
                buildHyperOsFocusExtras(
                    title = model.title,
                    primaryContent = model.primaryContent,
                    secondaryContent = model.secondaryContent,
                    footerStatus = model.footerStatus.ifBlank { model.subText },
                    chipText = model.chipText,
                    islandRightText = model.islandRightText.ifBlank { model.chipText },
                    accentHex = accentHex,
                    enableFloat = true,
                    actions = focusActions.take(2)
                )
            )
        }

        return builder.build()
    }

    private fun buildCompletedNotification(
        model: LiveNotificationModel.Completed,
        attachHyperOsExtras: Boolean
    ): Notification {
        val accentColor = if (model.isError) 0xFFEF4444.toInt() else 0xFF10B981.toInt()
        val accentHex = if (model.isError) "#EF4444" else "#10B981"
        val richExpanded = formatRichDetailText(
            detailLines = model.detailLines,
            fallbackText = model.expandedText,
            accentColor = accentColor
        )
        val bigTextStyle = Notification.BigTextStyle()
            .setBigContentTitle(model.title)
            .bigText(richExpanded)
            .setSummaryText(model.subText)

        // Intentionally omit largeIcon for a clean minimalist monitor layout.
        val builder = Notification.Builder(appContext, LIVE_ALERT_CHANNEL_ID)
            .setContentTitle(model.title)
            .setContentText(model.collapsedText)
            .setSubText(model.subText)
            .setTicker(model.title)
            .setSmallIcon(R.drawable.ic_stat_agyd)
            .setColor(accentColor)
            .setColorized(false)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(SUMMARY_AUTO_DISMISS_MS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(if (model.isError) Notification.CATEGORY_ERROR else Notification.CATEGORY_STATUS)
            .setWhen(model.completedAtMs)
            .setShowWhen(true)
            .setStyle(bigTextStyle)

        val viewAction = Notification.Action.Builder(
            Icon.createWithResource(appContext, R.drawable.ic_notif_send),
            "查看",
            openAppPendingIntent(requestCode = 103)
        ).build()

        if (!model.isDemo) {
            val continueInput = RemoteInput.Builder(LiveNotificationActionReceiver.KEY_INLINE_REPLY_TEXT)
                .setLabel("继续发送下一句…")
                .setAllowFreeFormInput(true)
                .build()
            val continuePi = broadcastActionPendingIntent(
                requestCode = 340 + model.mode.ordinal,
                action = LiveNotificationActionReceiver.ACTION_QUICK_PROMPT,
                mode = model.mode,
                queueIfBusy = false,
                mutableForRemoteInput = true
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(appContext, R.drawable.ic_notif_reply),
                    "继续对话",
                    continuePi
                )
                    .addRemoteInput(continueInput)
                    .setAllowGeneratedReplies(false)
                    .build()
            )
            builder.addAction(viewAction)
        }

        if (attachHyperOsExtras) {
            builder.addExtras(
                buildHyperOsFocusExtras(
                    title = model.title,
                    primaryContent = model.primaryContent,
                    secondaryContent = model.secondaryContent,
                    footerStatus = model.footerStatus.ifBlank { model.subText },
                    chipText = if (model.isError) "已中断" else "已完成",
                    islandRightText = model.islandRightText.ifBlank { if (model.isError) "已中断" else "已完成" },
                    accentHex = accentHex,
                    enableFloat = true,
                    actions = listOf(
                        FocusActionSpec(
                            label = "查看",
                            action = viewAction,
                            bgColorHex = FOCUS_BTN_NEUTRAL_BG
                        )
                    )
                )
            )
        }

        return builder.build()
    }

    private fun probeHyperOsFocusPermission(): Boolean {
        return runCatching {
            val uri = Uri.parse("content://miui.statusbar.notification.public")
            val args = Bundle().apply {
                putString("package", appContext.packageName)
            }
            val res = appContext.contentResolver.call(uri, "canShowFocus", null, args)
            res?.getBoolean("canShowFocus", false) == true
        }.getOrDefault(false)
    }

    /**
     * Minimalist HyperOS Focus / Super Island (`param_v2` protocol 3) payload:
     * - `baseInfo.type = 2` WITHOUT `picInfo`: completely removes the clunky top-right logo square.
     * - Middle zone stays tightly compressed (`primaryContent` + optional `secondaryContent`).
     * - Bottom zone puts live telemetry (`footerStatus`) and crisp interactive actions (`hintInfo`
     *   for 1-button status+action bar, or `textButton` for 2-button decision/control bars) wired
     *   through real `Notification.Action` entries inside `miui.focus.actions`.
     */
    private fun buildHyperOsFocusExtras(
        title: String,
        primaryContent: String,
        secondaryContent: String?,
        footerStatus: String,
        chipText: String,
        islandRightText: String,
        accentHex: String,
        enableFloat: Boolean,
        actions: List<FocusActionSpec>
    ): Bundle {
        val statusIcon = Icon.createWithResource(appContext, R.drawable.ic_stat_agyd)
        val pics = Bundle().apply {
            putParcelable("miui.focus.pic_status", statusIcon)
        }

        val actionsBundle = Bundle()
        val keyedActions = actions.take(2).mapIndexed { idx, spec ->
            val key = "miui.focus.action_$idx"
            actionsBundle.putParcelable(key, spec.action)
            key to spec
        }

        val islandJson = JSONObject().apply {
            put("islandProperty", 1)
            put(
                "smallIslandArea",
                JSONObject().apply {
                    put(
                        "picInfo",
                        JSONObject().apply {
                            put("type", 1)
                            put("pic", "miui.focus.pic_status")
                        }
                    )
                }
            )
            put(
                "bigIslandArea",
                JSONObject().apply {
                    put(
                        "imageTextInfoLeft",
                        JSONObject().apply {
                            put("type", 1)
                            put(
                                "picInfo",
                                JSONObject().apply {
                                    put("type", 1)
                                    put("pic", "miui.focus.pic_status")
                                }
                            )
                            put(
                                "textInfo",
                                JSONObject().apply {
                                    put("title", chipText)
                                }
                            )
                        }
                    )
                    put(
                        "textInfo",
                        JSONObject().apply {
                            put("title", islandRightText.take(14))
                        }
                    )
                }
            )
        }

        val useTwoButtonFooter = keyedActions.size >= 2
        val baseSubContent = if (useTwoButtonFooter) {
            joinBudgetedSegments(
                listOfNotNull(
                    footerStatus.takeIf { it.isNotBlank() },
                    secondaryContent?.takeIf { it.isNotBlank() }
                ),
                maxChars = 58
            ).takeIf { it.isNotBlank() }
        } else {
            secondaryContent?.takeIf { it.isNotBlank() }?.let {
                if (it.length <= 58) it else it.take(57).trimEnd() + "…"
            }
        }

        val baseInfoJson = JSONObject().apply {
            put("type", 2)
            put("title", title.take(26))
            put("content", primaryContent.take(68))
            put("colorTitle", accentHex)
            if (!baseSubContent.isNullOrBlank()) {
                put("subContent", baseSubContent)
            }
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 3)
            put("enableFloat", enableFloat)
            put("updatable", true)
            put("ticker", chipText)
            put("tickerPic", "miui.focus.pic_status")
            put("aodTitle", title.take(22))
            put("param_island", islandJson)
            put("baseInfo", baseInfoJson)

            if (useTwoButtonFooter) {
                val textButtons = JSONArray()
                keyedActions.forEach { (key, spec) ->
                    textButtons.put(
                        JSONObject().apply {
                            put("action", key)
                            put("actionTitle", spec.label)
                            put("actionTitleColor", spec.titleColorHex)
                            put("actionBgColor", spec.bgColorHex)
                        }
                    )
                }
                put("textButton", textButtons)
            } else {
                val hintJson = JSONObject().apply {
                    put("type", 1)
                    put(
                        "title",
                        joinBudgetedSegments(listOf(footerStatus.ifBlank { chipText }), maxChars = 42)
                    )
                    keyedActions.firstOrNull()?.let { (key, spec) ->
                        put(
                            "actionInfo",
                            JSONObject().apply {
                                put("action", key)
                                put("actionTitle", spec.label)
                                put("actionTitleColor", spec.titleColorHex)
                                put("actionBgColor", spec.bgColorHex)
                            }
                        )
                    }
                }
                put("hintInfo", hintJson)
            }
        }

        return Bundle().apply {
            putBoolean("miui.focus.enable", true)
            putString("miui.focus.ticker", chipText)
            putBundle("miui.focus.pics", pics)
            if (keyedActions.isNotEmpty()) {
                putBundle("miui.focus.actions", actionsBundle)
            }
            putString("miui.focus.param", JSONObject().put("param_v2", paramV2).toString())
        }
    }

    private fun joinBudgetedSegments(segments: List<String>, maxChars: Int): String {
        val parts = segments
            .flatMap { it.split(" · ") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val sb = StringBuilder()
        for (part in parts) {
            if (sb.isEmpty()) {
                sb.append(if (part.length <= maxChars) part else part.take(maxChars - 1).trimEnd() + "…")
            } else if (sb.length + 3 + part.length <= maxChars) {
                sb.append(" · ").append(part)
            }
        }
        return sb.toString()
    }
}
