package io.github.comicfly.agyd.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.comicfly.agyd.BuildConfig
import io.github.comicfly.agyd.R
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.state.DaemonConnectionState
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydDialogCard
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydForegroundGlassCapsule
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.glass.TaskItemStatus
import io.github.comicfly.agyd.ui.glass.TaskStatusGlyph
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun OnboardingScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    var showPrivacySheet by remember { mutableStateOf(false) }

    val rootReady = state.rootCheck?.hasRoot == true
    val rootFailed = state.rootCheck != null && !rootReady
    val daemonReady = state.deployResult?.ok == true || state.connectionState == DaemonConnectionState.CONNECTED
    val daemonFailed = state.deployResult != null && !daemonReady
    val agyReady = state.agyProbe?.meetsMinVersion == true
    val agyFailed = state.agyProbe != null && !agyReady && !state.isDownloadingAgy

    val readySteps = listOf(rootReady, daemonReady, agyReady).count { it }
    val allReady = readySteps == 3
    val downloadPct = remember(state.agyDownloadProgress) {
        extractDownloadPercent(state.agyDownloadProgress)
    }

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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(if (state.preferences.onboardingCompleted) 64.dp else 16.dp))

            // 1. Product Identity & Quiet Positioning Header
            OnboardingIdentityHeader(
                isReturning = state.preferences.onboardingCompleted,
                isConnected = state.connectionState == DaemonConnectionState.CONNECTED
            )

            // 2. Signature Visual Moment: Live Privilege-Isolated Runtime Topology
            RuntimeTopologyCard(
                rootStatus = when {
                    rootReady -> NodeStatus.READY
                    rootFailed -> NodeStatus.ERROR
                    else -> NodeStatus.IDLE
                },
                rootMeta = when {
                    rootReady -> if (state.rootCheck.supportsMountMaster) "UID 0 · su -mm" else "UID 0 · su"
                    rootFailed -> "未授权"
                    else -> "待检测"
                },
                daemonStatus = when {
                    daemonReady -> NodeStatus.READY
                    daemonFailed -> NodeStatus.ERROR
                    else -> NodeStatus.IDLE
                },
                daemonMeta = when {
                    state.connectionState == DaemonConnectionState.CONNECTED ->
                        "v${state.daemonVersion ?: BuildConfig.VERSION_NAME} · 在线"
                    daemonReady -> state.deployResult?.sha256?.take(8) ?: "已释放"
                    daemonFailed -> "释放异常"
                    else -> "待释放"
                },
                agyStatus = when {
                    state.isDownloadingAgy -> NodeStatus.ACTIVE
                    agyReady -> NodeStatus.READY
                    agyFailed -> NodeStatus.ERROR
                    else -> NodeStatus.IDLE
                },
                agyMeta = when {
                    state.isDownloadingAgy -> downloadPct?.let { "下载 $it%" } ?: "拉取中"
                    agyReady -> "v${state.agyProbe.version ?: state.agyVersion ?: "1.5+"}"
                    agyFailed -> "未安装"
                    else -> "≥ 1.5.25"
                },
                readyCount = readySteps
            )

            // 3. Unified Aligned Environment Checklist Card
            AgydSurfaceCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 20.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Row 1: Root capability
                    ChecklistStepRow(
                        status = when {
                            rootReady -> TaskItemStatus.DONE
                            rootFailed -> TaskItemStatus.FAILED
                            else -> TaskItemStatus.PENDING
                        },
                        title = "Root 权限与挂载命名空间",
                        detail = when {
                            state.rootCheck == null -> "需要 KernelSU / Magisk / APatch 授予超级用户权限"
                            rootReady -> "已获取 Root（su -mm：${if (state.rootCheck.supportsMountMaster) "支持" else "回退模式"}）"
                            else -> "未获取 Root：${state.rootCheck.detail}"
                        },
                        detailColor = when {
                            rootReady -> AgydColors.StatusConnected
                            rootFailed -> AgydColors.RiskCritical
                            else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        actionLabel = if (rootReady) "复检" else "检测",
                        onAction = { onIntent(AgydIntent.RunRootCheck) }
                    )

                    ChecklistDivider(isDark = isDark)

                    // Row 2: Bundled Rust agyd daemon
                    ChecklistStepRow(
                        status = when {
                            daemonReady -> TaskItemStatus.DONE
                            daemonFailed -> TaskItemStatus.FAILED
                            else -> TaskItemStatus.PENDING
                        },
                        title = "本机守护进程 agyd",
                        detail = when {
                            state.connectionState == DaemonConnectionState.CONNECTED ->
                                "守护进程已连接（127.0.0.1 WS · 协议 v1）"
                            state.deployResult != null -> state.deployResult.message
                            else -> "校验 SHA-256 后原子释放至 /data/adb 与 MCP 桥接目录"
                        },
                        detailColor = when {
                            daemonReady -> AgydColors.StatusConnected
                            daemonFailed -> AgydColors.RiskCritical
                            else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        actionLabel = if (daemonReady) "校验" else "释放",
                        onAction = { onIntent(AgydIntent.DeployDaemon) }
                    )

                    ChecklistDivider(isDark = isDark)

                    // Row 3: Official agy CLI
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(modifier = Modifier.padding(top = 2.dp)) {
                                TaskStatusGlyph(
                                    status = when {
                                        state.isDownloadingAgy -> TaskItemStatus.IN_PROGRESS
                                        agyReady -> TaskItemStatus.DONE
                                        agyFailed -> TaskItemStatus.FAILED
                                        else -> TaskItemStatus.PENDING
                                    },
                                    primaryColor = MiuixTheme.colorScheme.primary,
                                    mutedColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "官方 agy CLI（≥ 1.5.25）",
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = state.agyProbe?.detail
                                        ?: "从官方 Releases 拉取未修改 arm64 musl 二进制并强校验 SHA-256，安装至独立目录，不依赖 Termux",
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = if (agyReady) {
                                        AgydColors.StatusConnected
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    }
                                )
                            }
                        }

                        if (state.isDownloadingAgy || !state.agyDownloadProgress.isNullOrBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 29.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (state.isDownloadingAgy) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(CircleShape)
                                            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                    ) {
                                        val frac = (downloadPct ?: 18) / 100f
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(frac.coerceIn(0.08f, 1f))
                                                .fillMaxHeight()
                                                .clip(CircleShape)
                                                .background(MiuixTheme.colorScheme.primary)
                                        )
                                    }
                                }
                                state.agyDownloadProgress?.let { progress ->
                                    Text(
                                        text = progress,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (state.isDownloadingAgy) {
                                            MiuixTheme.colorScheme.primary
                                        } else {
                                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                                        }
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 29.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (agyReady) {
                                AgydSecondaryButton(
                                    text = if (state.isDownloadingAgy) "正在更新…" else "拉取最新版",
                                    onClick = { onIntent(AgydIntent.DownloadLatestOfficialAgy) },
                                    enabled = !state.isDownloadingAgy,
                                    height = 38.dp,
                                    modifier = Modifier.weight(1.2f)
                                )
                            } else {
                                AgydPrimaryButton(
                                    text = if (state.isDownloadingAgy) {
                                        stringResource(R.string.onboarding_btn_downloading_agy)
                                    } else {
                                        "一键拉取官方最新版"
                                    },
                                    onClick = { onIntent(AgydIntent.DownloadLatestOfficialAgy) },
                                    enabled = !state.isDownloadingAgy,
                                    height = 38.dp,
                                    modifier = Modifier.weight(1.4f)
                                )
                            }
                            AgydSecondaryButton(
                                text = stringResource(R.string.onboarding_btn_detect_agy),
                                onClick = { onIntent(AgydIntent.ProbeAgy) },
                                enabled = !state.isDownloadingAgy,
                                height = 38.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 4. Quiet operational notes & privacy disclosure trigger
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "账号 OAuth 登录、GEMINI_API_KEY 与额度明细可在进入对话后的左侧栏随时管理。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = if (state.preferences.screenControlPrivacyAccepted) {
                            "屏幕操控隐私告知（已阅）"
                        } else {
                            "查看屏幕操控隐私告知"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showPrivacySheet = true }
                            .padding(vertical = 2.dp)
                    )
                    Text(
                        text = "·",
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
                    )
                    Text(
                        text = "GPL-3.0-only · 零内置闭源",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f)
                    )
                }
            }

            // Reserve generous space above the bottom floating glass dock
            Spacer(modifier = Modifier.height(128.dp))
        }

        // Top floating header shown when returning from Chat
        if (state.preferences.onboardingCompleted) {
            AgydFloatingGlassHeader(
                title = "运行时与环境检查",
                modifier = Modifier.align(Alignment.TopCenter),
                onBack = { onIntent(AgydIntent.Navigate(AppDestination.CHAT)) }
            )
        }

        // Bottom-anchored Liquid Glass Action Dock (natural thumb zone, single Backdrop layer)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            AgydForegroundGlassCapsule(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            allReady -> AgydColors.StatusConnected
                                            rootFailed -> AgydColors.RiskCritical
                                            else -> AgydColors.StatusConnecting
                                        }
                                    )
                            )
                            Text(
                                text = when {
                                    allReady -> "环境已就绪，进入后自动接管对话"
                                    !rootReady -> "等待 Root 授权后自动完成初始化"
                                    !agyReady -> "请先一键拉取官方最新版 agy"
                                    else -> "点击释放守护或直接进入工作台"
                                },
                                fontSize = 12.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "$readySteps / 3",
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = if (allReady) AgydColors.StatusConnected else MiuixTheme.colorScheme.onSurface
                        )
                    }

                    AgydPrimaryButton(
                        text = if (allReady) {
                            stringResource(R.string.onboarding_btn_enter_chat)
                        } else {
                            "直接进入 agyd 工作台"
                        },
                        onClick = { onIntent(AgydIntent.CompleteOnboarding) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showPrivacySheet || state.showScreenPrivacyDialog) {
        OnboardingPrivacyDialog(
            accepted = state.preferences.screenControlPrivacyAccepted,
            onAccept = {
                showPrivacySheet = false
                onIntent(AgydIntent.AcceptScreenControlPrivacy)
            },
            onDismiss = {
                showPrivacySheet = false
                onIntent(AgydIntent.DismissScreenPrivacyDialog)
            }
        )
    }
}

