package io.github.comicfly.agyd.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.comicfly.agyd.data.prefs.DEFAULT_WORK_DIR
import io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath
import io.github.comicfly.agyd.data.protocol.SessionSummary
import io.github.comicfly.agyd.data.protocol.SlashCommandInfo
import io.github.comicfly.agyd.data.runtime.ConfiguredMcpServerInfo
import io.github.comicfly.agyd.data.runtime.McpServerHealth
import io.github.comicfly.agyd.data.runtime.DirectoryEntry
import io.github.comicfly.agyd.data.runtime.InstalledPluginInfo
import io.github.comicfly.agyd.data.runtime.LocalSkillInfo
import io.github.comicfly.agyd.ui.glass.AgydDialogCard
import io.github.comicfly.agyd.ui.glass.AgydInputField
import io.github.comicfly.agyd.ui.glass.AgydPrimaryButton
import io.github.comicfly.agyd.ui.glass.AgydSecondaryButton
import io.github.comicfly.agyd.ui.theme.AgydColors
import io.github.comicfly.agyd.ui.theme.LocalAgydDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val DEFAULT_WORK_DIR_GROUP_KEY = "__default__"

data class SessionWorkspaceGroup(
    val groupKey: String,
    val displayName: String,
    val workDirPath: String,
    val isDefault: Boolean,
    val sessions: List<SessionSummary>
)

/**
 * Groups sessions by normalized workspace directory. Sessions with blank/null `workDir` or
 * pointing to [DEFAULT_WORK_DIR] are grouped together under "默认工作区".
 */
fun groupSessionsByWorkDir(
    sessions: List<SessionSummary>,
    activeWorkDir: String,
    isRemotePc: Boolean = false
): List<SessionWorkspaceGroup> {
    if (sessions.isEmpty()) return emptyList()
    val normDefault = normalizeWorkDirPath(DEFAULT_WORK_DIR)
    val normActive = if (activeWorkDir.isBlank()) {
        if (isRemotePc) "" else normDefault
    } else normalizeWorkDirPath(activeWorkDir)
    val buckets = LinkedHashMap<String, MutableList<SessionSummary>>()

    for (session in sessions) {
        val raw = session.workDir?.trim().orEmpty()
        val norm = if (raw.isEmpty()) {
            if (isRemotePc) "" else normDefault
        } else normalizeWorkDirPath(raw)
        val key = if ((!isRemotePc && norm == normDefault) || (isRemotePc && norm.isEmpty())) {
            DEFAULT_WORK_DIR_GROUP_KEY
        } else norm
        buckets.getOrPut(key) { mutableListOf() }.add(session)
    }

    val activeKey = if ((!isRemotePc && normActive == normDefault) || (isRemotePc && normActive.isEmpty())) {
        DEFAULT_WORK_DIR_GROUP_KEY
    } else normActive
    return buckets.entries.map { (key, list) ->
        val isDef = key == DEFAULT_WORK_DIR_GROUP_KEY
        val path = if (isDef) (if (isRemotePc) "" else normDefault) else key
        val label = if (isDef) {
            io.github.comicfly.agyd.state.SessionWorkDirResolver.fallbackLabel(isRemotePc)
        } else {
            io.github.comicfly.agyd.state.SessionWorkDirResolver.displayName(path, isRemotePc = isRemotePc)
        }
        SessionWorkspaceGroup(
            groupKey = key,
            displayName = label,
            workDirPath = path,
            isDefault = isDef,
            sessions = list
        )
    }.sortedWith(
        compareByDescending<SessionWorkspaceGroup> { it.groupKey == activeKey }
            .thenByDescending { it.isDefault }
            .thenBy { it.displayName.lowercase() }
    )
}

