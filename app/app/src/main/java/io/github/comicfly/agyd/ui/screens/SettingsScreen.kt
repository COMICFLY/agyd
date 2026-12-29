package io.github.comicfly.agyd.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.comicfly.agyd.BuildConfig
import io.github.comicfly.agyd.R
import io.github.comicfly.agyd.data.prefs.RiskPolicyMode
import io.github.comicfly.agyd.data.prefs.UpdateChannel
import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import io.github.comicfly.agyd.runtime.LiveNotificationCapabilities
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydDialogCard
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydInputField
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.glass.AgydSectionLabel
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.glass.GlassTier
import io.github.comicfly.agyd.ui.glass.GlassTierOverride
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    liveCapabilities: LiveNotificationCapabilities,
    onIntent: (AgydIntent) -> Unit,
    onOpenBatteryWhitelist: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenLiveNotificationSettings: () -> Unit,
    onSendTestLiveNotification: () -> Unit,
    onSendTestApprovalNotification: () -> Unit
) {
    val prefs = state.preferences
    var showAccountDialog by remember { mutableStateOf(false) }
    var showRemoteAccountDialog by remember { mutableStateOf(false) }
    var showRemoteDaemonDialog by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showFullSuWarningDialog by remember { mutableStateOf(false) }

    val riskOptions = listOf(
        "每次询问（推荐）",
        "会话内自动（保留高危拦截）",
        "全 su 权限（免审批，高危）"
    )
    val glassOptions = listOf(
        "自动",
        "高画质",
        "标准",
        "省电（关闭模糊）"
    )
    val effectiveTierLabel = when (glassPolicy.effectiveTier) {
        GlassTier.HIGH -> "高画质"
        GlassTier.MEDIUM -> "标准"
        GlassTier.LOW -> "省电"
    }

    // Keep Miuix Scaffold (with no topBar) so OverlayDropdownPreference has an active Miuix popupHost.
    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0)
    ) { _ ->
        AgydBackdropHost(
            policy = glassPolicy,
            modifier = Modifier.fillMaxSize()
        ) { backdropModifier ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(backdropModifier)
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(modifier = Modifier.height(66.dp))

                // 0. 账号与登录
                AgydSectionLabel(text = "账号与登录")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        val localAuthSummary = when {
                            prefs.useGeminiApiKeyMode && prefs.geminiApiKey.isNotBlank() ->
                                "API Key 已配置"
                            prefs.useGeminiApiKeyMode ->
                                "API Key 模式 · 未填写"
                            else ->
                                "Google 账号"
                        }
                        ArrowPreference(
                            title = "本地账号与 API",
                            summary = localAuthSummary,
                            onClick = { showAccountDialog = true }
                        )
                        ArrowPreference(
                            title = "远程 PC 节点（agyd WS/ACP）",
                            summary = when {
                                prefs.remoteDaemonUrl.isBlank() -> "未配置 · 点击设置远程电脑 agyd 地址与 Token"
                                prefs.isRemotePcDaemon -> "当前已启用 · ${prefs.remoteDaemonUrl}"
                                else -> "已配置 · ${prefs.remoteDaemonUrl}"
                            },
                            onClick = { showRemoteDaemonDialog = true }
                        )
                        ArrowPreference(
                            title = "远程控制账号",
                            summary = if (state.remoteHasCredentials) {
                                "已登录 · ${state.remoteInstances.size} 台主机"
                            } else {
                                "未登录 · 点击登录以连接远程主机"
                            },
                            onClick = {
                                if (state.remoteHasCredentials) {
                                    showRemoteAccountDialog = true
                                } else {
                                    onIntent(AgydIntent.SetShowRemoteLoginDialog(true))
                                }
                            }
                        )
                    }
                }

                // 1. 后台与通知
                AgydSectionLabel(text = "后台与通知")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SwitchPreference(
                            title = "后台保活",
                            summary = if (prefs.backgroundKeepAliveEnabled) {
                                state.keepAliveStatus ?: "保持本地与远程任务在后台持续实时更新，可在通知栏随时关闭"
                            } else {
                                "已关闭（关闭后远程任务在后台可能被系统挂起）"
                            },
                            checked = prefs.backgroundKeepAliveEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) onRequestNotificationPermission()
                                onIntent(AgydIntent.SetBackgroundKeepAliveEnabled(enabled))
                            }
                        )
                        SwitchPreference(
                            title = "实时状态通知",
                            summary = if (prefs.liveNotificationEnabled) {
                                "在状态栏与通知栏实时展示本地/远程进度、一键停止与快捷确认"
                            } else {
                                "已关闭"
                            },
                            checked = prefs.liveNotificationEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) onRequestNotificationPermission()
                                onIntent(AgydIntent.SetLiveNotificationEnabled(enabled))
                            }
                        )
                        ArrowPreference(
                            title = if (liveCapabilities.android16Supported) {
                                "实时更新权限"
                            } else {
                                "系统通知权限"
                            },
                            summary = liveCapabilities.statusSummary(),
                            onClick = onOpenLiveNotificationSettings
                        )
                        if (prefs.liveNotificationEnabled) {
                            ArrowPreference(
                                title = "发送测试实时通知",
                                summary = "模拟思考、命令、挂起等待、编辑文件与完成提醒",
                                onClick = onSendTestLiveNotification
                            )
                            ArrowPreference(
                                title = "测试审批与快捷回复",
                                summary = "弹出批准通知，测试同步选项点击与直接打字回复",
                                onClick = onSendTestApprovalNotification
                            )
                        }
                        ArrowPreference(
                            title = "电池优化白名单",
                            summary = "允许后台无限制运行",
                            onClick = onOpenBatteryWhitelist
                        )
                    }
                }

                // 2. 安全与环境
                AgydSectionLabel(text = "安全与环境")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        val selectedRiskIdx = when (prefs.riskPolicyMode) {
                            RiskPolicyMode.ASK -> 0
                            RiskPolicyMode.AUTO_INTERACTIVE -> 1
                            RiskPolicyMode.FULL_SU -> 2
                        }
                        OverlayDropdownPreference(
                            title = "操作审批策略",
                            summary = when (prefs.riskPolicyMode) {
                                RiskPolicyMode.FULL_SU ->
                                    "当前会话已开启全 su 权限；新建会话或重启后自动恢复询问"
                                RiskPolicyMode.AUTO_INTERACTIVE ->
                                    "常规交互自动放行，银行/支付/Root 管理器与高危命令仍强制拦截"
                                RiskPolicyMode.ASK ->
                                    "每次交互与高危命令均需人工确认（默认推荐）"
                            },
                            items = riskOptions,
                            selectedIndex = selectedRiskIdx,
                            onSelectedIndexChange = { idx ->
                                when (idx) {
                                    0 -> onIntent(AgydIntent.SetRiskPolicyMode(RiskPolicyMode.ASK))
                                    1 -> onIntent(AgydIntent.SetRiskPolicyMode(RiskPolicyMode.AUTO_INTERACTIVE))
                                    else -> {
                                        if (prefs.riskPolicyMode != RiskPolicyMode.FULL_SU) {
                                            showFullSuWarningDialog = true
                                        }
                                    }
                                }
                            }
                        )
                        ArrowPreference(
                            title = "网络代理",
                            summary = listOf(prefs.httpProxy, prefs.httpsProxy, prefs.allProxy)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                                .ifBlank { "直连" },
                            onClick = { showProxyDialog = true }
                        )
                    }
                }

                // 3. 显示
                AgydSectionLabel(text = "显示")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        val selectedGlassIdx = when (prefs.glassTierOverride) {
                            GlassTierOverride.AUTO -> 0
                            GlassTierOverride.HIGH -> 1
                            GlassTierOverride.MEDIUM -> 2
                            GlassTierOverride.LOW -> 3
                        }
                        OverlayDropdownPreference(
                            title = "液态玻璃效果",
                            summary = "当前生效：$effectiveTierLabel",
                            items = glassOptions,
                            selectedIndex = selectedGlassIdx,
                            onSelectedIndexChange = { idx ->
                                val ov = when (idx) {
                                    1 -> GlassTierOverride.HIGH
                                    2 -> GlassTierOverride.MEDIUM
                                    3 -> GlassTierOverride.LOW
                                    else -> GlassTierOverride.AUTO
                                }
                                onIntent(AgydIntent.SetGlassOverride(ov))
                            }
                        )
                    }
                }

                // 4. 诊断与关于
                AgydSectionLabel(text = "诊断与关于")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SwitchPreference(
                            title = "调试日志",
                            summary = "默认关闭，仅排查问题时开启",
                            checked = prefs.enableWireLog,
                            onCheckedChange = { onIntent(AgydIntent.SetWireLog(it)) }
                        )
                        ArrowPreference(
                            title = "检查更新",
                            summary = when {
                                state.isCheckingUpdates -> "正在检查更新…"
                                state.appUpdateInfo?.hasUpdate == true || state.agyUpdateInfo?.hasUpdate == true -> {
                                    val parts = buildList {
                                        if (state.appUpdateInfo?.hasUpdate == true) {
                                            add("agyd ${state.appUpdateInfo.latestVersion}")
                                        }
                                        if (state.agyUpdateInfo?.hasUpdate == true) {
                                            add("agy ${state.agyUpdateInfo.latestVersion}")
                                        }
                                    }
                                    "有新版本：${parts.joinToString(" · ")}"
                                }
                                else -> "v${BuildConfig.VERSION_NAME}"
                            },
                            onClick = {
                                onIntent(AgydIntent.Navigate(AppDestination.UPDATES))
                            }
                        )
                        ArrowPreference(
                            title = "导出诊断信息",
                            summary = "自动隐藏敏感信息，便于反馈问题",
                            onClick = { onIntent(AgydIntent.ExportDiagnostics) }
                        )
                        ArrowPreference(
                            title = "关于 agyd",
                            summary = "v${BuildConfig.VERSION_NAME} · 软件介绍与开源仓库",
                            onClick = { onIntent(AgydIntent.Navigate(AppDestination.ABOUT)) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            AgydFloatingGlassHeader(
                title = "设置",
                modifier = Modifier.align(Alignment.TopCenter),
                onBack = { onIntent(AgydIntent.Navigate(AppDestination.CHAT)) }
            )
        }
    }

    if (showAccountDialog) {
        SettingsAccountAndApiDialog(
            state = state,
            onStartOfficialLogin = { onIntent(AgydIntent.StartOfficialLogin) },
            onSubmitAuthCode = { onIntent(AgydIntent.SubmitManualAuthCode(it)) },
            onToggleApiKeyMode = { onIntent(AgydIntent.SaveGeminiApiKeyMode(it)) },
            onSaveApiKey = { onIntent(AgydIntent.SaveGeminiApiKey(it)) },
            onDismiss = { showAccountDialog = false }
        )
    }

    if (showRemoteAccountDialog) {
        Dialog(onDismissRequest = { showRemoteAccountDialog = false }) {
            AgydDialogCard {
                Text(
                    text = "远程控制账号",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                Text(
                    text = "当前已登录 Google 账号（共发现 ${state.remoteInstances.size} 台主机）。如需更换账号，可重新登录或退出当前账号。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                AgydPrimaryButton(
                    text = "重新登录",
                    onClick = {
                        showRemoteAccountDialog = false
                        onIntent(AgydIntent.SetShowRemoteLoginDialog(true))
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgydSecondaryButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = { showRemoteAccountDialog = false },
                        modifier = Modifier.weight(1f)
                    )
                    AgydSecondaryButton(
                        text = "退出登录",
                        onClick = {
                            showRemoteAccountDialog = false
                            onIntent(AgydIntent.SignOutRemote)
                        },
                        destructive = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (state.showRemoteLoginDialog) {
        GoogleCredentialLoginDialog(
            onCredentialsCaptured = { onIntent(AgydIntent.OnRemoteCredentialsCaptured) },
            onDismiss = { onIntent(AgydIntent.SetShowRemoteLoginDialog(false)) }
        )
    }

    if (showRemoteDaemonDialog) {
        RemoteDaemonConfigDialog(
            url = prefs.remoteDaemonUrl,
            token = prefs.remoteDaemonToken,
            workDir = prefs.remoteDaemonWorkDir,
            isTesting = state.isTestingRemoteDaemon,
            testStatus = state.remoteDaemonTestStatus,
            onScanPairingUri = { rawUri ->
                onIntent(AgydIntent.ApplyRemotePairingUri(rawUri, autoSwitchToRemotePc = true))
                showRemoteDaemonDialog = false
            },
            onTest = { u, t -> onIntent(AgydIntent.TestRemoteDaemonConnection(u, t)) },
            onSave = { u, t, wd ->
                onIntent(AgydIntent.SaveRemoteDaemonConfig(u, t, wd))
                showRemoteDaemonDialog = false
            },
            onDismiss = { showRemoteDaemonDialog = false }
        )
    }

    if (showProxyDialog) {
        ProxyEditDialog(
            http = prefs.httpProxy,
            https = prefs.httpsProxy,
            all = prefs.allProxy,
            onSave = { h, hs, a ->
                onIntent(AgydIntent.SetProxy(h, hs, a))
                showProxyDialog = false
            },
            onDismiss = { showProxyDialog = false }
        )
    }

    if (showFullSuWarningDialog) {
        Dialog(onDismissRequest = { showFullSuWarningDialog = false }) {
            AgydDialogCard {
                Text(
                    text = "高危权限警告",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = Color(0xFFEF4444)
                )
                Text(
                    text = "开启「全 su 权限」后，所有操作（包括高危系统命令、文件修改与应用管理）都将自动执行，不再弹窗确认。\n\n误操作可能导致数据丢失或系统异常，请谨慎开启。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgydSecondaryButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = { showFullSuWarningDialog = false },
                        modifier = Modifier.weight(1f)
                    )
                    AgydSecondaryButton(
                        text = "确认开启",
                        onClick = {
                            showFullSuWarningDialog = false
                            onIntent(AgydIntent.SetRiskPolicyMode(RiskPolicyMode.FULL_SU))
                        },
                        destructive = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsAccountAndApiDialog(
    state: AgydUiState,
    onStartOfficialLogin: () -> Unit,
    onSubmitAuthCode: (String) -> Unit,
    onToggleApiKeyMode: (Boolean) -> Unit,
    onSaveApiKey: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var authCode by remember { mutableStateOf("") }
    var apiKeyDraft by remember(state.preferences.geminiApiKey) {
        mutableStateOf(state.preferences.geminiApiKey)
    }

    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard(
            modifier = Modifier.verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "本地账号与 API",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = MiuixTheme.colorScheme.onSurface
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "×",
                        fontSize = 16.sp,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                }
            }

            Text(
                text = "Google 账号登录",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            AgydPrimaryButton(
                text = stringResource(R.string.onboarding_btn_official_login),
                onClick = onStartOfficialLogin,
                modifier = Modifier.fillMaxWidth()
            )
            state.loginStatusText?.let { status ->
                Text(
                    text = status,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
            AgydInputField(
                value = authCode,
                onValueChange = { authCode = it },
                placeholder = stringResource(R.string.onboarding_auth_code_label)
            )
            AgydSecondaryButton(
                text = stringResource(R.string.onboarding_btn_submit_code),
                onClick = {
                    if (authCode.isNotBlank()) {
                        onSubmitAuthCode(authCode)
                        authCode = ""
                    }
                },
                enabled = authCode.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "自定义 API Key",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 4.dp)
            )
            SwitchPreference(
                title = stringResource(R.string.onboarding_api_key_mode_title),
                summary = stringResource(R.string.onboarding_api_key_mode_summary),
                checked = state.preferences.useGeminiApiKeyMode,
                onCheckedChange = onToggleApiKeyMode
            )
            AgydInputField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = "API Key",
                placeholder = "AIza..."
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(
                    text = stringResource(R.string.common_close),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                AgydPrimaryButton(
                    text = "保存 API Key",
                    onClick = { onSaveApiKey(apiKeyDraft) },
                    modifier = Modifier.weight(1.2f)
                )
            }
        }
    }
}

@Composable
private fun ProxyEditDialog(
    http: String,
    https: String,
    all: String,
    onSave: (String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var h by remember { mutableStateOf(http) }
    var hs by remember { mutableStateOf(https) }
    var a by remember { mutableStateOf(all) }

    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(text = stringResource(R.string.settings_proxy_dialog_title), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            AgydInputField(value = h, onValueChange = { h = it }, label = "HTTP_PROXY", placeholder = "http://127.0.0.1:7890")
            AgydInputField(value = hs, onValueChange = { hs = it }, label = "HTTPS_PROXY", placeholder = "http://127.0.0.1:7890")
            AgydInputField(value = a, onValueChange = { a = it }, label = "ALL_PROXY", placeholder = "socks5://127.0.0.1:7890")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(text = stringResource(R.string.common_cancel), onClick = onDismiss, modifier = Modifier.weight(1f))
                AgydPrimaryButton(
                    text = stringResource(R.string.common_save),
                    onClick = { onSave(h, hs, a) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RemoteDaemonConfigDialog(
    url: String,
    token: String,
    workDir: String,
    isTesting: Boolean,
    testStatus: String?,
    onScanPairingUri: (String) -> Unit,
    onTest: (String, String) -> Unit,
    onSave: (String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var urlDraft by remember(url) { mutableStateOf(url) }
    var tokenDraft by remember(token) { mutableStateOf(token) }
    var workDirDraft by remember(workDir) { mutableStateOf(workDir) }
    var localHint by remember { mutableStateOf<String?>(null) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    val qrLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = com.journeyapps.barcodescanner.ScanContract()
    ) { result ->
        val raw = result.contents?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            onScanPairingUri(raw)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(
                text = "远程 PC 节点（agyd WS/ACP）",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = MiuixTheme.colorScheme.onSurface
            )
            Text(
                text = "打开电脑端 agyd 托盘管理面板，扫描配对二维码即可自动填入地址与密钥并连接。",
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydPrimaryButton(
                    text = "扫码配对",
                    onClick = {
                        val opts = com.journeyapps.barcodescanner.ScanOptions().apply {
                            setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                            setPrompt("对准电脑 agyd WebUI 的配对二维码")
                            setBeepEnabled(false)
                            setOrientationLocked(true)
                        }
                        qrLauncher.launch(opts)
                    },
                    modifier = Modifier.weight(1f)
                )
                AgydSecondaryButton(
                    text = "粘贴配对链接",
                    onClick = {
                        val clip = clipboardManager.getText()?.text?.trim().orEmpty()
                        if (clip.startsWith("agyd://pair", ignoreCase = true)) {
                            onScanPairingUri(clip)
                        } else {
                            localHint = "剪贴板中未检测到 agyd://pair 配对链接"
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            AgydInputField(
                value = urlDraft,
                onValueChange = { urlDraft = it },
                label = "WebSocket 地址（wss:// 或 ws://）",
                placeholder = "输入远程 PC 的 wss:// 或 ws:// 地址"
            )
            AgydInputField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                label = "Bearer Token",
                placeholder = "扫码自动填充，或手动粘贴 Token"
            )
            AgydInputField(
                value = workDirDraft,
                onValueChange = { workDirDraft = it },
                label = "电脑端默认工作目录（可选）",
                placeholder = "输入电脑端项目目录路径"
            )
            val statusText = localHint ?: testStatus
            if (!statusText.isNullOrBlank()) {
                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    color = if (statusText.startsWith("连接成功") || statusText.startsWith("扫码配对成功")) {
                        Color(0xFF10B981)
                    } else if (statusText.startsWith("连接失败") || statusText.contains("无效") || statusText.contains("未检测")) {
                        Color(0xFFEF4444)
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                    }
                )
            }
            AgydSecondaryButton(
                text = if (isTesting) "测试中..." else "测试连接",
                onClick = {
                    localHint = null
                    if (!isTesting) onTest(urlDraft, tokenDraft)
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                AgydPrimaryButton(
                    text = stringResource(R.string.common_save),
                    onClick = { onSave(urlDraft, tokenDraft, workDirDraft) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
