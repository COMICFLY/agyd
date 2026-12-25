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
import android.os.IBinder
import io.github.comicfly.agyd.AgydApplication
import io.github.comicfly.agyd.R
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Lightweight Foreground Service dedicated exclusively to keeping the agyd process alive
 * in the background when the user enables "后台保活".
 *
 * Live task progress, emergency stop, and inline approvals are handled independently by
 * [LiveStatusNotificationManager] so they continue to work even when keep-alive is turned off.
 */
class DaemonKeepAliveService : Service() {

    companion object {
        private const val KEEPALIVE_CHANNEL_ID = "agyd_daemon_keepalive"
        private const val NOTIFICATION_ID = 1043
        private const val ACTION_STOP_KEEP_ALIVE = "io.github.comicfly.agyd.action.STOP_KEEP_ALIVE"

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

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val initial = buildKeepAliveNotification("agyd 后台运行中", "正在连接…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }
        (application as? AgydApplication)?.container?.liveNotificationManager?.ensureStarted()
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
        return START_STICKY
    }

    private fun stopKeepAliveNow() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val keepAlive = NotificationChannel(
            KEEPALIVE_CHANNEL_ID,
            "后台保活",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "保持 agyd 在后台稳定运行"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(keepAlive)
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

    private fun stopKeepAlivePendingIntent(): PendingIntent {
        val intent = Intent(this, DaemonKeepAliveService::class.java).apply {
            action = ACTION_STOP_KEEP_ALIVE
        }
        return PendingIntent.getService(
            this,
            204,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildKeepAliveNotification(title: String, statusText: String): Notification {
        return Notification.Builder(this, KEEPALIVE_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_stat_agyd)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notif_stop),
                    "结束保活",
                    stopKeepAlivePendingIntent()
                ).build()
            )
            .build()
    }

    private fun observeState() {
        val app = application as? AgydApplication ?: return
        val vm = app.container.viewModel
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        serviceScope.launch {
            vm.state
                .map { st ->
                    st.preferences.backgroundKeepAliveEnabled to formatKeepAliveSummary(st)
                }
                .distinctUntilChanged()
                .collectLatest { (keepAliveEnabled, summary) ->
                    if (!keepAliveEnabled) {
                        stopKeepAliveNow()
                        return@collectLatest
                    }
                    runCatching {
                        nm.notify(
                            NOTIFICATION_ID,
                            buildKeepAliveNotification("agyd 后台运行中", summary)
                        )
                    }
                }
        }
    }
}
