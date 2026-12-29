package io.github.comicfly.agyd.data.runtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.topjohnwu.superuser.Shell
import io.github.comicfly.agyd.data.prefs.DropTargetMode
import io.github.comicfly.agyd.data.prefs.UpdateChannel
import io.github.comicfly.agyd.data.prefs.UserPreferences
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.EXPECTED_DAEMON_PROTOCOL_VERSION
import io.github.comicfly.agyd.data.remote.RemoteMediaAttachment
import io.github.comicfly.agyd.data.usage.DailyTokenBucket
import io.github.comicfly.agyd.data.usage.TokenHeatmapAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class RootCheckResult(
    val hasRoot: Boolean,
    val supportsMountMaster: Boolean,
    val detail: String
)

data class AgyProbeResult(
    val foundPath: String?,
    val version: String?,
    val meetsMinVersion: Boolean,
    val termuxOwnerUid: Int?,
    val detail: String
)

data class DaemonDeployResult(
    val ok: Boolean,
    val updated: Boolean,
    val sha256: String?,
    val message: String
)

data class LoginStartResult(
    val authUrl: String?,
    val rawOutput: String
)

data class AgyInstallResult(
    val path: String,
    val version: String,
    val sha256: String
)

data class WorkspaceArtifactItem(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val modifiedSec: Long,
    val isDirectory: Boolean = false
)

data class StagedAttachment(
    val id: String,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val stagedPath: String,
    val thumbnailPath: String? = null
)

data class KeepAliveApplyResult(
    val ok: Boolean,
    val appOomScore: Int?,
    val daemonOomScore: Int?,
    val detail: String
)

data class InstalledPluginInfo(
    val name: String,
    val version: String? = null,
    val enabled: Boolean = true,
    val description: String = "",
    val source: String? = null
)

data class McpDiscoveredToolInfo(
    val name: String,
    val description: String = ""
)

data class ConfiguredMcpServerInfo(
    val name: String,
    val type: String = "stdio",
    val enabled: Boolean = true,
    val target: String = "",
    val tools: List<McpDiscoveredToolInfo> = emptyList(),
    val health: McpServerHealth = if (enabled) McpServerHealth.UNKNOWN else McpServerHealth.DISABLED,
    val errorSummary: String? = null,
    val remediationHint: String? = null,
    val headerNames: List<String> = emptyList(),
    val hasAuthHeader: Boolean = false
)

data class LocalSkillInfo(
    val name: String,
    val description: String = "",
    val scope: String = "user",
    val path: String = ""
)

data class WorkspaceMentionEntry(
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L
)

data class DirectoryEntry(
    val name: String,
    val path: String
)

data class LocalTokenHeatmapScan(
    val daysByIso: Map<String, DailyTokenBucket>,
    val scannedSessions: Int,
    val bySession: Map<String, Map<String, DailyTokenBucket>> = emptyMap()
)

@Serializable
data class RemoteHeatmapCacheEntry(
    val instanceUuid: String,
    val cascadeId: String,
    val lastModifiedTime: String,
    val buckets: Map<String, DailyTokenBucket>
)

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String?,
    val hasUpdate: Boolean,
    val releaseUrl: String,
    val releaseNotes: String? = null,
    val apkAssetName: String? = null,
    val apkDownloadUrl: String? = null,
    val apkSizeBytes: Long? = null,
    val expectedSha256: String? = null,
    val publishedAt: String? = null,
    val isPrerelease: Boolean = false,
    val cachedFilePath: String? = null,
    val partialBytes: Long = 0L,
    val error: String? = null
)

data class AgyUpdateInfo(
    val currentVersion: String?,
    val latestVersion: String?,
    val hasUpdate: Boolean,
    val releaseUrl: String,
    val releaseNotes: String? = null,
    val assetName: String? = null,
    val downloadUrl: String? = null,
    val assetSizeBytes: Long? = null,
    val expectedSha256: String? = null,
    val expectedSha512: String? = null,
    val publishedAt: String? = null,
    val isPrerelease: Boolean = false,
    val cachedFilePath: String? = null,
    val partialBytes: Long = 0L,
    val error: String? = null
)

/**
 * Manages Root checks (`libsu`), `agyd` binary deployment from `assets/bin/agyd`,
 * one-click official Android Bionic `agy` (`cli_android_arm64.tar.gz`) download & SHA-512 verification
 * into agyd's own managed directory (`/data/local/tmp/agyd/bin/agy`, zero Termux dependency),
 * and live interactive `agy acp --login`.
 *
 * Strictly adheres to AGENTS.md: NEVER bundles closed-source `agy`, NEVER extracts OAuth tokens.
 */
