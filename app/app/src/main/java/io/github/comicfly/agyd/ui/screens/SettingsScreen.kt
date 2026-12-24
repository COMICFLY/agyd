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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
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
    onIntent: (AgydIntent) -> Unit,
    onOpenBatteryWhitelist: () -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val prefs = state.preferences
    var showProxyDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showFullSuWarningDialog by remember { mutableStateOf(false) }

    val riskOptions = listOf(
        "每次询问（推荐）",
        "会话内自动（保留高危拦截）",
        "全 su 权限（免审批，高危）"
    )
    val glassOptions = listOf(
        "自动（省电时自动降级）",
        "高档（AGSL 液态折射）",
        "中档（系统模糊）",
        "低档（关闭实时模糊）"
    )
    val effectiveTierLabel = when (glassPolicy.effectiveTier) {
        GlassTier.HIGH -> "高档"
        GlassTier.MEDIUM -> "中档"
        GlassTier.LOW -> "低档"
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

                // 1. 后台与通知
                AgydSectionLabel(text = "后台与通知")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SwitchPreference(
                            title = "后台常驻保活",
                            summary = if (prefs.backgroundKeepAliveEnabled) {
                                state.keepAliveStatus
                                    ?: "开启前台保活与 Root 进程保护；可在状态栏通知直接点击「结束保活」"
                            } else {
                                "已关闭 · 不驻留状态栏通知，后台不额外加固进程"
                            },
                            checked = prefs.backgroundKeepAliveEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) onRequestNotificationPermission()
                                onIntent(AgydIntent.SetBackgroundKeepAliveEnabled(enabled))
                            }
                        )
                        SwitchPreference(
                            title = "实时焦点通知",
                            summary = if (prefs.backgroundKeepAliveEnabled) {
                                "执行任务时在状态栏展示思考/工具进度、一键急停与行内审批"
                            } else {
                                "开启「后台常驻保活」后生效"
                            },
                            checked = prefs.liveNotificationEnabled,
                            enabled = prefs.backgroundKeepAliveEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) onRequestNotificationPermission()
                                onIntent(AgydIntent.SetLiveNotificationEnabled(enabled))
                            }
                        )
                        ArrowPreference(
                            title = "系统电池优化白名单",
                            summary = "前往系统设置允许后台无限制运行与后台联网",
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
                                .ifBlank { "直连（127.0.0.1 / localhost 始终绕过）" },
                            onClick = { showProxyDialog = true }
                        )
                        ArrowPreference(
                            title = "运行环境与账号",
                            summary = buildString {
                                append("agyd ")
                                append(state.daemonVersion?.takeIf { it.isNotBlank() } ?: "—")
                                append(" · agy ")
                                append(state.agyVersion?.takeIf { it.isNotBlank() } ?: "未检测")
                                append(" · 点击重新配置或登录")
                            },
                            onClick = { onIntent(AgydIntent.Navigate(AppDestination.ONBOARDING)) }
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
                            title = "协议抓包日志（acp_wire.log）",
                            summary = "默认关闭；仅排查异常时临时开启（0600 写入 TMPDIR）",
                            checked = prefs.enableWireLog,
                            onCheckedChange = { onIntent(AgydIntent.SetWireLog(it)) }
                        )
                        ArrowPreference(
                            title = "更新中心与更新通道",
                            summary = when {
                                state.isCheckingUpdates -> "正在检查软件本体与官方 agy 更新…"
                                state.appUpdateInfo?.hasUpdate == true || state.agyUpdateInfo?.hasUpdate == true -> {
                                    val parts = buildList {
                                        if (state.appUpdateInfo?.hasUpdate == true) {
                                            add("agyd ${state.appUpdateInfo.latestVersion}")
                                        }
                                        if (state.agyUpdateInfo?.hasUpdate == true) {
                                            add("agy ${state.agyUpdateInfo.latestVersion}")
                                        }
                                    }
                                    "发现新版本：${parts.joinToString(" · ")}"
                                }
                                else -> {
                                    val appCh = if (prefs.updateChannel == UpdateChannel.PRERELEASE) "CI" else "正式"
                                    val agyCh = if (prefs.agyUpdateChannel == UpdateChannel.PRERELEASE) "Pre" else "正式"
                                    "本体($appCh) v${BuildConfig.VERSION_NAME} · agy($agyCh) ${state.agyVersion?.takeIf { it.isNotBlank() } ?: "未检测"}"
                                }
                            },
                            onClick = {
                                onIntent(AgydIntent.Navigate(AppDestination.UPDATES))
                            }
                        )
                        ArrowPreference(
                            title = "导出脱敏诊断包",
                            summary = "自动剔除图片、Token、授权码、API Key 与通知原文",
                            onClick = { onIntent(AgydIntent.ExportDiagnostics) }
                        )
                        ArrowPreference(
                            title = "关于 agyd",
                            summary = "v${BuildConfig.VERSION_NAME} · GPL-3.0-only · 非官方第三方客户端",
                            onClick = { showAboutDialog = true }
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

    if (showAboutDialog) {
        AboutDialog(onDismiss = { showAboutDialog = false })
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
                    text = "开启「全 su 权限」后，Agent 执行的所有操作（包括 root_shell、系统文件修改、应用卸载及高危命令）都将自动放行，不再弹出审批确认。\n\n误操作可能导致数据丢失、应用损坏或系统无法启动。请仅在完全信任当前任务时开启。",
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
private fun AboutDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(text = stringResource(R.string.about_dialog_title), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(
                text = stringResource(R.string.about_dialog_body, BuildConfig.VERSION_NAME),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            AgydPrimaryButton(
                text = stringResource(R.string.common_close),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