private enum class NodeStatus {
    IDLE,
    ACTIVE,
    READY,
    ERROR
}

@Composable
private fun OnboardingIdentityHeader(
    isReturning: Boolean,
    isConnected: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AgydBrandMark(size = 34.dp)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "agyd",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                    Text(
                        text = "arm64-v8a · Root Only · Standalone",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.85f)
                    )
                }
            }

            if (isReturning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) AgydColors.StatusConnected else AgydColors.StatusDisconnected)
                    )
                    Text(
                        text = if (isConnected) "守护在线" else "未连接",
                        fontSize = 11.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                }
            }
        }

        Text(
            text = "手机本机脱机托管未修改的官方 agy CLI",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface
        )
        Text(
            text = "非官方第三方客户端，与 Google LLC 或 Antigravity 官方无关联；脱离电脑本机常驻守护，模型推理仍直连官方云端。",
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}

@Composable
internal fun AgydBrandMark(size: Dp) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val bg = if (isDark) Color(0xFF1E293B) else Color(0xFFE2E8F0)
    val border = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.55f else 0.70f)
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .border(0.75.dp, border, shape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.62f)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = Stroke(width = w * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            // Precision terminal chevron `>`
            val chevron = Path().apply {
                moveTo(w * 0.14f, h * 0.24f)
                lineTo(w * 0.48f, h * 0.50f)
                lineTo(w * 0.14f, h * 0.76f)
            }
            drawPath(path = chevron, color = primary, style = stroke)
            // Underscore cursor `_`
            drawLine(
                color = if (isDark) Color(0xFFF0F6FC) else Color(0xFF0F172A),
                start = Offset(w * 0.54f, h * 0.74f),
                end = Offset(w * 0.88f, h * 0.74f),
                strokeWidth = w * 0.14f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun RuntimeTopologyCard(
    rootStatus: NodeStatus,
    rootMeta: String,
    daemonStatus: NodeStatus,
    daemonMeta: String,
    agyStatus: NodeStatus,
    agyMeta: String,
    readyCount: Int
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.45f else 0.55f)

    AgydSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 20.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "双层提权隔离链路",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onSurface
                )
                Text(
                    text = "SO_PEERCRED · 127.0.0.1 WS",
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = muted
                )
            }

            // Live 3-node pipeline visual
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TopologyNode(
                    label = "Root",
                    meta = rootMeta,
                    status = rootStatus,
                    modifier = Modifier.weight(1f)
                )
                TopologyLinkArrow(
                    active = rootStatus == NodeStatus.READY && daemonStatus == NodeStatus.READY,
                    primary = primary,
                    muted = outline
                )
                TopologyNode(
                    label = "agyd",
                    meta = daemonMeta,
                    status = daemonStatus,
                    modifier = Modifier.weight(1f)
                )
                TopologyLinkArrow(
                    active = daemonStatus == NodeStatus.READY && agyStatus == NodeStatus.READY,
                    primary = primary,
                    muted = outline
                )
                TopologyNode(
                    label = "agy",
                    meta = agyMeta,
                    status = agyStatus,
                    modifier = Modifier.weight(1f)
                )
            }

            // Segmented 3-step readiness track
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val statuses = listOf(rootStatus, daemonStatus, agyStatus)
                statuses.forEach { st ->
                    val segColor = when (st) {
                        NodeStatus.READY -> AgydColors.StatusConnected
                        NodeStatus.ACTIVE -> primary
                        NodeStatus.ERROR -> AgydColors.RiskCritical
                        NodeStatus.IDLE -> onSurface.copy(alpha = 0.10f)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(segColor)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "守护进程以 UID 0 审计执行，agy 严格降权至 UID 2000",
                    fontSize = 11.5.sp,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$readyCount/3 就绪",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = if (readyCount == 3) AgydColors.StatusConnected else muted,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun TopologyNode(
    label: String,
    meta: String,
    status: NodeStatus,
    modifier: Modifier = Modifier
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val accent = when (status) {
        NodeStatus.READY -> AgydColors.StatusConnected
        NodeStatus.ACTIVE -> primary
        NodeStatus.ERROR -> AgydColors.RiskCritical
        NodeStatus.IDLE -> MiuixTheme.colorScheme.outline
    }
    val tileBg = if (isDark) {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
    } else {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f)
    }
    val tileBorder = when (status) {
        NodeStatus.IDLE -> MiuixTheme.colorScheme.outline.copy(alpha = 0.40f)
        else -> accent.copy(alpha = 0.50f)
    }
    val shape = RoundedCornerShape(12.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(tileBg)
            .border(0.75.dp, tileBorder, shape)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
        Text(
            text = meta,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = if (status == NodeStatus.ERROR) AgydColors.RiskCritical else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TopologyLinkArrow(
    active: Boolean,
    primary: Color,
    muted: Color
) {
    Canvas(
        modifier = Modifier
            .width(18.dp)
            .height(14.dp)
    ) {
        val cy = size.height / 2f
        val color = if (active) AgydColors.StatusConnected else muted
        drawLine(
            color = color,
            start = Offset(2.dp.toPx(), cy),
            end = Offset(size.width - 4.dp.toPx(), cy),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = if (active) null else PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
        )
        val arrow = Path().apply {
            moveTo(size.width - 6.dp.toPx(), cy - 3.dp.toPx())
            lineTo(size.width - 2.dp.toPx(), cy)
            lineTo(size.width - 6.dp.toPx(), cy + 3.dp.toPx())
        }
        drawPath(
            path = arrow,
            color = if (active) AgydColors.StatusConnected else primary.copy(alpha = 0.45f),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun ChecklistStepRow(
    status: TaskItemStatus,
    title: String,
    detail: String,
    detailColor: Color,
    actionLabel: String,
    onAction: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TaskStatusGlyph(
            status = status,
            primaryColor = MiuixTheme.colorScheme.primary,
            mutedColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = detailColor
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MiuixTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.08f else 0.06f))
                .border(
                    width = 0.75.dp,
                    color = MiuixTheme.colorScheme.outline.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(10.dp)
                )
                .clickable(onClick = onAction)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = actionLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ChecklistDivider(isDark: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(0.5.dp)
            .background(MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.35f else 0.45f))
    )
}

@Composable
private fun OnboardingPrivacyDialog(
    accepted: Boolean,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        AgydDialogCard {
            Text(
                text = stringResource(R.string.privacy_dialog_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.privacy_dialog_body),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgydSecondaryButton(
                    text = stringResource(R.string.common_close),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                if (!accepted) {
                    AgydPrimaryButton(
                        text = stringResource(R.string.common_understand),
                        onClick = onAccept,
                        modifier = Modifier.weight(1.2f)
                    )
                }
            }
        }
    }
}

private val DOWNLOAD_PCT_REGEX = Regex("""(\d{1,3})%""")

private fun extractDownloadPercent(progress: String?): Int? {
    if (progress.isNullOrBlank()) return null
    return DOWNLOAD_PCT_REGEX.find(progress)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100)
}
