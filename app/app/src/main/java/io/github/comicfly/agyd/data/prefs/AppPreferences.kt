package io.github.comicfly.agyd.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.ModelChoice
import io.github.comicfly.agyd.ui.glass.GlassTierOverride
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.agydDataStore: DataStore<Preferences> by preferencesDataStore(name = "agyd_prefs")

const val DEFAULT_WORK_DIR = "/data/local/tmp/agyd/workspace"

fun isWindowsDrivePath(raw: String): Boolean {
    val t = raw.trim()
    return t.length >= 2 && t[0].isLetter() && t[1] == ':'
}

fun normalizeWorkDirPath(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return DEFAULT_WORK_DIR
    if (isWindowsDrivePath(trimmed)) {
        val drive = trimmed[0].uppercaseChar()
        val rest = trimmed.substring(2).replace('/', 92.toChar()).trimEnd(92.toChar())
        return if (rest.isEmpty()) "$drive:\\" else "$drive:$rest"
    }
    val cleaned = trimmed.replace(92.toChar(), '/')
    return if (cleaned.length > 1) cleaned.trimEnd('/') else cleaned
}

fun workDirDisplayName(raw: String, isRemotePc: Boolean = false): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return if (isRemotePc) "PC 默认工作区" else "默认工作区"
    val norm = normalizeWorkDirPath(trimmed)
    if (!isRemotePc && norm == normalizeWorkDirPath(DEFAULT_WORK_DIR)) return "默认工作区"
    if (isWindowsDrivePath(norm) && norm.length <= 3) return norm
    val leaf = norm.replace(92.toChar(), '/').trimEnd('/').substringAfterLast('/')
    return leaf.ifBlank { norm }
}

enum class DropTargetMode {
    SHELL_2000,
    TERMUX_AUTO
}

enum class DaemonEndpointMode {
    ON_DEVICE,
    REMOTE_PC
}

enum class UpdateChannel {
    STABLE,
    PRERELEASE
}

enum class RiskPolicyMode {
    ASK,
    AUTO_INTERACTIVE,
    FULL_SU;

    fun toDaemonWireValue(): String = when (this) {
        ASK -> "ask"
        AUTO_INTERACTIVE -> "auto"
        FULL_SU -> "full_su"
    }
}

/**
 * User preferences stored in DataStore ONLY.
 * Per AGENTS.md: NO chat history or usage statistics database is stored here.
 */