@Composable
internal fun WorkDirManagerDialog(
    currentWorkDir: String,
    savedWorkDirs: List<String>,
    isRemotePc: Boolean = false,
    tmpDir: String,
    browsingDirPath: String,
    browsingChildDirs: List<DirectoryEntry>,
    isLoadingBrowserDirs: Boolean,
    onBrowseDirectory: (String) -> Unit,
    onCreateSubdirectory: (parentPath: String, folderName: String) -> Unit,
    onLaunchSystemFolderPicker: () -> Unit,
    onSelectWorkDir: (String) -> Unit,
    onAddWorkDir: (String, Boolean) -> Unit,
    onRemoveWorkDir: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.42f else 0.50f)

    var isBrowsing by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showManualInput by remember { mutableStateOf(false) }
    var manualPathInput by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }

    val normCurrent = normalizeWorkDirPath(currentWorkDir)
    val normDefault = normalizeWorkDirPath(DEFAULT_WORK_DIR)
    val normTmp = normalizeWorkDirPath(tmpDir)

    val rootShortcuts = remember(isRemotePc) {
        if (isRemotePc) {
            listOf(
                "所有磁盘" to "",
                "C:\\" to "C:\\",
                "D:\\" to "D:\\"
            )
        } else {
            listOf(
                "内部存储" to "/storage/emulated/0",
                "Download" to "/storage/emulated/0/Download",
                "agyd 目录" to "/data/local/tmp/agyd"
            )
        }
    }

    fun validateAndAddPath(rawPath: String, selectAfterAdd: Boolean) {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            inputError = "请输入或选择工作文件夹路径"
            return
        }
        val isAbs = trimmed.startsWith("/") || io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(trimmed)
        if (!isAbs) {
            inputError = if (isRemotePc) "必须使用绝对路径（如 D:\\agyd）" else "必须使用以 / 开头的绝对路径"
            return
        }
        val norm = normalizeWorkDirPath(trimmed)
        if (!isRemotePc && (norm == normTmp || norm.startsWith("$normTmp/") || normTmp.startsWith("$norm/"))) {
            inputError = "不能与临时目录（$normTmp）重合"
            return
        }
        inputError = null
        onAddWorkDir(norm, selectAfterAdd)
        isBrowsing = false
        showManualInput = false
        manualPathInput = ""
        if (selectAfterAdd) {
            onDismiss()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AgydDialogCard(
            modifier = Modifier.padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isBrowsing) "选择本机文件夹" else "工作文件夹",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = onSurface
                    )
                    Text(
                        text = if (isBrowsing) "点击进入子目录，确认后添加到工作区列表" else "先添加常用目录，再点击切换当前工作区",
                        fontSize = 12.sp,
                        color = muted
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isBrowsing) {
                        Text(
                            text = "返回列表",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    isBrowsing = false
                                    showCreateFolder = false
                                    inputError = null
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(onSurface.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "×", fontSize = 16.sp, color = onSurface)
                    }
                }
            }

            if (!isBrowsing) {
                // Saved workspaces list
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "已添加的工作区 (${savedWorkDirs.size})",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = muted
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(items = savedWorkDirs, key = { it }) { dir ->
                            val normDir = normalizeWorkDirPath(dir)
                            val isSelected = normDir == normCurrent
                            val isDefault = normDir == normDefault
                            val displayName = io.github.comicfly.agyd.data.prefs.workDirDisplayName(normDir, isRemotePc = isRemotePc)
                            val rowShape = RoundedCornerShape(14.dp)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(
                                        if (isSelected) primary.copy(alpha = 0.14f)
                                        else onSurface.copy(alpha = if (isDark) 0.045f else 0.035f)
                                    )
                                    .border(
                                        width = if (isSelected) 1.dp else 0.75.dp,
                                        color = if (isSelected) primary.copy(alpha = 0.55f) else outline.copy(alpha = 0.65f),
                                        shape = rowShape
                                    )
                                    .clickable {
                                        onSelectWorkDir(normDir)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ComposerFolderGlyph(color = if (isSelected) primary else muted)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = displayName,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSelected) primary else onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isSelected) {
                                            Text(
                                                text = "当前",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(primary.copy(alpha = 0.14f))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = normDir,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isDefault) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(onSurface.copy(alpha = 0.07f))
                                            .clickable { onRemoveWorkDir(normDir) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(text = "×", fontSize = 14.sp, color = muted)
                                    }
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.5.dp)
                        .background(outline.copy(alpha = 0.45f))
                )

                // Folder picker actions (Root visual browser + System SAF folder picker + optional manual path)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AgydPrimaryButton(
                            text = "浏览选择文件夹",
                            onClick = {
                                inputError = null
                                isBrowsing = true
                                onBrowseDirectory(if (isRemotePc) (normCurrent.takeIf { io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(it) } ?: "") else browsingDirPath.ifBlank { "/storage/emulated/0" })
                            },
                            height = 42.dp,
                            modifier = Modifier.weight(1.25f)
                        )
                        AgydSecondaryButton(
                            text = "系统选择器",
                            onClick = {
                                inputError = null
                                onLaunchSystemFolderPicker()
                            },
                            height = 42.dp,
                            modifier = Modifier.weight(0.95f)
                        )
                    }

                    Text(
                        text = if (showManualInput) "收起手动输入路径" else "或手动输入路径",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showManualInput = !showManualInput }
                            .padding(horizontal = 2.dp, vertical = 2.dp)
                    )

                    AnimatedVisibility(visible = showManualInput) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgydInputField(
                                value = manualPathInput,
                                onValueChange = {
                                    manualPathInput = it
                                    inputError = null
                                },
                                placeholder = "例如 /storage/emulated/0/Download",
                                singleLine = true
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AgydSecondaryButton(
                                    text = "仅添加",
                                    enabled = manualPathInput.isNotBlank(),
                                    onClick = { validateAndAddPath(manualPathInput, selectAfterAdd = false) },
                                    height = 38.dp,
                                    modifier = Modifier.weight(1f)
                                )
                                AgydPrimaryButton(
                                    text = "添加并选中",
                                    enabled = manualPathInput.isNotBlank(),
                                    onClick = { validateAndAddPath(manualPathInput, selectAfterAdd = true) },
                                    height = 38.dp,
                                    modifier = Modifier.weight(1.2f)
                                )
                            }
                        }
                    }

                    inputError?.let { err ->
                        Text(
                            text = err,
                            fontSize = 11.5.sp,
                            color = AgydColors.RiskCritical
                        )
                    }
                }
            } else {
                // Interactive Root-backed Visual Directory Picker Browser
                val parentPath = remember(browsingDirPath) {
                    val trimmed = browsingDirPath.trimEnd('/')
                    if (isRemotePc) {
                        if (trimmed.isEmpty()) null
                        else if (io.github.comicfly.agyd.data.prefs.isWindowsDrivePath(trimmed)) {
                            val norm = normalizeWorkDirPath(trimmed)
                            if (norm.length <= 3) ""
                            else {
                                val up = norm.substringBeforeLast(92.toChar())
                                if (up.length == 2 && up[1] == ':') "$up\\" else up
                            }
                        } else if (trimmed == "/") null
                        else trimmed.substringBeforeLast('/').ifEmpty { "/" }
                    } else {
                        if (trimmed.isEmpty() || trimmed == "/") null
                        else trimmed.substringBeforeLast('/').ifEmpty { "/" }
                    }
                }

                // Quick root jump chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rootShortcuts.forEach { (label, path) ->
                        val active = browsingDirPath == path
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) primary else muted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (active) primary.copy(alpha = 0.14f)
                                    else onSurface.copy(alpha = 0.06f)
                                )
                                .clickable {
                                    inputError = null
                                    onBrowseDirectory(path)
                                }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }

                // Current path bar + Up + New folder
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(onSurface.copy(alpha = if (isDark) 0.055f else 0.04f))
                        .border(0.75.dp, outline.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (parentPath != null) {
                        Text(
                            text = "上级",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(primary.copy(alpha = 0.12f))
                                .clickable {
                                    inputError = null
                                    onBrowseDirectory(parentPath)
                                }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = browsingDirPath,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "+ 新建",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .clickable { showCreateFolder = !showCreateFolder }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }

                AnimatedVisibility(visible = showCreateFolder) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            AgydInputField(
                                value = newFolderName,
                                onValueChange = { newFolderName = it },
                                placeholder = "输入新文件夹名称",
                                singleLine = true
                            )
                        }
                        AgydPrimaryButton(
                            text = "创建",
                            enabled = newFolderName.isNotBlank(),
                            height = 42.dp,
                            onClick = {
                                val name = newFolderName.trim()
                                newFolderName = ""
                                showCreateFolder = false
                                onCreateSubdirectory(browsingDirPath, name)
                            },
                            modifier = Modifier.width(66.dp)
                        )
                    }
                }

                // Child directory list
                if (isLoadingBrowserDirs) {
                    Text(
                        text = "正在读取目录…",
                        fontSize = 12.sp,
                        color = muted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else if (browsingChildDirs.isEmpty()) {
                    Text(
                        text = "当前目录下没有子文件夹，可直接选用此目录或点击「+ 新建」。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = muted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(items = browsingChildDirs, key = { it.path }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(onSurface.copy(alpha = if (isDark) 0.04f else 0.03f))
                                    .clickable {
                                        inputError = null
                                        onBrowseDirectory(entry.path)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                ComposerFolderGlyph(color = primary)
                                Text(
                                    text = entry.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "›",
                                    fontSize = 15.sp,
                                    color = muted
                                )
                            }
                        }
                    }
                }

                inputError?.let { err ->
                    Text(
                        text = err,
                        fontSize = 11.5.sp,
                        color = AgydColors.RiskCritical
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgydSecondaryButton(
                        text = "仅添加此目录",
                        onClick = { validateAndAddPath(browsingDirPath, selectAfterAdd = false) },
                        height = 40.dp,
                        modifier = Modifier.weight(1f)
                    )
                    AgydPrimaryButton(
                        text = "添加并选中",
                        onClick = { validateAndAddPath(browsingDirPath, selectAfterAdd = true) },
                        height = 40.dp,
                        modifier = Modifier.weight(1.25f)
                    )
                }
            }
        }
    }
}

