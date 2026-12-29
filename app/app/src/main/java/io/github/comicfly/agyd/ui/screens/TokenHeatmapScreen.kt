package io.github.comicfly.agyd.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.data.usage.DailyModelBreakdown
import io.github.comicfly.agyd.data.usage.DailyTokenBucket
import io.github.comicfly.agyd.data.usage.TokenHeatmapAggregator
import io.github.comicfly.agyd.data.usage.TokenHeatmapRange
import io.github.comicfly.agyd.data.usage.TokenHeatmapSource
import io.github.comicfly.agyd.data.usage.TokenHeatmapSummary
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassIconButton
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private val DarkHeatmapRamp = listOf(
    Color(0xFF212832), // Level 0: empty
    Color(0xFF193660), // Level 1: low
    Color(0xFF1D56A6), // Level 2: medium
    Color(0xFF2F7CF0), // Level 3: high
    Color(0xFF6CB4FF)  // Level 4: peak
)

private val LightHeatmapRamp = listOf(
    Color(0xFFE6ECF4), // Level 0: empty
    Color(0xFFBFD8FD), // Level 1: low
    Color(0xFF7BB2FA), // Level 2: medium
    Color(0xFF3B82F6), // Level 3: high
    Color(0xFF1D4ED8)  // Level 4: peak
)

