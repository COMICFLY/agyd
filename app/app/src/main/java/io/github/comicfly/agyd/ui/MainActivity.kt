package io.github.comicfly.agyd.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import io.github.comicfly.agyd.AgydApplication
import io.github.comicfly.agyd.runtime.DaemonKeepAliveService
import io.github.comicfly.agyd.runtime.LiveStatusNotificationManager
import io.github.comicfly.agyd.state.AgydEffect
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydViewModel
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.GlassTierResolver
import io.github.comicfly.agyd.ui.screens.AboutScreen
import io.github.comicfly.agyd.ui.screens.ChatScreen
import io.github.comicfly.agyd.ui.screens.ExtensionsScreen
import io.github.comicfly.agyd.ui.screens.OnboardingScreen
import io.github.comicfly.agyd.ui.screens.SettingsScreen
import io.github.comicfly.agyd.ui.screens.TokenHeatmapScreen
import io.github.comicfly.agyd.ui.screens.UpdatesScreen
import io.github.comicfly.agyd.ui.theme.AgydTheme

class MainActivity : ComponentActivity() {

    private lateinit var vm: AgydViewModel
    private lateinit var liveNotifications: LiveStatusNotificationManager
    private var pendingInstallApkPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as AgydApplication).container
        vm = container.viewModel
        liveNotifications = container.liveNotificationManager
        liveNotifications.ensureStarted()
        handlePairingIntent(intent)

        setContent {
            val state by vm.state.collectAsState()
            val liveCapabilities by liveNotifications.capabilities.collectAsState()
            val prefs = state.preferences

            val glassPolicy = remember(
                prefs.glassTierOverride,
                prefs.powerSaveDegrade,
                prefs.topBarProgressiveBlur,
                prefs.glassRefractionEnabled
            ) {
                GlassTierResolver.resolveForContext(
                    context = this,
                    powerSaveDegradeEnabled = prefs.powerSaveDegrade,
                    override = prefs.glassTierOverride,
                    topBarProgressiveBlur = prefs.topBarProgressiveBlur,
                    glassRefractionEnabled = prefs.glassRefractionEnabled
                )
            }

            LaunchedEffect(Unit) {
                vm.effects.collect { effect ->
                    when (effect) {
                        is AgydEffect.OpenCustomTab -> openCustomTab(effect.url)
                        is AgydEffect.ToggleKeepAliveService -> {
                            if (effect.enabled) {
                                DaemonKeepAliveService.start(this@MainActivity)
                            } else {
                                DaemonKeepAliveService.stop(this@MainActivity)
                            }
                        }
                        is AgydEffect.ShareDiagnostics -> shareRedactedDiagnostics(effect.jsonPayload)
                        is AgydEffect.InstallApkFile -> installApkFile(effect.filePath)
                    }
                }
            }

            BackHandler(
                enabled = state.destination == AppDestination.SETTINGS ||
                    state.destination == AppDestination.UPDATES ||
                    state.destination == AppDestination.ABOUT ||
                    state.destination == AppDestination.EXTENSIONS ||
                    state.destination == AppDestination.TOKEN_HEATMAP ||
                    (state.destination == AppDestination.ONBOARDING && prefs.onboardingCompleted)
            ) {
                val target = if (state.destination == AppDestination.UPDATES ||
                    state.destination == AppDestination.ABOUT
                ) {
                    AppDestination.SETTINGS
                } else {
                    AppDestination.CHAT
                }
                vm.dispatch(AgydIntent.Navigate(target))
            }

            AgydTheme {
                AnimatedContent(
                    targetState = state.destination,
                    transitionSpec = {
                        val slideSpring = spring<IntOffset>(
                            dampingRatio = 0.88f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                        val exitTween = tween<IntOffset>(
                            durationMillis = 240,
                            easing = FastOutSlowInEasing
                        )
                        when {
                            targetState == AppDestination.SETTINGS ||
                                targetState == AppDestination.UPDATES ||
                                targetState == AppDestination.ABOUT ||
                                targetState == AppDestination.EXTENSIONS ||
                                targetState == AppDestination.TOKEN_HEATMAP ||
                                targetState == AppDestination.REMOTE_WEB -> {
                                (slideInHorizontally(slideSpring) { (it * 0.30f).toInt() } +
                                    scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.96f) +
                                    fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(exitTween) { -(it * 0.12f).toInt() } +
                                        scaleOut(tween(240), targetScale = 0.97f) +
                                        fadeOut(tween(180)))
                            }
                            ((initialState == AppDestination.UPDATES || initialState == AppDestination.ABOUT) &&
                                targetState == AppDestination.SETTINGS) ||
                                ((initialState == AppDestination.SETTINGS ||
                                    initialState == AppDestination.UPDATES ||
                                    initialState == AppDestination.ABOUT ||
                                    initialState == AppDestination.EXTENSIONS ||
                                    initialState == AppDestination.TOKEN_HEATMAP ||
                                    initialState == AppDestination.REMOTE_WEB) &&
                                    targetState == AppDestination.CHAT) -> {
                                (slideInHorizontally(slideSpring) { -(it * 0.12f).toInt() } +
                                    scaleIn(tween(260, easing = FastOutSlowInEasing), initialScale = 0.97f) +
                                    fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(exitTween) { (it * 0.30f).toInt() } +
                                        scaleOut(tween(220), targetScale = 0.96f) +
                                        fadeOut(tween(180)))
                            }
                            targetState == AppDestination.ONBOARDING -> {
                                (slideInVertically(slideSpring) { (it * 0.10f).toInt() } +
                                    fadeIn(tween(240))) togetherWith
                                    fadeOut(tween(180))
                            }
                            else -> {
                                fadeIn(tween(240)) togetherWith
                                    (slideOutVertically(exitTween) { (it * 0.08f).toInt() } +
                                        fadeOut(tween(180)))
                            }
                        }
                    },
                    label = "agyd-destination-transition"
                ) { destination ->
                    when (destination) {
                        AppDestination.ONBOARDING -> OnboardingScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                        AppDestination.CHAT, AppDestination.REMOTE_WEB -> ChatScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                        AppDestination.SETTINGS -> SettingsScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            liveCapabilities = liveCapabilities,
                            onIntent = vm::dispatch,
                            onOpenBatteryWhitelist = ::openBatteryOptimizationWhitelist,
                            onRequestNotificationPermission = ::requestNotificationPermissionIfNeeded,
                            onOpenLiveNotificationSettings = ::openPromotedNotificationSettings,
                            onSendTestLiveNotification = ::sendTestLiveNotification,
                            onSendTestApprovalNotification = ::sendTestApprovalNotification
                        )
                        AppDestination.UPDATES -> UpdatesScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                        AppDestination.ABOUT -> AboutScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                        AppDestination.EXTENSIONS -> ExtensionsScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                        AppDestination.TOKEN_HEATMAP -> TokenHeatmapScreen(
                            state = state,
                            glassPolicy = glassPolicy,
                            onIntent = vm::dispatch
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::liveNotifications.isInitialized) {
            liveNotifications.onAppResumed()
        }
        if (::vm.isInitialized) {
            vm.dispatch(AgydIntent.EnsureConnected)
        }
        val pendingApk = pendingInstallApkPath
        if (pendingApk != null && packageManager.canRequestPackageInstalls()) {
            pendingInstallApkPath = null
            installApkFile(pendingApk)
        }
    }

    override fun onStop() {
        super.onStop()
        if (::liveNotifications.isInitialized) {
            liveNotifications.onAppBackgrounded()
        }
        if (::vm.isInitialized) {
            vm.dispatch(AgydIntent.OnAppBackgrounded)
        }
    }

    private fun openCustomTab(url: String) {
        val uri = Uri.parse(url)
        val launched = runCatching {
            val customTabs = CustomTabsIntent.Builder().build()
            customTabs.launchUrl(this, uri)
        }
        if (launched.isFailure) {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }

    private fun openPromotedNotificationSettings() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
            return
        }
        val candidates = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 36) {
                add(
                    Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    }
                )
            }
            add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        }
        for (intent in candidates) {
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        Toast.makeText(this, "无法打开系统通知设置", Toast.LENGTH_SHORT).show()
    }

    private fun sendTestLiveNotification() {
        if (!::liveNotifications.isInitialized) return
        requestNotificationPermissionIfNeeded()
        val message = liveNotifications.triggerTestDemo()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun sendTestApprovalNotification() {
        if (!::liveNotifications.isInitialized) return
        requestNotificationPermissionIfNeeded()
        val message = liveNotifications.triggerTestApprovalDemo()
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationWhitelist() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        val launched = runCatching { startActivity(intent) }
        if (launched.isFailure) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun shareRedactedDiagnostics(jsonPayload: String) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "agyd redacted diagnostics")
            putExtra(Intent.EXTRA_TEXT, jsonPayload)
        }
        startActivity(Intent.createChooser(share, getString(io.github.comicfly.agyd.R.string.share_diagnostics_chooser)))
    }

    private fun installApkFile(filePath: String) {
        val apkFile = File(filePath)
        if (!apkFile.exists()) {
            Toast.makeText(this, "安装包不存在，请重新下载", Toast.LENGTH_SHORT).show()
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            pendingInstallApkPath = filePath
            Toast.makeText(this, "请允许「安装未知应用」权限", Toast.LENGTH_LONG).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(permIntent) }
            return
        }
        pendingInstallApkPath = null
        val contentUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(installIntent) }.onFailure { err ->
            Toast.makeText(this, "无法打开安装界面：${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePairingIntent(intent)
    }

    private fun handlePairingIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme.equals("agyd", ignoreCase = true) &&
            data.host.equals("pair", ignoreCase = true)
        ) {
            vm.dispatch(AgydIntent.ApplyRemotePairingUri(data.toString(), autoSwitchToRemotePc = true))
            Toast.makeText(this, "已识别远程 PC 配对二维码，正在连接...", Toast.LENGTH_SHORT).show()
        }
    }
}