enum class ExtensionsHubTab(val label: String) {
    MCP("MCP 工具"),
    PLUGINS("插件"),
    SKILLS("技能与命令")
}

@Composable
internal fun SidebarExtensionsDialog(
    initialTab: ExtensionsHubTab,
    mcpServers: List<ConfiguredMcpServerInfo>,
    installedPlugins: List<InstalledPluginInfo>,
    localSkills: List<LocalSkillInfo>,
    availableCommands: List<SlashCommandInfo>,
    isLoading: Boolean,
    statusMessage: String?,
    onRefresh: () -> Unit,
    onSyncBuiltinAgydMcp: () -> Unit,
    onRunMcpAction: (action: String, name: String, serverType: String, commandOrUrl: String, args: List<String>) -> Unit,
    onRunPluginAction: (action: String, target: String) -> Unit,
    onInsertSlashCommand: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalAgydDarkTheme.current
    val primary = MiuixTheme.colorScheme.primary
    val onSurface = MiuixTheme.colorScheme.onSurface
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val outline = MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.42f else 0.50f)

    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    var showAddMcpForm by remember { mutableStateOf(false) }
    var mcpNameInput by remember { mutableStateOf("") }
    var mcpTypeInput by remember { mutableStateOf("stdio") }
    var mcpTargetInput by remember { mutableStateOf("") }
    var mcpArgsInput by remember { mutableStateOf("") }
    var expandedMcpServers by remember { mutableStateOf(setOf("agyd")) }
    var pluginInstallInput by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        AgydDialogCard(
            modifier = Modifier.padding(horizontal = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "扩展与工具",
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = onSurface
                    )
                    Text(
                        text = "管理 MCP 工具、插件与技能",
                        fontSize = 11.5.sp,
                        color = muted
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isLoading) "同步中…" else "刷新",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !isLoading, onClick = onRefresh)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(onSurface.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "×", fontSize = 16.sp, color = onSurface)
                    }
                }
            }

            // Segmented tab bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(onSurface.copy(alpha = if (isDark) 0.06f else 0.05f))
                    .border(0.75.dp, outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ExtensionsHubTab.entries.forEach { tab ->
                    val active = selectedTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) primary.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { selectedTab = tab }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) primary else muted
                        )
                    }
                }
            }

            statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = onSurface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(primary.copy(alpha = 0.10f))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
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
                            onClick = onSyncBuiltinAgydMcp,
                            height = 36.dp,
                            modifier = Modifier.weight(1f)
                        )
                        AgydPrimaryButton(
                            text = if (showAddMcpForm) "收起添加" else "+ 添加服务",
                            onClick = { showAddMcpForm = !showAddMcpForm },
                            height = 36.dp,
                            modifier = Modifier.weight(0.85f)
                        )
                    }

                    AnimatedVisibility(
                        visible = showAddMcpForm,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(onSurface.copy(alpha = if (isDark) 0.05f else 0.035f))
                                .border(0.75.dp, outline.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                .padding(10.dp),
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
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (act) primary.copy(alpha = 0.16f) else onSurface.copy(alpha = 0.05f))
                                            .clickable { mcpTypeInput = k }
                                            .padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = lbl,
                                            fontSize = 11.5.sp,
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
                                placeholder = if (mcpTypeInput == "http") "https://example.com/mcp" else "可执行命令（如 /path/to/bin）",
                                singleLine = true
                            )
                            if (mcpTypeInput == "stdio") {
                                AgydInputField(
                                    value = mcpArgsInput,
                                    onValueChange = { mcpArgsInput = it },
                                    placeholder = "可选参数（空格分隔）",
                                    singleLine = true
                                )
                            }
                            AgydPrimaryButton(
                                text = "添加 MCP 服务",
                                enabled = mcpNameInput.isNotBlank() && mcpTargetInput.isNotBlank(),
                                height = 38.dp,
                                onClick = {
                                    val args = mcpArgsInput.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                                    onRunMcpAction("add", mcpNameInput.trim(), mcpTypeInput, mcpTargetInput.trim(), args)
                                    mcpNameInput = ""
                                    mcpTargetInput = ""
                                    mcpArgsInput = ""
                                    showAddMcpForm = false
                                }
                            )
                        }
                    }

                    if (mcpServers.isEmpty()) {
                        Text(
                            text = if (isLoading) "正在加载 MCP 工具…" else "暂未添加 MCP 工具，点击上方按钮可启用内置设备工具。",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = muted,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(items = mcpServers, key = { it.name }) { srv ->
                                val isExpanded = srv.name in expandedMcpServers
                                val isBuiltin = srv.name == "agyd"
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.035f))
                                        .border(0.75.dp, outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                                        .padding(11.dp),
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
                                            val dotColor = when (srv.health) {
                                                McpServerHealth.CONNECTED -> AgydColors.StatusConnected
                                                McpServerHealth.ERROR -> AgydColors.StatusDisconnected
                                                McpServerHealth.CHECKING, McpServerHealth.UNKNOWN -> AgydColors.StatusConnecting
                                                McpServerHealth.DISABLED -> muted.copy(alpha = 0.45f)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(dotColor)
                                            )
                                            Text(
                                                text = srv.name,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = onSurface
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
                                            if (srv.tools.isNotEmpty()) {
                                                Text(
                                                    text = "${srv.tools.size} 工具",
                                                    fontSize = 10.sp,
                                                    color = primary,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(primary.copy(alpha = 0.12f))
                                                        .clickable {
                                                            expandedMcpServers = if (isExpanded) {
                                                                expandedMcpServers - srv.name
                                                            } else {
                                                                expandedMcpServers + srv.name
                                                            }
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = if (srv.enabled) "停用" else "启用",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(primary.copy(alpha = 0.10f))
                                                    .clickable {
                                                        onRunMcpAction(
                                                            if (srv.enabled) "disable" else "enable",
                                                            srv.name,
                                                            srv.type,
                                                            "",
                                                            emptyList()
                                                        )
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                            if (!isBuiltin) {
                                                Text(
                                                    text = "移除",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = AgydColors.RiskCritical,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(7.dp))
                                                        .background(AgydColors.RiskCritical.copy(alpha = 0.10f))
                                                        .clickable {
                                                            onRunMcpAction("remove", srv.name, srv.type, "", emptyList())
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (srv.target.isNotBlank()) {
                                        Text(
                                            text = srv.target,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    AnimatedVisibility(visible = isExpanded && srv.tools.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(onSurface.copy(alpha = if (isDark) 0.04f else 0.03f))
                                                .padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            srv.tools.forEach { tool ->
                                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                    Text(
                                                        text = tool.name,
                                                        fontSize = 11.5.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = onSurface.copy(alpha = 0.92f)
                                                    )
                                                    if (tool.description.isNotBlank()) {
                                                        Text(
                                                            text = tool.description,
                                                            fontSize = 10.5.sp,
                                                            lineHeight = 14.sp,
                                                            color = muted,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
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
                            enabled = pluginInstallInput.isNotBlank() && !isLoading,
                            height = 42.dp,
                            onClick = {
                                val target = pluginInstallInput.trim()
                                pluginInstallInput = ""
                                onRunPluginAction("install", target)
                            },
                            modifier = Modifier.width(68.dp)
                        )
                    }

                    if (installedPlugins.isEmpty()) {
                        Text(
                            text = if (isLoading) "正在加载插件…" else "尚未安装插件，可在上方输入名称安装。",
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = muted,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(items = installedPlugins, key = { it.name }) { pl ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.035f))
                                        .border(0.75.dp, outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                                        .padding(11.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (pl.enabled) AgydColors.StatusConnected
                                                        else AgydColors.StatusDisconnected
                                                    )
                                            )
                                            Text(
                                                text = pl.name,
                                                fontSize = 13.5.sp,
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
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(primary.copy(alpha = 0.10f))
                                                    .clickable {
                                                        onRunPluginAction(if (pl.enabled) "disable" else "enable", pl.name)
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                            Text(
                                                text = "卸载",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = AgydColors.RiskCritical,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(AgydColors.RiskCritical.copy(alpha = 0.10f))
                                                    .clickable { onRunPluginAction("uninstall", pl.name) }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                    if (pl.description.isNotBlank()) {
                                        Text(
                                            text = pl.description,
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp,
                                            color = muted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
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
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (localSkills.isNotEmpty()) {
                            item(key = "hdr-skills") {
                                Text(
                                    text = "本地 Skills (${localSkills.size})",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = muted
                                )
                            }
                            items(items = localSkills, key = { "sk-${it.path}" }) { sk ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.035f))
                                        .clickable {
                                            onInsertSlashCommand(sk.name)
                                            onDismiss()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "/${sk.name}",
                                            fontSize = 12.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primary
                                        )
                                        if (sk.description.isNotBlank()) {
                                            Text(
                                                text = sk.description,
                                                fontSize = 11.sp,
                                                color = muted,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = sk.scope,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = muted
                                    )
                                }
                            }
                        }

                        item(key = "hdr-cmds") {
                            Text(
                                text = "斜杠命令 (${availableCommands.size}) · 点击填入输入框",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = muted,
                                modifier = Modifier.padding(top = if (localSkills.isNotEmpty()) 6.dp else 0.dp)
                            )
                        }
                        items(items = availableCommands, key = { "sc-${it.name}" }) { cmd ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(onSurface.copy(alpha = if (isDark) 0.045f else 0.035f))
                                    .clickable {
                                        onInsertSlashCommand(cmd.name)
                                        onDismiss()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "/${cmd.name}",
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primary
                                )
                                Text(
                                    text = cmd.description.ifBlank { "执行 /${cmd.name}" },
                                    fontSize = 11.5.sp,
                                    color = muted,
                                    maxLines = 1,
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
}

@Composable
internal fun GroupChevronGlyph(
    expanded: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(12.dp)) {
        val sw = 1.5.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (expanded) {
                moveTo(w * 0.22f, h * 0.36f)
                lineTo(w * 0.50f, h * 0.66f)
                lineTo(w * 0.78f, h * 0.36f)
            } else {
                moveTo(w * 0.36f, h * 0.22f)
                lineTo(w * 0.66f, h * 0.50f)
                lineTo(w * 0.36f, h * 0.78f)
            }
        }
        drawPath(path = path, color = color, style = stroke)
    }
}

@Composable
internal fun PluginBlocksGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(15.dp)) {
        val sw = 1.35.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        val cell = w * 0.32f
        val r = CornerRadius(2.dp.toPx())
        drawRoundRect(color = color, topLeft = Offset(w * 0.12f, h * 0.12f), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawRoundRect(color = color, topLeft = Offset(w * 0.56f, h * 0.12f), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawRoundRect(color = color, topLeft = Offset(w * 0.12f, h * 0.56f), size = Size(cell, cell), cornerRadius = r, style = stroke)
        drawCircle(color = color, radius = cell * 0.45f, center = Offset(w * 0.72f, h * 0.72f), style = stroke)
    }
}

@Composable
internal fun McpNodesGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(15.dp)) {
        val sw = 1.35.dp.toPx()
        val w = size.width
        val h = size.height
        val r = 2.0.dp.toPx()
        val c1 = Offset(w * 0.24f, h * 0.28f)
        val c2 = Offset(w * 0.76f, h * 0.28f)
        val c3 = Offset(w * 0.50f, h * 0.76f)
        drawLine(color = color, start = c1, end = c2, strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color = color, start = c1, end = c3, strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color = color, start = c2, end = c3, strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(color = color, radius = r, center = c1)
        drawCircle(color = color, radius = r, center = c2)
        drawCircle(color = color, radius = r, center = c3)
    }
}
