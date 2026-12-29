package io.github.comicfly.agyd.state

import io.github.comicfly.agyd.data.prefs.DEFAULT_WORK_DIR
import io.github.comicfly.agyd.data.prefs.UserPreferences
import io.github.comicfly.agyd.data.prefs.normalizeWorkDirPath
import io.github.comicfly.agyd.data.prefs.workDirDisplayName
import io.github.comicfly.agyd.data.protocol.SessionSummary
import java.net.URLDecoder

/**
 * Single source of truth for workspace directory resolution and display labels across
 * ON_DEVICE (Android Linux path), REMOTE_PC (host Windows/macOS/Linux path), and
 * ControlMode.REMOTE (official Antigravity remote workspace URI).
 */
object SessionWorkDirResolver {
    const val LABEL_LOCAL_DEFAULT_WORKSPACE = "默认工作区"
    const val LABEL_REMOTE_PC_WORKSPACE = "PC 默认工作区"
    const val LABEL_REMOTE_HOST_WORKSPACE = "远程主机工作区"

    fun fallbackLabel(isRemotePc: Boolean): String =
        if (isRemotePc) LABEL_REMOTE_PC_WORKSPACE else LABEL_LOCAL_DEFAULT_WORKSPACE

    /**
     * Resolves the effective working directory path for the active local or remote-PC session.
     * Prioritizes the session's own recorded `workDir` before falling back to mode preferences.
     * In REMOTE_PC mode, returns empty string instead of Android's `/data/local/tmp/agyd/workspace`
     * when no remote path is known yet.
     */
    fun resolveActiveWorkDir(
        sessionId: String?,
        sessions: List<SessionSummary>,
        preferences: UserPreferences
    ): String {
        val sessionWd = sessionId?.let { sid ->
            sessions.firstOrNull { it.sessionId == sid }?.workDir?.takeIf { it.isNotBlank() }
        }
        return if (preferences.isRemotePcDaemon) {
            sessionWd ?: preferences.remoteDaemonWorkDir.trim()
        } else {
            sessionWd ?: preferences.workDir
        }
    }

    /**
     * Resolves a human-readable working directory string for display headers and cards.
     */
    fun resolveDisplayWorkDir(
        effectiveWorkDir: String,
        preferences: UserPreferences
    ): String {
        if (effectiveWorkDir.isNotBlank()) return effectiveWorkDir
        return if (preferences.isRemotePcDaemon) {
            LABEL_REMOTE_PC_WORKSPACE
        } else {
            preferences.workDir.ifBlank { DEFAULT_WORK_DIR }
        }
    }

    /**
     * Decodes a remote Antigravity `file://` workspace URI into a readable path,
     * falling back to the remote instance name or [LABEL_REMOTE_HOST_WORKSPACE].
     */
    fun resolveRemoteHostWorkDir(
        rawWorkspaceUri: String?,
        instanceName: String?
    ): String {
        val raw = rawWorkspaceUri.orEmpty().trim()
        if (raw.isEmpty()) {
            return instanceName?.takeIf { it.isNotBlank() } ?: LABEL_REMOTE_HOST_WORKSPACE
        }
        val decoded = if (raw.startsWith("file://", ignoreCase = true)) {
            runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        } else {
            raw
        }
        return decoded
            .removePrefix("file:///")
            .removePrefix("file://")
            .ifBlank { instanceName?.takeIf { it.isNotBlank() } ?: LABEL_REMOTE_HOST_WORKSPACE }
    }

    /**
     * Resolves the path shown in the Workspace Inspector header for all three control modes.
     */
    fun resolveInspectorWorkDir(
        isOfficialRemote: Boolean,
        remoteWorkspaceUri: String?,
        remoteInstanceName: String?,
        effectiveWorkDir: String,
        preferences: UserPreferences
    ): String = if (isOfficialRemote) {
        resolveRemoteHostWorkDir(remoteWorkspaceUri, remoteInstanceName)
    } else {
        resolveDisplayWorkDir(effectiveWorkDir, preferences)
    }

    /**
     * Resolves a compact display label for a workspace path (used in sidebar groups, pills, and @-mentions).
     */
    fun displayName(rawPath: String, isRemotePc: Boolean): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return fallbackLabel(isRemotePc)
        val norm = normalizeWorkDirPath(trimmed)
        if (!isRemotePc && norm == normalizeWorkDirPath(DEFAULT_WORK_DIR)) {
            return LABEL_LOCAL_DEFAULT_WORKSPACE
        }
        return workDirDisplayName(trimmed, isRemotePc = isRemotePc)
    }
}
