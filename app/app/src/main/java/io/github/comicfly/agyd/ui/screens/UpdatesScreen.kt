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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.BuildConfig
import io.github.comicfly.agyd.data.prefs.UpdateChannel
import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.glass.AgydSectionLabel
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun UpdatesScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val okColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)

    val prefs = state.preferences
    val appInfo = state.appUpdateInfo
    val agyInfo = state.agyUpdateInfo
    val hasAnyUpdate = appInfo?.hasUpdate == true || agyInfo?.hasUpdate == true

    val appPct = remember(state.appUpdateProgress) { extractPercentFromProgress(state.appUpdateProgress) }
    val agyPct = remember(state.agyUpdateProgress) { extractPercentFromProgress(state.agyUpdateProgress) }

    LaunchedEffect(Unit) {
        if (state.appUpdateInfo == null && state.agyUpdateInfo == null && !state.isCheckingUpdates) {
            onIntent(AgydIntent.CheckAllUpdates)
        }
    }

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
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Spacer(modifier = Modifier.height(64.dp))

                // 1. Hero Identity Header (matching OnboardingScreen visual rhythm)
                UpdatesHeroCard(
                    isChecking = state.isCheckingUpdates,
                    hasAnyUpdate = hasAnyUpdate,
                    appCurrent = "v${BuildConfig.VERSION_NAME}",
                    agyCurrent = state.agyVersion?.takeIf { it.isNotBlank() }?.let {
                        if (it.startsWith("v", true)) it else "v$it"
                    } ?: "未安装",
                    onRecheck = { onIntent(AgydIntent.CheckAllUpdates) }
                )

                // 2. Startup check & channel settings
                AgydSectionLabel(text = "启动检查与更新通道")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SwitchPreference(
                            title = "每次启动自动检查更新",
                            summary = if (prefs.autoCheckUpdatesOnLaunch) {
                                "冷启动时按下方选定通道静默检查 agyd 本体与官方 agy 更新"
                            } else {
                                "已关闭 · 仅在进入本页点击检查时请求网络"
                            },
                            checked = prefs.autoCheckUpdatesOnLaunch,
                            onCheckedChange = { onIntent(AgydIntent.SetAutoCheckUpdatesOnLaunch(it)) }
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(0.6.dp)
                                .background(onSurface.copy(alpha = 0.08f))
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ChannelSelectorBlock(
                                title = "agyd 软件本体更新通道",
                                subtitle = "来自 COMICFLY/agyd GitHub Releases，支持断点续传与本地缓存复用",
                                selected = prefs.updateChannel,
                                stableLabel = "正式版 (Stable)",
                                prereleaseLabel = "测试版 (CI)",
                                enabled = !state.isCheckingUpdates && !state.isDownloadingAppUpdate,
                                onSelect = { onIntent(AgydIntent.SetUpdateChannel(it)) }
                            )

                            ChannelSelectorBlock(
                                title = "官方 agy CLI 更新通道",
                                subtitle = "来自 google-antigravity/antigravity-cli，强制校验官方 SHA-256",
                                selected = prefs.agyUpdateChannel,
                                stableLabel = "正式版 (Stable)",
                                prereleaseLabel = "预发行版 (Pre)",
                                enabled = !state.isCheckingUpdates && !state.isUpdatingAgy && !state.isDownloadingAgy,
                                onSelect = { onIntent(AgydIntent.SetAgyUpdateChannel(it)) }
                            )
                        }
                    }
                }

                // 3. agyd App Update Card
                AgydSectionLabel(text = "软件本体（agyd）")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "agyd Android 客户端",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = onSurface
                                )
                                Text(
                                    text = buildString {
                                        append("当前 v${BuildConfig.VERSION_NAME}")
                                        appInfo?.latestVersion?.let { latest ->
                                            append("  →  ")
                                            append(if (latest.startsWith("v", true)) latest else "v$latest")
                                        }
                                        appInfo?.apkSizeBytes?.takeIf { it > 0L }?.let { bytes ->
                                            append(" · %.1f MB".format(bytes / (1024.0 * 1024.0)))
                                        }
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = muted
                                )
                            }
                            val (statusLabel, statusTint) = when {
                                state.isCheckingUpdates && appInfo == null -> "检查中…" to primary
                                appInfo?.error != null -> "未获取到" to muted
                                appInfo?.hasUpdate == true && appInfo.isPrerelease -> "新 CI 预览" to primary
                                appInfo?.hasUpdate == true -> "发现新版本" to primary
                                appInfo?.isPrerelease == true -> "已是最新 CI" to okColor
                                appInfo != null -> "已是最新" to okColor
                                else -> "待检查" to muted
                            }
                            StatusPillBadge(label = statusLabel, tint = statusTint)
                        }

                        if (!appInfo?.cachedFilePath.isNullOrBlank()) {
                            CacheHintBanner(
                                text = "本地已有完整校验安装包（直接安装，无需重复下载；授权返回后也会自动续装）",
                                tint = okColor
                            )
                        } else if ((appInfo?.partialBytes ?: 0L) > 0L && !state.isDownloadingAppUpdate) {
                            val mb = (appInfo?.partialBytes ?: 0L) / (1024.0 * 1024.0)
                            CacheHintBanner(
                                text = "本地已断点缓存 %.1f MB，点击将自动从断点继续下载".format(mb),
                                tint = primary
                            )
                        }

                        appInfo?.error?.let { err ->
                            Text(text = err, fontSize = 12.sp, color = muted)
                        }

                        appInfo?.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                            ReleaseNotesBox(notes = notes, isDark = isDark)
                        }

                        state.appUpdateProgress?.let { prog ->
                            DownloadProgressBlock(
                                message = prog,
                                percent = appPct,
                                active = state.isDownloadingAppUpdate
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val hasCachedApk = !appInfo?.cachedFilePath.isNullOrBlank()
                            val hasPartialApk = (appInfo?.partialBytes ?: 0L) > 0L
                            val canDownloadApk = appInfo != null &&
                                !appInfo.apkDownloadUrl.isNullOrBlank() &&
                                !state.isDownloadingAppUpdate &&
                                !state.isCheckingUpdates

                            if (appInfo?.hasUpdate == true || hasCachedApk || hasPartialApk) {
                                val primaryText = when {
                                    state.isDownloadingAppUpdate -> "下载中…"
                                    hasCachedApk -> "直接安装（已缓存）"
                                    hasPartialApk -> "继续断点下载"
                                    else -> "下载并安装"
                                }
                                AgydPrimaryButton(
                                    text = primaryText,
                                    enabled = canDownloadApk || hasCachedApk,
                                    onClick = { onIntent(AgydIntent.DownloadAndInstallAppUpdate(forceRedownload = false)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            AgydSecondaryButton(
                                text = "Release 页面",
                                onClick = {
                                    onIntent(
                                        AgydIntent.OpenExternalUrl(
                                            appInfo?.releaseUrl ?: RootRuntimeManager.AGYD_RELEASES_WEB_URL
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!appInfo?.cachedFilePath.isNullOrBlank() || (appInfo?.partialBytes ?: 0L) > 0L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AgydSecondaryButton(
                                    text = "清理缓存",
                                    enabled = !state.isDownloadingAppUpdate,
                                    onClick = { onIntent(AgydIntent.ClearAppUpdateCache) },
                                    modifier = Modifier.weight(1f)
                                )
                                AgydSecondaryButton(
                                    text = "强制重下",
                                    enabled = !state.isDownloadingAppUpdate && !appInfo?.apkDownloadUrl.isNullOrBlank(),
                                    onClick = { onIntent(AgydIntent.DownloadAndInstallAppUpdate(forceRedownload = true)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // 4. Official agy CLI Update Card
                AgydSectionLabel(text = "官方 Antigravity CLI（agy）")
                AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "官方 agy CLI（arm64）",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = onSurface
                                )
                                Text(
                                    text = buildString {
                                        append("当前 ")
                                        append(state.agyVersion?.takeIf { it.isNotBlank() } ?: "未安装")
                                        agyInfo?.latestVersion?.let { latest ->
                                            append("  →  ")
                                            append(latest)
                                        }
                                        agyInfo?.assetSizeBytes?.takeIf { it > 0L }?.let { bytes ->
                                            append(" · %.1f MB".format(bytes / (1024.0 * 1024.0)))
                                        }
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    color = muted
                                )
                            }
                            val (agyStatusLabel, agyStatusTint) = when {
                                state.isCheckingUpdates && agyInfo == null -> "检查中…" to primary
                                agyInfo?.error != null -> "检查失败" to AgydColors.RiskCritical
                                agyInfo?.hasUpdate == true -> "发现新版本" to primary
                                agyInfo != null -> "已是最新" to okColor
                                else -> "待检查" to muted
                            }
                            StatusPillBadge(label = agyStatusLabel, tint = agyStatusTint)
                        }

                        Text(
                            text = buildString {
                                append("官方源：google-antigravity/antigravity-cli")
                                agyInfo?.assetName?.let { append(" · $it") }
                            },
                            fontSize = 11.sp,
                            color = muted.copy(alpha = 0.85f)
                        )

                        if (!agyInfo?.cachedFilePath.isNullOrBlank()) {
                            CacheHintBanner(
                                text = "本地已缓存官方安装包（SHA-256 校验通过），点击直接解压更新免重下",
                                tint = okColor
                            )
                        } else if ((agyInfo?.partialBytes ?: 0L) > 0L && !state.isUpdatingAgy) {
                            val mb = (agyInfo?.partialBytes ?: 0L) / (1024.0 * 1024.0)
                            CacheHintBanner(
                                text = "本地已断点缓存 %.1f MB，点击将自动续传剩余部分".format(mb),
                                tint = primary
                            )
                        }

                        agyInfo?.error?.let { err ->
                            Text(text = err, fontSize = 12.sp, color = AgydColors.RiskCritical)
                        }

                        agyInfo?.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                            ReleaseNotesBox(notes = notes, isDark = isDark)
                        }

                        state.agyUpdateProgress?.let { prog ->
                            DownloadProgressBlock(
                                message = prog,
                                percent = agyPct,
                                active = state.isUpdatingAgy
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val hasCachedAgy = !agyInfo?.cachedFilePath.isNullOrBlank()
                            val hasPartialAgy = (agyInfo?.partialBytes ?: 0L) > 0L
                            val canUpdateAgy = !state.isUpdatingAgy && !state.isDownloadingAgy && !state.isCheckingUpdates
                            val btnText = when {
                                state.isUpdatingAgy -> "更新中…"
                                hasCachedAgy -> "直接安装（已缓存）"
                                hasPartialAgy -> "继续断点下载"
                                agyInfo?.hasUpdate == true -> "一键更新 agy"
                                state.agyVersion.isNullOrBlank() -> "下载官方 agy"
                                else -> "重装最新版"
                            }
                            if (agyInfo?.hasUpdate == true || state.agyVersion.isNullOrBlank() || hasCachedAgy || hasPartialAgy) {
                                AgydPrimaryButton(
                                    text = btnText,
                                    enabled = canUpdateAgy,
                                    onClick = { onIntent(AgydIntent.UpdateOfficialAgy(forceRedownload = false)) },
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                AgydSecondaryButton(
                                    text = btnText,
                                    enabled = canUpdateAgy,
                                    onClick = { onIntent(AgydIntent.UpdateOfficialAgy(forceRedownload = false)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            AgydSecondaryButton(
                                text = "官方 Release",
                                onClick = {
                                    onIntent(
                                        AgydIntent.OpenExternalUrl(
                                            agyInfo?.releaseUrl ?: RootRuntimeManager.OFFICIAL_AGY_RELEASES_WEB_URL
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (!agyInfo?.cachedFilePath.isNullOrBlank() || (agyInfo?.partialBytes ?: 0L) > 0L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AgydSecondaryButton(
                                    text = "清理缓存",
                                    enabled = !state.isUpdatingAgy,
                                    onClick = { onIntent(AgydIntent.ClearAgyUpdateCache) },
                                    modifier = Modifier.weight(1f)
                                )
                                AgydSecondaryButton(
                                    text = "强制重下",
                                    enabled = !state.isUpdatingAgy && !state.isCheckingUpdates,
                                    onClick = { onIntent(AgydIntent.UpdateOfficialAgy(forceRedownload = true)) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                state.updateError?.let { err ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(AgydColors.RiskCritical.copy(alpha = if (isDark) 0.16f else 0.10f))
                            .border(0.75.dp, AgydColors.RiskCritical.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = if (isDark) Color(0xFFFCA5A5) else AgydColors.RiskCritical
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            AgydFloatingGlassHeader(
                title = "更新中心",
                modifier = Modifier.align(Alignment.TopCenter),
                onBack = { onIntent(AgydIntent.Navigate(AppDestination.SETTINGS)) }
            )
        }
    }
}

@Composable
private fun UpdatesHeroCard(
    isChecking: Boolean,
    hasAnyUpdate: Boolean,
    appCurrent: String,
    agyCurrent: String,
    onRecheck: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val okColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
    val accent = if (hasAnyUpdate || isChecking) primary else okColor

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = if (isDark) 0.18f else 0.12f))
                    .border(0.8.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val w = size.width
                    val h = size.height
                    val stroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = accent,
                        startAngle = -60f,
                        sweepAngle = 290f,
                        useCenter = false,
                        style = stroke
                    )
                    drawLine(
                        color = accent,
                        start = Offset(w * 0.50f, h * 0.72f),
                        end = Offset(w * 0.50f, h * 0.28f),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = accent,
                        start = Offset(w * 0.34f, h * 0.44f),
                        end = Offset(w * 0.50f, h * 0.28f),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = accent,
                        start = Offset(w * 0.66f, h * 0.44f),
                        end = Offset(w * 0.50f, h * 0.28f),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = when {
                        isChecking -> "正在检查最新发行版…"
                        hasAnyUpdate -> "发现可用更新"
                        else -> "版本状态正常"
                    },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = onSurface
                )
                Text(
                    text = "agyd $appCurrent  ·  agy $agyCurrent",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                    .border(0.75.dp, primary.copy(alpha = 0.32f), RoundedCornerShape(11.dp))
                    .clickable(enabled = !isChecking, onClick = onRecheck)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = if (isChecking) "检查中" else "检查",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primary
                )
            }
        }
    }
}

@Composable
private fun ChannelSelectorBlock(
    title: String,
    subtitle: String,
    selected: UpdateChannel,
    stableLabel: String,
    prereleaseLabel: String,
    enabled: Boolean,
    onSelect: (UpdateChannel) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = onSurface
        )
        Text(
            text = subtitle,
            fontSize = 11.sp,
            color = muted
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(onSurface.copy(alpha = if (isDark) 0.07f else 0.05f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                UpdateChannel.STABLE to stableLabel,
                UpdateChannel.PRERELEASE to prereleaseLabel
            ).forEach { (channel, label) ->
                val isSelected = selected == channel
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) MiuixTheme.colorScheme.surface else Color.Transparent
                        )
                        .clickable(enabled = enabled && !isSelected) { onSelect(channel) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) primary else muted
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPillBadge(label: String, tint: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint
        )
    }
}

@Composable
private fun CacheHintBanner(text: String, tint: Color) {
    val isDark = LocalAgydDarkTheme.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = if (isDark) 0.13f else 0.08f))
            .border(0.6.dp, tint.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            color = tint
        )
    }
}

@Composable
private fun ReleaseNotesBox(notes: String, isDark: Boolean) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(onSurface.copy(alpha = if (isDark) 0.05f else 0.035f))
            .border(0.6.dp, onSurface.copy(alpha = 0.09f), RoundedCornerShape(11.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Text(
            text = notes.take(450),
            fontSize = 11.5.sp,
            lineHeight = 16.5.sp,
            color = onSurface.copy(alpha = 0.84f),
            maxLines = 6,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DownloadProgressBlock(
    message: String,
    percent: Int?,
    active: Boolean
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val trackBg = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.09f)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = message,
            fontSize = 11.5.sp,
            color = primary
        )
        if (active && percent != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(trackBg)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((percent / 100f).coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(primary)
                )
            }
        }
    }
}

private fun extractPercentFromProgress(text: String?): Int? {
    if (text.isNullOrBlank()) return null
    return Regex("""(\d{1,3})%""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 100)
}
