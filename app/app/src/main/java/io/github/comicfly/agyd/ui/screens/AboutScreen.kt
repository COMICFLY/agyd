package io.github.comicfly.agyd.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.BuildConfig
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydSectionLabel
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val REPO_URL = "https://github.com/COMICFLY/agyd"
private const val RELEASES_URL = "https://github.com/COMICFLY/agyd/releases"
private const val ISSUES_URL = "https://github.com/COMICFLY/agyd/issues"
private const val CONTRIBUTORS_URL = "https://github.com/COMICFLY/agyd/graphs/contributors"
private const val LICENSE_URL = "https://github.com/COMICFLY/agyd/blob/main/LICENSE"
private const val NOTICES_URL = "https://github.com/COMICFLY/agyd/blob/main/THIRD_PARTY_NOTICES.md"

private data class AboutContributor(
    val name: String,
    val initials: String,
    val accent: Color,
    val avatarUrl: String,
    val profileUrl: String
)

private val AgydContributors = listOf(
    AboutContributor(
        name = "COMICFLY",
        initials = "CF",
        accent = Color(0xFF3B82F6),
        avatarUrl = "https://avatars.githubusercontent.com/u/88814871?v=4&s=160",
        profileUrl = "https://github.com/COMICFLY"
    ),
    AboutContributor(
        name = "EngineIce",
        initials = "EI",
        accent = Color(0xFF10B981),
        avatarUrl = "https://avatars.githubusercontent.com/u/109070392?v=4&s=160",
        profileUrl = "https://github.com/enginepa"
    )
)

private val ContributorAvatarCache = ConcurrentHashMap<String, ImageBitmap>()

private suspend fun loadAvatarBitmap(url: String, proxyUrl: String?): ImageBitmap? {
    ContributorAvatarCache[url]?.let { return it }
    return withContext(Dispatchers.IO) {
        runCatching {
            val builder = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
            proxyUrl?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching {
                    val uri = URI(if (raw.contains("://")) raw else "http://$raw")
                    val host = uri.host
                    val port = uri.port
                    if (!host.isNullOrBlank() && port > 0) {
                        val type = if (uri.scheme.equals("socks5", true) || uri.scheme.equals("socks", true)) {
                            Proxy.Type.SOCKS
                        } else {
                            Proxy.Type.HTTP
                        }
                        builder.proxy(Proxy(type, InetSocketAddress(host, port)))
                    }
                }
            }
            val req = Request.Builder().url(url).get().build()
            builder.build().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@use null
                bmp.asImageBitmap().also { ContributorAvatarCache[url] = it }
            }
        }.getOrNull()
    }
}

private data class OpenSourceCredit(
    val name: String,
    val license: String
)

private val OpenSourceCredits = listOf(
    OpenSourceCredit("compose-miuix-ui / miuix", "Apache-2.0"),
    OpenSourceCredit("Kyant0 / AndroidLiquidGlass", "Apache-2.0"),
    OpenSourceCredit("topjohnwu / libsu", "Apache-2.0"),
    OpenSourceCredit("Coil 3 · OkHttp · Jetpack Compose", "Apache-2.0"),
    OpenSourceCredit("Rust · Tokio · serde · quick-xml", "MIT / Apache-2.0")
)

