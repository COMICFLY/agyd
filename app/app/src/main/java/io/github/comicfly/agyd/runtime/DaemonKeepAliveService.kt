package io.github.comicfly.agyd.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import io.github.comicfly.agyd.AgydApplication
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.DaemonConnectionState
import io.github.comicfly.agyd.state.ModelActivityPhase
import io.github.comicfly.agyd.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Lightweight Foreground Service keeping the agyd Android client alive and unfrozen
 * while rendering a real-time Focus / Live Update notification (replacing the legacy
 * SYSTEM_ALERT_WINDOW overlay) for model status, tool execution, emergency stop, and
 * fail-closed approval actions.
 */
class DaemonKeepAliveService : Service() {

    companion object {
        private const val KEEPALIVE_CHANNEL_ID = "agyd_daemon_keepalive"
        private const val LIVE_CHANNEL_ID = "agyd_live_focus"
        private const val NOTIFICATION_ID = 1043
        private const val LIVE_NOTIFICATION_ID = 1044

        private const val ACTION_EMERGENCY_STOP = "io.github.comicfly.agyd.action.EMERGENCY_STOP"
        private const val ACTION_APPROVE = "io.github.comicfly.agyd.action.APPROVE"
        private const val ACTION_DENY = "io.github.comicfly.agyd.action.DENY"
        private const val ACTION_STOP_KEEP_ALIVE = "io.github.comicfly.agyd.action.STOP_KEEP_ALIVE"
        private const val EXTRA_APPROVAL_ID = "approval_id"

        fun start(context: Context) {
            val intent = Intent(context, DaemonKeepAliveService::class.java)
            runCatching {
                context.startForegroundService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, DaemonKeepAliveService::class.java))
            }
        }
    }

    private data class LiveSnapshot(
        val channelId: String,
        val title: String,
        val body: String,
        val ticker: String,
        val chipText: String,
        val isActive: Boolean,
        val isApproval: Boolean,
        val approvalId: String? = null,
        val startedAtMs: Long? = null,
        val accentHex: String = "#6366F1"
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        val initial = buildKeepAliveNotification("agyd Root 守护已就绪", "守护进程运行中 · 正在连接…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }
        observeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? AgydApplication
        val vm = app?.container?.viewModel
        if (intent?.action == ACTION_STOP_KEEP_ALIVE) {
            vm?.dispatch(AgydIntent.SetBackgroundKeepAliveEnabled(false))
            stopKeepAliveNow()
            return START_NOT_STICKY
        }
        if (vm?.state?.value?.preferences?.backgroundKeepAliveEnabled == false) {
            stopKeepAliveNow()
            return START_NOT_STICKY
        }
        if (vm != null && intent != null) {
            when (intent.action) {
                ACTION_EMERGENCY_STOP -> vm.dispatch(AgydIntent.EmergencyStop)
                ACTION_APPROVE -> {
                    val id = intent.getStringExtra(EXTRA_APPROVAL_ID)
                    if (!id.isNullOrBlank()) {
                        vm.dispatch(AgydIntent.ResolveApproval(id, approve = true))
                    }
                }
                ACTION_DENY -> {
                    val id = intent.getStringExtra(EXTRA_APPROVAL_ID)
                    if (!id.isNullOrBlank()) {
                        vm.dispatch(AgydIntent.ResolveApproval(id, approve = false))
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun stopKeepAliveNow() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(LIVE_NOTIFICATION_ID)
        nm.cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(LIVE_NOTIFICATION_ID)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannels() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val keepAlive = NotificationChannel(
            KEEPALIVE_CHANNEL_ID,
            "agyd 后台守护保活",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "保持 agyd 客户端与 Root 守护进程在后台稳定运行"
            setShowBadge(false)
        }
        val liveFocus = NotificationChannel(
            LIVE_CHANNEL_ID,
            "agyd 实时状态与焦点通知",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "实时展示 AI 思考、工具执行进度、一键急停与高危审批操作"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(keepAlive)
        nm.createNotificationChannel(liveFocus)
    }

    private fun openAppPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionPendingIntent(
        requestCode: Int,
        action: String,
        approvalId: String? = null
    ): PendingIntent {
        val intent = Intent(this, DaemonKeepAliveService::class.java).apply {
            this.action = action
            if (approvalId != null) putExtra(EXTRA_APPROVAL_ID, approvalId)
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildKeepAliveNotification(title: String, statusText: String): Notification {
        return Notification.Builder(this, KEEPALIVE_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "结束保活",
                    serviceActionPendingIntent(204, ACTION_STOP_KEEP_ALIVE)
                ).build()
            )
            .build()
    }

    private fun buildLiveFocusNotification(snap: LiveSnapshot): Notification {
        val builder = Notification.Builder(this, snap.channelId)
            .setContentTitle(snap.title)
            .setContentText(snap.body)
            .setSubText("agyd")
            .setTicker(snap.ticker)
            .setSmallIcon(
                if (snap.isApproval) android.R.drawable.ic_dialog_alert
                else android.R.drawable.stat_notify_sync
            )
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(!snap.isApproval)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(
                if (snap.isApproval) Notification.CATEGORY_CALL
                else Notification.CATEGORY_PROGRESS
            )
            .setStyle(Notification.BigTextStyle().bigText(snap.body))

        if (snap.isActive) {
            builder.setProgress(0, 0, true)
            val started = snap.startedAtMs
            if (started != null && started > 0L) {
                builder.setWhen(started)
                builder.setShowWhen(true)
                builder.setUsesChronometer(true)
            }
        }

        // Direct interactive notification actions
        if (snap.isApproval && !snap.approvalId.isNullOrBlank()) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_send),
                    "允许",
                    serviceActionPendingIntent(201, ACTION_APPROVE, snap.approvalId)
                ).build()
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "拒绝",
                    serviceActionPendingIntent(202, ACTION_DENY, snap.approvalId)
                ).build()
            )
        } else if (snap.isActive) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "急停",
                    serviceActionPendingIntent(203, ACTION_EMERGENCY_STOP)
                ).build()
            )
        }

        // Android 16+ Live Update / Promoted Ongoing + Xiaomi HyperOS Focus Notification extras
        val extras = Bundle().apply {
            // Android 16 Promoted Ongoing (Live Update status chip)
            putBoolean("android.requestPromotedOngoing", true)
            // Xiaomi HyperOS Focus Notification (焦点通知) metadata
            putBoolean("miui.focus.enable", true)
            putString("miui.focus.ticker", snap.chipText)
            val focusParam = JSONObject().apply {
                put(
                    "param_v2",
                    JSONObject().apply {
                        put("protocol", 1)
                        put("enableFloat", snap.isApproval)
                        put("updatable", true)
                        put("ticker", snap.chipText)
                        put(
                            "baseInfo",
                            JSONObject().apply {
                                put("type", 1)
                                put("title", snap.title)
                                put("content", snap.body)
                                put("colorTitle", snap.accentHex)
                            }
                        )
                    }
                )
            }
            putString("miui.focus.param", focusParam.toString())
        }
        builder.addExtras(extras)

        // Best-effort Android 16 setShortCriticalText via reflection (safe on API < 36)
        runCatching {
            val method = Notification.Builder::class.java.getMethod(
                "setShortCriticalText",
                CharSequence::class.java
            )
            method.invoke(builder, snap.chipText.take(12))
        }

        return builder.build()
    }

    private fun snapshotForState(st: AgydUiState): Pair<String, LiveSnapshot?> {
        val modelLabel = st.sessionConfig.currentModelName
            ?: st.sessionConfig.currentModelValue
            ?: "agyd"
        val liveEnabled = st.preferences.liveNotificationEnabled

        val keepAliveSummary = when {
            st.pendingApprovals.isNotEmpty() ->
                "待审批：${st.pendingApprovals.first().toolName}"
            st.activeTurn.isActive ->
                "正在运行 · $modelLabel"
            st.connectionState == DaemonConnectionState.CONNECTED ->
                "守护进程在线 · $modelLabel"
            st.connectionState == DaemonConnectionState.CONNECTING ->
                "正在重连 agyd 守护进程…"
            else ->
                "等待连接 agyd 守护进程"
        }

        if (!liveEnabled) {
            return keepAliveSummary to null
        }

        val approval = st.pendingApprovals.firstOrNull()
        if (approval != null) {
            return keepAliveSummary to LiveSnapshot(
                channelId = LIVE_CHANNEL_ID,
                title = "需要审批 · ${approval.toolName}",
                body = approval.summary.ifBlank { "高危操作等待人工确认，可直接点击允许或拒绝" },
                ticker = "待审批：${approval.toolName}",
                chipText = "待审批",
                isActive = false,
                isApproval = true,
                approvalId = approval.approvalId,
                accentHex = "#F59E0B"
            )
        }

        if (st.activeTurn.isActive) {
            val startedAt = st.activeTurn.startedAtMs ?: System.currentTimeMillis()
            val live = when (st.modelPhase) {
                ModelActivityPhase.THINKING -> LiveSnapshot(
                    channelId = LIVE_CHANNEL_ID,
                    title = "思考中 · $modelLabel",
                    body = "正在进行深度推理，可随时点击急停中断",
                    ticker = "思考中 · $modelLabel",
                    chipText = "思考中",
                    isActive = true,
                    isApproval = false,
                    startedAtMs = startedAt,
                    accentHex = "#8B5CF6"
                )
                ModelActivityPhase.TOOL_CALLING -> {
                    val tool = st.activeToolTitle
                        ?: st.activeTurn.activeTool
                        ?: "终端 / 工具"
                    LiveSnapshot(
                        channelId = LIVE_CHANNEL_ID,
                        title = "调用工具 · $tool",
                        body = "$modelLabel 正在执行操作",
                        ticker = "工具：$tool",
                        chipText = "工具执行",
                        isActive = true,
                        isApproval = false,
                        startedAtMs = startedAt,
                        accentHex = "#38BDF8"
                    )
                }
                ModelActivityPhase.COMPACTING -> LiveSnapshot(
                    channelId = LIVE_CHANNEL_ID,
                    title = "压缩上下文 · $modelLabel",
                    body = "正在整理对话上下文以节省窗口空间…",
                    ticker = "压缩上下文",
                    chipText = "压缩中",
                    isActive = true,
                    isApproval = false,
                    startedAtMs = startedAt,
                    accentHex = "#A855F7"
                )
                ModelActivityPhase.RESPONDING -> LiveSnapshot(
                    channelId = LIVE_CHANNEL_ID,
                    title = "生成回复 · $modelLabel",
                    body = "正在流式输出回复，点击返回查看详情",
                    ticker = "生成中 · $modelLabel",
                    chipText = "生成中",
                    isActive = true,
                    isApproval = false,
                    startedAtMs = startedAt,
                    accentHex = "#6366F1"
                )
                else -> LiveSnapshot(
                    channelId = LIVE_CHANNEL_ID,
                    title = "处理中 · $modelLabel",
                    body = "等待任务完成，点击返回查看详情",
                    ticker = "等待中 · $modelLabel",
                    chipText = "处理中",
                    isActive = true,
                    isApproval = false,
                    startedAtMs = startedAt,
                    accentHex = "#6366F1"
                )
            }
            return keepAliveSummary to live
        }

        return keepAliveSummary to null
    }

    private fun observeState() {
        val app = application as? AgydApplication ?: return
        val vm = app.container.viewModel
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        var lastKeepAlive = ""
        var lastLive: LiveSnapshot? = null

        serviceScope.launch {
            vm.state.collectLatest { st ->
                if (!st.preferences.backgroundKeepAliveEnabled) {
                    stopKeepAliveNow()
                    return@collectLatest
                }
                val (keepAliveText, liveSnap) = snapshotForState(st)
                if (keepAliveText != lastKeepAlive) {
                    lastKeepAlive = keepAliveText
                    nm.notify(
                        NOTIFICATION_ID,
                        buildKeepAliveNotification("agyd Root 守护已就绪", keepAliveText)
                    )
                }
                if (liveSnap != lastLive) {
                    lastLive = liveSnap
                    if (liveSnap != null) {
                        nm.notify(LIVE_NOTIFICATION_ID, buildLiveFocusNotification(liveSnap))
                    } else {
                        nm.cancel(LIVE_NOTIFICATION_ID)
                    }
                }
            }
        }
    }
}