data class UserPreferences(
    val glassTierOverride: GlassTierOverride = GlassTierOverride.AUTO,
    val powerSaveDegrade: Boolean = true,
    val topBarProgressiveBlur: Boolean = true,
    val glassRefractionEnabled: Boolean = true,
    val workDir: String = DEFAULT_WORK_DIR,
    val savedWorkDirs: List<String> = listOf(DEFAULT_WORK_DIR),
    val collapsedWorkDirGroups: Set<String> = emptySet(),
    val tmpDir: String = "/data/local/tmp/agyd/tmp",
    val agyBinPath: String = "/data/local/tmp/agyd/bin/agy",
    val dropTargetMode: DropTargetMode = DropTargetMode.SHELL_2000,
    val detectedTermuxUid: Int? = null,
    val extraPath: String = "",
    val httpProxy: String = "",
    val httpsProxy: String = "",
    val allProxy: String = "",
    val cachedModelTier: String = "—",
    val cachedAvailableModels: List<ModelChoice> = emptyList(),
    val cachedThoughtLevels: List<ModelChoice> = emptyList(),
    val preferredModelValue: String = "",
    val preferredModelName: String = "",
    val preferredThoughtLevel: String = "",
    val riskPolicyMode: RiskPolicyMode = RiskPolicyMode.ASK,
    val readOnlyAutoAllow: Boolean = true,
    val mandatoryBlacklistEnabled: Boolean = true, // Always enforced by daemon; displayed for clarity
    val customBlacklistPackages: Set<String> = emptySet(),
    val enableWireLog: Boolean = false, // Disabled by default per AGENTS.md
    val screenControlPrivacyAccepted: Boolean = false,
    val useGeminiApiKeyMode: Boolean = false,
    val geminiApiKey: String = "",
    val backgroundKeepAliveEnabled: Boolean = true,
    val liveNotificationEnabled: Boolean = true,
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
    val agyUpdateChannel: UpdateChannel = UpdateChannel.STABLE,
    val autoCheckUpdatesOnLaunch: Boolean = true,
    val archivedSessionIds: Set<String> = emptySet(),
    val deletedSessionIds: Set<String> = emptySet(),
    val customSessionTitles: Map<String, String> = emptyMap(),
    val onboardingCompleted: Boolean = false,
    val daemonEndpointMode: DaemonEndpointMode = DaemonEndpointMode.ON_DEVICE,
    val remoteDaemonUrl: String = "",
    val remoteDaemonToken: String = "",
    val remoteDaemonWorkDir: String = ""
) {
    val isRemotePcDaemon: Boolean
        get() = daemonEndpointMode == DaemonEndpointMode.REMOTE_PC

    val effectiveLocalWorkDir: String
        get() = if (isRemotePcDaemon) {
            remoteDaemonWorkDir.trim()
        } else {
            workDir
        }
}

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val GLASS_OVERRIDE = stringPreferencesKey("glass_tier_override")
        val POWER_SAVE_DEGRADE = booleanPreferencesKey("power_save_degrade")
        val TOP_BAR_BLUR = booleanPreferencesKey("top_bar_progressive_blur")
        val GLASS_REFRACTION = booleanPreferencesKey("glass_refraction_enabled")
        val WORK_DIR = stringPreferencesKey("work_dir")
        val SAVED_WORK_DIRS = stringPreferencesKey("saved_work_dirs_json")
        val COLLAPSED_WORK_DIR_GROUPS = stringSetPreferencesKey("collapsed_work_dir_groups")
        val TMP_DIR = stringPreferencesKey("tmp_dir")
        val AGY_BIN_PATH = stringPreferencesKey("agy_bin_path")
        val DROP_TARGET_MODE = stringPreferencesKey("drop_target_mode")
        val DETECTED_TERMUX_UID = intPreferencesKey("detected_termux_uid")
        val EXTRA_PATH = stringPreferencesKey("extra_path")
        val HTTP_PROXY = stringPreferencesKey("http_proxy")
        val HTTPS_PROXY = stringPreferencesKey("https_proxy")
        val ALL_PROXY = stringPreferencesKey("all_proxy")
        val CACHED_MODEL_TIER = stringPreferencesKey("cached_model_tier")
        val CACHED_AVAILABLE_MODELS = stringPreferencesKey("cached_available_models_json")
        val CACHED_THOUGHT_LEVELS = stringPreferencesKey("cached_thought_levels_json")
        val PREFERRED_MODEL_VALUE = stringPreferencesKey("preferred_model_value")
        val PREFERRED_MODEL_NAME = stringPreferencesKey("preferred_model_name")
        val PREFERRED_THOUGHT_LEVEL = stringPreferencesKey("preferred_thought_level")
        val RISK_POLICY_MODE = stringPreferencesKey("risk_policy_mode")
        val READ_ONLY_AUTO = booleanPreferencesKey("read_only_auto_allow")
        val CUSTOM_BLACKLIST = stringSetPreferencesKey("custom_blacklist_packages")
        val ENABLE_WIRE_LOG = booleanPreferencesKey("enable_wire_log")
        val SCREEN_PRIVACY_ACCEPTED = booleanPreferencesKey("screen_control_privacy_accepted")
        val USE_GEMINI_API_KEY = booleanPreferencesKey("use_gemini_api_key_mode")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val BACKGROUND_KEEP_ALIVE = booleanPreferencesKey("background_keep_alive_enabled")
        val LIVE_NOTIFICATION = booleanPreferencesKey("live_notification_enabled")
        val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        val AGY_UPDATE_CHANNEL = stringPreferencesKey("agy_update_channel")
        val AUTO_CHECK_UPDATES_ON_LAUNCH = booleanPreferencesKey("auto_check_updates_on_launch")
        val ARCHIVED_SESSIONS = stringSetPreferencesKey("archived_session_ids")
        val DELETED_SESSIONS = stringSetPreferencesKey("deleted_session_ids")
        val CUSTOM_SESSION_TITLES = stringPreferencesKey("custom_session_titles_json")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val DAEMON_ENDPOINT_MODE = stringPreferencesKey("daemon_endpoint_mode")
        val REMOTE_DAEMON_URL = stringPreferencesKey("remote_daemon_url")
        val REMOTE_DAEMON_TOKEN = stringPreferencesKey("remote_daemon_token")
        val REMOTE_DAEMON_WORK_DIR = stringPreferencesKey("remote_daemon_work_dir")
    }

    val preferencesFlow: Flow<UserPreferences> = context.agydDataStore.data.map { p ->
        UserPreferences(
            glassTierOverride = p[Keys.GLASS_OVERRIDE]
                ?.let { runCatching { GlassTierOverride.valueOf(it) }.getOrNull() }
                ?: GlassTierOverride.AUTO,
            powerSaveDegrade = p[Keys.POWER_SAVE_DEGRADE] ?: true,
            topBarProgressiveBlur = p[Keys.TOP_BAR_BLUR] ?: true,
            glassRefractionEnabled = p[Keys.GLASS_REFRACTION] ?: true,
            workDir = normalizeWorkDirPath(p[Keys.WORK_DIR] ?: DEFAULT_WORK_DIR),
            savedWorkDirs = run {
                val active = normalizeWorkDirPath(p[Keys.WORK_DIR] ?: DEFAULT_WORK_DIR)
                val stored = p[Keys.SAVED_WORK_DIRS]
                    ?.let { raw -> runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull() }
                    .orEmpty()
                    .map(::normalizeWorkDirPath)
                buildList {
                    add(DEFAULT_WORK_DIR)
                    stored.forEach { if (it !in this) add(it) }
                    if (active !in this) add(active)
                }
            },
            collapsedWorkDirGroups = p[Keys.COLLAPSED_WORK_DIR_GROUPS] ?: emptySet(),
            tmpDir = p[Keys.TMP_DIR] ?: "/data/local/tmp/agyd/tmp",
            agyBinPath = p[Keys.AGY_BIN_PATH] ?: "/data/local/tmp/agyd/bin/agy",
            dropTargetMode = p[Keys.DROP_TARGET_MODE]
                ?.let { runCatching { DropTargetMode.valueOf(it) }.getOrNull() }
                ?: DropTargetMode.SHELL_2000,
            detectedTermuxUid = p[Keys.DETECTED_TERMUX_UID],
            extraPath = p[Keys.EXTRA_PATH] ?: "",
            httpProxy = p[Keys.HTTP_PROXY] ?: "",
            httpsProxy = p[Keys.HTTPS_PROXY] ?: "",
            allProxy = p[Keys.ALL_PROXY] ?: "",
            cachedModelTier = p[Keys.CACHED_MODEL_TIER] ?: "—",
            cachedAvailableModels = p[Keys.CACHED_AVAILABLE_MODELS]
                ?.let { raw -> runCatching { AgydJson.decodeFromString<List<ModelChoice>>(raw) }.getOrNull() }
                .orEmpty(),
            cachedThoughtLevels = p[Keys.CACHED_THOUGHT_LEVELS]
                ?.let { raw -> runCatching { AgydJson.decodeFromString<List<ModelChoice>>(raw) }.getOrNull() }
                .orEmpty(),
            preferredModelValue = p[Keys.PREFERRED_MODEL_VALUE] ?: "",
            preferredModelName = p[Keys.PREFERRED_MODEL_NAME] ?: "",
            preferredThoughtLevel = p[Keys.PREFERRED_THOUGHT_LEVEL] ?: "",
            riskPolicyMode = p[Keys.RISK_POLICY_MODE]
                ?.let { runCatching { RiskPolicyMode.valueOf(it) }.getOrNull() }
                ?: RiskPolicyMode.ASK,
            readOnlyAutoAllow = p[Keys.READ_ONLY_AUTO] ?: true,
            mandatoryBlacklistEnabled = true,
            customBlacklistPackages = p[Keys.CUSTOM_BLACKLIST] ?: emptySet(),
            enableWireLog = p[Keys.ENABLE_WIRE_LOG] ?: false,
            screenControlPrivacyAccepted = p[Keys.SCREEN_PRIVACY_ACCEPTED] ?: false,
            useGeminiApiKeyMode = p[Keys.USE_GEMINI_API_KEY] ?: false,
            geminiApiKey = p[Keys.GEMINI_API_KEY] ?: "",
            backgroundKeepAliveEnabled = p[Keys.BACKGROUND_KEEP_ALIVE] ?: true,
            liveNotificationEnabled = p[Keys.LIVE_NOTIFICATION] ?: true,
            updateChannel = p[Keys.UPDATE_CHANNEL]
                ?.let { runCatching { UpdateChannel.valueOf(it) }.getOrNull() }
                ?: UpdateChannel.STABLE,
            agyUpdateChannel = p[Keys.AGY_UPDATE_CHANNEL]
                ?.let { runCatching { UpdateChannel.valueOf(it) }.getOrNull() }
                ?: UpdateChannel.STABLE,
            autoCheckUpdatesOnLaunch = p[Keys.AUTO_CHECK_UPDATES_ON_LAUNCH] ?: true,
            archivedSessionIds = p[Keys.ARCHIVED_SESSIONS] ?: emptySet(),
            deletedSessionIds = p[Keys.DELETED_SESSIONS] ?: emptySet(),
            customSessionTitles = p[Keys.CUSTOM_SESSION_TITLES]
                ?.let { raw -> runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
                ?: emptyMap(),
            onboardingCompleted = p[Keys.ONBOARDING_COMPLETED] ?: false,
            daemonEndpointMode = p[Keys.DAEMON_ENDPOINT_MODE]
                ?.let { runCatching { DaemonEndpointMode.valueOf(it) }.getOrNull() }
                ?: DaemonEndpointMode.ON_DEVICE,
            remoteDaemonUrl = p[Keys.REMOTE_DAEMON_URL] ?: "",
            remoteDaemonToken = p[Keys.REMOTE_DAEMON_TOKEN] ?: "",
            remoteDaemonWorkDir = p[Keys.REMOTE_DAEMON_WORK_DIR] ?: ""
        )
    }

    suspend fun setGlassTierOverride(override: GlassTierOverride) {
        context.agydDataStore.edit { it[Keys.GLASS_OVERRIDE] = override.name }
    }

    suspend fun setPowerSaveDegrade(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.POWER_SAVE_DEGRADE] = enabled }
    }

    suspend fun setTopBarProgressiveBlur(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.TOP_BAR_BLUR] = enabled }
    }

    suspend fun setGlassRefractionEnabled(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.GLASS_REFRACTION] = enabled }
    }

    suspend fun setWorkDir(path: String) {
        val normalized = normalizeWorkDirPath(path)
        context.agydDataStore.edit { prefs ->
            prefs[Keys.WORK_DIR] = normalized
            val current = prefs[Keys.SAVED_WORK_DIRS]
                ?.let { raw -> runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull() }
                .orEmpty()
                .map(::normalizeWorkDirPath)
            val merged = buildList {
                add(DEFAULT_WORK_DIR)
                current.forEach { if (it !in this) add(it) }
                if (normalized !in this) add(normalized)
            }
            prefs[Keys.SAVED_WORK_DIRS] = Json.encodeToString(merged)
        }
    }

    suspend fun addWorkDir(path: String, selectAfterAdd: Boolean = true) {
        val normalized = normalizeWorkDirPath(path)
        context.agydDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_WORK_DIRS]
                ?.let { raw -> runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull() }
                .orEmpty()
                .map(::normalizeWorkDirPath)
            val merged = buildList {
                add(DEFAULT_WORK_DIR)
                current.forEach { if (it !in this) add(it) }
                if (normalized !in this) add(normalized)
            }
            prefs[Keys.SAVED_WORK_DIRS] = Json.encodeToString(merged)
            if (selectAfterAdd) {
                prefs[Keys.WORK_DIR] = normalized
            }
        }
    }

    suspend fun removeWorkDir(path: String) {
        val normalized = normalizeWorkDirPath(path)
        if (normalized == DEFAULT_WORK_DIR) return
        context.agydDataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_WORK_DIRS]
                ?.let { raw -> runCatching { Json.decodeFromString<List<String>>(raw) }.getOrNull() }
                .orEmpty()
                .map(::normalizeWorkDirPath)
                .filterNot { it == normalized }
            val merged = buildList {
                add(DEFAULT_WORK_DIR)
                current.forEach { if (it !in this) add(it) }
            }
            prefs[Keys.SAVED_WORK_DIRS] = Json.encodeToString(merged)
            val active = normalizeWorkDirPath(prefs[Keys.WORK_DIR] ?: DEFAULT_WORK_DIR)
            if (active == normalized) {
                prefs[Keys.WORK_DIR] = DEFAULT_WORK_DIR
            }
        }
    }

    suspend fun toggleWorkDirGroupCollapsed(groupKey: String) {
        val key = groupKey.trim()
        if (key.isEmpty()) return
        context.agydDataStore.edit { prefs ->
            val current = prefs[Keys.COLLAPSED_WORK_DIR_GROUPS] ?: emptySet()
            prefs[Keys.COLLAPSED_WORK_DIR_GROUPS] = if (key in current) current - key else current + key
        }
    }

    suspend fun setAgyBinPath(path: String) {
        context.agydDataStore.edit { it[Keys.AGY_BIN_PATH] = path.trim() }
    }

    suspend fun setDropTargetMode(mode: DropTargetMode) {
        context.agydDataStore.edit { it[Keys.DROP_TARGET_MODE] = mode.name }
    }

    suspend fun setDetectedTermuxUid(uid: Int?) {
        context.agydDataStore.edit {
            if (uid != null) it[Keys.DETECTED_TERMUX_UID] = uid else it.remove(Keys.DETECTED_TERMUX_UID)
        }
    }

    suspend fun setExtraPath(extraPath: String) {
        context.agydDataStore.edit { it[Keys.EXTRA_PATH] = extraPath.trim() }
    }

    suspend fun setProxyConfig(httpProxy: String, httpsProxy: String, allProxy: String) {
        context.agydDataStore.edit {
            it[Keys.HTTP_PROXY] = httpProxy.trim()
            it[Keys.HTTPS_PROXY] = httpsProxy.trim()
            it[Keys.ALL_PROXY] = allProxy.trim()
        }
    }

    suspend fun setRiskPolicyMode(mode: RiskPolicyMode) {
        context.agydDataStore.edit { it[Keys.RISK_POLICY_MODE] = mode.name }
    }

    suspend fun setPreferredModel(value: String, name: String) {
        val cleanedValue = value.trim()
        val cleanedName = name.trim().ifEmpty { cleanedValue }
        context.agydDataStore.edit {
            it[Keys.PREFERRED_MODEL_VALUE] = cleanedValue
            it[Keys.PREFERRED_MODEL_NAME] = cleanedName
        }
    }

    suspend fun setPreferredThoughtLevel(level: String) {
        context.agydDataStore.edit { it[Keys.PREFERRED_THOUGHT_LEVEL] = level.trim() }
    }

    suspend fun setCachedSessionCatalog(
        models: List<ModelChoice>,
        thoughtLevels: List<ModelChoice>
    ) {
        if (models.isEmpty() && thoughtLevels.isEmpty()) return
        context.agydDataStore.edit { prefs ->
            if (models.isNotEmpty()) {
                prefs[Keys.CACHED_AVAILABLE_MODELS] = AgydJson.encodeToString(models)
            }
            if (thoughtLevels.isNotEmpty()) {
                prefs[Keys.CACHED_THOUGHT_LEVELS] = AgydJson.encodeToString(thoughtLevels)
            }
        }
    }

    suspend fun setReadOnlyAutoAllow(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.READ_ONLY_AUTO] = enabled }
    }

    suspend fun setCustomBlacklistPackages(packages: Set<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        context.agydDataStore.edit { it[Keys.CUSTOM_BLACKLIST] = cleaned }
    }

    suspend fun setEnableWireLog(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.ENABLE_WIRE_LOG] = enabled }
    }

    suspend fun setScreenControlPrivacyAccepted(accepted: Boolean) {
        context.agydDataStore.edit { it[Keys.SCREEN_PRIVACY_ACCEPTED] = accepted }
    }

    suspend fun setUseGeminiApiKeyMode(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.USE_GEMINI_API_KEY] = enabled }
    }

    suspend fun setGeminiApiKey(apiKey: String) {
        context.agydDataStore.edit { it[Keys.GEMINI_API_KEY] = apiKey.trim() }
    }

    suspend fun setBackgroundKeepAliveEnabled(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.BACKGROUND_KEEP_ALIVE] = enabled }
    }

    suspend fun setLiveNotificationEnabled(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.LIVE_NOTIFICATION] = enabled }
    }

    suspend fun setUpdateChannel(channel: UpdateChannel) {
        context.agydDataStore.edit { it[Keys.UPDATE_CHANNEL] = channel.name }
    }

    suspend fun setAgyUpdateChannel(channel: UpdateChannel) {
        context.agydDataStore.edit { it[Keys.AGY_UPDATE_CHANNEL] = channel.name }
    }

    suspend fun setAutoCheckUpdatesOnLaunch(enabled: Boolean) {
        context.agydDataStore.edit { it[Keys.AUTO_CHECK_UPDATES_ON_LAUNCH] = enabled }
    }

    suspend fun setSessionArchived(sessionId: String, archived: Boolean) {
        val sid = sessionId.trim()
        if (sid.isEmpty()) return
        context.agydDataStore.edit { prefs ->
            val current = prefs[Keys.ARCHIVED_SESSIONS] ?: emptySet()
            prefs[Keys.ARCHIVED_SESSIONS] = if (archived) current + sid else current - sid
        }
    }

    suspend fun renameSession(sessionId: String, newTitle: String) {
        val sid = sessionId.trim()
        if (sid.isEmpty()) return
        val cleaned = newTitle.trim()
        context.agydDataStore.edit { prefs ->
            val current = prefs[Keys.CUSTOM_SESSION_TITLES]
                ?.let { raw -> runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
                .orEmpty()
                .toMutableMap()
            if (cleaned.isEmpty()) {
                current.remove(sid)
            } else {
                current[sid] = cleaned
            }
            prefs[Keys.CUSTOM_SESSION_TITLES] = Json.encodeToString(current)
        }
    }

    suspend fun markSessionDeleted(sessionId: String) {
        val sid = sessionId.trim()
        if (sid.isEmpty()) return
        context.agydDataStore.edit { prefs ->
            val deleted = prefs[Keys.DELETED_SESSIONS] ?: emptySet()
            prefs[Keys.DELETED_SESSIONS] = deleted + sid
            val archived = prefs[Keys.ARCHIVED_SESSIONS] ?: emptySet()
            if (sid in archived) {
                prefs[Keys.ARCHIVED_SESSIONS] = archived - sid
            }
            val titles = prefs[Keys.CUSTOM_SESSION_TITLES]
                ?.let { raw -> runCatching { Json.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
                .orEmpty()
            if (sid in titles) {
                prefs[Keys.CUSTOM_SESSION_TITLES] = Json.encodeToString(titles - sid)
            }
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.agydDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setDaemonEndpointMode(mode: DaemonEndpointMode) {
        context.agydDataStore.edit { it[Keys.DAEMON_ENDPOINT_MODE] = mode.name }
    }

    suspend fun setRemoteDaemonConfig(url: String, token: String, workDir: String) {
        context.agydDataStore.edit {
            it[Keys.REMOTE_DAEMON_URL] = url.trim()
            it[Keys.REMOTE_DAEMON_TOKEN] = token.trim()
            it[Keys.REMOTE_DAEMON_WORK_DIR] = workDir.trim()
        }
    }
}
