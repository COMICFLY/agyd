package io.github.comicfly.agyd.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.comicfly.agyd.data.runtime.McpProbeHelper
import io.github.comicfly.agyd.data.runtime.McpServerHealth
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.AgydUiState
import io.github.comicfly.agyd.state.AppDestination
import io.github.comicfly.agyd.ui.glass.AgydBackdropHost
import io.github.comicfly.agyd.ui.glass.AgydFloatingGlassHeader
import io.github.comicfly.agyd.ui.glass.AgydInputField
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.glass.AgydSurfaceCard
import io.github.comicfly.agyd.ui.glass.GlassRenderPolicy
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ExtensionsScreen(
    state: AgydUiState,
    glassPolicy: GlassRenderPolicy,
    onIntent: (AgydIntent) -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.42f else 0.50f)

    var selectedTab by remember(state.extensionsTab) { mutableStateOf(state.extensionsTab) }
    var showAddMcpForm by remember { mutableStateOf(false) }
    var mcpNameInput by remember { mutableStateOf("") }
    var mcpTypeInput by remember { mutableStateOf("stdio") }
    var mcpTargetInput by remember { mutableStateOf("") }
    var mcpArgsInput by remember { mutableStateOf("") }
    var mcpBearerTokenInput by remember { mutableStateOf("") }
    var mcpHeadersInput by remember { mutableStateOf("") }
    var showSecretInputs by remember { mutableStateOf(false) }
    var mcpFormError by remember { mutableStateOf<String?>(null) }
    var expandedMcpServers by remember { mutableStateOf(setOf("agyd")) }
    var pluginInstallInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        onIntent(AgydIntent.RefreshExtensions)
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
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(modifier = Modifier.height(66.dp))

                // Segmented tab bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(onSurface.copy(alpha = if (isDark) 0.06f else 0.05f))
                        .border(0.75.dp, outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ExtensionsHubTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        val countBadge = when (tab) {
                            ExtensionsHubTab.MCP -> state.mcpServers.size
                            ExtensionsHubTab.PLUGINS -> state.installedPlugins.size
                            ExtensionsHubTab.SKILLS -> state.localSkills.size + state.availableCommands.size
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) primary.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable { selectedTab = tab }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (countBadge > 0) "${tab.label} ($countBadge)" else tab.label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) primary else muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                state.extensionActionMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = onSurface.copy(alpha = 0.88f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(primary.copy(alpha = 0.10f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                when (selectedTab) {
                    ExtensionsHubTab.MCP -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AgydSecondaryButton(
                                text = "同步内置 agyd MCP",
                                onClick = { onIntent(AgydIntent.SyncBuiltinAgydMcp) },
                                height = 38.dp,
                                modifier = Modifier.weight(1f)
                            )
                            AgydPrimaryButton(
                                text = if (showAddMcpForm) "收起添加" else "+ 添加服务",
                                onClick = { showAddMcpForm = !showAddMcpForm },
                                height = 38.dp,
                                modifier = Modifier.weight(0.85f)
                            )
                        }

                        AnimatedVisibility(
                            visible = showAddMcpForm,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf("stdio" to "Stdio 命令", "http" to "HTTP / SSE").forEach { (k, lbl) ->
                                            val act = mcpTypeInput == k
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(9.dp))
                                                    .background(
                                                        if (act) primary.copy(alpha = 0.16f)
                                                        else onSurface.copy(alpha = 0.05f)
                                                    )
                                                    .clickable { mcpTypeInput = k }
                                                    .padding(vertical = 7.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = lbl,
                                                    fontSize = 12.sp,
                                                    fontWeight = if (act) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (act) primary else muted
                                                )
                                            }
                                        }
                                    }
                                    AgydInputField(
                                        value = mcpNameInput,
                                        onValueChange = { mcpNameInput = it },
                                        placeholder = "服务名（如 filesystem / context7）",
                                        singleLine = true
                                    )
                                    AgydInputField(
                                        value = mcpTargetInput,
                                        onValueChange = { mcpTargetInput = it },
                                        placeholder = if (mcpTypeInput == "http") {
                                            "https://example.com/mcp"
                                        } else {
                                            "可执行命令（如 /path/to/bin）"
                                        },
                                        singleLine = true
                                    )
                                    if (mcpTypeInput == "stdio") {
                                        AgydInputField(
                                            value = mcpArgsInput,
                                            onValueChange = { mcpArgsInput = it },
                                            placeholder = "可选参数（空格分隔）",
                                            singleLine = true
                                        )
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "鉴权与请求头（脱敏存储，不写日志）",
                                                fontSize = 11.5.sp,
                                                color = muted
                                            )
                                            Text(
                                                text = if (showSecretInputs) "隐藏凭据" else "显示凭据",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { showSecretInputs = !showSecretInputs }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        val secretTransform = if (showSecretInputs) {
                                            VisualTransformation.None
                                        } else {
                                            PasswordVisualTransformation()
                                        }
                                        AgydInputField(
                                            value = mcpBearerTokenInput,
                                            onValueChange = {
                                                mcpBearerTokenInput = it
                                                mcpFormError = null
                                            },
                                            placeholder = "Bearer Token（可选，自动补 Authorization 头）",
                                            singleLine = true,
                                            visualTransformation = secretTransform
                                        )
                                        AgydInputField(
                                            value = mcpHeadersInput,
                                            onValueChange = {
                                                mcpHeadersInput = it
                                                mcpFormError = null
                                            },
                                            placeholder = "自定义请求头（可选，每行 Key: Value）",
                                            singleLine = false,
                                            maxLines = 4,
                                            visualTransformation = secretTransform
                                        )
                                    }
                                    mcpFormError?.let { err ->
                                        Text(
                                            text = err,
                                            fontSize = 11.5.sp,
                                            color = AgydColors.RiskCritical
                                        )
                                    }
                                    state.mcpTestResult?.let { testRes ->
                                        val ok = testRes.health == McpServerHealth.CONNECTED
                                        val accent = if (ok) AgydColors.StatusConnected else AgydColors.RiskCritical
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(accent.copy(alpha = 0.10f))
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = if (ok) {
                                                    "连接测试通过：握手成功，发现 ${testRes.tools.size} 个工具"
                                                } else {
                                                    "连接测试失败：${testRes.errorSummary ?: "未知错误"}"
                                                },
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = accent
                                            )
                                            if (!ok && !testRes.remediationHint.isNullOrBlank()) {
                                                Text(
                                                    text = testRes.remediationHint,
                                                    fontSize = 11.sp,
                                                    lineHeight = 15.sp,
                                                    color = onSurface.copy(alpha = 0.80f)
                                                )
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AgydSecondaryButton(
                                            text = if (state.isTestingMcpConnection) "测试中…" else "测试连接",
                                            enabled = mcpTargetInput.isNotBlank() && !state.isTestingMcpConnection,
                                            height = 40.dp,
                                            modifier = Modifier.weight(0.9f),
                                            onClick = {
                                                val parsedHeaders = if (mcpTypeInput == "http") {
                                                    McpProbeHelper.parseCustomHeaders(
                                                        rawLines = mcpHeadersInput,
                                                        bearerToken = mcpBearerTokenInput
                                                    )
                                                } else {
                                                    Result.success(emptyMap())
                                                }
                                                parsedHeaders.fold(
                                                    onSuccess = { hdrs ->
                                                        mcpFormError = null
                                                        val args = mcpArgsInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                                                        onIntent(
                                                            AgydIntent.TestMcpConnection(
                                                                serverType = mcpTypeInput,
                                                                commandOrUrl = mcpTargetInput.trim(),
                                                                args = args,
                                                                headers = hdrs
                                                            )
                                                        )
                                                    },
                                                    onFailure = { e ->
                                                        mcpFormError = e.message ?: "请求头格式无效"
                                                    }
                                                )
                                            }
                                        )
                                        AgydPrimaryButton(
                                            text = "添加服务",
                                            enabled = mcpNameInput.isNotBlank() && mcpTargetInput.isNotBlank(),
                                            height = 40.dp,
                                            modifier = Modifier.weight(1.1f),
                                            onClick = {
                                                val parsedHeaders = if (mcpTypeInput == "http") {
                                                    McpProbeHelper.parseCustomHeaders(
                                                        rawLines = mcpHeadersInput,
                                                        bearerToken = mcpBearerTokenInput
                                                    )
                                                } else {
                                                    Result.success(emptyMap())
                                                }
                                                parsedHeaders.fold(
                                                    onSuccess = { hdrs ->
                                                        mcpFormError = null
                                                        val args = mcpArgsInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                                                        onIntent(
                                                            AgydIntent.RunMcpAction(
                                                                action = "add",
                                                                name = mcpNameInput.trim(),
                                                                serverType = mcpTypeInput,
                                                                commandOrUrl = mcpTargetInput.trim(),
                                                                args = args,
                                                                headers = hdrs
                                                            )
                                                        )
                                                        mcpNameInput = ""
                                                        mcpTargetInput = ""
                                                        mcpArgsInput = ""
                                                        mcpBearerTokenInput = ""
                                                        mcpHeadersInput = ""
                                                        showSecretInputs = false
                                                        showAddMcpForm = false
                                                    },
                                                    onFailure = { e ->
                                                        mcpFormError = e.message ?: "请求头格式无效"
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (state.mcpServers.isEmpty()) {
                            AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = if (state.isLoadingExtensions) {
                                        "正在加载 MCP 工具…"
                                    } else {
                                        "暂未添加 MCP 工具，点击上方按钮可启用内置设备工具。"
                                    },
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = muted,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(items = state.mcpServers, key = { it.name }) { srv ->
                                    val isExpanded = srv.name in expandedMcpServers
                                    val isBuiltin = srv.name == "agyd"
                                    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(13.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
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
                                                    val dotColor = when (srv.health) {
                                                        McpServerHealth.CONNECTED -> AgydColors.StatusConnected
                                                        McpServerHealth.ERROR -> AgydColors.StatusDisconnected
                                                        McpServerHealth.CHECKING, McpServerHealth.UNKNOWN -> AgydColors.StatusConnecting
                                                        McpServerHealth.DISABLED -> muted.copy(alpha = 0.45f)
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(dotColor)
                                                    )
                                                    Text(
                                                        text = srv.name,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = srv.type,
                                                        fontSize = 10.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = muted,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(5.dp))
                                                            .background(onSurface.copy(alpha = 0.07f))
                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                    if (srv.hasAuthHeader || srv.headerNames.isNotEmpty()) {
                                                        Text(
                                                            text = if (srv.hasAuthHeader) "已鉴权" else "请求头(${srv.headerNames.size})",
                                                            fontSize = 10.sp,
                                                            color = muted,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(5.dp))
                                                                .background(onSurface.copy(alpha = 0.07f))
                                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                    if (srv.health == McpServerHealth.ERROR) {
                                                        Text(
                                                            text = "连接失败",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = AgydColors.RiskCritical,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(5.dp))
                                                                .background(AgydColors.RiskCritical.copy(alpha = 0.12f))
                                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                                        )
                                                    } else if (srv.tools.isNotEmpty()) {
                                                        Text(
                                                            text = "${srv.tools.size} 工具 ${if (isExpanded) "▴" else "▾"}",
                                                            fontSize = 10.5.sp,
                                                            color = primary,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .background(primary.copy(alpha = 0.12f))
                                                                .clickable {
                                                                    expandedMcpServers = if (isExpanded) {
                                                                        expandedMcpServers - srv.name
                                                                    } else {
                                                                        expandedMcpServers + srv.name
                                                                    }
                                                                }
                                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = if (srv.enabled) "停用" else "启用",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = primary,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(primary.copy(alpha = 0.10f))
                                                            .clickable {
                                                                onIntent(
                                                                    AgydIntent.RunMcpAction(
                                                                        action = if (srv.enabled) "disable" else "enable",
                                                                        name = srv.name,
                                                                        serverType = srv.type
                                                                    )
                                                                )
                                                            }
                                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                                    )
                                                    if (!isBuiltin) {
                                                        Text(
                                                            text = "移除",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = AgydColors.RiskCritical,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .background(AgydColors.RiskCritical.copy(alpha = 0.10f))
                                                                .clickable {
                                                                    onIntent(
                                                                        AgydIntent.RunMcpAction(
                                                                            action = "remove",
                                                                            name = srv.name,
                                                                            serverType = srv.type
                                                                        )
                                                                    )
                                                                }
                                                                .padding(horizontal = 9.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            if (srv.target.isNotBlank()) {
                                                Text(
                                                    text = srv.target,
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = muted,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            if (srv.health == McpServerHealth.ERROR && !srv.errorSummary.isNullOrBlank()) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(AgydColors.RiskCritical.copy(alpha = 0.09f))
                                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = srv.errorSummary,
                                                        fontSize = 11.5.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        lineHeight = 15.sp,
                                                        color = AgydColors.RiskCritical
                                                    )
                                                    if (!srv.remediationHint.isNullOrBlank()) {
                                                        Text(
                                                            text = srv.remediationHint,
                                                            fontSize = 11.sp,
                                                            lineHeight = 15.sp,
                                                            color = onSurface.copy(alpha = 0.78f)
                                                        )
                                                    }
                                                }
                                            }

                                            AnimatedVisibility(visible = isExpanded && srv.tools.isNotEmpty()) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 4.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.032f))
                                                        .padding(10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                                ) {
                                                    srv.tools.forEach { tool ->
                                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                            Text(
                                                                text = tool.name,
                                                                fontSize = 12.sp,
                                                                fontFamily = FontFamily.Monospace,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = onSurface.copy(alpha = 0.92f)
                                                            )
                                                            if (tool.description.isNotBlank()) {
                                                                Text(
                                                                    text = tool.description,
                                                                    fontSize = 11.sp,
                                                                    lineHeight = 15.sp,
                                                                    color = muted
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ExtensionsHubTab.PLUGINS -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                AgydInputField(
                                    value = pluginInstallInput,
                                    onValueChange = { pluginInstallInput = it },
                                    placeholder = "plugin[@marketplace] 或本地目录/URL",
                                    singleLine = true
                                )
                            }
                            AgydPrimaryButton(
                                text = "安装",
                                enabled = pluginInstallInput.isNotBlank() && !state.isLoadingExtensions,
                                height = 42.dp,
                                onClick = {
                                    val target = pluginInstallInput.trim()
                                    pluginInstallInput = ""
                                    onIntent(AgydIntent.RunPluginAction("install", target))
                                },
                                modifier = Modifier.width(72.dp)
                            )
                        }

                        if (state.installedPlugins.isEmpty()) {
                            AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = if (state.isLoadingExtensions) {
                                        "正在加载插件…"
                                    } else {
                                        "尚未安装插件，可在上方输入名称安装。"
                                    },
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = muted,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(items = state.installedPlugins, key = { it.name }) { pl ->
                                    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(13.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(
                                                                if (pl.enabled) AgydColors.StatusConnected
                                                                else AgydColors.StatusDisconnected
                                                            )
                                                    )
                                                    Text(
                                                        text = pl.name,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    pl.version?.let { v ->
                                                        Text(
                                                            text = "v$v",
                                                            fontSize = 10.5.sp,
                                                            fontFamily = FontFamily.Monospace,
                                                            color = muted
                                                        )
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        text = if (pl.enabled) "禁用" else "启用",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = primary,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(primary.copy(alpha = 0.10f))
                                                            .clickable {
                                                                onIntent(
                                                                    AgydIntent.RunPluginAction(
                                                                        if (pl.enabled) "disable" else "enable",
                                                                        pl.name
                                                                    )
                                                                )
                                                            }
                                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                                    )
                                                    Text(
                                                        text = "卸载",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = AgydColors.RiskCritical,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(AgydColors.RiskCritical.copy(alpha = 0.10f))
                                                            .clickable {
                                                                onIntent(AgydIntent.RunPluginAction("uninstall", pl.name))
                                                            }
                                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                            if (pl.description.isNotBlank()) {
                                                Text(
                                                    text = pl.description,
                                                    fontSize = 12.sp,
                                                    lineHeight = 17.sp,
                                                    color = muted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ExtensionsHubTab.SKILLS -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.localSkills.isNotEmpty()) {
                                item(key = "hdr-skills") {
                                    Text(
                                        text = "本地 Skills (${state.localSkills.size}) · 点击填入输入框",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = muted,
                                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                                    )
                                }
                                items(items = state.localSkills, key = { "sk-${it.path}" }) { sk ->
                                    AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    val prefix = if (state.inputDraft.isBlank()) {
                                                        "/${sk.name} "
                                                    } else {
                                                        "${state.inputDraft.trimEnd()} /${sk.name} "
                                                    }
                                                    onIntent(AgydIntent.UpdateInputDraft(prefix))
                                                    onIntent(AgydIntent.Navigate(AppDestination.CHAT))
                                                }
                                                .padding(horizontal = 13.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = "/${sk.name}",
                                                    fontSize = 13.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = primary
                                                )
                                                if (sk.description.isNotBlank()) {
                                                    Text(
                                                        text = sk.description,
                                                        fontSize = 12.sp,
                                                        lineHeight = 16.sp,
                                                        color = muted,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Text(
                                                text = sk.scope,
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = muted
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "hdr-cmds") {
                                Text(
                                    text = "斜杠命令 (${state.availableCommands.size}) · 点击填入输入框",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = muted,
                                    modifier = Modifier.padding(
                                        start = 2.dp,
                                        end = 2.dp,
                                        top = if (state.localSkills.isNotEmpty()) 8.dp else 2.dp,
                                        bottom = 2.dp
                                    )
                                )
                            }
                            items(items = state.availableCommands, key = { "sc-${it.name}" }) { cmd ->
                                AgydSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val prefix = if (state.inputDraft.isBlank()) {
                                                    "/${cmd.name} "
                                                } else {
                                                    "${state.inputDraft.trimEnd()} /${cmd.name} "
                                                }
                                                onIntent(AgydIntent.UpdateInputDraft(prefix))
                                                onIntent(AgydIntent.Navigate(AppDestination.CHAT))
                                            }
                                            .padding(horizontal = 13.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "/${cmd.name}",
                                            fontSize = 13.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primary
                                        )
                                        Text(
                                            text = cmd.description.ifBlank { "执行 /${cmd.name}" },
                                            fontSize = 12.sp,
                                            color = muted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            AgydFloatingGlassHeader(
                title = "扩展与工具",
                modifier = Modifier.align(Alignment.TopCenter),
                onBack = { onIntent(AgydIntent.Navigate(AppDestination.CHAT)) },
                trailing = {
                    Text(
                        text = if (state.isLoadingExtensions) "同步中…" else "刷新",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !state.isLoadingExtensions) {
                                onIntent(AgydIntent.RefreshExtensions)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            )
        }
    }
}