@Composable
fun AboutScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val dividerColor = onSurface.copy(alpha = if (isDark) 0.08f else 0.07f)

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

                // 1. Hero Logo, Name & Version Card
                AgydSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 24.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AgydBrandMark(size = 68.dp)

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "agyd",
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = onSurface
                            )
                            Text(
                                text = "在手机本地运行官方 Antigravity 的第三方客户端",
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = muted,
                                textAlign = TextAlign.Center
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AboutMetaPill(
                                text = "v${BuildConfig.VERSION_NAME}",
                                tint = primary,
                                monospace = true
                            )
                            state.agyVersion?.takeIf { it.isNotBlank() }?.let { agyVer ->
                                val clean = if (agyVer.startsWith("v", true)) agyVer else "v$agyVer"
                                AboutMetaPill(
                                    text = "agy $clean",
                                    tint = muted,
                                    monospace = true
                                )
                            }
                            AboutMetaPill(
                                text = "GPL-3.0",
                                tint = muted,
                                monospace = true
                            )
                        }
                    }
                }

                // 2. Software Introduction & Disclaimer
                AgydSectionLabel(text = "软件介绍")
                AgydSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "agyd 是一款面向已 Root Android（arm64-v8a）设备的开源客户端，可在手机本机独立托管未修改的官方 Antigravity CLI，并原生支持连接桌面端远程控制会话。",
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = onSurface
                        )
                        Text(
                            text = "支持多会话与工作目录管理、MCP 工具与技能扩展、文件差异高亮预览、上下文窗口与账号额度查看，以及高危应用与系统命令的人工审批保护。",
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            color = muted
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.6.dp)
                                .background(dividerColor)
                        )
                        Text(
                            text = "非官方声明：本项目为独立第三方开源客户端，与 Google LLC 或 Antigravity 官方无任何关联、背书或赞助关系。agyd 本体不收集任何遥测数据，模型推理仍需联网访问官方云端服务。",
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = muted.copy(alpha = 0.88f)
                        )
                    }
                }

                // 3. Contributors (avatar + name only)
                val activeProxy = state.preferences.httpsProxy
                    .ifBlank { state.preferences.httpProxy.ifBlank { state.preferences.allProxy } }
                    .ifBlank { null }
                AgydSectionLabel(text = "贡献者")
                AgydSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AgydContributors.forEach { contributor ->
                                ContributorAvatarTile(
                                    contributor = contributor,
                                    proxyUrl = activeProxy,
                                    onClick = {
                                        onIntent(AgydIntent.OpenExternalUrl(contributor.profileUrl))
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(0.6.dp)
                                .background(dividerColor)
                        )
                        ArrowPreference(
                            title = "查看全部贡献者",
                            summary = "GitHub Contributors",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(CONTRIBUTORS_URL)) }
                        )
                    }
                }

                // 4. Repository & Project Links
                AgydSectionLabel(text = "项目与仓库")
                AgydSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ArrowPreference(
                            title = "GitHub 仓库",
                            summary = "github.com/COMICFLY/agyd",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(REPO_URL)) }
                        )
                        ArrowPreference(
                            title = "版本发布页",
                            summary = "查看历史版本、更新说明与校验文件",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(RELEASES_URL)) }
                        )
                        ArrowPreference(
                            title = "问题反馈与建议",
                            summary = "在 GitHub Issues 提交 Bug 或建议",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(ISSUES_URL)) }
                        )
                        ArrowPreference(
                            title = "开源许可证",
                            summary = "主仓库 GPL-3.0-only · 协议规范 MIT",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(LICENSE_URL)) }
                        )
                    }
                }

                // 5. Open-Source Credits
                AgydSectionLabel(text = "开源致谢")
                AgydSurfaceCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OpenSourceCredits.forEach { credit ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = credit.name,
                                        fontSize = 12.5.sp,
                                        color = onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = credit.license,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = muted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(0.6.dp)
                                .background(dividerColor)
                        )
                        ArrowPreference(
                            title = "第三方组件声明",
                            summary = "查看完整开源许可清单",
                            onClick = { onIntent(AgydIntent.OpenExternalUrl(NOTICES_URL)) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            AgydFloatingGlassHeader(
                title = "关于 agyd",
                modifier = Modifier.align(Alignment.TopCenter),
                onBack = { onIntent(AgydIntent.Navigate(AppDestination.SETTINGS)) }
            )
        }
    }
}

@Composable
private fun AboutMetaPill(
    text: String,
    tint: Color,
    monospace: Boolean = false
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(tint.copy(alpha = 0.12f))
            .border(0.6.dp, tint.copy(alpha = 0.24f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
private fun ContributorAvatarTile(
    contributor: AboutContributor,
    proxyUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val onSurface = MiuixTheme.colorScheme.onSurface
    val tileBg = onSurface.copy(alpha = 0.04f)
    var avatarBitmap by remember(contributor.avatarUrl) {
        mutableStateOf(ContributorAvatarCache[contributor.avatarUrl])
    }

    LaunchedEffect(contributor.avatarUrl, proxyUrl) {
        if (avatarBitmap == null) {
            avatarBitmap = loadAvatarBitmap(contributor.avatarUrl, proxyUrl)
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tileBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(contributor.accent.copy(alpha = 0.14f))
                .border(0.8.dp, contributor.accent.copy(alpha = 0.34f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val bmp = avatarBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = contributor.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = contributor.initials,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = contributor.accent
                )
            }
        }
        Text(
            text = contributor.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