class RootRuntimeManager(
    private val context: Context,
    private val wsClient: DaemonWsClient,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        const val MIN_AGY_VERSION = "1.5.25"
        const val DAEMON_INSTALL_PATH = "/data/adb/agyd/bin/agyd"
        const val MCP_BRIDGE_PATH = "/data/local/tmp/agyd/bin/agyd"
        const val MANAGED_AGY_BIN_PATH = "/data/local/tmp/agyd/bin/agy"
        const val MANAGED_AGY_HOME_DIR = "/data/local/tmp/agyd/home"
        const val OFFICIAL_ANDROID_MANIFEST_URL =
            "https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/android_arm64.json"
        const val OFFICIAL_ANDROID_STORAGE_PREFIX =
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/"
        const val OFFICIAL_ANDROID_ARM64_ASSET = "cli_android_arm64.tar.gz"
        const val OFFICIAL_RELEASES_API =
            "https://api.github.com/repos/google-antigravity/antigravity-cli/releases/latest"
        const val OFFICIAL_RELEASES_LIST_API =
            "https://api.github.com/repos/google-antigravity/antigravity-cli/releases?per_page=10"
        const val OFFICIAL_RELEASE_TAG_API_PREFIX =
            "https://api.github.com/repos/google-antigravity/antigravity-cli/releases/tags/"
        const val OFFICIAL_AGY_RELEASES_WEB_URL =
            "https://github.com/google-antigravity/antigravity-cli/releases"
        const val OFFICIAL_MUSL_ARM64_ASSET = "agy_cli_linux_arm64_musl.tar.gz"
        const val OFFICIAL_LINUX_ARM64_ASSET = "agy_cli_linux_arm64.tar.gz"
        const val AGYD_RELEASES_API =
            "https://api.github.com/repos/COMICFLY/agyd/releases/latest"
        const val AGYD_RELEASES_LIST_API =
            "https://api.github.com/repos/COMICFLY/agyd/releases?per_page=10"
        const val AGYD_RELEASES_WEB_URL =
            "https://github.com/COMICFLY/agyd/releases"

        fun isTrustedOfficialAgyUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            return url.startsWith(OFFICIAL_ANDROID_STORAGE_PREFIX)
        }

        /**
         * Selects the official Linux ARM64 `.tar.gz` asset from `google-antigravity/antigravity-cli`
         * releases (note: Android uses the official Bionic build from [OFFICIAL_ANDROID_MANIFEST_URL]).
         */
        fun selectOfficialLinuxArm64AssetName(assetNames: List<String>): String? {
            return assetNames.firstOrNull { it.equals(OFFICIAL_MUSL_ARM64_ASSET, ignoreCase = true) }
                ?: assetNames.firstOrNull { it.equals(OFFICIAL_LINUX_ARM64_ASSET, ignoreCase = true) }
                ?: assetNames.firstOrNull { name ->
                    val low = name.lowercase()
                    low.contains("linux") &&
                        (low.contains("arm64") || low.contains("aarch64")) &&
                        low.endsWith(".tar.gz")
                }
        }

        private fun parseSemVerParts(version: String?): List<Int>? {
            val raw = version?.trim()?.removePrefix("v")?.removePrefix("V")
                ?.substringBefore('-')?.substringBefore('+')
                ?.takeIf { it.isNotBlank() } ?: return null
            val parts = raw.split('.').mapNotNull { seg ->
                seg.takeWhile(Char::isDigit).toIntOrNull()
            }
            return parts.takeIf { it.isNotEmpty() }
        }

        private fun parsePreReleaseTag(version: String?): String? {
            val raw = version?.trim()?.removePrefix("v")?.removePrefix("V")
                ?.substringBefore('+') ?: return null
            val dash = raw.indexOf('-')
            return if (dash >= 0) raw.substring(dash + 1).trim().takeIf { it.isNotEmpty() } else null
        }

        private fun comparePreRelease(a: String?, b: String?): Int {
            // Stable (null) > any prerelease; local "-debug" < published CI/beta prereleases
            if (a == null && b == null) return 0
            if (a == null) return 1
            if (b == null) return -1
            if (a.equals(b, ignoreCase = true)) return 0
            if (a.equals("debug", ignoreCase = true)) return -1
            if (b.equals("debug", ignoreCase = true)) return 1
            val aParts = a.split('.', '-')
            val bParts = b.split('.', '-')
            val len = maxOf(aParts.size, bParts.size)
            for (i in 0 until len) {
                val ap = aParts.getOrNull(i) ?: return -1
                val bp = bParts.getOrNull(i) ?: return 1
                val ai = ap.toIntOrNull()
                val bi = bp.toIntOrNull()
                val cmp = when {
                    ai != null && bi != null -> ai.compareTo(bi)
                    else -> ap.compareTo(bp, ignoreCase = true)
                }
                if (cmp != 0) return cmp
            }
            return 0
        }

        /** Standard numeric SemVer comparison ignoring leading `v` and `-debug` / `-rc` suffixes. */
        fun compareSemVer(a: String?, b: String?): Int {
            val pa = parseSemVerParts(a) ?: return -1
            val pb = parseSemVerParts(b) ?: return 1
            val len = maxOf(pa.size, pb.size)
            for (i in 0 until len) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        /** Returns true iff `latest` is a valid SemVer strictly newer than `current` (including CI prerelease build numbers). */
        fun isVersionNewer(latest: String?, current: String?): Boolean {
            if (parseSemVerParts(latest) == null) return false
            if (parseSemVerParts(current) == null) return true
            val baseCmp = compareSemVer(latest, current)
            if (baseCmp != 0) return baseCmp > 0
            val lPre = parsePreReleaseTag(latest)
            val cPre = parsePreReleaseTag(current)
            // Treat local `0.1.0-debug` as same version as stable `v0.1.0`, unless latest is a numbered CI prerelease or newer
            if (lPre == null && cPre.equals("debug", ignoreCase = true)) return false
            return comparePreRelease(lPre, cPre) > 0
        }

        /**
         * Selects the APK asset matching the currently installed package variant so both
         * `io.github.comicfly.agyd` (release) and `io.github.comicfly.agyd.debug` (debug/coexist)
         * can perform seamless in-place updates from the same GitHub Release.
         */
        fun selectMatchingApkAssetName(
            assetNames: List<String>,
            isDebugPackage: Boolean
        ): String? {
            val apks = assetNames.filter { it.endsWith(".apk", ignoreCase = true) }
            if (apks.isEmpty()) return null
            fun isDebugVariantApk(name: String): Boolean {
                val low = name.lowercase()
                return low.endsWith("-debug.apk") || low.endsWith("-ci.apk") || low.contains(".debug")
            }
            val arm64Apks = apks.filter { it.contains("arm64", ignoreCase = true) }
            val pool = arm64Apks.ifEmpty { apks }
            return if (isDebugPackage) {
                pool.firstOrNull { it.endsWith("-debug.apk", ignoreCase = true) }
                    ?: pool.firstOrNull { isDebugVariantApk(it) }
                    ?: apks.firstOrNull { isDebugVariantApk(it) }
                    ?: pool.firstOrNull()
            } else {
                pool.firstOrNull { !isDebugVariantApk(it) }
                    ?: apks.firstOrNull { !isDebugVariantApk(it) }
                    ?: pool.firstOrNull()
            }
        }

        /** Parses standard `sha256sum` output to locate the 64-hex digest matching `targetFileName`. */
        fun parseSha256Sums(sumsText: String, targetFileName: String): String? {
            val targetBase = targetFileName.replace('\\', '/').substringAfterLast('/').trim()
            if (targetBase.isBlank()) return null
            val lineRegex = Regex("""^\s*([0-9a-fA-F]{64})\s+\*?(.+?)\s*$""")
            for (line in sumsText.lineSequence()) {
                val m = lineRegex.matchEntire(line) ?: continue
                val hash = m.groupValues[1].lowercase()
                val fileRef = m.groupValues[2].trim().replace('\\', '/').substringAfterLast('/')
                if (fileRef.equals(targetBase, ignoreCase = true)) {
                    return hash
                }
            }
            return null
        }

        /** Semver comparison verifying `version >= 1.5.25`. */
        fun isVersionAtLeast(version: String?, minVersion: String = MIN_AGY_VERSION): Boolean {
            if (parseSemVerParts(version) == null) return false
            return compareSemVer(version, minVersion) >= 0
        }

        /**
         * Resolves an Android SAF `OpenDocumentTree` document ID (e.g. `primary:Download/code`,
         * `home:notes`, `raw:/sdcard/work`, or `<vol>:<rel>`) to a real filesystem path.
         */
        fun resolveTreeDocumentIdToPath(docId: String?): String? {
            val raw = docId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (raw.startsWith("raw:")) {
                val abs = raw.removePrefix("raw:").trim()
                return abs.takeIf { it.startsWith("/") }
            }
            val colon = raw.indexOf(':')
            if (colon <= 0) {
                return if (raw.startsWith("/")) raw else null
            }
            val volume = raw.substring(0, colon)
            val rel = raw.substring(colon + 1).trimStart('/')
            return when {
                volume.equals("primary", ignoreCase = true) -> {
                    if (rel.isEmpty()) "/storage/emulated/0" else "/storage/emulated/0/$rel"
                }
                volume.equals("home", ignoreCase = true) -> {
                    if (rel.isEmpty()) "/storage/emulated/0/Documents" else "/storage/emulated/0/Documents/$rel"
                }
                else -> {
                    if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
                }
            }
        }
    }

    @Volatile
    private var activeLoginProcess: Process? = null
    @Volatile
    private var activeLoginReader: BufferedReader? = null
    @Volatile
    private var activeDnsBridge: LoopbackConnectBridge? = null

    suspend fun checkRootAndMountMaster(): RootCheckResult = withContext(Dispatchers.IO) {
        val shell = runCatching { Shell.getShell() }.getOrNull()
        val hasRoot = shell?.isRoot == true
        if (!hasRoot) {
            return@withContext RootCheckResult(
                hasRoot = false,
                supportsMountMaster = false,
                detail = "未获取 Root 权限，请在 Magisk / KernelSU / APatch 中授权。"
            )
        }
        val mmResult = Shell.cmd("su -mm -c id 2>/dev/null || id").exec()
        val supportsMm = mmResult.isSuccess && mmResult.out.joinToString("\n").contains("uid=0")
        RootCheckResult(
            hasRoot = true,
            supportsMountMaster = supportsMm,
            detail = mmResult.out.firstOrNull() ?: "uid=0(root)"
        )
    }

    /**
     * Compare SHA-256 of bundled `assets/bin/agyd` against `/data/adb/agyd/bin/agyd`.
     * If a running daemon needs replacement, handshakes `daemon_protocol_version` first and
     * refuses hot-swap while an active turn is executing.
     */
    suspend fun deployDaemonFromAssets(): DaemonDeployResult = withContext(Dispatchers.IO) {
        val assetBytes = runCatching {
            context.assets.open("bin/agyd").use { it.readBytes() }
        }.getOrElse {
            return@withContext DaemonDeployResult(
                ok = false,
                updated = false,
                sha256 = null,
                message = "未找到内置运行组件，请重新安装应用"
            )
        }

        val expectedSha = sha256Hex(assetBytes)
        val currentShaRes = Shell.cmd("sha256sum $DAEMON_INSTALL_PATH 2>/dev/null").exec()
        val currentSha = currentShaRes.out.firstOrNull()?.substringBefore(' ')?.trim()
        val mcpBridgeShaRes = Shell.cmd("sha256sum $MCP_BRIDGE_PATH 2>/dev/null").exec()
        val mcpBridgeSha = mcpBridgeShaRes.out.firstOrNull()?.substringBefore(' ')?.trim()

        if (currentSha.equals(expectedSha, ignoreCase = true) &&
            mcpBridgeSha.equals(expectedSha, ignoreCase = true)
        ) {
            return@withContext DaemonDeployResult(
                ok = true,
                updated = false,
                sha256 = expectedSha,
                message = "已是最新"
            )
        }

        // Fast path: if only the unprivileged MCP bridge copy under /data/local/tmp is missing or stale,
        // update it atomically without disrupting an already up-to-date running daemon.
        if (currentSha.equals(expectedSha, ignoreCase = true) &&
            !mcpBridgeSha.equals(expectedSha, ignoreCase = true)
        ) {
            val stagedBridge = File(context.cacheDir, "agyd.bridge.staged")
            stagedBridge.writeBytes(assetBytes)
            val bridgeRes = Shell.cmd(
                "mkdir -p /data/local/tmp/agyd/bin /data/local/tmp/agyd/run",
                "chmod 0711 /data/local/tmp/agyd /data/local/tmp/agyd/bin /data/local/tmp/agyd/run",
                "cp '${stagedBridge.absolutePath}' '${MCP_BRIDGE_PATH}.new'",
                "chmod 0755 '${MCP_BRIDGE_PATH}.new'",
                "mv -f '${MCP_BRIDGE_PATH}.new' '$MCP_BRIDGE_PATH'"
            ).exec()
            stagedBridge.delete()
            return@withContext if (bridgeRes.isSuccess) {
                DaemonDeployResult(
                    ok = true,
                    updated = true,
                    sha256 = expectedSha,
                    message = "已更新"
                )
            } else {
                DaemonDeployResult(
                    ok = false,
                    updated = false,
                    sha256 = expectedSha,
                    message = "安装失败：${bridgeRes.err.joinToString("; ")}"
                )
            }
        }

        // Pre-upgrade safety check: handshake existing daemon to verify no active turn is running
        val probe = wsClient.probeRunningDaemonStatus()
        probe.onSuccess { hello ->
            if (hello.daemonProtocolVersion == EXPECTED_DAEMON_PROTOCOL_VERSION && hello.activeTurn.isActive) {
                return@withContext DaemonDeployResult(
                    ok = false,
                    updated = false,
                    sha256 = expectedSha,
                    message = "当前有任务正在执行，请等待完成或停止后再更新"
                )
            }
            Shell.cmd(
                "if [ -f /data/adb/agyd/run/agyd.pid ]; then kill -TERM $(cat /data/adb/agyd/run/agyd.pid) 2>/dev/null || true; fi",
                "pkill -TERM -f '/data/adb/agyd/bin/agyd serve' 2>/dev/null || true"
            ).exec()
            delay(1_200L)
            Shell.cmd(
                "pkill -KILL -f '/data/adb/agyd/bin/agyd serve' 2>/dev/null || true"
            ).exec()
        }

        val staged = File(context.cacheDir, "agyd.staged")
        staged.writeBytes(assetBytes)
        val cmdRes = Shell.cmd(
            "mkdir -p /data/adb/agyd/bin /data/local/tmp/agyd/bin /data/local/tmp/agyd/run",
            "chmod 0711 /data/local/tmp/agyd /data/local/tmp/agyd/bin /data/local/tmp/agyd/run",
            "cp '${staged.absolutePath}' '${DAEMON_INSTALL_PATH}.new'",
            "chmod 0755 '${DAEMON_INSTALL_PATH}.new'",
            "mv -f '${DAEMON_INSTALL_PATH}.new' '$DAEMON_INSTALL_PATH'",
            "cp '${staged.absolutePath}' '${MCP_BRIDGE_PATH}.new'",
            "chmod 0755 '${MCP_BRIDGE_PATH}.new'",
            "mv -f '${MCP_BRIDGE_PATH}.new' '$MCP_BRIDGE_PATH'"
        ).exec()
        staged.delete()

        if (!cmdRes.isSuccess) {
            return@withContext DaemonDeployResult(
                ok = false,
                updated = false,
                sha256 = expectedSha,
                message = "安装服务失败：${cmdRes.err.joinToString("; ")}"
            )
        }

        DaemonDeployResult(
            ok = true,
            updated = true,
            sha256 = expectedSha,
            message = "已就绪"
        )
    }

    /**
     * Probe `agy` inside agyd's own managed directory (`/data/local/tmp/agyd/bin/agy`) first
     * without scanning Termux directories. Distinguishes a missing binary from an incompatible
     * binary that fails to execute (e.g., glibc binary lacking `/lib/ld-linux-aarch64.so.1`).
     */
    suspend fun probeLocalAgy(preferredPath: String? = null): AgyProbeResult = withContext(Dispatchers.IO) {
        val candidates = buildList {
            add(MANAGED_AGY_BIN_PATH)
            if (!preferredPath.isNullOrBlank() && preferredPath.trim() != MANAGED_AGY_BIN_PATH) {
                add(preferredPath.trim())
            }
            add("/data/adb/agyd/bin/agy")
        }.distinct()

        var brokenCandidatePath: String? = null
        var brokenCandidateOldVer: String? = null
        var brokenIsExecIncompatible = false

        for (candidate in candidates) {
            val check = Shell.cmd("[ -x '$candidate' ] && stat -c '%u' '$candidate'").exec()
            if (!check.isSuccess) continue
            val ownerUid = check.out.firstOrNull()?.trim()?.toIntOrNull()
            val isTermux = candidate.startsWith("/data/data/com.termux") || candidate.startsWith("/data/user/0/com.termux")
            val runUid = if (isTermux && ownerUid != null) ownerUid else 2000
            val probeHome = if (isTermux) "/data/data/com.termux/files/home" else MANAGED_AGY_HOME_DIR
            val verOut = Shell.cmd("su $runUid -c \"HOME='$probeHome' '$candidate' --version\"").exec()
            val allLines = (verOut.out + verOut.err).map { it.trim() }
            val version = allLines.firstOrNull { Regex("""^v?\d+\.\d+\.\d+.*$""").matches(it) }
            val meets = verOut.isSuccess && isVersionAtLeast(version)
            if (meets) {
                return@withContext AgyProbeResult(
                    foundPath = candidate,
                    version = version,
                    meetsMinVersion = true,
                    termuxOwnerUid = if (isTermux) ownerUid else null,
                    detail = "已安装 v$version"
                )
            }
            if (brokenCandidatePath == null) {
                brokenCandidatePath = candidate
                brokenCandidateOldVer = version
                brokenIsExecIncompatible = version == null && (
                    verOut.code == 126 ||
                        verOut.code == 127 ||
                        allLines.any { it.contains("No such file or directory", ignoreCase = true) }
                    )
            }
        }

        if (brokenCandidatePath != null) {
            return@withContext AgyProbeResult(
                foundPath = brokenCandidatePath,
                version = brokenCandidateOldVer,
                meetsMinVersion = false,
                termuxOwnerUid = null,
                detail = if (brokenIsExecIncompatible) {
                    "当前安装包与系统不兼容，请重新下载安装"
                } else {
                    "当前版本过旧（${brokenCandidateOldVer ?: "未知"}），请更新至最新版"
                }
            )
        }

        AgyProbeResult(
            foundPath = null,
            version = null,
            meetsMinVersion = false,
            termuxOwnerUid = null,
            detail = "尚未安装官方 agy，请点击下方下载安装"
        )
    }

    private fun updatesCacheDir(): File = File(context.cacheDir, "updates").apply { mkdirs() }

    private fun safeCacheFileName(raw: String): String =
        raw.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")

    private fun appApkCacheFile(apkAssetName: String?, latestVersion: String?): File {
        val raw = apkAssetName?.takeIf { it.endsWith(".apk", ignoreCase = true) }
            ?: "agyd-${latestVersion ?: "latest"}.apk"
        return File(updatesCacheDir(), safeCacheFileName(raw))
    }

    private fun agyArchiveCacheFile(tag: String?, assetName: String?): File {
        val safeTag = safeCacheFileName(tag?.takeIf { it.isNotBlank() } ?: "latest")
        val safeAsset = safeCacheFileName(assetName?.takeIf { it.isNotBlank() } ?: OFFICIAL_ANDROID_ARM64_ASSET)
        return File(updatesCacheDir(), "agy-${safeTag}-${safeAsset}")
    }

    private fun digestFileHex(file: File, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyCachedFile(
        file: File,
        expectedSha256: String? = null,
        expectedSha512: String? = null,
        expectedSizeBytes: Long? = null
    ): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val sha512 = expectedSha512?.trim()?.takeIf { it.length == 128 }
        if (sha512 != null) {
            return runCatching { digestFileHex(file, "SHA-512").equals(sha512, ignoreCase = true) }.getOrDefault(false)
        }
        val sha256 = expectedSha256?.trim()?.takeIf { it.length == 64 }
        if (sha256 != null) {
            return runCatching { digestFileHex(file, "SHA-256").equals(sha256, ignoreCase = true) }.getOrDefault(false)
        }
        if (expectedSizeBytes != null && expectedSizeBytes > 0L) {
            return file.length() == expectedSizeBytes
        }
        return true
    }

    /**
     * Streams a download with local verified-cache reuse and HTTP Range resume (`*.part`),
     * computing SHA-512 (preferred when supplied) or SHA-256 over the full file before atomically
     * committing it into `finalFile`.
     */
    private fun downloadWithCacheAndResume(
        client: OkHttpClient,
        url: String,
        finalFile: File,
        expectedSha256: String? = null,
        expectedSha512: String? = null,
        expectedSizeBytes: Long? = null,
        label: String,
        forceRedownload: Boolean = false,
        onProgress: (String) -> Unit
    ): Pair<File, String> {
        val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
        if (forceRedownload) {
            finalFile.delete()
            partFile.delete()
        }

        val normSha512 = expectedSha512?.trim()?.takeIf { it.length == 128 }
        val normSha256 = expectedSha256?.trim()?.takeIf { it.length == 64 }
        val digestAlg = if (normSha512 != null) "SHA-512" else "SHA-256"
        val expectedDigest = normSha512 ?: normSha256

        // 1. Reuse complete verified local file (zero network!)
        if (finalFile.exists() && finalFile.length() > 0L) {
            onProgress("正在准备安装包…")
            val actual = runCatching { digestFileHex(finalFile, digestAlg) }.getOrNull()
            val valid = when {
                actual == null -> false
                expectedDigest != null -> actual.equals(expectedDigest, ignoreCase = true)
                expectedSizeBytes != null && expectedSizeBytes > 0L -> finalFile.length() == expectedSizeBytes
                else -> true
            }
            if (valid && actual != null) {
                onProgress("安装包已就绪")
                return finalFile to actual
            }
            finalFile.delete()
        }

        // 2. Check existing `.part` file for HTTP Range resume
        var existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
        if (expectedSizeBytes != null && expectedSizeBytes > 0L && existingBytes > expectedSizeBytes) {
            partFile.delete()
            existingBytes = 0L
        }

        fun performTransfer(resumeFrom: Long): Boolean {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "agyd-android")
            if (resumeFrom > 0L) {
                reqBuilder.header("Range", "bytes=$resumeFrom-")
                onProgress("继续下载（已下载 %.1f MB）…".format(resumeFrom / (1024.0 * 1024.0)))
            } else {
                onProgress("正在下载…")
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 416 && resumeFrom > 0L) {
                    return false
                }
                if (!resp.isSuccessful) error("下载失败：HTTP ${resp.code}")

                val isResumed = resp.code == 206 && resumeFrom > 0L
                val startOffset = if (isResumed) resumeFrom else 0L
                val bodyLen = resp.body.contentLength()
                val totalBytes = when {
                    expectedSizeBytes != null && expectedSizeBytes > 0L -> expectedSizeBytes
                    bodyLen > 0L -> startOffset + bodyLen
                    else -> -1L
                }

                val buf = ByteArray(64 * 1024)
                var downloaded = startOffset
                var lastEmitMs = 0L
                resp.body.byteStream().use { input ->
                    FileOutputStream(partFile, isResumed).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 250L) {
                                lastEmitMs = now
                                val dlMb = downloaded / (1024.0 * 1024.0)
                                if (totalBytes > 0L) {
                                    val totMb = totalBytes / (1024.0 * 1024.0)
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    onProgress("正在下载：%.1f / %.1f MB（%d%%）".format(dlMb, totMb, pct))
                                } else {
                                    onProgress("正在下载：%.1f MB".format(dlMb))
                                }
                            }
                        }
                        output.flush()
                    }
                }
                return true
            }
        }

        val ok = performTransfer(existingBytes)
        if (!ok) {
            val alreadyComplete = partFile.exists() && (
                (expectedDigest != null && runCatching { digestFileHex(partFile, digestAlg).equals(expectedDigest, ignoreCase = true) }.getOrDefault(false)) ||
                    (expectedDigest == null && expectedSizeBytes != null && partFile.length() == expectedSizeBytes)
                )
            if (!alreadyComplete) {
                partFile.delete()
                performTransfer(0L)
            }
        }

        onProgress("正在验证文件完整性…")
        val actualDigest = digestFileHex(partFile, digestAlg)
        if (expectedDigest != null && !actualDigest.equals(expectedDigest, ignoreCase = true)) {
            partFile.delete()
            error("文件校验未通过，请重试下载")
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        return finalFile to actualDigest
    }

    suspend fun clearAppUpdateCache(): Unit = withContext(Dispatchers.IO) {
        updatesCacheDir().listFiles()?.forEach { f ->
            if (!f.name.startsWith("agy-")) f.delete()
        }
    }

    suspend fun clearAgyUpdateCache(): Unit = withContext(Dispatchers.IO) {
        updatesCacheDir().listFiles()?.forEach { f ->
            if (f.name.startsWith("agy-")) f.delete()
        }
    }

    fun getPartialAppUpdateBytes(info: AppUpdateInfo?): Long {
        if (info == null) return 0L
        val finalFile = appApkCacheFile(info.apkAssetName, info.latestVersion)
        val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
        return if (partFile.exists()) partFile.length() else 0L
    }

    fun getPartialAgyUpdateBytes(info: AgyUpdateInfo?): Long {
        if (info == null) return 0L
        val finalFile = agyArchiveCacheFile(info.latestVersion, info.assetName)
        val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
        return if (partFile.exists()) partFile.length() else 0L
    }

    /**
     * One-click fetch of the unmodified official Android Bionic arm64 `agy` directly from
     * Google's official Antigravity CLI manifest (`android_arm64.json`), with local cache reuse,
     * HTTP Range resume, strict official SHA-512 verification, pre-swap execution verification,
     * and automatic rollback if anything fails.
     */
    suspend fun downloadLatestOfficialAgy(
        channel: UpdateChannel = UpdateChannel.STABLE,
        knownUpdate: AgyUpdateInfo? = null,
        forceRedownload: Boolean = false,
        proxyUrl: String? = null,
        onProgress: (String) -> Unit
    ): Result<AgyInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val root = checkRootAndMountMaster()
            if (!root.hasRoot) {
                error("未获取 Root 权限，请先在 KernelSU / Magisk 中授权。")
            }

            val resolvedUpdate = if (
                knownUpdate != null &&
                !knownUpdate.latestVersion.isNullOrBlank() &&
                isTrustedOfficialAgyUrl(knownUpdate.downloadUrl) &&
                !knownUpdate.expectedSha512.isNullOrBlank()
            ) {
                knownUpdate
            } else {
                onProgress("正在获取最新版本…")
                checkOfficialAgyUpdate(currentVersion = null, channel = channel, proxyUrl = proxyUrl)
            }

            if (!resolvedUpdate.error.isNullOrBlank()) {
                error(resolvedUpdate.error)
            }
            val tagName = resolvedUpdate.latestVersion
                ?.takeIf { it.isNotBlank() }
                ?: error("未获取到版本号")
            if (!isVersionAtLeast(tagName)) {
                error("最新版本 $tagName 低于最低支持版本 $MIN_AGY_VERSION")
            }
            val assetName = resolvedUpdate.assetName
                ?.takeIf { it.isNotBlank() }
                ?: OFFICIAL_ANDROID_ARM64_ASSET
            val downloadUrl = resolvedUpdate.downloadUrl
                ?.takeIf { isTrustedOfficialAgyUrl(it) }
                ?: error("下载地址不受信任")
            val expectedSha512 = resolvedUpdate.expectedSha512
                ?.trim()?.takeIf { it.length == 128 }
                ?: error("该版本缺少完整性校验信息")

            val client = buildClientWithOptionalProxy(proxyUrl)
            val archiveFile = agyArchiveCacheFile(tagName, assetName)
            // Keep only current version's agy archive to avoid bloating cacheDir
            updatesCacheDir().listFiles()?.forEach { old ->
                if (old.name.startsWith("agy-") && old.name != archiveFile.name && old.name != "${archiveFile.name}.part") {
                    old.delete()
                }
            }

            val (verifiedArchive, actualDigest) = downloadWithCacheAndResume(
                client = client,
                url = downloadUrl,
                finalFile = archiveFile,
                expectedSha512 = expectedSha512,
                expectedSizeBytes = resolvedUpdate.assetSizeBytes,
                label = "agy $tagName",
                forceRedownload = forceRedownload,
                onProgress = onProgress
            )

            onProgress("正在解压并验证…")
            val extractDir = "/data/local/tmp/agyd/.extract_agy"
            val stageArchive = "/data/local/tmp/agyd/.agy_stage.tar.gz"
            val backupBin = "${MANAGED_AGY_BIN_PATH}.bak"

            // Step 1: Extract & test the new binary BEFORE touching the existing working installation!
            val stageRes = Shell.cmd(
                "rm -rf '$extractDir' '$stageArchive'",
                "mkdir -p '$extractDir' /data/local/tmp/agyd/bin '$MANAGED_AGY_HOME_DIR' /data/local/tmp/agyd/tmp /data/local/tmp/agyd/workspace",
                "chmod 0711 /data/local/tmp/agyd /data/local/tmp/agyd/bin '$extractDir'",
                "chown 2000:2000 '$MANAGED_AGY_HOME_DIR' /data/local/tmp/agyd/tmp /data/local/tmp/agyd/workspace",
                "chmod 0700 '$MANAGED_AGY_HOME_DIR' /data/local/tmp/agyd/tmp",
                "chmod 0750 /data/local/tmp/agyd/workspace",
                "cp '${verifiedArchive.absolutePath}' '$stageArchive'",
                "tar -xzf '$stageArchive' -C '$extractDir' || (gzip -dc '$stageArchive' | tar -xf - -C '$extractDir')",
                "FOUND_BIN=\$(find '$extractDir' -type f \\( -name 'agy' -o -name 'antigravity' \\) | head -n 1)",
                "if [ -z \"\$FOUND_BIN\" ]; then FOUND_BIN=\$(find '$extractDir' -type f -perm -111 | head -n 1); fi",
                "[ -n \"\$FOUND_BIN\" ] || exit 42",
                "chmod 0755 \"\$FOUND_BIN\"",
                "echo \"STAGED_BIN:\$FOUND_BIN\""
            ).exec()

            val stagedBin = stageRes.out
                .firstOrNull { it.startsWith("STAGED_BIN:") }
                ?.removePrefix("STAGED_BIN:")
                ?.trim()
                ?.takeIf { it.isNotBlank() }

            if (!stageRes.isSuccess || stagedBin == null) {
                Shell.cmd("rm -rf '$extractDir' '$stageArchive'").exec()
                error("解压安装包失败，已保留原有版本")
            }

            // Pre-swap execution verification under shell UID 2000
            val preCheck = Shell.cmd("su 2000 -c \"HOME='$MANAGED_AGY_HOME_DIR' '$stagedBin' --version\"").exec()
            val preVer = (preCheck.out + preCheck.err)
                .map { it.trim() }
                .firstOrNull { Regex("""^v?\d+\.\d+\.\d+.*$""").matches(it) }
            if (!preCheck.isSuccess || preVer == null) {
                Shell.cmd("rm -rf '$extractDir' '$stageArchive'").exec()
                error("新版本无法在当前设备运行，已取消替换并保留原有版本")
            }

            // Step 2: Atomic swap with automatic backup & rollback
            onProgress("正在安装…")
            val swapRes = Shell.cmd(
                "pkill -TERM -f '$MANAGED_AGY_BIN_PATH' 2>/dev/null || true",
                "rm -f '$backupBin'",
                "if [ -f '$MANAGED_AGY_BIN_PATH' ]; then mv -f '$MANAGED_AGY_BIN_PATH' '$backupBin'; fi",
                "mv -f '$stagedBin' '$MANAGED_AGY_BIN_PATH'",
                "chmod 0755 '$MANAGED_AGY_BIN_PATH'",
                "rm -rf '$extractDir' '$stageArchive'"
            ).exec()

            if (!swapRes.isSuccess) {
                Shell.cmd(
                    "if [ -f '$backupBin' ] && [ ! -f '$MANAGED_AGY_BIN_PATH' ]; then mv -f '$backupBin' '$MANAGED_AGY_BIN_PATH'; fi",
                    "rm -rf '$extractDir' '$stageArchive'"
                ).exec()
                error("安装失败，已自动恢复原有版本")
            }

            // Step 3: Post-swap sanity check; rollback automatically on any unexpected error
            val verCheck = Shell.cmd("su 2000 -c \"HOME='$MANAGED_AGY_HOME_DIR' '$MANAGED_AGY_BIN_PATH' --version\"").exec()
            val installedVer = (verCheck.out + verCheck.err)
                .map { it.trim() }
                .firstOrNull { Regex("""^v?\d+\.\d+\.\d+.*$""").matches(it) }
            if (!verCheck.isSuccess || installedVer == null) {
                Shell.cmd(
                    "if [ -f '$backupBin' ]; then mv -f '$backupBin' '$MANAGED_AGY_BIN_PATH'; fi"
                ).exec()
                error("安装校验失败，已自动恢复原有版本")
            }

            Shell.cmd("rm -f '$backupBin'").exec()
            // Remove the ~85 MB archive after verified installation to free storage
            runCatching { verifiedArchive.delete() }

            AgyInstallResult(
                path = MANAGED_AGY_BIN_PATH,
                version = installedVer,
                sha256 = actualDigest
            )
        }
    }

    /**
     * Checks `COMICFLY/agyd` GitHub Releases for a newer Android APK version.
     * Supports both `STABLE` (`/releases/latest`) and `PRERELEASE` (`/releases?per_page=10`, including CI builds).
     */
    suspend fun checkAppUpdate(
        currentVersion: String,
        channel: UpdateChannel = UpdateChannel.STABLE,
        proxyUrl: String? = null
    ): AppUpdateInfo = withContext(Dispatchers.IO) {
        try {
            val client = buildClientWithOptionalProxy(proxyUrl)
            val apiUrl = when (channel) {
                UpdateChannel.STABLE -> AGYD_RELEASES_API
                UpdateChannel.PRERELEASE -> AGYD_RELEASES_LIST_API
            }
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "agyd-android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext AppUpdateInfo(
                        currentVersion = currentVersion,
                        latestVersion = null,
                        hasUpdate = false,
                        releaseUrl = AGYD_RELEASES_WEB_URL,
                        error = if (channel == UpdateChannel.STABLE) {
                            "暂无正式版本，可切换到测试版查看"
                        } else {
                            "暂无可用版本"
                        }
                    )
                }
                if (resp.code == 403 || resp.code == 429) {
                    val webFallback = runCatching {
                        checkAppUpdateViaGitHubWebFallback(client, currentVersion, channel)
                    }.getOrNull()
                    if (webFallback != null) {
                        return@withContext webFallback
                    }
                    val rateLimited = resp.header("X-RateLimit-Remaining") == "0" || resp.code == 429
                    return@withContext AppUpdateInfo(
                        currentVersion = currentVersion,
                        latestVersion = null,
                        hasUpdate = false,
                        releaseUrl = AGYD_RELEASES_WEB_URL,
                        error = if (rateLimited) {
                            "GitHub API 限流（HTTP ${resp.code}），请切换节点或稍后重试"
                        } else {
                            "查询失败：HTTP ${resp.code}"
                        }
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext AppUpdateInfo(
                        currentVersion = currentVersion,
                        latestVersion = null,
                        hasUpdate = false,
                        releaseUrl = AGYD_RELEASES_WEB_URL,
                        error = "查询失败：HTTP ${resp.code}"
                    )
                }
                val bodyStr = resp.body.string()
                val root = when (channel) {
                    UpdateChannel.STABLE -> AgydJson.parseToJsonElement(bodyStr).jsonObject
                    UpdateChannel.PRERELEASE -> {
                        val list = AgydJson.parseToJsonElement(bodyStr).jsonArray
                            .map { it.jsonObject }
                            .filterNot { it["draft"]?.jsonPrimitive?.contentOrNull == "true" }
                        list.firstOrNull() ?: return@withContext AppUpdateInfo(
                            currentVersion = currentVersion,
                            latestVersion = null,
                            hasUpdate = false,
                            releaseUrl = AGYD_RELEASES_WEB_URL,
                            error = "暂无可用版本"
                        )
                    }
                }
                val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val isPrerelease = root["prerelease"]?.jsonPrimitive?.contentOrNull == "true"
                val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.startsWith("https://github.com/") }
                    ?: AGYD_RELEASES_WEB_URL
                val notes = root["body"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                val publishedAt = root["published_at"]?.jsonPrimitive?.contentOrNull?.trim()
                val assets = root["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
                val isDebugPkg = context.packageName.endsWith(".debug", ignoreCase = true)
                val preferredApkName = selectMatchingApkAssetName(
                    assetNames = assets.mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull },
                    isDebugPackage = isDebugPkg
                )
                val apkAsset = preferredApkName?.let { target ->
                    assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == target }
                }
                val apkName = apkAsset?.get("name")?.jsonPrimitive?.contentOrNull
                val apkUrl = apkAsset?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.startsWith("https://github.com/COMICFLY/agyd/releases/") }
                val apkSize = apkAsset?.get("size")?.jsonPrimitive?.longOrNull
                var expectedSha = apkAsset?.get("digest")?.jsonPrimitive?.contentOrNull
                    ?.removePrefix("sha256:")?.trim()?.takeIf { it.length == 64 }

                if (expectedSha == null && !apkName.isNullOrBlank()) {
                    val sumsUrl = assets.firstOrNull {
                        it["name"]?.jsonPrimitive?.contentOrNull.equals("SHA256SUMS.txt", ignoreCase = true)
                    }?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.startsWith("https://github.com/COMICFLY/agyd/releases/") }
                    if (sumsUrl != null) {
                        val sumsText = runCatching {
                            client.newCall(
                                Request.Builder().url(sumsUrl).header("User-Agent", "agyd-android").build()
                            ).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
                        }.getOrNull()
                        if (!sumsText.isNullOrBlank()) {
                            expectedSha = parseSha256Sums(sumsText, apkName)
                        }
                    }
                }

                val cachedApk = appApkCacheFile(apkName, tag.ifBlank { null })
                val cachedPath = if (verifyCachedFile(cachedApk, expectedSha256 = expectedSha, expectedSizeBytes = apkSize)) cachedApk.absolutePath else null
                val partialFile = File(cachedApk.parentFile, "${cachedApk.name}.part")
                val partialBytes = if (cachedPath == null && partialFile.exists()) partialFile.length() else 0L

                AppUpdateInfo(
                    currentVersion = currentVersion,
                    latestVersion = tag.ifBlank { null },
                    hasUpdate = isVersionNewer(tag, currentVersion),
                    releaseUrl = htmlUrl,
                    releaseNotes = notes,
                    apkAssetName = apkName,
                    apkDownloadUrl = apkUrl,
                    apkSizeBytes = apkSize,
                    expectedSha256 = expectedSha,
                    publishedAt = publishedAt,
                    isPrerelease = isPrerelease,
                    cachedFilePath = cachedPath,
                    partialBytes = partialBytes
                )
            }
        } catch (e: Exception) {
            AppUpdateInfo(
                currentVersion = currentVersion,
                latestVersion = null,
                hasUpdate = false,
                releaseUrl = AGYD_RELEASES_WEB_URL,
                error = "检查失败：${e.message ?: e::class.java.simpleName}"
            )
        }
    }

    /**
     * Fallback when `api.github.com` returns HTTP 403/429 (unauthenticated IP rate limit).
     * Reads GitHub's non-API `releases.atom` feed + `releases/expanded_assets/<tag>` HTML
     * and `SHA256SUMS.txt` without consuming GitHub REST API quota.
     */
    private fun checkAppUpdateViaGitHubWebFallback(
        client: OkHttpClient,
        currentVersion: String,
        channel: UpdateChannel
    ): AppUpdateInfo? {
        val atomReq = Request.Builder()
            .url("$AGYD_RELEASES_WEB_URL.atom")
            .header("Accept", "application/atom+xml, application/xml, text/xml")
            .header("User-Agent", "agyd-android")
            .build()
        val atomXml = client.newCall(atomReq).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body.string()
        }
        val entryRegex = Regex("""<entry>([\s\S]*?)</entry>""")
        val tagLinkRegex = Regex("""href="https://github\.com/COMICFLY/agyd/releases/tag/([^"&<]+)"""")
        val updatedRegex = Regex("""<updated>([^<]+)</updated>""")

        var matchedTag: String? = null
        var matchedPublishedAt: String? = null
        for (match in entryRegex.findAll(atomXml)) {
            val block = match.groupValues[1]
            val rawTag = tagLinkRegex.find(block)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val isPre = rawTag.contains('-')
            if (channel == UpdateChannel.STABLE && isPre) continue
            matchedTag = rawTag
            matchedPublishedAt = updatedRegex.find(block)?.groupValues?.getOrNull(1)?.trim()
            break
        }
        val tag = matchedTag ?: return null
        val isPrerelease = tag.contains('-')
        val htmlUrl = "$AGYD_RELEASES_WEB_URL/tag/$tag"

        val assetsHtml = runCatching {
            val req = Request.Builder()
                .url("$AGYD_RELEASES_WEB_URL/expanded_assets/$tag")
                .header("Accept", "text/html")
                .header("User-Agent", "agyd-android")
                .build()
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body.string() else ""
            }
        }.getOrDefault("")

        val assetHrefRegex = Regex("""href="(/COMICFLY/agyd/releases/download/[^"]+/([^"/]+\.apk))"""")
        val assetMap = LinkedHashMap<String, String>()
        for (m in assetHrefRegex.findAll(assetsHtml)) {
            val relHref = m.groupValues[1]
            val name = m.groupValues[2]
            if (name !in assetMap) {
                assetMap[name] = "https://github.com$relHref"
            }
        }
        val isDebugPkg = context.packageName.endsWith(".debug", ignoreCase = true)
        val apkName = selectMatchingApkAssetName(
            assetNames = assetMap.keys.toList(),
            isDebugPackage = isDebugPkg
        )
        val apkUrl = apkName?.let { assetMap[it] }
        val apkSize = apkUrl?.let { url ->
            runCatching {
                client.newCall(
                    Request.Builder().url(url).head().header("User-Agent", "agyd-android").build()
                ).execute().use { headResp ->
                    if (headResp.isSuccessful) {
                        headResp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                    } else null
                }
            }.getOrNull()
        }

        var expectedSha: String? = null
        if (!apkName.isNullOrBlank()) {
            val sumsUrl = "$AGYD_RELEASES_WEB_URL/download/$tag/SHA256SUMS.txt"
            val sumsText = runCatching {
                client.newCall(
                    Request.Builder().url(sumsUrl).header("User-Agent", "agyd-android").build()
                ).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
            }.getOrNull()
            if (!sumsText.isNullOrBlank()) {
                expectedSha = parseSha256Sums(sumsText, apkName)
            }
        }

        val cachedApk = appApkCacheFile(apkName, tag)
        val cachedPath = if (verifyCachedFile(cachedApk, expectedSha256 = expectedSha, expectedSizeBytes = apkSize)) {
            cachedApk.absolutePath
        } else null
        val partialFile = File(cachedApk.parentFile, "${cachedApk.name}.part")
        val partialBytes = if (cachedPath == null && partialFile.exists()) partialFile.length() else 0L

        return AppUpdateInfo(
            currentVersion = currentVersion,
            latestVersion = tag,
            hasUpdate = isVersionNewer(tag, currentVersion),
            releaseUrl = htmlUrl,
            releaseNotes = null,
            apkAssetName = apkName,
            apkDownloadUrl = apkUrl,
            apkSizeBytes = apkSize,
            expectedSha256 = expectedSha,
            publishedAt = matchedPublishedAt,
            isPrerelease = isPrerelease,
            cachedFilePath = cachedPath,
            partialBytes = partialBytes
        )
    }

    /**
     * Checks Google's official Antigravity CLI Android Bionic manifest (`android_arm64.json`)
     * for the latest Android-compatible `agy` build, verifying official SHA-512 checksums and
     * optionally enriching release notes from GitHub Releases.
     */
    suspend fun checkOfficialAgyUpdate(
        currentVersion: String?,
        channel: UpdateChannel = UpdateChannel.STABLE,
        proxyUrl: String? = null
    ): AgyUpdateInfo = withContext(Dispatchers.IO) {
        try {
            val client = buildClientWithOptionalProxy(proxyUrl)
            val manifestReq = Request.Builder()
                .url(OFFICIAL_ANDROID_MANIFEST_URL)
                .header("Accept", "application/json")
                .header("User-Agent", "agyd-android")
                .build()
            client.newCall(manifestReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext AgyUpdateInfo(
                        currentVersion = currentVersion,
                        latestVersion = null,
                        hasUpdate = false,
                        releaseUrl = OFFICIAL_AGY_RELEASES_WEB_URL,
                        error = "查询失败：HTTP ${resp.code}"
                    )
                }
                val root = AgydJson.parseToJsonElement(resp.body.string()).jsonObject
                val version = root["version"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val downloadUrl = root["url"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { isTrustedOfficialAgyUrl(it) }
                val expectedSha512 = root["sha512"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.length == 128 }
                val assetName = downloadUrl
                    ?.substringAfterLast('/')
                    ?.substringBefore('?')
                    ?.takeIf { it.isNotBlank() }
                    ?: OFFICIAL_ANDROID_ARM64_ASSET

                if (version.isBlank() || downloadUrl == null || expectedSha512 == null) {
                    return@withContext AgyUpdateInfo(
                        currentVersion = currentVersion,
                        latestVersion = version.ifBlank { null },
                        hasUpdate = false,
                        releaseUrl = OFFICIAL_AGY_RELEASES_WEB_URL,
                        error = "版本信息异常，请稍后重试"
                    )
                }

                // Best-effort HEAD request for exact Content-Length (for progress bar & size display)
                val assetSize = runCatching {
                    client.newCall(
                        Request.Builder()
                            .url(downloadUrl)
                            .head()
                            .header("User-Agent", "agyd-android")
                            .build()
                    ).execute().use { headResp ->
                        if (headResp.isSuccessful) {
                            headResp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                        } else {
                            null
                        }
                    }
                }.getOrNull()

                // Best-effort release notes from official GitHub tag page
                var releaseNotes: String? = null
                var releaseUrl = "$OFFICIAL_AGY_RELEASES_WEB_URL/tag/$version"
                var publishedAt: String? = null
                runCatching {
                    client.newCall(
                        Request.Builder()
                            .url("$OFFICIAL_RELEASE_TAG_API_PREFIX$version")
                            .header("Accept", "application/vnd.github+json")
                            .header("User-Agent", "agyd-android")
                            .build()
                    ).execute().use { ghResp ->
                        if (ghResp.isSuccessful) {
                            val ghRoot = AgydJson.parseToJsonElement(ghResp.body.string()).jsonObject
                            releaseNotes = ghRoot["body"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                            ghRoot["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
                                ?.takeIf { it.startsWith("https://github.com/") }
                                ?.let { releaseUrl = it }
                            publishedAt = ghRoot["published_at"]?.jsonPrimitive?.contentOrNull?.trim()
                        }
                    }
                }

                val cachedArchive = agyArchiveCacheFile(version, assetName)
                val cachedPath = if (
                    verifyCachedFile(
                        file = cachedArchive,
                        expectedSha512 = expectedSha512,
                        expectedSizeBytes = assetSize
                    )
                ) {
                    cachedArchive.absolutePath
                } else {
                    null
                }
                val partialFile = File(cachedArchive.parentFile, "${cachedArchive.name}.part")
                val partialBytes = if (cachedPath == null && partialFile.exists()) partialFile.length() else 0L

                AgyUpdateInfo(
                    currentVersion = currentVersion,
                    latestVersion = version,
                    hasUpdate = isVersionNewer(version, currentVersion),
                    releaseUrl = releaseUrl,
                    releaseNotes = releaseNotes,
                    assetName = assetName,
                    downloadUrl = downloadUrl,
                    assetSizeBytes = assetSize,
                    expectedSha512 = expectedSha512,
                    publishedAt = publishedAt,
                    isPrerelease = channel == UpdateChannel.PRERELEASE && version.contains('-'),
                    cachedFilePath = cachedPath,
                    partialBytes = partialBytes
                )
            }
        } catch (e: Exception) {
            AgyUpdateInfo(
                currentVersion = currentVersion,
                latestVersion = null,
                hasUpdate = false,
                releaseUrl = OFFICIAL_AGY_RELEASES_WEB_URL,
                error = "检查失败：${e.message ?: e::class.java.simpleName}"
            )
        }
    }

    /**
     * Downloads (or reuses verified local cache / resumes partial download of) the latest `agyd` APK
     * from `COMICFLY/agyd` Releases into `cacheDir/updates/`, verifying SHA-256 when provided.
     */
    suspend fun downloadAppUpdateApk(
        update: AppUpdateInfo,
        forceRedownload: Boolean = false,
        proxyUrl: String? = null,
        onProgress: (String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val url = update.apkDownloadUrl
                ?.takeIf { it.startsWith("https://github.com/COMICFLY/agyd/releases/") }
                ?: error("该版本暂未提供安装包，请查看版本详情")
            val outFile = appApkCacheFile(update.apkAssetName, update.latestVersion)
            updatesCacheDir().listFiles()?.forEach { old ->
                if (!old.name.startsWith("agy-") && old.name != outFile.name && old.name != "${outFile.name}.part") {
                    old.delete()
                }
            }

            val client = buildClientWithOptionalProxy(proxyUrl)
            val (verifiedApk, _) = downloadWithCacheAndResume(
                client = client,
                url = url,
                finalFile = outFile,
                expectedSha256 = update.expectedSha256,
                expectedSizeBytes = update.apkSizeBytes,
                label = "安装包",
                forceRedownload = forceRedownload,
                onProgress = onProgress
            )
            onProgress("准备安装…")
            verifiedApk
        }
    }

    /** Gracefully stops running `agyd serve` before replacing managed binaries. */
    suspend fun stopDaemonGracefully(): Unit = withContext(Dispatchers.IO) {
        Shell.cmd(
            "pkill -TERM -f 'agyd serve' 2>/dev/null || true",
            "sleep 0.5",
            "pkill -KILL -f 'agyd serve' 2>/dev/null || true"
        ).exec()
    }

    /**
     * Start `agyd serve` via `libsu` using agyd's own managed directories (default UID 2000).
     * Note: NEVER passes Bearer Token via CLI arguments — `agyd serve` writes `runtime.json` atomically.
     */
    suspend fun startDaemon(prefs: UserPreferences, runtimeJsonFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val agyPath = prefs.agyBinPath.ifBlank { MANAGED_AGY_BIN_PATH }
            val homeDir = if (agyPath.startsWith("/data/data/com.termux")) {
                "/data/data/com.termux/files/home"
            } else {
                MANAGED_AGY_HOME_DIR
            }

            val args = buildList {
                add(DAEMON_INSTALL_PATH)
                add("serve")
                add("--daemonize")
                add("--agy-bin"); add(agyPath)
                add("--work-dir"); add(prefs.workDir)
                add("--tmp-dir"); add(prefs.tmpDir)
                add("--home-dir"); add(homeDir)
                add("--runtime-json"); add(runtimeJsonFile.absolutePath)
                add("--app-package"); add(context.packageName)
                if (prefs.dropTargetMode == DropTargetMode.SHELL_2000) {
                    add("--drop-uid"); add("2000")
                    add("--drop-gid"); add("2000")
                } else if (prefs.detectedTermuxUid != null) {
                    add("--drop-uid"); add(prefs.detectedTermuxUid.toString())
                    add("--drop-gid"); add(prefs.detectedTermuxUid.toString())
                }
                if (prefs.extraPath.isNotBlank()) {
                    add("--extra-path"); add(prefs.extraPath)
                }
                if (prefs.httpProxy.isNotBlank()) {
                    add("--http-proxy"); add(prefs.httpProxy)
                }
                if (prefs.httpsProxy.isNotBlank()) {
                    add("--https-proxy"); add(prefs.httpsProxy)
                }
                if (prefs.allProxy.isNotBlank()) {
                    add("--all-proxy"); add(prefs.allProxy)
                }
                if (prefs.enableWireLog) {
                    add("--enable-wire-log")
                }
            }

            val envPrefix = if (prefs.useGeminiApiKeyMode && prefs.geminiApiKey.isNotBlank()) {
                "GEMINI_API_KEY=${shellQuote(prefs.geminiApiKey.trim())} "
            } else {
                ""
            }
            val commandLine = envPrefix + args.joinToString(" ") { arg ->
                "'" + arg.replace("'", "'\"'\"'") + "'"
            }
            val result = Shell.cmd(commandLine).exec()
            if (!result.isSuccess) {
                error("启动服务失败：${result.err.joinToString("; ")}")
            }
        }
    }

    /**
     * Launch official `agy acp --login` as a live unprivileged process inside agyd's own managed
     * directory (`UID 2000`, `HOME=/data/local/tmp/agyd/home`), stream stdout until the official
     * PKCE OAuth URL appears, and keep stdin open for callback/code backfill.
     */
    suspend fun startInteractiveLogin(prefs: UserPreferences): LoginStartResult = withContext(Dispatchers.IO) {
        cleanupLoginSession()

        val root = checkRootAndMountMaster()
        if (!root.hasRoot) {
            return@withContext LoginStartResult(
                authUrl = null,
                rawOutput = "未获取 Root 权限，请先在 KernelSU / Magisk / APatch 中为 agyd 授予超级用户权限。"
            )
        }

        val agyPath = prefs.agyBinPath.ifBlank { MANAGED_AGY_BIN_PATH }.trim()
        val existsCheck = Shell.cmd("[ -x '$agyPath' ]").exec()
        if (!existsCheck.isSuccess) {
            return@withContext LoginStartResult(
                authUrl = null,
                rawOutput = "尚未安装 agy，请先下载安装。"
            )
        }

        val isTermux = agyPath.startsWith("/data/data/com.termux") || agyPath.startsWith("/data/user/0/com.termux")
        val uid = if (isTermux) {
            prefs.detectedTermuxUid ?: Shell.cmd("stat -c '%u' '$agyPath' 2>/dev/null").exec()
                .out.firstOrNull()?.trim()?.toIntOrNull() ?: 2000
        } else {
            2000
        }
        val home = if (isTermux) "/data/data/com.termux/files/home" else MANAGED_AGY_HOME_DIR
        val tmpDir = prefs.tmpDir.ifBlank { "/data/local/tmp/agyd/tmp" }

        // Ensure isolated home & tmp exist and are writable by dropped UID
        if (!isTermux) {
            Shell.cmd(
                "mkdir -p '$home' '$tmpDir'",
                "chmod 0711 /data/local/tmp/agyd",
                "chown $uid:$uid '$home' '$tmpDir'",
                "chmod 0700 '$home' '$tmpDir'"
            ).exec()
        }

        // Official Linux-musl `agy` reads `/etc/resolv.conf` which does not exist on Android.
        // If user has no explicit proxy configured, start an ephemeral 127.0.0.1-only CONNECT
        // bridge using Android's native netd/TUN DNS resolver for the duration of login.
        val hasUserProxy = prefs.httpProxy.isNotBlank() || prefs.httpsProxy.isNotBlank() || prefs.allProxy.isNotBlank()
        val proxyExports = if (hasUserProxy) {
            buildString {
                if (prefs.httpProxy.isNotBlank()) append("HTTP_PROXY='${prefs.httpProxy}' ")
                if (prefs.httpsProxy.isNotBlank()) append("HTTPS_PROXY='${prefs.httpsProxy}' ")
                if (prefs.allProxy.isNotBlank()) append("ALL_PROXY='${prefs.allProxy}' ")
            }
        } else {
            val bridge = LoopbackConnectBridge.start()
            activeDnsBridge = bridge
            "HTTP_PROXY='http://127.0.0.1:${bridge.port}' HTTPS_PROXY='http://127.0.0.1:${bridge.port}' "
        }

        val certDir = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
        val innerCmd = "${proxyExports}SSL_CERT_DIR='$certDir' HOME='$home' TMPDIR='$tmpDir' LANG='C.UTF-8' NO_PROXY='127.0.0.1,localhost' '$agyPath' acp --login"
        val proc = runCatching {
            ProcessBuilder("su", "-c", "su $uid -c \"$innerCmd\"")
                .redirectErrorStream(true)
                .start()
        }.getOrElse { err ->
            cleanupLoginSession()
            return@withContext LoginStartResult(
                authUrl = null,
                rawOutput = "打开登录失败：${err.message}"
            )
        }

        activeLoginProcess = proc
        val urlRegex = Regex("""https://[^\s"'<>]+""")
        val collected = StringBuilder()
        var foundUrl: String? = null

        val reader = proc.inputStream.bufferedReader()
        activeLoginReader = reader
        val deadline = System.currentTimeMillis() + 12_000L
        while (System.currentTimeMillis() < deadline) {
            if (reader.ready()) {
                val line = reader.readLine() ?: break
                collected.appendLine(line)
                val match = urlRegex.find(line)?.value
                if (match != null && match.contains("accounts.google.com")) {
                    foundUrl = match
                    break
                }
            } else if (!proc.isAlive) {
                while (reader.ready()) {
                    val line = reader.readLine() ?: break
                    collected.appendLine(line)
                    if (foundUrl == null) {
                        val m = urlRegex.find(line)?.value
                        if (m != null && m.contains("accounts.google.com")) foundUrl = m
                    }
                }
                break
            } else {
                delay(50L)
            }
        }

        if (foundUrl == null) {
            cleanupLoginSession()
        }

        LoginStartResult(authUrl = foundUrl, rawOutput = collected.toString().trim())
    }

    /**
     * Feed the user-pasted callback URL or authorization code into the waiting `agy acp --login`
     * process's stdin and wait for official CLI authentication to complete.
     */
    suspend fun submitInteractiveLoginCode(codeOrUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val proc = activeLoginProcess
            ?: return@withContext Result.failure(IllegalStateException("请先点击「使用 Google 账号登录」。"))

        if (!proc.isAlive) {
            cleanupLoginSession()
            return@withContext Result.failure(IllegalStateException("登录会话已超时，请重新点击登录。"))
        }

        val reader = activeLoginReader ?: proc.inputStream.bufferedReader()
        runCatching {
            proc.outputStream.bufferedWriter().use { writer ->
                writer.write(codeOrUrl.trim())
                writer.newLine()
                writer.flush()
            }
            val output = reader.readText().trim()
            val exitCode = proc.waitFor()
            cleanupLoginSession()
            if (exitCode == 0) {
                output.ifBlank { "登录成功" }
            } else {
                error("登录失败：${output.take(360)}")
            }
        }.onFailure {
            cleanupLoginSession()
        }
    }

    private fun cleanupLoginSession() {
        try {
            activeLoginProcess?.destroyForcibly()
        } catch (_: Exception) {
        }
        activeLoginProcess = null
        activeLoginReader = null
        activeDnsBridge?.close()
        activeDnsBridge = null
    }

    private fun buildClientWithOptionalProxy(proxyUrl: String?): OkHttpClient {
        val raw = proxyUrl?.trim().orEmpty()
        if (raw.isBlank()) return httpClient
        val uri = runCatching { URI(raw) }.getOrNull() ?: return httpClient
        val host = uri.host ?: return httpClient
        val port = if (uri.port > 0) uri.port else return httpClient
        val type = if (uri.scheme.equals("socks5", ignoreCase = true) || uri.scheme.equals("socks", ignoreCase = true)) {
            Proxy.Type.SOCKS
        } else {
            Proxy.Type.HTTP
        }
        return httpClient.newBuilder()
            .proxy(Proxy(type, InetSocketAddress(host, port)))
            .build()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun shellQuote(s: String): String = "'${s.replace("'", "'\\''")}'"

    /**
     * Apply strictly-scoped Root background keep-alive protections for this package and the
     * `agyd` daemon (never touches global system freezer or other apps):
     * 1. Silently grant `POST_NOTIFICATIONS` so the foreground keep-alive notification works.
     * 2. Add package to Android Doze whitelist + AppOps background/wakelock/MIUI autostart allow.
     * 3. Set standby bucket to `active`.
     * 4. Escape both this app PID (`oom_score_adj = -500`) and the `agyd` daemon PID
     *    (`oom_score_adj = -900`) into root cgroup `/sys/fs/cgroup/cgroup.procs` so OEM /
     *    tombstone cgroupv2 freezers cannot suspend background Live Updates polling.
     */
    suspend fun applyRootKeepAlive(): KeepAliveApplyResult = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val appPid = android.os.Process.myPid()
        val appUid = android.os.Process.myUid()
        val qPkg = shellQuote(pkg)

        val cmds = arrayOf(
            "pm grant $qPkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true",
            "dumpsys deviceidle whitelist +$qPkg 2>/dev/null || true",
            "cmd appops set $qPkg RUN_IN_BACKGROUND allow 2>/dev/null || true",
            "cmd appops set $qPkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true",
            "cmd appops set $qPkg WAKE_LOCK allow 2>/dev/null || true",
            "cmd appops set $qPkg START_FOREGROUND allow 2>/dev/null || true",
            "cmd appops set $qPkg 10008 allow 2>/dev/null || true",
            "cmd appops set $qPkg 10021 allow 2>/dev/null || true",
            "cmd activity set-standby-bucket $qPkg active 2>/dev/null || true",
            "echo -500 > /proc/$appPid/oom_score_adj 2>/dev/null || true",
            "for f in /sys/fs/cgroup/apps/uid_$appUid/pid_$appPid/cgroup.freeze /sys/fs/cgroup/uid_$appUid/pid_$appPid/cgroup.freeze; do if [ -f \"\$f\" ]; then echo 0 > \"\$f\" 2>/dev/null || true; fi; done",
            "if [ -w /sys/fs/cgroup/cgroup.procs ]; then echo $appPid > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true; fi",
            "for p in \$(pidof agyd 2>/dev/null); do echo \$p > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true; echo -900 > /proc/\$p/oom_score_adj 2>/dev/null || true; done",
            "APP_OOM=\$(cat /proc/$appPid/oom_score_adj 2>/dev/null || echo '?')",
            "DAEMON_PID=\$(pidof agyd 2>/dev/null | awk '{print \$1}')",
            "DAEMON_OOM=\$(if [ -n \"\$DAEMON_PID\" ]; then cat /proc/\$DAEMON_PID/oom_score_adj 2>/dev/null; else echo '?'; fi)",
            "echo \"KEEPALIVE_RESULT:\$APP_OOM:\$DAEMON_OOM\""
        )

        val res = Shell.cmd(*cmds).exec()
        val marker = res.out.lastOrNull { it.startsWith("KEEPALIVE_RESULT:") }
        val parts = marker?.removePrefix("KEEPALIVE_RESULT:")?.split(':')
        val appOom = parts?.getOrNull(0)?.trim()?.toIntOrNull()
        val daemonOom = parts?.getOrNull(1)?.trim()?.toIntOrNull()
        val ok = res.isSuccess && (appOom != null && appOom <= 0)
        KeepAliveApplyResult(
            ok = ok,
            appOomScore = appOom,
            daemonOomScore = daemonOom,
            detail = if (ok) {
                "后台保活已开启"
            } else {
                "后台保活部分生效"
            }
        )
    }

    /**
     * Lightweight OOM & cgroupv2 freezer escape reinforcement called shortly after the app enters
     * background (or immediately when the local daemon attaches), keeping ONLY this app process
     * and the local `agyd` daemon responsive when the user has enabled background keep-alive.
     */
    suspend fun reinforceBackgroundProtection(immediateOnly: Boolean = false) = withContext(Dispatchers.IO) {
        val appPid = android.os.Process.myPid()
        val appUid = android.os.Process.myUid()
        val cmd = arrayOf(
            "echo -500 > /proc/$appPid/oom_score_adj 2>/dev/null || true",
            "for f in /sys/fs/cgroup/apps/uid_$appUid/pid_$appPid/cgroup.freeze /sys/fs/cgroup/uid_$appUid/pid_$appPid/cgroup.freeze; do if [ -f \"\$f\" ]; then echo 0 > \"\$f\" 2>/dev/null || true; fi; done",
            "if [ -w /sys/fs/cgroup/cgroup.procs ]; then echo $appPid > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true; fi",
            "for p in \$(pidof agyd 2>/dev/null); do echo \$p > /sys/fs/cgroup/cgroup.procs 2>/dev/null || true; echo -900 > /proc/\$p/oom_score_adj 2>/dev/null || true; done"
        )
        if (immediateOnly) {
            Shell.cmd(*cmd).exec()
            return@withContext
        }
        delay(500L)
        Shell.cmd(*cmd).exec()
        // Second pass after 3.5s in case an OEM or tombstone freezer re-attaches after onStop().
        delay(3_500L)
        Shell.cmd(*cmd).exec()
    }

    /**
     * Release the app-process cgroup escape and OOM score override when the user explicitly
     * turns off background keep-alive. Strictly scoped to this app PID only.
     */
    suspend fun releaseRootKeepAlive() = withContext(Dispatchers.IO) {
        val appPid = android.os.Process.myPid()
        val appUid = android.os.Process.myUid()
        val cmd = arrayOf(
            "for d in /sys/fs/cgroup/apps/uid_$appUid/pid_$appPid /sys/fs/cgroup/uid_$appUid/pid_$appPid; do if [ -w \"\$d/cgroup.procs\" ]; then echo $appPid > \"\$d/cgroup.procs\" 2>/dev/null || true; break; fi; done",
            "echo 0 > /proc/$appPid/oom_score_adj 2>/dev/null || true"
        )
        Shell.cmd(*cmd).exec()
    }

    /**
     * Copy a user-selected document URI into `<workDir>/.agyd_uploads/` with `shell` (UID 2000)
     * read permissions so `agy` can natively read, inspect, or edit the attached file.
     */
    suspend fun stageAttachmentUri(uri: Uri, workDir: String): Result<StagedAttachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cr = context.contentResolver
                var displayName = "attachment"
                var queriedSize = -1L
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0) {
                            c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                            queriedSize = c.getLong(sizeIdx)
                        }
                    }
                }
                val mimeType = cr.getType(uri) ?: "application/octet-stream"
                val maxBytes = 50L * 1024L * 1024L
                if (queriedSize > maxBytes) {
                    error("文件超过 50MB 限制：$displayName")
                }

                val safeName = displayName
                    .replace(Regex("""[^A-Za-z0-9._\-\u4e00-\u9fff]"""), "_")
                    .take(80)
                    .ifBlank { "file" }
                val cacheDir = File(context.cacheDir, "staged_uploads").apply { mkdirs() }
                val ts = System.currentTimeMillis()
                val tempFile = File(cacheDir, "${ts}_$safeName")

                var written = 0L
                val input = cr.openInputStream(uri) ?: error("无法读取所选文件：$displayName")
                input.use { src ->
                    FileOutputStream(tempFile).use { dst ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = src.read(buf)
                            if (n <= 0) break
                            written += n
                            if (written > maxBytes) {
                                tempFile.delete()
                                error("文件超过 50MB 限制：$displayName")
                            }
                            dst.write(buf, 0, n)
                        }
                    }
                }

                val cleanWorkDir = workDir.trimEnd('/').ifBlank { "/data/local/tmp/agyd/workspace" }
                val targetDir = "$cleanWorkDir/.agyd_uploads"
                val targetPath = "$targetDir/${ts}_$safeName"
                val qSrc = shellQuote(tempFile.absolutePath)
                val qDir = shellQuote(targetDir)
                val qDst = shellQuote(targetPath)

                val copyRes = Shell.cmd(
                    "mkdir -p $qDir && cp $qSrc $qDst && chmod 644 $qDst && chown 2000:2000 $qDst 2>/dev/null || true"
                ).exec()
                val finalPath = if (copyRes.isSuccess) {
                    tempFile.delete()
                    targetPath
                } else {
                    tempFile.setReadable(true, false)
                    tempFile.absolutePath
                }

                StagedAttachment(
                    id = "att-$ts-${safeName.hashCode()}",
                    displayName = displayName,
                    sizeBytes = written,
                    mimeType = mimeType,
                    stagedPath = finalPath
                )
            }
        }

    private fun resolveAttachmentMimeType(displayName: String, contentResolverType: String?): String {
        val raw = contentResolverType?.trim()?.lowercase()?.takeIf {
            it.isNotBlank() && it != "application/octet-stream" && it != "*/*"
        }
        if (raw != null) return raw
        return when (displayName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "pdf" -> "application/pdf"
            "md", "markdown" -> "text/markdown"
            "csv" -> "text/csv"
            "json", "jsonl" -> "application/json"
            "xml" -> "application/xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "txt", "log", "kt", "kts", "java", "py", "rs", "go", "js", "ts", "tsx", "jsx",
            "c", "cc", "cpp", "h", "hpp", "sh", "yaml", "yml", "toml", "ini", "cfg", "sql",
            "gradle", "properties", "env", "diff", "patch" -> "text/plain"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "zip" -> "application/zip"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
    }

    private fun compressBitmapToLimit(
        bitmap: Bitmap,
        maxEdge: Int,
        maxBytes: Int,
        format: Bitmap.CompressFormat
    ): ByteArray {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val longest = maxOf(w, h)
        val scaled = if (longest > maxEdge) {
            val ratio = maxEdge.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (w * ratio).toInt().coerceAtLeast(1),
                (h * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        try {
            if (format == Bitmap.CompressFormat.PNG) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                val bytes = out.toByteArray()
                if (bytes.size <= maxBytes) return bytes
            }
            var quality = 88
            var best = ByteArray(0)
            while (quality >= 42) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                best = out.toByteArray()
                if (best.size <= maxBytes) return best
                quality -= 12
            }
            return best
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * Stages a user-picked file in app cache for remote upload (no Root required).
     * Automatically optimizes large photos / HEIC images to <= 2000px & <= 3.75 MB plus a
     * <= 320px thumbnail matching official Antigravity media upload constraints.
     */
    suspend fun stageRemoteAttachmentUri(uri: Uri): Result<StagedAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val cr = context.contentResolver
            var displayName = "attachment"
            var queriedSize = -1L
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        queriedSize = c.getLong(sizeIdx)
                    }
                }
            }

            var mimeType = resolveAttachmentMimeType(displayName, cr.getType(uri))
            val isRasterImage = mimeType.startsWith("image/") &&
                mimeType != "image/svg+xml" &&
                mimeType != "image/gif"
            val maxRawBytes = if (isRasterImage) 25L * 1024L * 1024L else 15L * 1024L * 1024L
            if (queriedSize > maxRawBytes) {
                val mb = maxRawBytes / (1024L * 1024L)
                error("文件超过远程上传 ${mb}MB 限制：$displayName")
            }

            val safeName = displayName
                .replace(Regex("""[^A-Za-z0-9._\-\u4e00-\u9fff]"""), "_")
                .take(80)
                .ifBlank { "file" }
            val cacheDir = File(context.cacheDir, "remote_attachments").apply { mkdirs() }
            val ts = System.currentTimeMillis()
            val stagedFile = File(cacheDir, "${ts}_$safeName")

            var written = 0L
            val input = cr.openInputStream(uri) ?: error("无法读取所选文件：$displayName")
            input.use { src ->
                FileOutputStream(stagedFile).use { dst ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = src.read(buf)
                        if (n <= 0) break
                        written += n
                        if (written > maxRawBytes) {
                            stagedFile.delete()
                            val mb = maxRawBytes / (1024L * 1024L)
                            error("文件超过远程上传 ${mb}MB 限制：$displayName")
                        }
                        dst.write(buf, 0, n)
                    }
                }
            }

            var finalName = displayName
            var finalSize = written
            var thumbPath: String? = null

            if (isRasterImage) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(stagedFile.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val maxSrc = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (maxSrc / sample > 4000) sample *= 2
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = BitmapFactory.decodeFile(stagedFile.absolutePath, decodeOpts)
                    if (bmp != null) {
                        try {
                            val needsReencode = written > 3_932_160L ||
                                maxSrc > 2000 ||
                                mimeType == "image/heic" ||
                                mimeType == "image/heif" ||
                                mimeType == "image/bmp"
                            if (needsReencode) {
                                val fmt = if (mimeType == "image/png" && written <= 2_500_000L) {
                                    Bitmap.CompressFormat.PNG
                                } else {
                                    Bitmap.CompressFormat.JPEG
                                }
                                val compressed = compressBitmapToLimit(bmp, maxEdge = 2000, maxBytes = 3_932_160, format = fmt)
                                if (compressed.isNotEmpty()) {
                                    stagedFile.writeBytes(compressed)
                                    finalSize = compressed.size.toLong()
                                    if (fmt == Bitmap.CompressFormat.JPEG) {
                                        mimeType = "image/jpeg"
                                        if (finalName.endsWith(".heic", true) ||
                                            finalName.endsWith(".heif", true) ||
                                            finalName.endsWith(".bmp", true)
                                        ) {
                                            finalName = finalName.substringBeforeLast('.') + ".jpg"
                                        }
                                    }
                                }
                            }
                            val thumbBytes = compressBitmapToLimit(
                                bmp,
                                maxEdge = 320,
                                maxBytes = 24_576,
                                format = Bitmap.CompressFormat.JPEG
                            )
                            if (thumbBytes.isNotEmpty()) {
                                val thumbFile = File(cacheDir, "${ts}_${safeName}.thumb.jpg")
                                thumbFile.writeBytes(thumbBytes)
                                thumbPath = thumbFile.absolutePath
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }

            StagedAttachment(
                id = "remote-att-$ts-${safeName.hashCode()}",
                displayName = finalName,
                sizeBytes = finalSize,
                mimeType = mimeType,
                stagedPath = stagedFile.absolutePath,
                thumbnailPath = thumbPath
            )
        }
    }

    suspend fun readRemoteAttachmentMedia(att: StagedAttachment): Result<RemoteMediaAttachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = File(att.stagedPath)
                if (!file.exists() || !file.isFile) {
                    error("附件已失效，请重新选择：${att.displayName}")
                }
                val bytes = file.readBytes()
                val thumbBytes = att.thumbnailPath
                    ?.let { File(it) }
                    ?.takeIf { it.exists() && it.isFile }
                    ?.let { runCatching { it.readBytes() }.getOrNull() }
                RemoteMediaAttachment(
                    displayName = att.displayName,
                    mimeType = att.mimeType,
                    bytes = bytes,
                    thumbnailBytes = thumbBytes
                )
            }
        }

    fun deleteStagedRemoteAttachmentFiles(att: StagedAttachment) {
        runCatching {
            val f = File(att.stagedPath)
            if (f.parentFile?.name == "remote_attachments") {
                f.delete()
            }
            att.thumbnailPath?.let { File(it).delete() }
        }
    }

    suspend fun listWorkspaceArtifacts(
        workDir: String,
        extraPaths: List<String> = emptyList()
    ): List<WorkspaceArtifactItem> = withContext(Dispatchers.IO) {
        val dirs = linkedSetOf(
            workDir.trimEnd('/').ifBlank { "/data/local/tmp/agyd/workspace" },
            "/data/local/tmp/agyd/workspace",
            "/data/adb/agyd/workspace"
        )
        val cmd = buildString {
            for (d in dirs) {
                val qd = shellQuote(d)
                append("if [ -d $qd ]; then find $qd -maxdepth 3 -mindepth 1 ! -path '*/.*' -exec stat -L -c '%F|%s|%Y|%n' {} + 2>/dev/null; fi; ")
            }
            extraPaths
                .map { it.substringBefore(':').trim() }
                .filter { it.startsWith("/") && !it.startsWith("/proc/") }
                .distinct()
                .take(40)
                .forEach { p ->
                    val qp = shellQuote(p)
                    append("if [ -e $qp ]; then stat -L -c '%F|%s|%Y|%n' $qp 2>/dev/null; fi; ")
                }
        }
        val res = Shell.cmd(cmd).exec()
        val byPath = LinkedHashMap<String, WorkspaceArtifactItem>()
        for (line in res.out) {
            val parts = line.split('|', limit = 4)
            if (parts.size < 4) continue
            val typeStr = parts[0]
            val size = parts[1].toLongOrNull() ?: 0L
            val mtime = parts[2].toLongOrNull() ?: 0L
            val path = parts[3].trim()
            if (path.isBlank()) continue
            val isDir = typeStr.contains("directory", ignoreCase = true)
            val name = path.substringAfterLast('/').ifBlank { path }
            byPath[path] = WorkspaceArtifactItem(
                name = name,
                path = path,
                sizeBytes = size,
                modifiedSec = mtime,
                isDirectory = isDir
            )
        }
        byPath.values.sortedWith(
            compareByDescending<WorkspaceArtifactItem> { it.modifiedSec }.thenBy { it.name.lowercase() }
        )
    }

    suspend fun readArtifactPreview(path: String, maxBytes: Int = 262_144): String =
        withContext(Dispatchers.IO) {
            val cleanPath = path.trim()
                .substringBefore('#')
                .replace(Regex(""":\d+(?::\d+)?$"""), "")
            val directFile = File(cleanPath)
            if (directFile.isFile && directFile.canRead()) {
                val totalLen = directFile.length()
                if (totalLen == 0L) return@withContext "(空文件)"
                val bytes = runCatching {
                    directFile.inputStream().use { ins ->
                        val limit = minOf(totalLen, maxBytes.toLong()).toInt()
                        val buf = ByteArray(limit)
                        var offset = 0
                        while (offset < limit) {
                            val r = ins.read(buf, offset, limit - offset)
                            if (r <= 0) break
                            offset += r
                        }
                        if (offset == limit) buf else buf.copyOf(offset)
                    }
                }.getOrNull()
                if (bytes != null) {
                    val sample = minOf(bytes.size, 4096)
                    if ((0 until sample).any { bytes[it].toInt() == 0 }) {
                        return@withContext "(二进制文件，大小 ${totalLen / 1024} KB，不支持文本预览)"
                    }
                    val text = String(bytes, Charsets.UTF_8)
                    return@withContext if (totalLen > maxBytes) {
                        "$text\n\n// ─── 已截断：仅显示前 ${maxBytes / 1024} KB（文件共 ${totalLen / 1024} KB）───"
                    } else {
                        text
                    }
                }
            }

            val qp = shellQuote(cleanPath)
            val statRes = Shell.cmd(
                "if [ -f $qp ]; then " +
                    "stat -L -c %s $qp 2>/dev/null || stat -c %s $qp 2>/dev/null || wc -c < $qp; " +
                    "elif [ -d $qp ]; then echo DIR; else echo MISSING; fi"
            ).exec()
            val statVal = statRes.out.firstOrNull()?.trim().orEmpty()
            if (statVal == "DIR") return@withContext "(这是一个目录，非文件)"
            if (statVal == "MISSING" || statVal.isEmpty()) return@withContext "(文件不存在：$cleanPath)"
            val totalLen = statVal.toLongOrNull() ?: 0L
            if (totalLen == 0L) return@withContext "(空文件)"

            // Read raw bytes via base64 so trailing newlines, NUL bytes, and UTF-8 stay 100% lossless
            val b64Res = Shell.cmd(
                "(head -c $maxBytes $qp 2>/dev/null || dd if=$qp bs=4096 count=${(maxBytes + 4095) / 4096} 2>/dev/null || cat $qp 2>/dev/null) | (base64 2>/dev/null || toybox base64 2>/dev/null)"
            ).exec()
            val b64 = b64Res.out.joinToString("").trim()
            if (b64.isEmpty()) return@withContext "(读取失败或无权限)"
            val bytes = runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
                ?: return@withContext "(解码失败)"
            val sample = minOf(bytes.size, 4096)
            if ((0 until sample).any { bytes[it].toInt() == 0 }) {
                return@withContext "(二进制文件，大小 ${totalLen / 1024} KB，不支持文本预览)"
            }
            val text = String(bytes, Charsets.UTF_8)
            if (totalLen > maxBytes) {
                "$text\n\n// ─── 已截断：仅显示前 ${maxBytes / 1024} KB（文件共 ${totalLen / 1024} KB）───"
            } else {
                text
            }
        }

    suspend fun readArtifactBytes(path: String, maxBytes: Int = 8 * 1024 * 1024): ByteArray? =
        withContext(Dispatchers.IO) {
            val directFile = File(path)
            if (directFile.isFile && directFile.canRead() && directFile.length() in 1..maxBytes) {
                return@withContext runCatching { directFile.readBytes() }.getOrNull()
            }
            val qp = shellQuote(path)
            val sizeRes = Shell.cmd("if [ -f $qp ]; then stat -c %s $qp 2>/dev/null || wc -c < $qp; fi").exec()
            val size = sizeRes.out.firstOrNull()?.trim()?.toLongOrNull() ?: return@withContext null
            if (size <= 0L || size > maxBytes) return@withContext null
            val b64Res = Shell.cmd("base64 $qp 2>/dev/null").exec()
            val b64 = b64Res.out.joinToString("").trim()
            if (b64.isEmpty()) return@withContext null
            runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
        }

    /**
     * Resolves the child subagent `conversationId` for an `invoke_subagent` `toolCallId`
     * from `agy`'s parent conversation SQLite DB, since `agy acp` omits `rawOutput`/`content`
     * on `invoke_subagent` `tool_call` / `tool_call_update` notifications.
     */
    suspend fun resolveSubagentConversationId(
        parentSessionId: String,
        callId: String
    ): String? = withContext(Dispatchers.IO) {
        val safeSid = parentSessionId.trim()
        val safeCallId = callId.trim()
        if (safeSid.isEmpty() || safeCallId.isEmpty()) return@withContext null
        if (!safeSid.matches(Regex("""[0-9a-zA-Z_-]+"""))) return@withContext null
        if (!safeCallId.matches(Regex("""[0-9a-zA-Z_.:-]+"""))) return@withContext null
        val candidates = listOf(
            "/data/local/tmp/agyd/home/.gemini/antigravity-cli/conversations/$safeSid.db",
            "/data/adb/agyd/home/.gemini/antigravity-cli/conversations/$safeSid.db"
        )
        val qCall = shellQuote(safeCallId)
        val cmd = candidates.joinToString("; ") { path ->
            val qp = shellQuote(path)
            "if [ -f $qp ]; then strings $qp 2>/dev/null | grep -B 10 -F $qCall | grep -m 1 conversationId; fi"
        }
        val res = Shell.cmd(cmd).exec()
        val uuidRegex = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")
        res.out.firstNotNullOfOrNull { line -> uuidRegex.find(line)?.value }
    }

    /**
     * Permanently deletes a conversation's native `agy` SQLite DB and brain directory on disk.
     */
    suspend fun deleteSessionFiles(sessionId: String): Boolean = withContext(Dispatchers.IO) {
        val safeSid = sessionId.trim()
        if (safeSid.isEmpty() || !safeSid.matches(Regex("""[0-9a-zA-Z_-]+"""))) return@withContext false
        val homes = listOf("/data/local/tmp/agyd/home", "/data/adb/agyd/home")
        val cmd = homes.joinToString("; ") { home ->
            val dbBase = shellQuote("$home/.gemini/antigravity-cli/conversations/$safeSid.db")
            val brainDir = shellQuote("$home/.gemini/antigravity-cli/brain/$safeSid")
            "rm -f ${dbBase} ${dbBase}-wal ${dbBase}-shm 2>/dev/null; rm -rf $brainDir 2>/dev/null"
        }
        Shell.cmd(cmd).exec().isSuccess
    }

    /**
     * Validates `workDir` isolation from `tmpDir` (per AGENTS.md) and ensures the directory exists.
     */
    suspend fun ensureWorkDirExists(path: String, tmpDir: String): Result<String> = withContext(Dispatchers.IO) {
        val normPath = path.trim().let { if (it.length > 1) it.trimEnd('/') else it }
        val normTmp = tmpDir.trim().let { if (it.length > 1) it.trimEnd('/') else it }
        if (!normPath.startsWith("/")) {
            return@withContext Result.failure(IllegalArgumentException("工作目录必须是绝对路径（以 / 开头）"))
        }
        if (normPath == normTmp || normPath.startsWith("$normTmp/") || normTmp.startsWith("$normPath/")) {
            return@withContext Result.failure(IllegalArgumentException("工作目录不能与临时目录（$normTmp）重合"))
        }
        val qp = shellQuote(normPath)
        val isShared = normPath.startsWith("/sdcard") ||
            normPath.startsWith("/storage/emulated") ||
            normPath.startsWith("/mnt/sdcard")
        val cmd = if (isShared) {
            "mkdir -p $qp"
        } else {
            "mkdir -p $qp && chmod 755 $qp && chown 2000:2000 $qp 2>/dev/null || true"
        }
        val res = Shell.cmd(cmd).exec()
        if (res.isSuccess) {
            Result.success(normPath)
        } else {
            Result.failure(IllegalStateException("创建目录失败：${res.err.joinToString(" ").ifBlank { normPath }}"))
        }
    }

    private fun buildOfficialAgyCliPrefix(prefs: UserPreferences): String {
        val agyBin = prefs.agyBinPath.ifBlank { MANAGED_AGY_BIN_PATH }
        val homeDir = MANAGED_AGY_HOME_DIR
        val tmpDir = prefs.tmpDir.ifBlank { "/data/local/tmp/agyd/tmp" }
        val proxyExports = buildString {
            if (prefs.httpProxy.isNotBlank()) append(" HTTP_PROXY=${shellQuote(prefs.httpProxy)}")
            if (prefs.httpsProxy.isNotBlank()) append(" HTTPS_PROXY=${shellQuote(prefs.httpsProxy)}")
            if (prefs.allProxy.isNotBlank()) append(" ALL_PROXY=${shellQuote(prefs.allProxy)}")
        }
        return "env -i HOME=${shellQuote(homeDir)} TMPDIR=${shellQuote(tmpDir)} LANG=C.UTF-8 PATH=/system/bin:/system/xbin NO_PROXY=127.0.0.1,localhost$proxyExports ${shellQuote(agyBin)}"
    }

    /**
     * Queries installed plugins via unmodified official `agy plugin list --json`.
     */
    suspend fun listOfficialPlugins(prefs: UserPreferences): List<InstalledPluginInfo> = withContext(Dispatchers.IO) {
        val prefix = buildOfficialAgyCliPrefix(prefs)
        val res = Shell.cmd("$prefix plugin list --json 2>/dev/null").exec()
        val raw = res.out.joinToString("\n").trim()
        if (raw.isEmpty() || !raw.startsWith("[")) return@withContext emptyList()
        runCatching {
            AgydJson.parseToJsonElement(raw).jsonArray.mapNotNull { elem ->
                val obj = elem.jsonObject
                val name = obj["name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["id"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val version = obj["version"]?.jsonPrimitive?.contentOrNull
                val enabled = obj["enabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                    ?: (obj["status"]?.jsonPrimitive?.contentOrNull?.equals("disabled", ignoreCase = true) != true)
                val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val source = obj["marketplace"]?.jsonPrimitive?.contentOrNull
                    ?: obj["source"]?.jsonPrimitive?.contentOrNull
                InstalledPluginInfo(
                    name = name,
                    version = version,
                    enabled = enabled,
                    description = desc,
                    source = source
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Runs an allowlisted official `agy plugin <enable|disable|install|uninstall> <target>` command.
     */
    suspend fun runOfficialPluginAction(
        prefs: UserPreferences,
        action: String,
        target: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (action !in setOf("enable", "disable", "install", "uninstall")) {
            return@withContext Result.failure(IllegalArgumentException("不支持的插件操作: $action"))
        }
        val cleanTarget = target.trim()
        if (cleanTarget.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("插件名称或地址不能为空"))
        }
        val prefix = buildOfficialAgyCliPrefix(prefs)
        val res = Shell.cmd("$prefix plugin $action ${shellQuote(cleanTarget)} 2>&1").exec()
        val output = (res.out + res.err).joinToString("\n").trim()
        if (res.isSuccess) {
            Result.success(output.ifBlank { "已完成 $action: $cleanTarget" })
        } else {
            Result.failure(IllegalStateException(output.ifBlank { "执行 agy plugin $action 失败" }))
        }
    }

    private fun resolveDropUid(prefs: UserPreferences): Int {
        if (prefs.dropTargetMode == DropTargetMode.SHELL_2000) return 2000
        val bin = prefs.agyBinPath
        if (bin.contains("com.termux")) {
            val uid = Shell.cmd("stat -c '%u' ${shellQuote(bin)} 2>/dev/null").exec()
                .out.firstOrNull()?.trim()?.toIntOrNull()
            if (uid != null && uid > 0) return uid
        }
        return 2000
    }

    private fun readMcpConfigJsonRaw(): String {
        val configPath = "$MANAGED_AGY_HOME_DIR/.gemini/config/mcp_config.json"
        val res = Shell.cmd("cat ${shellQuote(configPath)} 2>/dev/null").exec()
        return res.out.joinToString("\n")
    }

    private fun writeMcpConfigJsonAtomic(content: String, dropUid: Int): Result<Unit> {
        val configDir = "$MANAGED_AGY_HOME_DIR/.gemini/config"
        val configPath = "$configDir/mcp_config.json"
        val tmpTarget = "$configDir/.mcp_config.json.tmp"
        val stageFile = File(context.cacheDir, "mcp_cfg_${System.nanoTime()}.tmp")
        return try {
            stageFile.writeText(content, Charsets.UTF_8)
            stageFile.setReadable(false, false)
            stageFile.setReadable(true, true)
            stageFile.setWritable(false, false)
            stageFile.setWritable(true, true)
            val res = Shell.cmd(
                "mkdir -p ${shellQuote(configDir)} && " +
                    "cp ${shellQuote(stageFile.absolutePath)} ${shellQuote(tmpTarget)} && " +
                    "chmod 0600 ${shellQuote(tmpTarget)} && " +
                    "chown $dropUid:$dropUid ${shellQuote(tmpTarget)} && " +
                    "mv -f ${shellQuote(tmpTarget)} ${shellQuote(configPath)}"
            ).exec()
            if (res.isSuccess) {
                Result.success(Unit)
            } else {
                val err = McpProbeHelper.redactSensitiveText((res.out + res.err).joinToString(" "))
                Result.failure(IllegalStateException(err.ifBlank { "写入 mcp_config.json 失败" }))
            }
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(McpProbeHelper.redactSensitiveText(t.message).ifBlank { "写入 mcp_config.json 失败" }))
        } finally {
            runCatching { stageFile.delete() }
        }
    }

    /**
     * Probes a stdio MCP server under the same dropped UID/GID used by `agyd serve` so permission
     * boundaries (e.g. root-only paths) are faithfully surfaced without weakening privilege drop.
     */
    private fun probeStdioMcpServer(
        prefs: UserPreferences,
        command: String,
        args: List<String>,
        env: Map<String, String> = emptyMap()
    ): McpProbeResult {
        val cleanCmd = command.trim()
        if (cleanCmd.isEmpty()) {
            return McpProbeResult(
                health = McpServerHealth.ERROR,
                errorSummary = "缺少可执行命令",
                remediationHint = "请检查 MCP 服务的 command 配置。"
            )
        }
        val dropUid = resolveDropUid(prefs)
        val homeDir = MANAGED_AGY_HOME_DIR
        val tmpDir = prefs.tmpDir.ifBlank { "/data/local/tmp/agyd/tmp" }
        val pathVal = buildString {
            if (prefs.extraPath.isNotBlank()) {
                append(prefs.extraPath.trim().trimEnd(':'))
                append(':')
            }
            append("/system/bin:/system/xbin")
        }
        val envParts = buildString {
            append("HOME=").append(shellQuote(homeDir))
            append(" TMPDIR=").append(shellQuote(tmpDir))
            append(" LANG=C.UTF-8")
            append(" PATH=").append(shellQuote(pathVal))
            append(" NO_PROXY=127.0.0.1,localhost")
            if (prefs.httpProxy.isNotBlank()) append(" HTTP_PROXY=").append(shellQuote(prefs.httpProxy))
            if (prefs.httpsProxy.isNotBlank()) append(" HTTPS_PROXY=").append(shellQuote(prefs.httpsProxy))
            if (prefs.allProxy.isNotBlank()) append(" ALL_PROXY=").append(shellQuote(prefs.allProxy))
            for ((k, v) in env) {
                if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$")) &&
                    !k.equals("LD_LIBRARY_PATH", ignoreCase = true)
                ) {
                    append(' ').append(k).append('=').append(shellQuote(v))
                }
            }
        }
        val cmdLine = buildString {
            append(shellQuote(cleanCmd))
            for (arg in args) {
                append(' ').append(shellQuote(arg))
            }
        }
        val handshake = McpProbeHelper.buildStdioHandshakeInput()
        val innerScript =
            "printf '%s' ${shellQuote(handshake)} | " +
                "if command -v timeout >/dev/null 2>&1; then " +
                "timeout 6 env -i $envParts $cmdLine; " +
                "else env -i $envParts $cmdLine; fi"
        val outLines = mutableListOf<String>()
        val errLines = mutableListOf<String>()
        val res = Shell.cmd("su $dropUid -c ${shellQuote(innerScript)}")
            .to(outLines, errLines)
            .exec()
        return McpProbeHelper.evaluateStdioProbeOutput(
            exitCode = res.code,
            stdout = outLines.joinToString("\n"),
            stderr = errLines.joinToString("\n"),
            command = cleanCmd,
            dropUid = dropUid,
            timedOut = res.code == 124
        )
    }

    /**
     * Tests an HTTP or Stdio MCP server connection before or after saving.
     */
    suspend fun testMcpConnection(
        prefs: UserPreferences,
        serverType: String,
        commandOrUrl: String,
        args: List<String> = emptyList(),
        headers: Map<String, String> = emptyMap()
    ): McpProbeResult = withContext(Dispatchers.IO) {
        if (serverType.equals("http", ignoreCase = true)) {
            McpProbeHelper.probeHttpMcpServer(
                url = commandOrUrl,
                headers = headers,
                baseClient = httpClient
            )
        } else {
            probeStdioMcpServer(
                prefs = prefs,
                command = commandOrUrl,
                args = args
            )
        }
    }

    /**
     * Lists official configured MCP servers via `agy mcp list`, joins `mcp_config.json` metadata
     * (header names only, never exposing secret values), and performs real MCP handshake probes
     * (`initialize` + `tools/list`) for every enabled server.
     */
    suspend fun listOfficialMcpServers(prefs: UserPreferences): List<ConfiguredMcpServerInfo> = withContext(Dispatchers.IO) {
        val prefix = buildOfficialAgyCliPrefix(prefs)
        val res = Shell.cmd("$prefix mcp list 2>/dev/null").exec()
        val servers = mutableListOf<ConfiguredMcpServerInfo>()
        for (line in res.out) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("NAME") || trimmed.startsWith("No MCP")) continue
            val cols = trimmed.split(Regex("\\s+"), limit = 4)
            if (cols.size >= 3) {
                val name = cols[0]
                val type = cols[1]
                val enabled = !cols[2].equals("disabled", ignoreCase = true)
                val target = cols.getOrNull(3).orEmpty()
                servers.add(
                    ConfiguredMcpServerInfo(
                        name = name,
                        type = type,
                        enabled = enabled,
                        target = target,
                        health = if (enabled) McpServerHealth.CHECKING else McpServerHealth.DISABLED
                    )
                )
            }
        }

        val configEntries = McpProbeHelper.extractMcpServerEntries(readMcpConfigJsonRaw())

        // Also scan native discovered MCP tool JSON schemas per server as fallback metadata
        val mcpCacheDir = "$MANAGED_AGY_HOME_DIR/.gemini/antigravity-cli/mcp"
        val toolsByServer = LinkedHashMap<String, MutableList<McpDiscoveredToolInfo>>()
        val scanRes = Shell.cmd(
            "if [ -d ${shellQuote(mcpCacheDir)} ]; then " +
                "for srv in ${shellQuote(mcpCacheDir)}/*; do " +
                "  [ -d \"\$srv\" ] || continue; " +
                "  sname=\$(basename \"\$srv\"); " +
                "  for f in \"\$srv\"/*.json; do " +
                "    [ -f \"\$f\" ] || continue; " +
                "    printf 'SRV|%s|%s\\n' \"\$sname\" \"\$(cat \"\$f\" 2>/dev/null | tr '\\n' ' ')\"; " +
                "  done; " +
                "done; fi"
        ).exec()
        for (line in scanRes.out) {
            if (!line.startsWith("SRV|")) continue
            val rest = line.removePrefix("SRV|")
            val sep = rest.indexOf('|')
            if (sep <= 0) continue
            val serverName = rest.substring(0, sep).trim()
            val jsonRaw = rest.substring(sep + 1).trim()
            runCatching {
                val obj = AgydJson.parseToJsonElement(jsonRaw).jsonObject
                val tName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val tDesc = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (tName.isNotEmpty()) {
                    toolsByServer.getOrPut(serverName) { mutableListOf() }
                        .add(McpDiscoveredToolInfo(name = tName, description = tDesc))
                }
            }
        }

        coroutineScope {
            servers.map { srv ->
                async(Dispatchers.IO) {
                    val cfg = configEntries[srv.name]
                    val headerNames = cfg?.headers?.keys?.sorted().orEmpty()
                    val hasAuth = headerNames.any {
                        it.equals("Authorization", ignoreCase = true) ||
                            it.contains("api-key", ignoreCase = true) ||
                            it.contains("token", ignoreCase = true)
                    }
                    val cachedTools = toolsByServer[srv.name]?.sortedBy { it.name }.orEmpty()

                    if (!srv.enabled) {
                        return@async srv.copy(
                            tools = cachedTools,
                            health = McpServerHealth.DISABLED,
                            headerNames = headerNames,
                            hasAuthHeader = hasAuth
                        )
                    }

                    val probe = if (srv.type.equals("http", ignoreCase = true) || cfg?.type == "http") {
                        val url = cfg?.url ?: srv.target
                        McpProbeHelper.probeHttpMcpServer(
                            url = url,
                            headers = cfg?.headers.orEmpty(),
                            baseClient = httpClient
                        )
                    } else {
                        val cmd = cfg?.command ?: srv.target.split(Regex("\\s+")).firstOrNull().orEmpty()
                        val args = cfg?.args ?: srv.target.split(Regex("\\s+")).drop(1)
                        probeStdioMcpServer(
                            prefs = prefs,
                            command = cmd,
                            args = args,
                            env = cfg?.env.orEmpty()
                        )
                    }

                    val finalTools = if (probe.health == McpServerHealth.CONNECTED) {
                        probe.tools.ifEmpty { cachedTools }
                    } else {
                        emptyList()
                    }
                    srv.copy(
                        tools = finalTools,
                        health = probe.health,
                        errorSummary = probe.errorSummary,
                        remediationHint = probe.remediationHint,
                        headerNames = headerNames,
                        hasAuthHeader = hasAuth
                    )
                }
            }.awaitAll()
        }
    }

    /**
     * Manages official MCP servers via `agy mcp <enable|disable|remove|add>` and safely persists
     * optional HTTP headers into `mcp_config.json` (mode `0600`, never passed on CLI argv or logged).
     */
    suspend fun runOfficialMcpAction(
        prefs: UserPreferences,
        action: String,
        name: String,
        serverType: String = "stdio",
        commandOrUrl: String = "",
        args: List<String> = emptyList(),
        headers: Map<String, String> = emptyMap()
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || !cleanName.matches(Regex("""[a-zA-Z0-9._-]+"""))) {
            return@withContext Result.failure(IllegalArgumentException("MCP 服务名称仅支持字母、数字、点、短横线或下划线"))
        }
        val dropUid = resolveDropUid(prefs)
        val prefix = buildOfficialAgyCliPrefix(prefs)
        val cmd = when (action) {
            "enable", "disable", "remove" -> "$prefix mcp $action ${shellQuote(cleanName)} 2>&1"
            "add" -> {
                val target = commandOrUrl.trim()
                if (target.isEmpty()) {
                    return@withContext Result.failure(IllegalArgumentException("请输入命令路径或 HTTP/SSE URL"))
                }
                val typeFlag = if (serverType == "http") "--type http" else "--type stdio"
                val argStr = args.filter { it.isNotBlank() }.joinToString(" ") { shellQuote(it) }
                if (argStr.isNotEmpty()) {
                    "$prefix mcp add $typeFlag ${shellQuote(cleanName)} ${shellQuote(target)} $argStr 2>&1"
                } else {
                    "$prefix mcp add $typeFlag ${shellQuote(cleanName)} ${shellQuote(target)} 2>&1"
                }
            }
            else -> return@withContext Result.failure(IllegalArgumentException("不支持的 MCP 操作: $action"))
        }
        val res = Shell.cmd(cmd).exec()
        val output = McpProbeHelper.redactSensitiveText((res.out + res.err).joinToString("\n"))

        if (res.isSuccess && action == "add" && serverType == "http" && headers.isNotEmpty()) {
            val mergedJson = McpProbeHelper.mergeMcpConfigHeaders(
                existingJson = readMcpConfigJsonRaw(),
                serverName = cleanName,
                url = commandOrUrl.trim(),
                headers = headers
            )
            val writeRes = writeMcpConfigJsonAtomic(mergedJson, dropUid)
            if (writeRes.isFailure) {
                return@withContext Result.failure(
                    writeRes.exceptionOrNull() ?: IllegalStateException("写入自定义请求头失败")
                )
            }
        }

        // Keep mcp_config.json strictly readable only by dropped UID (0600) to protect stored headers
        Shell.cmd(
            "chown -R $dropUid:$dropUid ${shellQuote("$MANAGED_AGY_HOME_DIR/.gemini/config")} 2>/dev/null || true; " +
                "chmod 0600 ${shellQuote("$MANAGED_AGY_HOME_DIR/.gemini/config/mcp_config.json")} 2>/dev/null || true"
        ).exec()
        if (res.isSuccess) {
            Result.success(output.ifBlank { "已完成 MCP $action: $cleanName" })
        } else {
            Result.failure(IllegalStateException(output.ifBlank { "执行 agy mcp $action 失败" }))
        }
    }

    /**
     * Discovers installed user & workspace Skills (`SKILL.md`) under official `.gemini/config/skills`
     * and `<workDir>/.agents/skills`.
     */
    suspend fun listLocalSkills(prefs: UserPreferences, workDir: String): List<LocalSkillInfo> = withContext(Dispatchers.IO) {
        val roots = listOf(
            "user" to "$MANAGED_AGY_HOME_DIR/.gemini/config/skills",
            "builtin" to "$MANAGED_AGY_HOME_DIR/.gemini/antigravity/builtin/skills",
            "workspace" to "${workDir.trimEnd('/')}/.agents/skills"
        )
        val cmd = buildString {
            for ((scope, root) in roots) {
                val qr = shellQuote(root)
                append(
                    "if [ -d $qr ]; then " +
                        "for f in $qr/*/SKILL.md; do " +
                        "  [ -f \"\$f\" ] || continue; " +
                        "  printf 'SKILL_BEGIN|%s|%s\\n' ${shellQuote(scope)} \"\$f\"; " +
                        "  head -n 16 \"\$f\" 2>/dev/null; " +
                        "  printf '\\nSKILL_END\\n'; " +
                        "done; fi; "
                )
            }
        }
        val res = Shell.cmd(cmd).exec()
        val out = mutableListOf<LocalSkillInfo>()
        var curScope: String? = null
        var curPath: String? = null
        val buf = StringBuilder()

        fun flushSkill() {
            val sc = curScope ?: return
            val p = curPath ?: return
            val lines = buf.toString().lines()
            var name = ""
            var desc = ""
            for (l in lines) {
                val t = l.trim()
                if (t.startsWith("name:", ignoreCase = true) && name.isEmpty()) {
                    name = t.substringAfter(':').trim().trim('"', '\'')
                } else if (t.startsWith("description:", ignoreCase = true) && desc.isEmpty()) {
                    desc = t.substringAfter(':').trim().trim('"', '\'')
                }
            }
            val fallbackName = p.substringBeforeLast("/SKILL.md").substringAfterLast('/')
            val finalName = name.ifBlank { fallbackName }
            if (finalName.isNotBlank()) {
                out.add(LocalSkillInfo(name = finalName, description = desc, scope = sc, path = p))
            }
            curScope = null
            curPath = null
            buf.clear()
        }

        for (line in res.out) {
            when {
                line.startsWith("SKILL_BEGIN|") -> {
                    flushSkill()
                    val parts = line.split('|', limit = 3)
                    curScope = parts.getOrNull(1)
                    curPath = parts.getOrNull(2)
                }
                line == "SKILL_END" -> flushSkill()
                curScope != null -> buf.append(line).append('\n')
            }
        }
        flushSkill()
        out.distinctBy { it.name }.sortedBy { it.name.lowercase() }
    }

    /**
     * Scans the active `workDir` (depth <= 3, excluding hidden/build dirs) for `@` mention autocomplete.
     */
    suspend fun listMentionableWorkspaceFiles(
        workDir: String,
        maxEntries: Int = 140
    ): List<WorkspaceMentionEntry> = withContext(Dispatchers.IO) {
        val base = workDir.trim().let { if (it.length > 1) it.trimEnd('/') else it }
            .ifBlank { "/data/local/tmp/agyd/workspace" }
        val qb = shellQuote(base)
        val res = Shell.cmd(
            "if [ -d $qb ]; then " +
                "find $qb -maxdepth 3 -mindepth 1 " +
                "! -path '*/.git/*' ! -path '*/node_modules/*' ! -path '*/target/*' ! -path '*/build/*' " +
                "-exec stat -c '%F|%s|%n' {} + 2>/dev/null | head -n $maxEntries; " +
                "fi"
        ).exec()
        val entries = mutableListOf<WorkspaceMentionEntry>()
        val prefixWithSlash = if (base == "/") "/" else "$base/"
        for (line in res.out) {
            val parts = line.split('|', limit = 3)
            if (parts.size < 3) continue
            val isDir = parts[0].contains("directory", ignoreCase = true)
            val size = parts[1].toLongOrNull() ?: 0L
            val abs = parts[2].trim()
            if (abs.isBlank()) continue
            val rel = abs.removePrefix(prefixWithSlash).ifBlank { abs }
            val name = abs.substringAfterLast('/').ifBlank { abs }
            entries.add(
                WorkspaceMentionEntry(
                    name = name,
                    relativePath = rel,
                    absolutePath = abs,
                    isDirectory = isDir,
                    sizeBytes = size
                )
            )
        }
        entries.sortedWith(
            compareByDescending<WorkspaceMentionEntry> { it.isDirectory }.thenBy { it.relativePath.lowercase() }
        )
    }

    /**
     * Resolves an Android SAF `OpenDocumentTree` URI to a filesystem path when possible.
     */
    fun resolveDocumentTreeUri(uri: Uri): String? {
        val docId = runCatching {
            android.provider.DocumentsContract.getTreeDocumentId(uri)
        }.getOrNull() ?: uri.lastPathSegment
        return resolveTreeDocumentIdToPath(docId)
    }

    /**
     * Lists immediate subdirectories of [parentPath] using Root so users can visually pick
     * both `/storage/emulated/0/...` and `/data/local/tmp/...` folders without manual typing.
     */
    suspend fun listChildDirectories(
        parentPath: String,
        maxEntries: Int = 200
    ): List<DirectoryEntry> = withContext(Dispatchers.IO) {
        val norm = parentPath.trim().let { if (it.length > 1) it.trimEnd('/') else it }.ifBlank { "/" }
        val qp = shellQuote(norm)
        val res = Shell.cmd(
            "if [ -d $qp ]; then " +
                "find $qp -maxdepth 1 -mindepth 1 -type d ! -name '.*' 2>/dev/null | sort | head -n $maxEntries; " +
                "fi"
        ).exec()
        res.out.mapNotNull { line ->
            val p = line.trim().let { if (it.length > 1) it.trimEnd('/') else it }
            if (p.isEmpty() || !p.startsWith("/")) return@mapNotNull null
            val name = p.substringAfterLast('/').ifBlank { p }
            DirectoryEntry(name = name, path = p)
        }
    }

    private data class CachedTranscriptHeatmap(
        val mtimeSec: Long,
        val sizeBytes: Long,
        val buckets: Map<String, DailyTokenBucket>
    )

    private val localHeatmapCache = ConcurrentHashMap<String, CachedTranscriptHeatmap>()
    private val remoteHeatmapCacheLock = Any()

    private fun remoteHeatmapCacheFile(): File =
        File(context.cacheDir, "agyd_remote_heatmap_cache_v1.json")

    /**
     * Reads the ephemeral read-through remote session usage cache from `cacheDir`,
     * strictly keyed by `(instanceUuid, cascadeId, lastModifiedTime)` so any modified
     * session is always re-fetched from the official remote host.
     */
    suspend fun readRemoteHeatmapCache(): List<RemoteHeatmapCacheEntry> = withContext(Dispatchers.IO) {
        synchronized(remoteHeatmapCacheLock) {
            val file = remoteHeatmapCacheFile()
            if (!file.isFile) return@synchronized emptyList()
            runCatching {
                AgydJson.decodeFromString<List<RemoteHeatmapCacheEntry>>(file.readText(Charsets.UTF_8))
            }.getOrDefault(emptyList())
        }
    }

    suspend fun writeRemoteHeatmapCache(entries: List<RemoteHeatmapCacheEntry>) = withContext(Dispatchers.IO) {
        synchronized(remoteHeatmapCacheLock) {
            runCatching {
                val bounded = entries.takeLast(240)
                val target = remoteHeatmapCacheFile()
                val tmp = File(context.cacheDir, "agyd_remote_heatmap_cache_v1.tmp")
                tmp.writeText(AgydJson.encodeToString(bounded), Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    suspend fun clearRemoteHeatmapCache() = withContext(Dispatchers.IO) {
        synchronized(remoteHeatmapCacheLock) {
            runCatching { remoteHeatmapCacheFile().delete() }
        }
    }

    /**
     * Scans official native `agy` `transcript_full.jsonl` (falling back to `transcript.jsonl`)
     * files across local brain roots, caching per `(path, mtime, size)` in memory so re-opening
     * the Token Heatmap screen only streams newly modified transcripts.
     */
    suspend fun loadLocalTokenHeatmap(
        prefs: UserPreferences,
        rangeDays: Int = 365,
        forceRescan: Boolean = false
    ): Result<LocalTokenHeatmapScan> = withContext(Dispatchers.IO) {
        runCatching {
            val roots = linkedSetOf(
                "$MANAGED_AGY_HOME_DIR/.gemini/antigravity-cli/brain",
                "$MANAGED_AGY_HOME_DIR/.gemini/antigravity/brain"
            )
            if (prefs.agyBinPath.contains("com.termux")) {
                roots += "/data/data/com.termux/files/home/.gemini/antigravity-cli/brain"
                roots += "/data/data/com.termux/files/home/.gemini/antigravity/brain"
            }

            val rootExpr = roots.joinToString(" ") { shellQuote(it) }
            val discoverScript = """
                for root in $rootExpr; do
                  [ -d "${'$'}root" ] || continue
                  for sdir in "${'$'}root"/*; do
                    [ -d "${'$'}sdir" ] || continue
                    sid=${'$'}(basename "${'$'}sdir")
                    f="${'$'}sdir/.system_generated/logs/transcript_full.jsonl"
                    if [ ! -f "${'$'}f" ]; then
                      f="${'$'}sdir/.system_generated/logs/transcript.jsonl"
                    fi
                    [ -f "${'$'}f" ] || continue
                    meta=${'$'}(stat -c '%Y|%s' "${'$'}f" 2>/dev/null || echo '0|0')
                    printf 'TF|%s|%s|%s\n' "${'$'}meta" "${'$'}sid" "${'$'}f"
                  done
                done
            """.trimIndent()

            val discoverRes = Shell.cmd(discoverScript).exec()
            val cutoffSec = (System.currentTimeMillis() / 1000L) - ((rangeDays.coerceAtLeast(7) + 2L) * 86_400L)
            val seenSessions = linkedSetOf<String>()
            val perSessionBuckets = mutableListOf<Map<String, DailyTokenBucket>>()
            val bySession = linkedMapOf<String, Map<String, DailyTokenBucket>>()

            for (line in discoverRes.out) {
                if (!line.startsWith("TF|")) continue
                val parts = line.split('|', limit = 5)
                if (parts.size < 5) continue
                val mtimeSec = parts[1].trim().toLongOrNull() ?: 0L
                val sizeBytes = parts[2].trim().toLongOrNull() ?: 0L
                val sessionId = parts[3].trim()
                val filePath = parts[4].trim()
                if (filePath.isEmpty() || sessionId.isEmpty()) continue
                if (!seenSessions.add(sessionId)) continue
                if (mtimeSec > 0L && mtimeSec < cutoffSec) continue

                val cached = if (!forceRescan) localHeatmapCache[filePath] else null
                val buckets = if (cached != null && cached.mtimeSec == mtimeSec && cached.sizeBytes == sizeBytes) {
                    cached.buckets
                } else {
                    val parsed = streamParseTranscriptHeatmapFile(
                        filePath = filePath,
                        sessionId = sessionId,
                        fallbackEpochMs = mtimeSec.takeIf { it > 0L }?.times(1000L)
                    )
                    if (localHeatmapCache.size > 512) {
                        localHeatmapCache.clear()
                    }
                    localHeatmapCache[filePath] = CachedTranscriptHeatmap(
                        mtimeSec = mtimeSec,
                        sizeBytes = sizeBytes,
                        buckets = parsed
                    )
                    parsed
                }
                if (buckets.isNotEmpty()) {
                    perSessionBuckets += buckets
                    bySession[sessionId] = buckets
                }
            }

            LocalTokenHeatmapScan(
                daysByIso = TokenHeatmapAggregator.mergeDailyBucketMaps(perSessionBuckets),
                scannedSessions = seenSessions.size,
                bySession = bySession
            )
        }
    }

    private fun streamParseTranscriptHeatmapFile(
        filePath: String,
        sessionId: String,
        fallbackEpochMs: Long?
    ): Map<String, DailyTokenBucket> {
        val directFile = File(filePath)
        if (directFile.isFile && directFile.canRead()) {
            return runCatching {
                directFile.bufferedReader(Charsets.UTF_8).use { reader ->
                    TokenHeatmapAggregator.parseTranscriptJsonlDailyBuckets(
                        reader = reader,
                        sessionId = sessionId,
                        fallbackEpochMs = fallbackEpochMs
                    )
                }
            }.getOrDefault(emptyMap())
        }

        // Stream via `su -c cat` so multi-megabyte transcripts never buffer fully in RAM.
        var proc: Process? = null
        return try {
            proc = ProcessBuilder("su", "-c", "cat ${shellQuote(filePath)}")
                .redirectErrorStream(false)
                .start()
            proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                TokenHeatmapAggregator.parseTranscriptJsonlDailyBuckets(
                    reader = reader,
                    sessionId = sessionId,
                    fallbackEpochMs = fallbackEpochMs
                )
            }
        } catch (_: Throwable) {
            emptyMap()
        } finally {
            runCatching { proc?.destroy() }
        }
    }

    /**
     * Creates a new subfolder inside [parentPath] with basic name validation.
     */
    suspend fun createSubdirectory(parentPath: String, folderName: String, tmpDir: String): Result<String> =
        withContext(Dispatchers.IO) {
            val cleanName = folderName.trim()
            if (cleanName.isEmpty() || cleanName == "." || cleanName == ".." || cleanName.contains('/')) {
                return@withContext Result.failure(IllegalArgumentException("文件夹名称无效，不能包含 / 或特殊路径符"))
            }
            val base = parentPath.trim().let { if (it.length > 1) it.trimEnd('/') else it }.ifBlank { "/" }
            val fullPath = if (base == "/") "/$cleanName" else "$base/$cleanName"
            ensureWorkDirExists(fullPath, tmpDir)
        }
}

/**
 * Ephemeral strictly-loopback (`127.0.0.1:0`) HTTP CONNECT bridge allowing Linux-musl `agy`
 * to resolve DNS via Android's native netd/TUN resolver when `/etc/resolv.conf` is absent.
 */
private class LoopbackConnectBridge private constructor(
    private val server: ServerSocket
) : AutoCloseable {
    val port: Int = server.localPort
    @Volatile
    private var running = true

    companion object {
        fun start(): LoopbackConnectBridge {
            val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            val bridge = LoopbackConnectBridge(ss)
            thread(isDaemon = true, name = "agyd-dns-bridge") {
                bridge.acceptLoop()
            }
            return bridge
        }
    }

    private fun acceptLoop() {
        while (running && !server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                break
            }
            thread(isDaemon = true, name = "agyd-dns-conn") {
                handleClient(client)
            }
        }
    }

    private fun handleClient(client: Socket) {
        client.use { c ->
            try {
                c.soTimeout = 30_000
                val input = c.getInputStream()
                val output = c.getOutputStream()
                val headerBuf = StringBuilder()
                val lineBuf = ByteArray(1)
                while (headerBuf.length < 8192) {
                    val n = input.read(lineBuf)
                    if (n <= 0) return
                    headerBuf.append(lineBuf[0].toInt().toChar())
                    if (headerBuf.endsWith("\r\n\r\n")) break
                }
                val requestLine = headerBuf.toString().lineSequence().firstOrNull() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2 || !parts[0].equals("CONNECT", ignoreCase = true)) {
                    output.write("HTTP/1.1 405 Method Not Allowed\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }
                val target = parts[1]
                val colon = target.lastIndexOf(':')
                if (colon <= 0) return
                val host = target.substring(0, colon).trim('[', ']')
                val targetPort = target.substring(colon + 1).toIntOrNull() ?: 443
                if (targetPort != 443) {
                    output.write("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }

                // Connects via Android's native Bionic/netd DNS resolver (works over Wi-Fi, 5G & TUN VPN)
                Socket().use { upstream ->
                    upstream.connect(InetSocketAddress(host, targetPort), 15_000)
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    output.flush()
                    c.soTimeout = 0

                    val t1 = thread(isDaemon = true) {
                        try {
                            input.copyTo(upstream.getOutputStream())
                            upstream.shutdownOutput()
                        } catch (_: Exception) {
                        }
                    }
                    try {
                        upstream.getInputStream().copyTo(output)
                        c.shutdownOutput()
                    } catch (_: Exception) {
                    }
                    t1.join(2_000)
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun close() {
        running = false
        try {
            server.close()
        } catch (_: Exception) {
        }
    }
}