@Composable
fun TokenHeatmapScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val secondary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val muted = secondary.copy(alpha = if (isDark) 0.72f else 0.78f)
    val hairline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.34f else 0.44f)
    val ramp = if (isDark) DarkHeatmapRamp else LightHeatmapRamp

    val summary = state.tokenHeatmapSummary
    var showAllModels by remember(state.tokenHeatmapSource, state.tokenHeatmapRange) {
        mutableStateOf(false)
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0)
    ) { _ ->
        AgydBackdropHost(
            policy = glassPolicy,
            modifier = Modifier.fillMaxSize()
        ) { backdropModifier ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .then(backdropModifier)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 76.dp,
                    bottom = 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                    // Compact source & range control row
                    item(key = "controls") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Source segmented bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(onSurface.copy(alpha = if (isDark) 0.06f else 0.05f))
                                    .border(0.75.dp, hairline, RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TokenHeatmapSource.entries.forEach { src ->
                                    val active = state.tokenHeatmapSource == src
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (active) primary.copy(alpha = if (isDark) 0.22f else 0.14f)
                                                else Color.Transparent
                                            )
                                            .clickable { onIntent(AgydIntent.SetTokenHeatmapSource(src)) }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = src.label,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (active) primary else secondary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            // Range selector + quiet scope metadata
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TokenHeatmapRange.entries.forEach { rng ->
                                        val active = state.tokenHeatmapRange == rng
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (active) onSurface.copy(alpha = if (isDark) 0.14f else 0.10f)
                                                    else onSurface.copy(alpha = if (isDark) 0.04f else 0.03f)
                                                )
                                                .border(
                                                    width = 0.75.dp,
                                                    color = if (active) onSurface.copy(alpha = if (isDark) 0.26f else 0.22f) else hairline,
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                .clickable { onIntent(AgydIntent.SetTokenHeatmapRange(rng)) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = rng.label,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (active) onSurface else secondary
                                            )
                                        }
                                    }
                                }

                                val statusRightText = when {
                                    state.isLoadingTokenHeatmap && !state.tokenHeatmapProgressText.isNullOrBlank() ->
                                        state.tokenHeatmapProgressText
                                    summary != null -> "${summary.scannedSessions} 个会话"
                                    else -> null
                                }
                                if (statusRightText != null) {
                                    Text(
                                        text = statusRightText,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (state.isLoadingTokenHeatmap) primary else muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (state.tokenHeatmapSource != TokenHeatmapSource.LOCAL) {
                                val onlineHostName = state.remoteInstances
                                    .firstOrNull { it.uuid == state.remoteSelectedInstanceUuid && it.isOnline }
                                    ?.name
                                    ?: state.remoteInstances.firstOrNull { it.isOnline }?.name
                                val hasRemotePc = state.preferences.remoteDaemonUrl.isNotBlank() &&
                                    state.preferences.remoteDaemonToken.isNotBlank()
                                val scopeNote = when (state.tokenHeatmapSource) {
                                    TokenHeatmapSource.REMOTE_PC -> if (hasRemotePc) {
                                        "统计已配对远程 PC（含 CLI 与 Desktop 会话，已按会话 ID 去重）"
                                    } else {
                                        "尚未配对远程 PC，请先在设置中扫码或填写连接信息"
                                    }
                                    TokenHeatmapSource.REMOTE -> if (!onlineHostName.isNullOrBlank()) {
                                        "仅统计官方远程在线主机「$onlineHostName」的可用会话"
                                    } else {
                                        "仅统计官方远程当前在线主机的可用会话"
                                    }
                                    TokenHeatmapSource.ALL -> {
                                        val parts = buildList {
                                            add("本机")
                                            if (hasRemotePc) add("远程 PC")
                                            add(if (!onlineHostName.isNullOrBlank()) "官方远程($onlineHostName)" else "官方远程")
                                        }
                                        "合并 ${parts.joinToString(" + ")} · 按会话 ID 自动去重"
                                    }
                                    TokenHeatmapSource.LOCAL -> ""
                                }
                                if (scopeNote.isNotEmpty()) {
                                    Text(
                                        text = scopeNote,
                                        fontSize = 11.5.sp,
                                        color = muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Error notice if fetch failed with no data
                    if (!state.tokenHeatmapError.isNullOrBlank()) {
                        item(key = "error") {
                            AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(AgydColors.StatusDisconnected)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "统计未能完成",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = onSurface
                                        )
                                        Text(
                                            text = state.tokenHeatmapError,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            color = secondary
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(primary.copy(alpha = if (isDark) 0.20f else 0.12f))
                                            .clickable { onIntent(AgydIntent.RefreshTokenHeatmap(force = true)) }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Text(
                                            text = "重试",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Initial loading skeleton (zero center spinner clutter)
                    if (state.isLoadingTokenHeatmap && summary == null) {
                        item(key = "skeleton") {
                            HeatmapLoadingSkeleton(
                                isDark = isDark,
                                onSurface = onSurface,
                                hairline = hairline
                            )
                        }
                    } else if (summary != null) {
                        // 1. Period ledger header card
                        item(key = "summary-ledger") {
                            PeriodLedgerCard(
                                summary = summary,
                                onSurface = onSurface,
                                secondary = secondary,
                                muted = muted,
                                hairline = hairline
                            )
                        }

                        // 2. Hero moment: Interactive Token Consumption Heatmap matrix
                        item(key = "heatmap-matrix") {
                            TokenHeatmapMatrixCard(
                                summary = summary,
                                sourceKey = state.tokenHeatmapSource.name,
                                selectedDateIso = state.tokenHeatmapSelectedDate,
                                ramp = ramp,
                                isDark = isDark,
                                onSurface = onSurface,
                                secondary = secondary,
                                muted = muted,
                                hairline = hairline,
                                onSelectDate = { iso ->
                                    onIntent(AgydIntent.SelectTokenHeatmapDate(iso))
                                }
                            )
                        }

                        // 3. Selected-day detail ledger (in-place, zero modal)
                        item(key = "selected-day") {
                            val selectedIso = state.tokenHeatmapSelectedDate
                                ?: LocalDate.ofEpochDay(summary.endEpochDay).format(DateTimeFormatter.ISO_LOCAL_DATE)
                            SelectedDayDetailCard(
                                dateIso = selectedIso,
                                bucket = summary.daysByIso[selectedIso],
                                todayEpochDay = summary.endEpochDay,
                                primary = primary,
                                onSurface = onSurface,
                                secondary = secondary,
                                muted = muted,
                                hairline = hairline,
                                isDark = isDark
                            )
                        }

                        // 4. Period model distribution (quiet ranked list with single accent on lead model)
                        if (summary.byModel.isNotEmpty()) {
                            item(key = "model-distribution") {
                                PeriodModelDistributionCard(
                                    models = summary.byModel,
                                    periodTotalTokens = summary.totalTokens,
                                    expanded = showAllModels,
                                    onToggleExpanded = { showAllModels = !showAllModels },
                                    primary = primary,
                                    onSurface = onSurface,
                                    secondary = secondary,
                                    muted = muted,
                                    hairline = hairline,
                                    isDark = isDark
                                )
                            }
                        } else if (summary.activeDays == 0) {
                            item(key = "empty-guide") {
                                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "所选周期暂无消耗记录",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = onSurface
                                        )
                                        Text(
                                            text = when (state.tokenHeatmapSource) {
                                                TokenHeatmapSource.LOCAL ->
                                                    "开始本机对话或扩大时间范围后，每日消耗会自动统计于此。"
                                                TokenHeatmapSource.REMOTE_PC ->
                                                    "确认远程 PC 已配对且在线后，点击右上角刷新即可拉取 PC 端用量。"
                                                TokenHeatmapSource.REMOTE ->
                                                    "确认官方远程主机已在线并完成对话后，可点击右上角刷新同步。"
                                                TokenHeatmapSource.ALL ->
                                                    "本机、远程 PC 与官方远程在当前时间范围内均未记录到 Token 消耗。"
                                            },
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = secondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating Liquid Glass Header MUST be a sibling of `backdropModifier`,
                // never a child inside it (otherwise RenderNode creates a backdrop self-cycle).
                AgydFloatingGlassHeader(
                    title = "Token 热力图",
                    modifier = Modifier.align(Alignment.TopCenter),
                    onBack = { onIntent(AgydIntent.Navigate(AppDestination.CHAT)) },
                    trailing = {
                        AgydFloatingGlassIconButton(
                            onClick = {
                                if (!state.isLoadingTokenHeatmap) {
                                    onIntent(AgydIntent.RefreshTokenHeatmap(force = true))
                                }
                            }
                        ) {
                            if (state.isLoadingTokenHeatmap) {
                                HeatmapLoadingArc(color = primary)
                            } else {
                                HeatmapRefreshGlyph(color = onSurface)
                            }
                        }
                    }
                )
        }
    }
}

@Composable
private fun PeriodLedgerCard(
    summary: TokenHeatmapSummary,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    hairline: Color
) {
    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "周期总消耗",
                        fontSize = 12.sp,
                        color = secondary
                    )
                    Text(
                        text = if (summary.activeDays > 0) {
                            TokenHeatmapAggregator.formatTokenCount(summary.totalTokens)
                        } else {
                            "—"
                        },
                        fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = onSurface
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${summary.totalTurns} 轮 · ${summary.totalSteps} 步",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = secondary
                    )
                    val cacheLabel = summary.cacheHitRatio?.let {
                        "缓存命中率 ${(it * 100.0).roundToInt()}%"
                    } ?: "缓存命中率 —"
                    Text(
                        text = cacheLabel,
                        fontSize = 11.5.sp,
                        color = muted
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(hairline)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LedgerStatColumn(
                    label = "活跃天数",
                    value = if (summary.activeDays > 0) "${summary.activeDays} 天" else "—",
                    sublabel = "共 ${summary.rangeDays} 天",
                    onSurface = onSurface,
                    secondary = secondary,
                    muted = muted,
                    modifier = Modifier.weight(1f)
                )
                LedgerStatColumn(
                    label = "单日峰值",
                    value = summary.peakDay?.let { TokenHeatmapAggregator.formatTokenCount(it.totalTokens) } ?: "—",
                    sublabel = summary.peakDay?.dateIso?.substring(5) ?: "—",
                    onSurface = onSurface,
                    secondary = secondary,
                    muted = muted,
                    modifier = Modifier.weight(1f)
                )
                LedgerStatColumn(
                    label = "连续活跃",
                    value = if (summary.currentStreakDays > 0) "${summary.currentStreakDays} 天" else "—",
                    sublabel = if (summary.longestStreakDays > 0) "最长 ${summary.longestStreakDays} 天" else "—",
                    onSurface = onSurface,
                    secondary = secondary,
                    muted = muted,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LedgerStatColumn(
    label: String,
    value: String,
    sublabel: String,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = secondary,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = onSurface,
            maxLines = 1
        )
        Text(
            text = sublabel,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = muted,
            maxLines = 1
        )
    }
}

@Composable
private fun TokenHeatmapMatrixCard(
    summary: TokenHeatmapSummary,
    sourceKey: String,
    selectedDateIso: String?,
    ramp: List<Color>,
    isDark: Boolean,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    hairline: Color,
    onSelectDate: (String) -> Unit
) {
    val startDate = remember(summary.startEpochDay) { LocalDate.ofEpochDay(summary.startEpochDay) }
    val endDate = remember(summary.endEpochDay) { LocalDate.ofEpochDay(summary.endEpochDay) }
    val firstMonday = remember(startDate) {
        startDate.minusDays((startDate.dayOfWeek.value - 1).toLong())
    }
    val firstMondayEpoch = remember(firstMonday) { firstMonday.toEpochDay() }
    val weekCount = remember(firstMondayEpoch, summary.endEpochDay) {
        val totalSpanDays = (summary.endEpochDay - firstMondayEpoch + 1L).toInt().coerceAtLeast(1)
        ((totalSpanDays + 6) / 7).coerceAtLeast(1)
    }

    val cellSizeDp = 14.dp
    val cellGapDp = 4.dp
    val strideDp = 18.dp
    val gridPadDp = 4.dp
    val monthHeaderHeightDp = 20.dp

    val canvasWidthDp = remember(weekCount) {
        ((weekCount * 18) - 4 + 8).dp
    }
    val canvasHeightDp = remember {
        ((7 * 18) - 4 + 8).dp
    }

    val monthLabels = remember(firstMondayEpoch, weekCount, summary.startEpochDay, summary.endEpochDay) {
        val labels = mutableListOf<Pair<Int, String>>()
        var lastCol = -10
        var lastYear = -1
        for (col in 0 until weekCount) {
            var monthStart: LocalDate? = null
            for (row in 0..6) {
                val ep = firstMondayEpoch + col * 7L + row
                if (ep !in summary.startEpochDay..summary.endEpochDay) continue
                val d = LocalDate.ofEpochDay(ep)
                if (d.dayOfMonth == 1 || (col == 0 && monthStart == null)) {
                    monthStart = d
                    if (d.dayOfMonth == 1) break
                }
            }
            if (monthStart != null && col - lastCol >= 3) {
                val text = if (lastYear != -1 && monthStart.year != lastYear) {
                    "${monthStart.year}/${monthStart.monthValue}月"
                } else {
                    "${monthStart.monthValue}月"
                }
                labels += col to text
                lastCol = col
                lastYear = monthStart.year
            }
        }
        labels
    }

    val scrollState = rememberScrollState()
    var autoScrolledKey by remember { mutableStateOf("") }
    val rangeKey = "$sourceKey:${summary.startEpochDay}:${summary.endEpochDay}"
    LaunchedEffect(rangeKey, scrollState.maxValue) {
        if (autoScrolledKey != rangeKey && scrollState.maxValue > 0) {
            scrollState.scrollTo(scrollState.maxValue)
            autoScrolledKey = rangeKey
        }
    }

    val selectedEpochDay = remember(selectedDateIso) {
        selectedDateIso?.let { runCatching { LocalDate.parse(it).toEpochDay() }.getOrNull() }
    }
    val cellCount = weekCount * 7
    val gridEpochDays = remember(firstMondayEpoch, weekCount) {
        LongArray(cellCount) { idx ->
            val col = idx / 7
            val row = idx % 7
            firstMondayEpoch + col * 7L + row
        }
    }
    val gridLevels = remember(firstMondayEpoch, weekCount, summary.startEpochDay, summary.endEpochDay, summary.levelsByIso) {
        val epochToLevel = HashMap<Long, Int>(summary.levelsByIso.size * 2)
        for ((iso, level) in summary.levelsByIso) {
            val ep = summary.daysByIso[iso]?.epochDay
                ?: runCatching { LocalDate.parse(iso).toEpochDay() }.getOrNull()
                ?: continue
            epochToLevel[ep] = level.coerceIn(0, 4)
        }
        IntArray(cellCount) { idx ->
            val ep = gridEpochDays[idx]
            if (ep in summary.startEpochDay..summary.endEpochDay) {
                epochToLevel[ep] ?: 0
            } else {
                -1
            }
        }
    }
    val emptyOutlineColor = onSurface.copy(alpha = if (isDark) 0.06f else 0.08f)
    val todayOutlineColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.72f)

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "每日消耗分布",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onSurface
                )
                Text(
                    text = "点按日期查看明细",
                    fontSize = 11.5.sp,
                    color = muted
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                // Fixed weekday axis aligned strictly to the 18dp row stride
                Column(
                    modifier = Modifier
                        .width(20.dp)
                        .padding(top = monthHeaderHeightDp + gridPadDp),
                    verticalArrangement = Arrangement.spacedBy(cellGapDp)
                ) {
                    val weekdayMarks = listOf("一", "", "三", "", "五", "", "日")
                    weekdayMarks.forEach { label ->
                        Box(
                            modifier = Modifier
                                .height(cellSizeDp)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (label.isNotEmpty()) {
                                Text(
                                    text = label,
                                    fontSize = 10.sp,
                                    color = muted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                // Horizontally scrollable week columns
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(scrollState)
                ) {
                    Box(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .height(monthHeaderHeightDp)
                    ) {
                        monthLabels.forEach { (col, text) ->
                            Text(
                                text = text,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = muted,
                                maxLines = 1,
                                modifier = Modifier
                                    .offset(x = gridPadDp + strideDp * col)
                                    .align(Alignment.CenterStart)
                            )
                        }
                    }

                    Canvas(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .height(canvasHeightDp)
                            .pointerInput(summary.startEpochDay, summary.endEpochDay, firstMondayEpoch, weekCount) {
                                detectTapGestures { tapOffset ->
                                    val padPx = gridPadDp.toPx()
                                    val stridePx = strideDp.toPx()
                                    val col = floor((tapOffset.x - padPx) / stridePx).toInt()
                                    val row = floor((tapOffset.y - padPx) / stridePx).toInt()
                                    if (col in 0 until weekCount && row in 0..6) {
                                        val tappedEpoch = firstMondayEpoch + col * 7L + row
                                        if (tappedEpoch in summary.startEpochDay..summary.endEpochDay) {
                                            val iso = LocalDate.ofEpochDay(tappedEpoch)
                                                .format(DateTimeFormatter.ISO_LOCAL_DATE)
                                            onSelectDate(iso)
                                        }
                                    }
                                }
                            }
                    ) {
                        val padPx = gridPadDp.toPx()
                        val cellPx = cellSizeDp.toPx()
                        val stridePx = strideDp.toPx()
                        val radiusPx = 3.5.dp.toPx()
                        val strokeThin = 0.75.dp.toPx()
                        val strokeSelect = 1.75.dp.toPx()

                        for (col in 0 until weekCount) {
                            val colBase = col * 7
                            val left = padPx + col * stridePx
                            for (row in 0..6) {
                                val idx = colBase + row
                                val level = gridLevels[idx]
                                if (level < 0) continue

                                val epochDay = gridEpochDays[idx]
                                val fill = ramp[level]
                                val top = padPx + row * stridePx

                                drawRoundRect(
                                    color = fill,
                                    topLeft = Offset(left, top),
                                    size = Size(cellPx, cellPx),
                                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                                )

                                if (level == 0) {
                                    drawRoundRect(
                                        color = emptyOutlineColor,
                                        topLeft = Offset(left + strokeThin / 2f, top + strokeThin / 2f),
                                        size = Size(cellPx - strokeThin, cellPx - strokeThin),
                                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                                        style = Stroke(width = strokeThin)
                                    )
                                }

                                val isSelected = selectedEpochDay == epochDay
                                val isToday = epochDay == summary.endEpochDay
                                if (isSelected) {
                                    val expand = 1.5.dp.toPx()
                                    drawRoundRect(
                                        color = onSurface,
                                        topLeft = Offset(left - expand, top - expand),
                                        size = Size(cellPx + expand * 2f, cellPx + expand * 2f),
                                        cornerRadius = CornerRadius(radiusPx + 1.dp.toPx(), radiusPx + 1.dp.toPx()),
                                        style = Stroke(width = strokeSelect)
                                    )
                                } else if (isToday) {
                                    drawRoundRect(
                                        color = todayOutlineColor,
                                        topLeft = Offset(left, top),
                                        size = Size(cellPx, cellPx),
                                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                                        style = Stroke(width = 1.25.dp.toPx())
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(hairline)
            )

            // Footer: date range on left, stepped legend on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${startDate.format(DateTimeFormatter.ISO_LOCAL_DATE)} — ${endDate.format(DateTimeFormatter.ISO_LOCAL_DATE)}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "少",
                        fontSize = 10.5.sp,
                        color = muted
                    )
                    ramp.forEach { swatch ->
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.5.dp))
                                .background(swatch)
                        )
                    }
                    Text(
                        text = "多",
                        fontSize = 10.5.sp,
                        color = muted
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedDayDetailCard(
    dateIso: String,
    bucket: DailyTokenBucket?,
    todayEpochDay: Long,
    primary: Color,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    hairline: Color,
    isDark: Boolean
) {
    val parsedDate = remember(dateIso) { runCatching { LocalDate.parse(dateIso) }.getOrNull() }
    val weekdayText = remember(parsedDate) {
        when (parsedDate?.dayOfWeek) {
            DayOfWeek.MONDAY -> "周一"
            DayOfWeek.TUESDAY -> "周二"
            DayOfWeek.WEDNESDAY -> "周三"
            DayOfWeek.THURSDAY -> "周四"
            DayOfWeek.FRIDAY -> "周五"
            DayOfWeek.SATURDAY -> "周六"
            DayOfWeek.SUNDAY -> "周日"
            null -> ""
        }
    }
    val isToday = parsedDate?.toEpochDay() == todayEpochDay

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (weekdayText.isNotEmpty()) "$dateIso · $weekdayText" else dateIso,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = onSurface
                    )
                    if (isToday) {
                        Text(
                            text = "今天",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = bucket?.let { TokenHeatmapAggregator.formatTokenCount(it.totalTokens) } ?: "—",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = if (bucket != null) onSurface else muted
                )
            }

            if (bucket == null || bucket.totalTokens <= 0L) {
                Text(
                    text = "当日无 Token 消耗记录",
                    fontSize = 12.5.sp,
                    color = muted
                )
            } else {
                val metaParts = buildList {
                    if (bucket.sessionCount > 0) add("${bucket.sessionCount} 个会话")
                    if (bucket.turnCount > 0) add("${bucket.turnCount} 轮")
                    if (bucket.stepCount > 0) add("${bucket.stepCount} 步")
                    bucket.cacheHitRatio?.let { add("缓存命中 ${(it * 100.0).roundToInt()}%") }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = secondary
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.75.dp)
                        .background(hairline)
                )

                // Strict metric separation: unreported fields stay `—`, never `0`
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricCell(
                        label = "未缓存输入",
                        value = TokenHeatmapAggregator.formatTokenCount(bucket.uncachedInputTokens),
                        onSurface = onSurface,
                        secondary = secondary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = "缓存读取",
                        value = TokenHeatmapAggregator.formatTokenCount(bucket.cacheReadTokens),
                        onSurface = onSurface,
                        secondary = secondary,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricCell(
                        label = "输出",
                        value = TokenHeatmapAggregator.formatTokenCount(bucket.outputTokens),
                        onSurface = onSurface,
                        secondary = secondary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCell(
                        label = "思考",
                        value = TokenHeatmapAggregator.formatTokenCount(bucket.thinkingTokens),
                        onSurface = onSurface,
                        secondary = secondary,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (bucket.cacheWriteTokens != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MetricCell(
                            label = "缓存写入",
                            value = TokenHeatmapAggregator.formatTokenCount(bucket.cacheWriteTokens),
                            onSurface = onSurface,
                            secondary = secondary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                val dayModels = remember(bucket.byModel) {
                    bucket.byModel.values
                        .filter { it.totalTokens > 0L }
                        .sortedByDescending { it.totalTokens }
                }
                if (dayModels.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.75.dp)
                            .background(hairline)
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "当日模型构成",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = secondary
                        )
                        dayModels.forEachIndexed { idx, m ->
                            val ratio = if (bucket.totalTokens > 0L) {
                                (m.totalTokens.toDouble() / bucket.totalTokens.toDouble()).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            ModelShareBarRow(
                                modelName = m.model,
                                tokenCountText = TokenHeatmapAggregator.formatTokenCount(m.totalTokens),
                                ratio = ratio,
                                isLead = idx == 0,
                                primary = primary,
                                onSurface = onSurface,
                                secondary = secondary,
                                muted = muted,
                                isDark = isDark
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    onSurface: Color,
    secondary: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = secondary,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun PeriodModelDistributionCard(
    models: List<DailyModelBreakdown>,
    periodTotalTokens: Long,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    primary: Color,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    hairline: Color,
    isDark: Boolean
) {
    val visibleModels = if (expanded || models.size <= 5) models else models.take(5)

    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "模型分布",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onSurface
                )
                Text(
                    text = "${models.size} 个模型",
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = muted
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                visibleModels.forEachIndexed { idx, m ->
                    val ratio = if (periodTotalTokens > 0L) {
                        (m.totalTokens.toDouble() / periodTotalTokens.toDouble()).toFloat().coerceIn(0f, 1f)
                    } else 0f
                    ModelShareBarRow(
                        modelName = m.model,
                        tokenCountText = TokenHeatmapAggregator.formatTokenCount(m.totalTokens),
                        ratio = ratio,
                        isLead = idx == 0,
                        primary = primary,
                        onSurface = onSurface,
                        secondary = secondary,
                        muted = muted,
                        isDark = isDark
                    )
                }
            }

            if (models.size > 5) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.75.dp)
                        .background(hairline)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleExpanded)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (expanded) "收起其余模型" else "展开全部 ${models.size} 个模型",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelShareBarRow(
    modelName: String,
    tokenCountText: String,
    ratio: Float,
    isLead: Boolean,
    primary: Color,
    onSurface: Color,
    secondary: Color,
    muted: Color,
    isDark: Boolean
) {
    val pctText = String.format(Locale.US, "%.0f%%", ratio * 100f)
    val trackColor = onSurface.copy(alpha = if (isDark) 0.08f else 0.07f)
    val fillColor = if (isLead) primary else onSurface.copy(alpha = if (isDark) 0.34f else 0.28f)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = modelName,
                fontSize = 12.5.sp,
                fontWeight = if (isLead) FontWeight.Medium else FontWeight.Normal,
                color = onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = tokenCountText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                color = secondary,
                maxLines = 1
            )
            Text(
                text = pctText,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                color = muted,
                maxLines = 1,
                modifier = Modifier.width(34.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(trackColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(ratio.coerceAtLeast(0.02f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(fillColor)
            )
        }
    }
}

@Composable
private fun HeatmapLoadingSkeleton(
    isDark: Boolean,
    onSurface: Color,
    hairline: Color
) {
    val blockColor = onSurface.copy(alpha = if (isDark) 0.08f else 0.06f)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(blockColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.75.dp)
                        .background(hairline)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(blockColor)
                        )
                    }
                }
            }
        }

        AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(blockColor)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(blockColor)
                )
            }
        }
    }
}

@Composable
private fun HeatmapLoadingArc(color: Color) {
    val transition = rememberInfiniteTransition(label = "heatmap-refresh-spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing)
        ),
        label = "heatmap-refresh-angle"
    )
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.8.dp.toPx()
        val inset = stroke / 2f
        drawArc(
            color = color.copy(alpha = 0.22f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun HeatmapRefreshGlyph(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = 1.65.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = (size.minDimension / 2f) - 2.6.dp.toPx()
        val startAngleDeg = 40f
        val sweepAngleDeg = 285f
        val endAngleRad = Math.toRadians((startAngleDeg + sweepAngleDeg).toDouble())

        drawArc(
            color = color,
            startAngle = startAngleDeg,
            sweepAngle = sweepAngleDeg,
            useCenter = false,
            topLeft = Offset(cx - radius, cy - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )

        // Compute arrowhead directly from the exact arc endpoint & clockwise tangent
        val tipX = cx + radius * cos(endAngleRad).toFloat()
        val tipY = cy + radius * sin(endAngleRad).toFloat()
        val backAngle = endAngleRad - PI / 2.0
        val wingLen = 3.5.dp.toPx()
        val wingSpread = 0.68 // ~39 degrees on each side

        val w1X = tipX + wingLen * cos(backAngle + wingSpread).toFloat()
        val w1Y = tipY + wingLen * sin(backAngle + wingSpread).toFloat()
        val w2X = tipX + wingLen * cos(backAngle - wingSpread).toFloat()
        val w2Y = tipY + wingLen * sin(backAngle - wingSpread).toFloat()

        val arrowPath = Path().apply {
            moveTo(w1X, w1Y)
            lineTo(tipX, tipY)
            lineTo(w2X, w2Y)
        }
        drawPath(
            path = arrowPath,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
