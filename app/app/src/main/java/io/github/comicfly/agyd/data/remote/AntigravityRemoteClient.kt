package io.github.comicfly.agyd.data.remote

import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import io.github.comicfly.agyd.data.prefs.RiskPolicyMode
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.AccountQuotaBucket
import io.github.comicfly.agyd.data.protocol.AccountQuotaGroup
import io.github.comicfly.agyd.data.protocol.AccountQuotaState
import io.github.comicfly.agyd.data.protocol.ApprovalOption
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import io.github.comicfly.agyd.data.protocol.ContextTokenChild
import io.github.comicfly.agyd.data.protocol.ContextTokenGroup
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.protocol.ModelChoice
import io.github.comicfly.agyd.data.protocol.ModelUsageSubtotal
import io.github.comicfly.agyd.data.protocol.SessionConfigState
import io.github.comicfly.agyd.data.protocol.SessionUsage
import io.github.comicfly.agyd.data.protocol.TodoStepItem
import io.github.comicfly.agyd.data.protocol.TurnUsage
import io.github.comicfly.agyd.data.runtime.WorkspaceArtifactItem
import io.github.comicfly.agyd.data.usage.DailyModelBreakdown
import io.github.comicfly.agyd.data.usage.DailyTokenBucket
import io.github.comicfly.agyd.data.usage.TokenHeatmapAggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

data class RemoteInstance(
    val uuid: String,
    val name: String,
    val version: String,
    val statusCode: Int,
    val isOnline: Boolean,
    val lastUpdatedSec: Long
)

data class RemotePendingInteraction(
    val cascadeId: String,
    val trajectoryId: String,
    val stepIndex: Int,
    val interactionType: String,
    val approval: ApprovalPayload,
    val proposedCommandLine: String? = null,
    val absolutePathUri: String? = null,
    val questionText: String? = null
)

data class RemoteSession(
    val cascadeId: String,
    val title: String,
    val stepCount: Int,
    val status: String,
    val workspaceUri: String,
    val lastModifiedTime: String,
    val trajectoryId: String = "",
    val waitingInteractions: List<RemotePendingInteraction> = emptyList()
) {
    val isRunning: Boolean
        get() = status.contains("RUNNING", ignoreCase = true) &&
            !status.contains("WAITING", ignoreCase = true)
}

data class RemoteBackgroundTask(
    val taskId: String,
    val label: String,
    val startedAtMs: Long? = null,
    val stepIndex: Int = -1,
    val logPath: String? = null,
    val command: String? = null,
    val outputPreview: String = ""
)

data class RemoteBackgroundTaskCompletion(
    val taskId: String,
    val succeeded: Boolean,
    val outputText: String,
    val logPath: String? = null
)

data class RemoteStepsBatch(
    val steps: List<RemoteMessageStep>,
    val pendingInteractions: List<RemotePendingInteraction>,
    val windowStartIndex: Int = 0,
    val windowEndIndex: Int = 0,
    val rawCount: Int = 0,
    val backgroundTasks: List<RemoteBackgroundTask> = emptyList(),
    val completedBackgroundTasks: List<RemoteBackgroundTaskCompletion> = emptyList()
)

data class RemoteTrajectoryFileDiff(
    val path: String,
    val isCreate: Boolean,
    val addedLines: Int,
    val removedLines: Int,
    val diffLines: List<RemoteDiffLine> = emptyList()
)

enum class RemoteStepRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM
}

data class RemoteDiffLine(
    val kind: String, // "added" | "removed" | "context" | "hunk"
    val text: String
)

data class RemoteMessageStep(
    val index: Int,
    val type: String,
    val status: String,
    val role: RemoteStepRole,
    val text: String,
    val thinking: String = "",
    val toolTitle: String = "",
    val toolDetail: String = "",
    val fileEditPath: String? = null,
    val fileEditIsCreate: Boolean = false,
    val fileEditAddedLines: Int = 0,
    val fileEditRemovedLines: Int = 0,
    val fileEditDiffLines: List<RemoteDiffLine> = emptyList(),
    val fileEditDiffIsCumulative: Boolean = false,
    val backgroundTaskId: String? = null,
    val backgroundLogPath: String? = null,
    val todoSteps: List<TodoStepItem> = emptyList(),
    val durationMs: Long? = null
)

data class RemoteSessionUsageSnapshot(
    val contextWindow: ContextWindowUsage?,
    val turnUsage: TurnUsage?,
    val sessionUsage: SessionUsage?,
    val latestModelValue: String? = null,
    val latestModelDisplayName: String? = null,
    val latestTurnStartedAtMs: Long? = null,
    val dailyBuckets: Map<String, DailyTokenBucket> = emptyMap()
)

data class RemoteModelVariant(
    val rawModelValue: String,
    val effortKey: String,
    val effortLabel: String
)

data class RemoteModelFamily(
    val familyKey: String,
    val baseName: String,
    val group: String,
    val variants: List<RemoteModelVariant>
)

data class RemoteModelCatalog(
    val config: SessionConfigState,
    val families: List<RemoteModelFamily> = emptyList(),
    val quota: AccountQuotaState? = null
) {
    /**
     * Resolves a raw remote model enum (e.g. `MODEL_PLACEHOLDER_M26`) or a grouped `familyKey`
     * plus optional `preferredEffort` into a UI [SessionConfigState] (with grouped `availableModels`
     * and per-model `availableThoughtLevels`) and the concrete raw model enum to send in RPCs.
     */
    fun resolveConfig(
        rawModelOrFamilyKey: String?,
        preferredEffort: String? = null
    ): Pair<SessionConfigState, String?> {
        if (families.isEmpty()) return config to rawModelOrFamilyKey

        val matchedFamily = when {
            rawModelOrFamilyKey.isNullOrBlank() -> families.first()
            else -> families.firstOrNull { fam ->
                fam.familyKey.equals(rawModelOrFamilyKey, ignoreCase = true) ||
                    fam.variants.any { it.rawModelValue.equals(rawModelOrFamilyKey, ignoreCase = true) }
            } ?: families.first()
        }

        val matchedVariant = when {
            !preferredEffort.isNullOrBlank() -> matchedFamily.variants.firstOrNull {
                it.effortKey.equals(preferredEffort, ignoreCase = true)
            }
            !rawModelOrFamilyKey.isNullOrBlank() -> matchedFamily.variants.firstOrNull {
                it.rawModelValue.equals(rawModelOrFamilyKey, ignoreCase = true)
            }
            else -> null
        } ?: matchedFamily.variants.firstOrNull { it.effortKey == "medium" }
            ?: matchedFamily.variants.firstOrNull { it.effortKey == "high" }
            ?: matchedFamily.variants.first()

        val thoughtChoices = if (matchedFamily.variants.size >= 2) {
            matchedFamily.variants.map { v ->
                ModelChoice(value = v.effortKey, name = v.effortLabel)
            }
        } else {
            emptyList()
        }

        val resolvedConfig = SessionConfigState(
            currentModelValue = matchedFamily.familyKey,
            currentModelName = matchedFamily.baseName,
            availableModels = families.map { fam ->
                ModelChoice(
                    value = fam.familyKey,
                    name = fam.baseName,
                    group = fam.group
                )
            },
            currentThoughtLevel = if (thoughtChoices.isNotEmpty()) matchedVariant.effortKey else null,
            availableThoughtLevels = thoughtChoices
        )
        return resolvedConfig to matchedVariant.rawModelValue
    }
}

data class RemoteArtifactsSnapshot(
    val items: List<WorkspaceArtifactItem>,
    val inlineContents: Map<String, String>
)

data class RemoteMediaAttachment(
    val displayName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val thumbnailBytes: ByteArray? = null
)

/**
 * Pure-Kotlin native client for official Google Antigravity Remote Control APIs.
 *
 * Uses Google session cookies obtained via one-time WebView sign-in (`CookieManager`) and
 * computes first-party `SAPISIDHASH` authorization headers to call:
 * - `POST https://antigravity.google.com/$rpc/devtools_jetski_boq_api_proto.ApiService/ListInstances`
 * - `POST https://antigravity.google.com/$rpc/devtools_jetski_boq_api_proto.ApiService/ProxyCommand`
 *   (tunneling JSON ConnectRPC calls to `/exa.language_server_pb.LanguageServerService/<Method>` on the remote host)
 */
object AntigravityRemoteClient {

    private const val TAG = "AgydRemoteApi"
    const val ORIGIN = "https://antigravity.google.com"
    private const val RPC_BASE = "$ORIGIN/\$rpc/devtools_jetski_boq_api_proto.ApiService"
    private const val LS_PREFIX = "/exa.language_server_pb.LanguageServerService"
    private const val API_KEY = "AIzaSyCUicsvglkMf8CM2MPlGjopIcIxu3VJEDU"
    private const val ANTIGRAVITY_TEST_HEADER = "x-antigravity-test-72e4dd1c-e8ae-4e97-873b-c3d3a01b735d"

    private const val STATUS_CONNECTED = 1

    fun getCookieHeader(): String {
        val cm = CookieManager.getInstance()
        val c1 = cm.getCookie(ORIGIN).orEmpty()
        val c2 = cm.getCookie("https://google.com").orEmpty()
        val merged = linkedMapOf<String, String>()
        listOf(c2, c1).forEach { raw ->
            raw.split(';').forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) {
                    val k = part.substring(0, idx).trim()
                    val v = part.substring(idx + 1).trim()
                    if (k.isNotEmpty()) merged[k] = v
                }
            }
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun parseCookies(header: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        header.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                map[part.substring(0, idx).trim()] = part.substring(idx + 1).trim()
            }
        }
        return map
    }

    fun hasCredentials(): Boolean {
        val cookies = parseCookies(getCookieHeader())
        return !cookies["SAPISID"].isNullOrBlank() ||
            !cookies["__Secure-3PAPISID"].isNullOrBlank() ||
            !cookies["__Secure-1PAPISID"].isNullOrBlank()
    }

    fun clearCredentials(onDone: () -> Unit = {}) {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            cm.flush()
            onDone()
        }
    }

    private fun sha1Hex(input: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val digest = md.digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun buildSapisidAuthHeader(cookies: Map<String, String>): String? {
        val ts = System.currentTimeMillis() / 1000L
        val parts = mutableListOf<String>()
        val sapisid = cookies["SAPISID"] ?: cookies["__Secure-3PAPISID"]
        if (!sapisid.isNullOrBlank()) {
            parts += "SAPISIDHASH ${ts}_${sha1Hex("$ts $sapisid $ORIGIN")}"
        }
        val p1 = cookies["__Secure-1PAPISID"]
        if (!p1.isNullOrBlank()) {
            parts += "SAPISID1PHASH ${ts}_${sha1Hex("$ts $p1 $ORIGIN")}"
        }
        val p3 = cookies["__Secure-3PAPISID"]
        if (!p3.isNullOrBlank()) {
            parts += "SAPISID3PHASH ${ts}_${sha1Hex("$ts $p3 $ORIGIN")}"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private suspend fun postJspb(
        method: String,
        bodyJson: String,
        queryString: String = "",
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 90_000
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cookieHeader = getCookieHeader()
            val cookies = parseCookies(cookieHeader)
            val authHeader = buildSapisidAuthHeader(cookies)
                ?: error("未检测到有效 Google 登录凭据，请先登录获取凭据。")

            val suffix = if (queryString.isNotBlank()) "?$queryString" else ""
            val url = URL("$RPC_BASE/$method$suffix")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/json+protobuf")
                setRequestProperty("Accept", "application/json+protobuf, application/json")
                setRequestProperty("X-Goog-Api-Key", API_KEY)
                setRequestProperty(ANTIGRAVITY_TEST_HEADER, "true")
                setRequestProperty("Authorization", authHeader)
                setRequestProperty("Cookie", cookieHeader)
                setRequestProperty("Origin", ORIGIN)
                setRequestProperty("X-Origin", ORIGIN)
                setRequestProperty("Referer", "$ORIGIN/")
                setRequestProperty("X-Referer", ORIGIN)
                setRequestProperty("X-Goog-AuthUser", "0")
                setRequestProperty("X-User-Agent", "grpc-web-javascript/0.1")
                setRequestProperty("X-Goog-Encode-Response-If-Executable", "base64")
            }

            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(bodyJson)
                writer.flush()
            }

            val code = conn.responseCode
            val safetyEnc = conn.getHeaderField("X-Goog-Safety-Encoding").orEmpty()
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawRaw = stream?.let {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { br -> br.readText() }
            }.orEmpty()
            conn.disconnect()

            val raw = if (code in 200..299 && safetyEnc.equals("base64", ignoreCase = true) && rawRaw.isNotBlank()) {
                runCatching {
                    String(Base64.decode(rawRaw.trim(), Base64.DEFAULT), StandardCharsets.UTF_8)
                }.getOrDefault(rawRaw)
            } else {
                rawRaw
            }

            if (code !in 200..299) {
                Log.w(TAG, "$method$suffix HTTP $code: ${raw.take(600)}")
                if (code == 401 || code == 403) {
                    error("凭据已失效或无权限 (HTTP $code): ${raw.take(200)}")
                }
                error("远程接口返回 HTTP $code: ${raw.take(480)}")
            }
            Log.d(TAG, "$method$suffix HTTP $code len=${raw.length} body=${raw.take(500)}")
            raw
        }
    }

    suspend fun listInstances(): Result<List<RemoteInstance>> {
        return postJspb("ListInstances", "[]").mapCatching { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == "[]") return@mapCatching emptyList()
            val root = JSONArray(trimmed)
            // Standard JSPB: [[ [uuid, [name, version, ...], status, [sec, nanos]], ... ]]
            // Fallback if unnested: [ [uuid, ...], ... ]
            val first = root.opt(0)
            val items: JSONArray = when {
                first is JSONArray && (first.length() == 0 || first.opt(0) is JSONArray) -> first
                first is JSONArray && first.opt(0) is String -> root
                else -> JSONArray()
            }
            val result = mutableListOf<RemoteInstance>()
            for (i in 0 until items.length()) {
                val entry = items.optJSONArray(i) ?: continue
                val uuid = entry.optString(0).orEmpty()
                if (uuid.isBlank()) continue
                val meta = entry.optJSONArray(1)
                val name = meta?.optString(0).orEmpty().ifBlank { uuid.take(12) }
                val version = meta?.optString(1).orEmpty()
                val status = entry.optInt(2, 0)
                val tsObj = entry.optJSONArray(3)
                val lastSec = tsObj?.optLong(0, 0L) ?: 0L
                result += RemoteInstance(
                    uuid = uuid,
                    name = name,
                    version = version,
                    statusCode = status,
                    isOnline = status == STATUS_CONNECTED,
                    lastUpdatedSec = lastSec
                )
            }
            Log.d(TAG, "ListInstances parsed ${result.size} instances: ${result.joinToString { "${it.name}(online=${it.isOnline},st=${it.statusCode})" }}")
            result.sortedWith(compareByDescending<RemoteInstance> { it.isOnline }.thenByDescending { it.lastUpdatedSec })
        }
    }

    private fun decodeProxyPayloadBytes(rawBytes: ByteArray, methodName: String): JSONObject {
        if (rawBytes.isEmpty()) return JSONObject()
        val decodedBytes = if (rawBytes.size >= 2 &&
            rawBytes[0] == 0x1f.toByte() &&
            rawBytes[1] == 0x8b.toByte()
        ) {
            GZIPInputStream(ByteArrayInputStream(rawBytes)).use { it.readBytes() }
        } else {
            rawBytes
        }
        val decoded = String(decodedBytes, StandardCharsets.UTF_8).trim()
        Log.d(TAG, "proxy $methodName -> rawBytes=${rawBytes.size} decodedLen=${decoded.length} body=${decoded.take(500)}")
        return if (decoded.startsWith("{")) JSONObject(decoded) else JSONObject().put("raw", decoded)
    }

    private fun parseJspbProxyResponse(raw: String, methodName: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "[]" || trimmed == "{}") return JSONObject()
        val encodedPayload = if (trimmed.startsWith("{")) {
            JSONObject(trimmed).optString("payload").orEmpty()
        } else {
            JSONArray(trimmed).optString(0).orEmpty()
        }
        if (encodedPayload.isBlank()) return JSONObject()
        return decodeProxyPayloadBytes(Base64.decode(encodedPayload, Base64.DEFAULT), methodName)
    }

    suspend fun proxyJsonRpc(
        instanceUuid: String,
        methodName: String,
        requestJson: JSONObject = JSONObject(),
        connectTimeoutMs: Int = 20_000,
        readTimeoutMs: Int = 90_000
    ): Result<JSONObject> {
        val rpcPath = if (methodName.startsWith("/")) methodName else "$LS_PREFIX/$methodName"
        val shortName = rpcPath.substringAfterLast('/')
        val payloadBytes = requestJson.toString().toByteArray(StandardCharsets.UTF_8)
        val payloadB64 = Base64.encodeToString(payloadBytes, Base64.NO_WRAP)

        // Official JSPB wire format for devtools_jetski_boq_api_proto.ProxyCommandRequest:
        // [target_instance_uuid, rpc_path, payload_base64, [[header_key, header_val], ...]]
        val headersArr = JSONArray()
            .put(JSONArray().put("content-type").put("application/json"))
            .put(JSONArray().put("connect-protocol-version").put("1"))
            .put(JSONArray().put("accept-encoding").put("gzip"))
        val body = JSONArray()
            .put(instanceUuid)
            .put(rpcPath)
            .put(payloadB64)
            .put(headersArr)
            .toString()

        return postJspb(
            method = "ProxyCommand",
            bodyJson = body,
            queryString = "\$unique=$shortName",
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        ).mapCatching { parseJspbProxyResponse(it, methodName) }
    }

    suspend fun listSessions(
        instanceUuid: String,
        readTimeoutMs: Int = 90_000
    ): Result<List<RemoteSession>> {
        val connectTimeoutMs = minOf(20_000, readTimeoutMs)
        return proxyJsonRpc(
            instanceUuid = instanceUuid,
            methodName = "GetAllCascadeTrajectories",
            requestJson = JSONObject(),
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        ).mapCatching { json ->
            val summaries = json.optJSONObject("trajectorySummaries") ?: JSONObject()
            val list = mutableListOf<RemoteSession>()
            val keys = summaries.keys()
            while (keys.hasNext()) {
                val cascadeId = keys.next()
                val item = summaries.optJSONObject(cascadeId) ?: continue
                val title = item.optString("summary").ifBlank {
                    "会话 ${cascadeId.take(8)}"
                }
                val stepCount = item.optInt("stepCount", 0)
                val status = item.optString("status", "")
                val lastMod = item.optString("lastModifiedTime", "")
                val trajectoryId = item.optString("trajectoryId", "").ifBlank { cascadeId }
                val wsArr = item.optJSONArray("workspaces")
                val wsUri = wsArr?.optJSONObject(0)?.optString("workspaceFolderAbsoluteUri")
                    ?: wsArr?.optJSONObject(0)?.optString("uri")
                    ?: ""
                val waitingList = mutableListOf<RemotePendingInteraction>()
                val waitingArr = item.optJSONArray("waitingSteps")
                if (waitingArr != null) {
                    for (wIdx in 0 until waitingArr.length()) {
                        val wObj = waitingArr.optJSONObject(wIdx) ?: continue
                        val stepIdx = wObj.optInt("stepIndex", -1)
                        val stepObj = wObj.optJSONObject("step") ?: continue
                        if (stepIdx >= 0) {
                            parseWaitingInteraction(cascadeId, trajectoryId, stepIdx, stepObj)
                                ?.let { waitingList += it }
                        }
                    }
                }
                list += RemoteSession(
                    cascadeId = cascadeId,
                    title = title,
                    stepCount = stepCount,
                    status = status,
                    workspaceUri = wsUri,
                    lastModifiedTime = lastMod,
                    trajectoryId = trajectoryId,
                    waitingInteractions = waitingList
                )
            }
            list.sortedByDescending { it.lastModifiedTime }
        }
    }

    private const val DEFAULT_RECENT_STEP_WINDOW = 80
    private const val DEFAULT_OLDER_PAGE_WINDOW = 60

    suspend fun getSessionSteps(
        instanceUuid: String,
        cascadeId: String,
        totalSteps: Int = 0,
        trajectoryId: String = cascadeId
    ): Result<RemoteStepsBatch> {
        val windows = if (totalSteps > DEFAULT_RECENT_STEP_WINDOW) {
            listOf(DEFAULT_RECENT_STEP_WINDOW, 30, 12)
        } else if (totalSteps > 30) {
            listOf(totalSteps, 30, 12)
        } else {
            listOf(DEFAULT_RECENT_STEP_WINDOW)
        }

        var lastFailure: Result<RemoteStepsBatch>? = null
        for (window in windows) {
            val stepOffset = if (totalSteps > window) totalSteps - window else 0
            val endIndex = stepOffset + window + 32
            val res = fetchStepsWindowOnce(
                instanceUuid = instanceUuid,
                cascadeId = cascadeId,
                stepOffset = stepOffset,
                endIndex = endIndex,
                trajectoryId = trajectoryId
            )
            if (res.isSuccess) return res
            lastFailure = res
            if (!isRetryablePayloadError(res.exceptionOrNull()?.message.orEmpty())) break
        }
        return lastFailure ?: Result.failure(IllegalStateException("加载远程消息失败"))
    }

    /**
     * Fetch an exact [startIndex, endIndex) step slice — used for both
     * incremental tail updates and prepending older history pages (official StepWindow pattern).
     */
    suspend fun getSessionStepsRange(
        instanceUuid: String,
        cascadeId: String,
        startIndex: Int,
        endIndex: Int,
        trajectoryId: String = cascadeId,
        shrinkFromStart: Boolean = false,
        readTimeoutMs: Int = 90_000
    ): Result<RemoteStepsBatch> {
        val safeStart = startIndex.coerceAtLeast(0)
        val safeEnd = endIndex.coerceAtLeast(safeStart + 1)
        val span = (safeEnd - safeStart).coerceAtLeast(1)
        val candidateSpans = buildList {
            add(span)
            if (span > 28) add(28)
            if (span > 12) add(12)
        }

        var lastFailure: Result<RemoteStepsBatch>? = null
        for (attemptSpan in candidateSpans) {
            val reqStart = if (shrinkFromStart) (safeEnd - attemptSpan).coerceAtLeast(0) else safeStart
            val reqEnd = if (shrinkFromStart) safeEnd else (safeStart + attemptSpan)
            val res = fetchStepsWindowOnce(
                instanceUuid = instanceUuid,
                cascadeId = cascadeId,
                stepOffset = reqStart,
                endIndex = reqEnd,
                trajectoryId = trajectoryId,
                readTimeoutMs = readTimeoutMs
            )
            if (res.isSuccess) return res
            lastFailure = res
            if (!isRetryablePayloadError(res.exceptionOrNull()?.message.orEmpty())) break
        }
        return lastFailure ?: Result.failure(IllegalStateException("加载远程消息失败"))
    }

    suspend fun getOlderSessionSteps(
        instanceUuid: String,
        cascadeId: String,
        beforeStepIndex: Int,
        pageSize: Int = DEFAULT_OLDER_PAGE_WINDOW,
        trajectoryId: String = cascadeId
    ): Result<RemoteStepsBatch> {
        val safeEnd = beforeStepIndex.coerceAtLeast(0)
        if (safeEnd == 0) {
            return Result.success(
                RemoteStepsBatch(
                    steps = emptyList(),
                    pendingInteractions = emptyList(),
                    windowStartIndex = 0,
                    windowEndIndex = 0,
                    rawCount = 0
                )
            )
        }
        val safeStart = (safeEnd - pageSize).coerceAtLeast(0)
        return getSessionStepsRange(
            instanceUuid = instanceUuid,
            cascadeId = cascadeId,
            startIndex = safeStart,
            endIndex = safeEnd,
            trajectoryId = trajectoryId,
            shrinkFromStart = true
        )
    }

    private suspend fun fetchStepsWindowOnce(
        instanceUuid: String,
        cascadeId: String,
        stepOffset: Int,
        endIndex: Int,
        trajectoryId: String,
        readTimeoutMs: Int = 90_000
    ): Result<RemoteStepsBatch> {
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("stepOffset", stepOffset)
            .put("trajectoryVerbosity", 2) // CLIENT_TRAJECTORY_VERBOSITY_PROD_UI
            .put("verbosity", 2)
            .put("startIndex", stepOffset)
            .put("endIndex", endIndex)

        val connectTimeoutMs = minOf(20_000, readTimeoutMs)
        return proxyJsonRpc(
            instanceUuid = instanceUuid,
            methodName = "GetCascadeTrajectorySteps",
            requestJson = req,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        ).mapCatching { json ->
            val stepsArr = json.optJSONArray("steps") ?: JSONArray()
            val out = mutableListOf<RemoteMessageStep>()
            val pending = mutableListOf<RemotePendingInteraction>()
            val activeBgById = LinkedHashMap<String, RemoteBackgroundTask>()
            val outIdxByTaskId = HashMap<String, Int>()
            val completedBgTasks = mutableListOf<RemoteBackgroundTaskCompletion>()
            val bgLaunchIdRegex = Regex("""background task with task id:\s*([^\s"'<>]+)""", RegexOption.IGNORE_CASE)
            val bgDescRegex = Regex("""(?m)^Task Description:\s*(.+)$""")
            val bgLogRegex = Regex("""(?:Task logs are available at|Log):\s*(file://[^\s"'<>]+|/[A-Za-z0-9._/\-:@%]+|[A-Za-z]:\\[^\s"'<>]+)""", RegexOption.IGNORE_CASE)
            val bgDoneRegex = Regex("""Task id\s+"([^"]+)"\s+(?:finished|was canceled|failed)""", RegexOption.IGNORE_CASE)
            val bgSenderRegex = Regex("""sender=([^\s<>]+)""")
            val bgExitCodeRegex = Regex("""Command exited with code\s+(-?\d+)""", RegexOption.IGNORE_CASE)

            for (i in 0 until stepsArr.length()) {
                val obj = stepsArr.optJSONObject(i) ?: continue
                val absIdx = stepOffset + i
                parseWaitingInteraction(cascadeId, trajectoryId, absIdx, obj)
                    ?.let { pending += it }
                val parsedStep = parseStep(absIdx, obj)
                val insertedOutIdx = if (parsedStep != null) {
                    out += parsedStep
                    out.lastIndex
                } else {
                    -1
                }

                // Track background tasks launched or finished inside this step slice
                val stepType = obj.optString("type", "")
                val stepStatus = obj.optString("status", "").uppercase()
                val metaObj = obj.optJSONObject("metadata")
                val createdAtMs = parseTimestampMs(metaObj?.opt("startedAt"))
                    ?: parseTimestampMs(metaObj?.opt("createdAt"))
                val genericObj = obj.optJSONObject("generic")
                val genericResult = genericObj?.optJSONObject("result")?.optString("result").orEmpty()
                val rawContentText = obj.optJSONObject("systemMessage")?.optString("content").orEmpty()
                    .ifBlank { obj.optString("content").orEmpty() }
                    .ifBlank { genericResult }

                // 1. Check completion / cancellation in SYSTEM_MESSAGE and backfill task output
                if (stepType.contains("SYSTEM_MESSAGE", ignoreCase = true) || rawContentText.contains("Task id ", ignoreCase = true)) {
                    val doneId = bgDoneRegex.find(rawContentText)?.groupValues?.getOrNull(1)
                        ?: if (rawContentText.contains("finished", ignoreCase = true) ||
                            rawContentText.contains("canceled", ignoreCase = true) ||
                            rawContentText.contains("completed", ignoreCase = true) ||
                            rawContentText.contains("failed", ignoreCase = true)
                        ) {
                            bgSenderRegex.find(rawContentText)?.groupValues?.getOrNull(1)
                        } else {
                            null
                        }
                    if (!doneId.isNullOrBlank()) {
                        activeBgById.remove(doneId)
                        val exitCode = bgExitCodeRegex.find(rawContentText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        val failed = (exitCode != null && exitCode != 0) ||
                            rawContentText.contains("was canceled", ignoreCase = true) ||
                            rawContentText.contains("finished with error", ignoreCase = true) ||
                            rawContentText.contains("\"$doneId\" failed", ignoreCase = true)
                        val doneLogPath = bgLogRegex.find(rawContentText)?.groupValues?.getOrNull(1)
                            ?.let { decodeFileUriToPath(it) }
                        val cleanedCompletion = extractBackgroundCompletionOutput(rawContentText)
                        val completion = RemoteBackgroundTaskCompletion(
                            taskId = doneId,
                            succeeded = !failed,
                            outputText = cleanedCompletion,
                            logPath = doneLogPath
                        )
                        completedBgTasks += completion
                        val launchOutIdx = outIdxByTaskId[doneId]
                        if (launchOutIdx != null && launchOutIdx in out.indices) {
                            val prevStep = out[launchOutIdx]
                            out[launchOutIdx] = mergeBackgroundCompletionIntoStep(prevStep, completion)
                        }
                    }
                }

                // 2. Check background task launch or still-RUNNING generic/command step
                val genericResultObj = genericObj?.optJSONObject("result")
                val renderInfoObj = genericResultObj?.optJSONObject("stepRenderInfo")
                val stepLiveSnippet = extractStepInlineOutput(obj, genericObj, genericResultObj, renderInfoObj)
                val fullOutputUri = genericResultObj?.optString("fullOutputUri").orEmpty()
                    .ifBlank { obj.optJSONObject("runCommand")?.optString("fullOutputUri").orEmpty() }
                    .trim()
                    .takeIf { it.isNotBlank() }
                    ?.let { decodeFileUriToPath(it) }
                val combinedSearchText = listOf(genericResult, rawContentText, stepLiveSnippet)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                val launchedTaskId = bgLaunchIdRegex.find(combinedSearchText)?.groupValues?.getOrNull(1)
                val isStillRunning = stepStatus.contains("RUNNING") || stepStatus.contains("PENDING")
                if (launchedTaskId != null) {
                    val toolCall = metaObj?.optJSONObject("toolCall")
                    val argsObj = runCatching {
                        val rawArgs = toolCall?.optString("argumentsJson").orEmpty()
                        if (rawArgs.trimStart().startsWith("{")) JSONObject(rawArgs) else null
                    }.getOrNull() ?: genericObj?.optJSONObject("toolCallStep")?.optJSONObject("functionCall")?.optJSONObject("args")
                    val cmdLine = argsObj?.optString("CommandLine").orEmpty()
                        .ifBlank { argsObj?.optString("command").orEmpty() }
                    val label = bgDescRegex.find(combinedSearchText)?.groupValues?.getOrNull(1)?.trim()
                        ?: argsObj?.optString("toolSummary")?.takeIf { it.isNotBlank() }
                        ?: argsObj?.optString("Description")?.takeIf { it.isNotBlank() }
                        ?: renderInfoObj?.optString("title")?.takeIf { it.isNotBlank() }
                        ?: cmdLine.lineSequence().firstOrNull()?.take(40)?.takeIf { it.isNotBlank() }
                        ?: toolCall?.optString("name")?.takeIf { it.isNotBlank() }
                        ?: "后台任务"
                    val logPath = bgLogRegex.find(combinedSearchText)?.groupValues?.getOrNull(1)
                        ?.let { decodeFileUriToPath(it) }
                        ?: fullOutputUri
                    if (insertedOutIdx >= 0) {
                        outIdxByTaskId[launchedTaskId] = insertedOutIdx
                        out[insertedOutIdx] = out[insertedOutIdx].copy(
                            backgroundTaskId = launchedTaskId,
                            backgroundLogPath = logPath ?: out[insertedOutIdx].backgroundLogPath
                        )
                    }
                    activeBgById[launchedTaskId] = RemoteBackgroundTask(
                        taskId = launchedTaskId,
                        label = label,
                        startedAtMs = createdAtMs,
                        stepIndex = absIdx,
                        logPath = logPath,
                        command = cmdLine.takeIf { it.isNotBlank() },
                        outputPreview = truncateHeadAndTail(
                            stepLiveSnippet.ifBlank { genericResult }.ifBlank { rawContentText },
                            3_200
                        )
                    )
                } else if (isStillRunning && (stepType.contains("GENERIC", true) || stepType.contains("RUN_COMMAND", true))) {
                    val toolCall = metaObj?.optJSONObject("toolCall")
                    val renderTitle = renderInfoObj?.optString("title").orEmpty()
                    val runCmdObj = obj.optJSONObject("runCommand")
                    val cmdLine = runCmdObj?.optString("commandLine").orEmpty()
                        .ifBlank { runCmdObj?.optString("command").orEmpty() }
                    val runOut = stepLiveSnippet.ifBlank { genericResult }
                    val label = renderTitle
                        .ifBlank { cmdLine.lineSequence().firstOrNull()?.take(40).orEmpty() }
                        .ifBlank { toolCall?.optString("name").orEmpty() }
                        .ifBlank { "后台任务" }
                    val syntheticId = "step-$absIdx"
                    val logPath = bgLogRegex.find(runOut)?.groupValues?.getOrNull(1)
                        ?.let { decodeFileUriToPath(it) }
                        ?: fullOutputUri
                    if (insertedOutIdx >= 0 && logPath != null && out[insertedOutIdx].backgroundLogPath.isNullOrBlank()) {
                        out[insertedOutIdx] = out[insertedOutIdx].copy(backgroundLogPath = logPath)
                    }
                    activeBgById[syntheticId] = RemoteBackgroundTask(
                        taskId = syntheticId,
                        label = label,
                        startedAtMs = createdAtMs,
                        stepIndex = absIdx,
                        logPath = logPath,
                        command = cmdLine.takeIf { it.isNotBlank() },
                        outputPreview = truncateHeadAndTail(runOut, 3_200)
                    )
                }
            }
            val rawCount = stepsArr.length()
            RemoteStepsBatch(
                steps = out,
                pendingInteractions = pending,
                windowStartIndex = stepOffset,
                windowEndIndex = stepOffset + rawCount,
                rawCount = rawCount,
                backgroundTasks = activeBgById.values.toList(),
                completedBackgroundTasks = completedBgTasks
            )
        }
    }

    private val LIVE_LOG_PATH_REGEX = Regex(
        """(?:Task logs are available at|Log):\s*(file://[^\s"'<>]+|/[A-Za-z0-9._/\-:@%]+|[A-Za-z]:\\[^\s"'<>]+)""",
        RegexOption.IGNORE_CASE
    )

    data class RemoteStepLiveOutput(
        val text: String,
        val logPath: String? = null,
        val command: String? = null,
        val isTerminal: Boolean = false
    )

    private fun extractStepInlineOutput(
        stepObj: JSONObject,
        genericObj: JSONObject? = stepObj.optJSONObject("generic"),
        resultObj: JSONObject? = genericObj?.optJSONObject("result"),
        renderInfo: JSONObject? = resultObj?.optJSONObject("stepRenderInfo")
    ): String {
        val runCmd = stepObj.optJSONObject("runCommand")
        val runOut = runCmd?.optJSONObject("combinedOutput")?.optString("full").orEmpty()
            .ifBlank { runCmd?.optJSONObject("combinedOutput")?.optString("output").orEmpty() }
            .ifBlank { runCmd?.optString("combinedOutput").orEmpty().takeUnless { it.trimStart().startsWith("{") }.orEmpty() }
            .ifBlank { runCmd?.optString("output").orEmpty() }
            .ifBlank {
                listOfNotNull(
                    runCmd?.optString("stdout")?.takeIf { it.isNotBlank() },
                    runCmd?.optString("stderr")?.takeIf { it.isNotBlank() }
                ).joinToString("\n")
            }
            .trim()
        if (runOut.isNotBlank()) return runOut

        val directGeneric = resultObj?.optString("result").orEmpty().trim()
        if (directGeneric.isNotBlank()) return directGeneric

        val toolRes = resultObj?.optJSONObject("toolResultStep") ?: genericObj?.optJSONObject("toolResultStep")
        val codeExec = toolRes?.optJSONObject("codeExecutionResult")
            ?: toolRes?.optJSONObject("commandResult")
            ?: toolRes?.optJSONObject("shellResult")
        val execOut = codeExec?.optString("output").orEmpty()
            .ifBlank {
                listOfNotNull(
                    codeExec?.optString("stdout")?.takeIf { it.isNotBlank() },
                    codeExec?.optString("stderr")?.takeIf { it.isNotBlank() }
                ).joinToString("\n")
            }
            .ifBlank { toolRes?.optJSONObject("functionResponse")?.optJSONObject("response")?.optString("output").orEmpty() }
            .ifBlank { toolRes?.optJSONObject("functionResponse")?.optJSONObject("response")?.optString("result").orEmpty() }
            .trim()
        if (execOut.isNotBlank()) return execOut

        val blocks = renderInfo?.optJSONArray("contentBlocks")
        val blockText = buildString {
            if (blocks != null) {
                for (i in 0 until blocks.length()) {
                    val cb = blocks.optJSONObject(i) ?: continue
                    val piece = cb.optJSONObject("codeBlock")?.optString("content").orEmpty()
                        .ifBlank { cb.optJSONObject("code")?.optString("content").orEmpty() }
                        .ifBlank { cb.optString("markdown").orEmpty() }
                        .ifBlank { cb.optString("text").orEmpty() }
                        .trim()
                    if (piece.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(piece)
                    }
                }
            }
            if (isEmpty()) {
                val md = renderInfo?.optString("markdown").orEmpty().trim()
                if (md.isNotBlank()) append(md)
            }
            if (isEmpty()) {
                val prog = renderInfo?.optJSONObject("progress")?.optString("progressMessage").orEmpty().trim()
                if (prog.isNotBlank()) append(prog)
            }
        }.trim()
        if (blockText.isNotBlank()) return blockText

        return stepObj.optJSONObject("commandStatus")?.optString("output").orEmpty().trim()
    }

    /**
     * Fetch live output for a single remote background/running step.
     *
     * Because the main chat window requests `trajectoryVerbosity = 2 (PROD_UI)` (which strips
     * `generic.result.result` and `args`), querying JUST this single step `[stepIndex, stepIndex + 1)`
     * at `trajectoryVerbosity = 3 (FULL)` is tiny & fast while uncovering unstripped terminal output
     * and the exact `Task logs are available at:` / `fullOutputUri` path so we can read the live
     * log file directly from the remote host via `ReadFile`.
     */
    suspend fun fetchRemoteStepLiveOutput(
        instanceUuid: String,
        cascadeId: String,
        stepIndex: Int,
        trajectoryId: String = cascadeId,
        workspaceUri: String? = null
    ): Result<RemoteStepLiveOutput> {
        val safeIdx = stepIndex.coerceAtLeast(0)
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("stepOffset", safeIdx)
            .put("trajectoryVerbosity", 3) // CLIENT_TRAJECTORY_VERBOSITY_FULL (single step only)
            .put("verbosity", 3)
            .put("startIndex", safeIdx)
            .put("endIndex", safeIdx + 1)

        val stepRes = proxyJsonRpc(
            instanceUuid = instanceUuid,
            methodName = "GetCascadeTrajectorySteps",
            requestJson = req,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 25_000
        )
        val stepObj = stepRes.getOrNull()?.optJSONArray("steps")?.optJSONObject(0)
            ?: return Result.failure(stepRes.exceptionOrNull() ?: IllegalStateException("未获取到任务步骤详情"))

        val stepStatus = stepObj.optString("status", "").uppercase()
        val isStepTerminal = stepStatus.contains("DONE") ||
            stepStatus.contains("COMPLET") ||
            stepStatus.contains("ERROR") ||
            stepStatus.contains("FAIL") ||
            stepStatus.contains("CANCEL")
        val genericObj = stepObj.optJSONObject("generic")
        val resultObj = genericObj?.optJSONObject("result")
        val renderInfo = resultObj?.optJSONObject("stepRenderInfo")
        val metaObj = stepObj.optJSONObject("metadata")
        val toolCall = metaObj?.optJSONObject("toolCall")
        val argsObj = runCatching {
            val raw = toolCall?.optString("argumentsJson").orEmpty()
            if (raw.trimStart().startsWith("{")) JSONObject(raw) else null
        }.getOrNull()
            ?: genericObj?.optJSONObject("args")
            ?: genericObj?.optJSONObject("toolCallStep")?.optJSONObject("functionCall")?.optJSONObject("args")

        val cmdLine = stepObj.optJSONObject("runCommand")?.optString("commandLine").orEmpty()
            .ifBlank { stepObj.optJSONObject("runCommand")?.optString("command").orEmpty() }
            .ifBlank { argsObj?.optString("CommandLine").orEmpty() }
            .ifBlank { argsObj?.optString("command").orEmpty() }
            .trim()
            .removeSurrounding("\"")
            .takeIf { it.isNotBlank() }

        val inlineOut = extractStepInlineOutput(stepObj, genericObj, resultObj, renderInfo)
        val fullUri = resultObj?.optString("fullOutputUri").orEmpty()
            .ifBlank { stepObj.optJSONObject("runCommand")?.optString("fullOutputUri").orEmpty() }
            .trim()
            .takeIf { it.isNotBlank() }
            ?.let { decodeFileUriToPath(it) }
        val logPath = LIVE_LOG_PATH_REGEX.find(inlineOut)?.groupValues?.getOrNull(1)
            ?.let { decodeFileUriToPath(it) }
            ?: fullUri

        // If a log file path is present on the remote host, read its freshest contents directly!
        val liveFileText = if (!logPath.isNullOrBlank()) {
            readRemoteFileDetailed(
                instanceUuid = instanceUuid,
                cascadeId = cascadeId,
                pathOrUri = logPath,
                workspaceUri = workspaceUri,
                isImage = false
            ).getOrNull()?.text?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        val finalBody = liveFileText ?: inlineOut
        val combined = buildString {
            if (!cmdLine.isNullOrBlank() && !finalBody.startsWith("$ $cmdLine")) {
                append("$ $cmdLine")
                if (finalBody.isNotBlank()) append("\n\n")
            }
            append(finalBody)
        }.trim()

        return Result.success(
            RemoteStepLiveOutput(
                text = combined,
                logPath = logPath,
                command = cmdLine,
                isTerminal = isStepTerminal
            )
        )
    }

    private fun isRetryablePayloadError(msg: String): Boolean {
        return msg.contains("tunnel session closed", ignoreCase = true) ||
            msg.contains("TUNNEL_UNAVAILABLE", ignoreCase = true) ||
            msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
            msg.contains("HTTP 413") ||
            msg.contains("HTTP 500") ||
            msg.contains("HTTP 504")
    }

    /**
     * Best-effort fetch of authoritative per-file diffs for a remote conversation
     * via official `GetTrajectoryFileDiffs`. Returns empty list if host doesn't expose it.
     */
    private fun extractDiffStatsPair(obj: JSONObject?): Pair<Int, Int> {
        if (obj == null) return 0 to 0
        val ds = obj.optJSONObject("diffStats") ?: obj.optJSONObject("stats") ?: obj
        val added = listOf("additions", "addedLines", "linesAdded", "numLinesAdded", "added", "insertions")
            .firstNotNullOfOrNull { k -> ds.optInt(k, 0).takeIf { it > 0 } }
            ?: listOf("additions", "addedLines", "linesAdded", "numLinesAdded", "added", "insertions")
                .firstNotNullOfOrNull { k -> obj.optInt(k, 0).takeIf { it > 0 } }
            ?: 0
        val removed = listOf("deletions", "removedLines", "linesRemoved", "numLinesRemoved", "removed", "deleted")
            .firstNotNullOfOrNull { k -> ds.optInt(k, 0).takeIf { it > 0 } }
            ?: listOf("deletions", "removedLines", "linesRemoved", "numLinesRemoved", "removed", "deleted")
                .firstNotNullOfOrNull { k -> obj.optInt(k, 0).takeIf { it > 0 } }
            ?: 0
        return added to removed
    }

    private fun extractInlineDiffStatsFromText(text: String): Pair<Int, Int> {
        if (text.isBlank()) return 0 to 0
        // Pattern 1: (+14/-2) or (+14 / -2 lines)
        Regex("""\(\s*\+(\d+)\s*/\s*-(\d+)""").find(text)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: 0
            val d = m.groupValues[2].toIntOrNull() ?: 0
            if (a > 0 || d > 0) return a to d
        }
        // Pattern 2: +14 -2 or +14 / -2
        Regex("""(?:^|[\s(\[])\+(\d+)\s*[/,\s]\s*-(\d+)(?:[\s)\].]|$)""").find(text)?.let { m ->
            val a = m.groupValues[1].toIntOrNull() ?: 0
            val d = m.groupValues[2].toIntOrNull() ?: 0
            if (a > 0 || d > 0) return a to d
        }
        // Pattern 3: git-style "14 insertions(+), 2 deletions(-)"
        val ins = Regex("""(\d+)\s+insertion""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val del = Regex("""(\d+)\s+deletion""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        if (ins > 0 || del > 0) return ins to del
        return 0 to 0
    }

    internal fun parseUnifiedDiffText(
        rawDiff: String,
        outLines: MutableList<RemoteDiffLine>,
        maxLines: Int = 240
    ): Pair<Int, Int> {
        if (rawDiff.isBlank()) return 0 to 0
        val normalizedRaw = if (!rawDiff.contains('\n') && rawDiff.length >= 16) {
            decodeRemoteFilePayload(rawContent = rawDiff).text ?: rawDiff
        } else {
            rawDiff
        }
        var added = 0
        var removed = 0
        var inDiff = false
        for (line in normalizedRaw.replace("\r\n", "\n").lines()) {
            when {
                line.startsWith("```") || line.startsWith("diff --git") || line.startsWith("index ") -> continue
                line.startsWith("+++ ") || line.startsWith("--- ") || line == "+++" || line == "---" -> {
                    inDiff = true
                }
                line.startsWith("@@") -> {
                    inDiff = true
                    if (outLines.size < maxLines) outLines += RemoteDiffLine("hunk", line)
                }
                line.startsWith("+") -> {
                    inDiff = true
                    added++
                    if (outLines.size < maxLines) outLines += RemoteDiffLine("added", line.drop(1))
                }
                line.startsWith("-") -> {
                    inDiff = true
                    removed++
                    if (outLines.size < maxLines) outLines += RemoteDiffLine("removed", line.drop(1))
                }
                inDiff && line.startsWith(" ") -> {
                    if (outLines.size < maxLines) outLines += RemoteDiffLine("context", line.drop(1))
                }
            }
        }
        return added to removed
    }

    internal fun computeLineDiff(
        oldText: String,
        newText: String,
        outLines: MutableList<RemoteDiffLine>,
        maxLines: Int = 240
    ): Pair<Int, Int> {
        if (oldText.isEmpty() && newText.isEmpty()) return 0 to 0
        val oldLines = if (oldText.isEmpty()) emptyList() else oldText.replace("\r\n", "\n").lines()
        val newLines = if (newText.isEmpty()) emptyList() else newText.replace("\r\n", "\n").lines()
        var prefix = 0
        val minLen = minOf(oldLines.size, newLines.size)
        while (prefix < minLen && oldLines[prefix] == newLines[prefix]) prefix++
        var suffix = 0
        while (suffix < (minLen - prefix) &&
            oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
        ) suffix++
        val remSlice = oldLines.subList(prefix, oldLines.size - suffix)
        val addSlice = newLines.subList(prefix, newLines.size - suffix)
        if (remSlice.isEmpty() && addSlice.isEmpty()) return 0 to 0
        if (prefix > 0 && outLines.size < maxLines) {
            outLines += RemoteDiffLine("hunk", "@@ L${prefix + 1} @@")
        }
        if (prefix > 0 && outLines.size < maxLines) {
            outLines += RemoteDiffLine("context", oldLines[prefix - 1])
        }
        remSlice.forEach { if (outLines.size < maxLines) outLines += RemoteDiffLine("removed", it) }
        addSlice.forEach { if (outLines.size < maxLines) outLines += RemoteDiffLine("added", it) }
        if (suffix > 0 && outLines.size < maxLines) {
            outLines += RemoteDiffLine("context", oldLines[oldLines.size - suffix])
        }
        return addSlice.size to remSlice.size
    }

    internal fun parseMultiFileGitDiff(
        rawGitDiff: String,
        maxLinesPerFile: Int = 240
    ): List<RemoteTrajectoryFileDiff> {
        if (rawGitDiff.isBlank()) return emptyList()
        val text = if (!rawGitDiff.contains('\n') && rawGitDiff.length >= 16) {
            decodeRemoteFilePayload(rawContent = rawGitDiff).text ?: rawGitDiff
        } else {
            rawGitDiff
        }
        val normalizedText = text.replace("\r\n", "\n")
        val sections = when {
            normalizedText.contains("\ndiff --git ") || normalizedText.startsWith("diff --git ") ->
                normalizedText.split(Regex("(?m)(?=^diff --git )"))
            normalizedText.contains("\n--- a/") || normalizedText.startsWith("--- a/") ->
                normalizedText.split(Regex("(?m)(?=^--- a/)"))
            else -> listOf(normalizedText)
        }.filter { it.isNotBlank() }
        val result = mutableListOf<RemoteTrajectoryFileDiff>()
        for (sec in sections) {
            var path = ""
            var isCreate = false
            for (line in sec.lines()) {
                when {
                    line.startsWith("new file mode") -> isCreate = true
                    line.startsWith("+++ b/") -> path = line.removePrefix("+++ b/").trim()
                    line.startsWith("+++ ") && path.isBlank() && !line.contains("/dev/null") -> {
                        path = line.removePrefix("+++ ").trim().removePrefix("b/")
                    }
                    line.startsWith("diff --git ") && path.isBlank() -> {
                        val bPart = line.substringAfter(" b/", "").trim()
                        if (bPart.isNotBlank()) path = bPart
                    }
                }
            }
            if (path.isBlank()) continue
            val lines = mutableListOf<RemoteDiffLine>()
            val (added, removed) = parseUnifiedDiffText(sec, lines, maxLinesPerFile)
            if (lines.isNotEmpty() || added > 0 || removed > 0) {
                result += RemoteTrajectoryFileDiff(
                    path = decodeFileUriToPath(path),
                    isCreate = isCreate,
                    addedLines = added,
                    removedLines = removed,
                    diffLines = lines
                )
            }
        }
        return result
    }

    internal fun parseAnyDiffObject(
        obj: JSONObject?,
        outLines: MutableList<RemoteDiffLine>,
        maxLines: Int = 240
    ): Pair<Int, Int> {
        if (obj == null) return 0 to 0
        // 0. Unwrap nested fileDiff object if present
        val nestedFileDiff = obj.optJSONObject("fileDiff")
        if (nestedFileDiff != null) {
            val (na, nd) = parseAnyDiffObject(nestedFileDiff, outLines, maxLines)
            if (outLines.isNotEmpty()) return na to nd
        }

        // 1. Structured unifiedDiff.lines[] (legacy & codeAction)
        var (added, removed) = parseDiffBlock(obj, outLines)
        if (outLines.isNotEmpty()) return added to removed

        // 2. Raw unifiedDiff / patch / diffText / unifiedDiffText string
        val rawStr = listOf("unifiedDiff", "unifiedDiffText", "patch", "diffText", "diff", "gitDiff")
            .firstNotNullOfOrNull { key ->
                val v = obj.opt(key)
                when (v) {
                    is String -> v.takeIf { it.isNotBlank() }
                    is JSONObject -> listOf("unifiedDiff", "unifiedDiffText", "patch", "diffText", "text")
                        .firstNotNullOfOrNull { inner -> (v.opt(inner) as? String)?.takeIf { it.isNotBlank() } }
                    else -> null
                }
            }.orEmpty()
        if (rawStr.isNotBlank()) {
            val (a, d) = parseUnifiedDiffText(rawStr, outLines, maxLines)
            if (outLines.isNotEmpty()) return a to d
        }

        // 3. hunks[] or diffBlocks[] array
        val hunks = obj.optJSONArray("hunks")
            ?: obj.optJSONArray("diffBlocks")
            ?: obj.optJSONArray("diffBlock")
            ?: obj.optJSONObject("unifiedDiff")?.optJSONArray("hunks")
        if (hunks != null && hunks.length() > 0) {
            for (hIdx in 0 until hunks.length()) {
                val h = hunks.optJSONObject(hIdx) ?: continue
                val header = h.optString("header").orEmpty().ifBlank {
                    val s = h.optInt("startLine", 0)
                    val e = h.optInt("endLine", 0)
                    if (s > 0) (if (e >= s) "@@ L$s–$e @@" else "@@ L$s @@") else ""
                }
                if (header.isNotBlank() && outLines.size < maxLines) {
                    outLines += RemoteDiffLine("hunk", header)
                }
                val linesArr = h.optJSONArray("lines") ?: continue
                for (lIdx in 0 until linesArr.length()) {
                    val elem = linesArr.opt(lIdx) ?: continue
                    if (elem is String) {
                        when {
                            elem.startsWith("+") -> {
                                added++
                                if (outLines.size < maxLines) outLines += RemoteDiffLine("added", elem.drop(1))
                            }
                            elem.startsWith("-") -> {
                                removed++
                                if (outLines.size < maxLines) outLines += RemoteDiffLine("removed", elem.drop(1))
                            }
                            else -> {
                                val text = if (elem.startsWith(" ")) elem.drop(1) else elem
                                if (outLines.size < maxLines) outLines += RemoteDiffLine("context", text)
                            }
                        }
                    } else if (elem is JSONObject) {
                        val txt = elem.optString("text", "")
                        val act = elem.optString("action").ifBlank { elem.optString("type") }.uppercase()
                        val kind = when {
                            act.contains("INSERT") || act.contains("ADD") || act == "1" -> { added++; "added" }
                            act.contains("DEL") || act.contains("REM") || act == "2" -> { removed++; "removed" }
                            else -> "context"
                        }
                        if (outLines.size < maxLines) outLines += RemoteDiffLine(kind, txt)
                    }
                }
            }
            if (outLines.isNotEmpty()) return added to removed
        }

        // 4. oldContent / originalContent / old_string + newContent / modifiedContent / new_string fallback
        val oldText = obj.optString("oldContent").ifBlank { obj.optString("originalContent") }
            .ifBlank { obj.optString("beforeContent") }
            .ifBlank { obj.optString("old_string") }
            .ifBlank { obj.optString("target") }
        val newText = obj.optString("newContent").ifBlank { obj.optString("modifiedContent") }
            .ifBlank { obj.optString("afterContent") }
            .ifBlank { obj.optString("new_string") }
            .ifBlank { obj.optString("replacement") }
        if (oldText.isNotEmpty() || newText.isNotEmpty()) {
            val (a, r) = computeLineDiff(oldText, newText, outLines, maxLines)
            if (outLines.isNotEmpty()) return a to r
        }
        return added to removed
    }

    private fun parseTrajectoryFileDiffsJson(rawJson: JSONObject): List<RemoteTrajectoryFileDiff> {
        val json = rawJson.optJSONObject("response")
            ?: rawJson.optJSONObject("result")
            ?: rawJson
        val arr = json.optJSONArray("fileDiffs")
            ?: json.optJSONArray("trajectoryFileDiffs")
            ?: json.optJSONArray("files")
            ?: json.optJSONArray("diffs")
            ?: JSONArray()
        val out = mutableListOf<RemoteTrajectoryFileDiff>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawPath = item.optString("absoluteUri").orEmpty()
                .ifBlank { item.optString("fileUri").orEmpty() }
                .ifBlank { item.optString("uri").orEmpty() }
                .ifBlank { item.optString("path").orEmpty() }
                .ifBlank { item.optString("filePath").orEmpty() }
                .ifBlank { item.optString("relativePath").orEmpty() }
                .ifBlank { item.optJSONObject("fileDiff")?.optString("uri").orEmpty() }
                .ifBlank { item.optJSONObject("fileDiff")?.optString("path").orEmpty() }
            val cleanPath = decodeFileUriToPath(rawPath)
            if (cleanPath.isBlank()) continue
            val diffLines = mutableListOf<RemoteDiffLine>()
            var (added, removed) = parseAnyDiffObject(item.optJSONObject("diff"), diffLines)
            if (diffLines.isEmpty()) {
                val (a1, r1) = parseAnyDiffObject(item.optJSONObject("fileDiff"), diffLines)
                if (added == 0) added = a1
                if (removed == 0) removed = r1
            }
            if (diffLines.isEmpty()) {
                val (a2, r2) = parseAnyDiffObject(item, diffLines)
                if (added == 0) added = a2
                if (removed == 0) removed = r2
            }
            val (statAdded, statRemoved) = extractDiffStatsPair(item)
            if (added == 0) added = statAdded
            if (removed == 0) removed = statRemoved
            val kindStr = item.optString("changeKind").ifBlank { item.optString("status") }.uppercase()
            val isCreate = kindStr.contains("ADD") || kindStr.contains("CREATE") || item.optBoolean("isNew", false)
            out += RemoteTrajectoryFileDiff(
                path = cleanPath,
                isCreate = isCreate,
                addedLines = added,
                removedLines = removed,
                diffLines = diffLines
            )
        }
        // Fallback: map-shaped diffsByUri / fileDiffs object
        if (out.isEmpty()) {
            val mapObj = json.optJSONObject("diffsByUri")
                ?: json.optJSONObject("fileDiffs")
                ?: json.optJSONObject("diffs")
            if (mapObj != null) {
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val cleanPath = decodeFileUriToPath(key)
                    if (cleanPath.isBlank()) continue
                    val v = mapObj.opt(key)
                    val diffLines = mutableListOf<RemoteDiffLine>()
                    val (added, removed) = when (v) {
                        is JSONObject -> parseAnyDiffObject(v, diffLines)
                        is String -> parseUnifiedDiffText(v, diffLines)
                        else -> 0 to 0
                    }
                    if (diffLines.isNotEmpty() || added > 0 || removed > 0) {
                        out += RemoteTrajectoryFileDiff(
                            path = cleanPath,
                            isCreate = false,
                            addedLines = added,
                            removedLines = removed,
                            diffLines = diffLines
                        )
                    }
                }
            }
        }
        // Fallback: top-level git unified diff string (e.g. GetTurnDiff)
        if (out.isEmpty()) {
            val rawGit = listOf("diff", "gitDiff", "unifiedDiff", "patch", "turnDiff")
                .firstNotNullOfOrNull { k -> (json.opt(k) as? String)?.takeIf { it.isNotBlank() } }
                .orEmpty()
            if (rawGit.isNotBlank()) {
                out += parseMultiFileGitDiff(rawGit)
            }
        }
        return out
    }

    suspend fun getTrajectoryFileDiffs(
        instanceUuid: String,
        cascadeId: String
    ): Result<List<RemoteTrajectoryFileDiff>> {
        val req = JSONObject().put("cascadeId", cascadeId)
        val primary = proxyJsonRpc(instanceUuid, "GetTrajectoryFileDiffs", req).mapCatching { json ->
            parseTrajectoryFileDiffsJson(json)
        }
        val primaryList = primary.getOrNull().orEmpty()
        // Only merge GetTurnDiff for files missing from GetTrajectoryFileDiffs or missing diffLines
        // so turn-level diffs never blindly overwrite trajectory diffs or vice versa.
        val turnDiff = proxyJsonRpc(instanceUuid, "GetTurnDiff", req).mapCatching { json ->
            parseTrajectoryFileDiffsJson(json)
        }.getOrNull().orEmpty()
        if (primaryList.isNotEmpty() || turnDiff.isNotEmpty()) {
            val byPath = LinkedHashMap<String, RemoteTrajectoryFileDiff>()
            primaryList.forEach { byPath[normalizePathForMatch(it.path)] = it }
            turnDiff.forEach { td ->
                val k = normalizePathForMatch(td.path)
                val prev = byPath[k]
                if (prev == null || (prev.diffLines.isEmpty() && td.diffLines.isNotEmpty())) {
                    byPath[k] = td
                }
            }
            return Result.success(byPath.values.toList())
        }
        return primary
    }

    private fun parseWaitingInteraction(
        cascadeId: String,
        trajectoryId: String,
        stepIndex: Int,
        stepObj: JSONObject
    ): RemotePendingInteraction? {
        val status = stepObj.optString("status", "")
        val reqInt = stepObj.optJSONObject("requestedInteraction")
        val isWaiting = status.contains("WAITING", ignoreCase = true)
        if (!isWaiting) return null

        val type = stepObj.optString("type", "")
        val approvalId = "remote:$cascadeId:$stepIndex"
        val now = System.currentTimeMillis()

        // 1. AskQuestion interaction
        val askSpec = reqInt?.optJSONObject("askQuestion")
        if (askSpec != null || type.contains("ASK_QUESTION", ignoreCase = true)) {
            val questions = askSpec?.optJSONArray("questions")
                ?: stepObj.optJSONObject("askQuestion")?.optJSONArray("questions")
            val firstQ = questions?.optJSONObject(0)
            val qText = firstQ?.optString("question").orEmpty().ifBlank { "Agent 请求确认" }
            val optsArr = firstQ?.optJSONArray("options")
            val options = mutableListOf<ApprovalOption>()
            if (optsArr != null) {
                for (k in 0 until optsArr.length()) {
                    val o = optsArr.optJSONObject(k) ?: continue
                    val oid = o.optString("id").ifBlank { "$k" }
                    val txt = o.optString("text").trim()
                    if (txt.isNotBlank()) {
                        options += ApprovalOption(optionId = oid, label = txt, kind = "option")
                    }
                }
            }
            return RemotePendingInteraction(
                cascadeId = cascadeId,
                trajectoryId = trajectoryId.ifBlank { cascadeId },
                stepIndex = stepIndex,
                interactionType = "askQuestion",
                questionText = qText,
                approval = ApprovalPayload(
                    approvalId = approvalId,
                    sessionId = cascadeId,
                    toolName = "Agent 提问",
                    riskCategory = "question",
                    riskLevel = "low",
                    summary = qText,
                    options = options,
                    isQuestion = true,
                    createdAtMs = now
                )
            )
        }

        // 2. RunCommand approval
        if (reqInt?.has("runCommand") == true || type.contains("RUN_COMMAND", ignoreCase = true)) {
            val runCmd = stepObj.optJSONObject("runCommand")
            val cmd = runCmd?.optString("commandLine").orEmpty()
                .ifBlank { runCmd?.optString("command").orEmpty() }
            val cwd = runCmd?.optString("cwd").orEmpty()
            val summary = buildString {
                if (cwd.isNotBlank()) append("目录: $cwd\n")
                append(if (cmd.isNotBlank()) "$ $cmd" else "远程主机请求执行终端命令")
            }
            return RemotePendingInteraction(
                cascadeId = cascadeId,
                trajectoryId = trajectoryId.ifBlank { cascadeId },
                stepIndex = stepIndex,
                interactionType = "runCommand",
                proposedCommandLine = cmd,
                approval = ApprovalPayload(
                    approvalId = approvalId,
                    sessionId = cascadeId,
                    toolName = "远程终端命令",
                    riskCategory = "command",
                    riskLevel = "high",
                    summary = summary,
                    options = listOf(
                        ApprovalOption(optionId = "allow", label = "允许一次", kind = "allow_once"),
                        ApprovalOption(optionId = "allow_session", label = "本会话允许", kind = "allow_always"),
                        ApprovalOption(optionId = "reject", label = "拒绝", kind = "reject_once")
                    ),
                    createdAtMs = now
                )
            )
        }

        // 3. Generic PermissionInteractionSpec (e.g. tool/command/sandbox permission)
        val permSpec = reqInt?.optJSONObject("permission")
        if (permSpec != null) {
            val resObj = permSpec.optJSONObject("resource")
            val action = resObj?.optString("action").orEmpty()
            val target = resObj?.optString("target").orEmpty()
            val actionDesc = permSpec.optString("actionDescription").orEmpty()
            val reason = permSpec.optString("reason").orEmpty()
            val summary = buildString {
                if (actionDesc.isNotBlank()) append(actionDesc)
                else if (action.isNotBlank() || target.isNotBlank()) append("$action $target".trim())
                else append("远程主机请求权限确认")
                if (reason.isNotBlank()) append("\n$reason")
            }
            return RemotePendingInteraction(
                cascadeId = cascadeId,
                trajectoryId = trajectoryId.ifBlank { cascadeId },
                stepIndex = stepIndex,
                interactionType = "permission",
                approval = ApprovalPayload(
                    approvalId = approvalId,
                    sessionId = cascadeId,
                    toolName = "远程权限审批",
                    riskCategory = "permission",
                    riskLevel = "high",
                    summary = summary,
                    options = listOf(
                        ApprovalOption(optionId = "allow_once", label = "仅本次允许", kind = "allow_once"),
                        ApprovalOption(optionId = "allow_session", label = "本会话允许", kind = "allow_always"),
                        ApprovalOption(optionId = "reject", label = "拒绝", kind = "reject_once")
                    ),
                    createdAtMs = now
                )
            )
        }

        // 4. FilePermissionInteractionSpec
        val filePermSpec = reqInt?.optJSONObject("filePermission")
        if (filePermSpec != null) {
            val uri = filePermSpec.optString("absolutePathUri").orEmpty()
            val clean = decodeFileUriToPath(uri)
            val blockReason = filePermSpec.optString("blockReason").orEmpty()
            val summary = buildString {
                append("请求访问文件: ${clean.ifBlank { uri }}")
                if (blockReason.isNotBlank()) append("\n原因: $blockReason")
            }
            return RemotePendingInteraction(
                cascadeId = cascadeId,
                trajectoryId = trajectoryId.ifBlank { cascadeId },
                stepIndex = stepIndex,
                interactionType = "filePermission",
                absolutePathUri = uri,
                approval = ApprovalPayload(
                    approvalId = approvalId,
                    sessionId = cascadeId,
                    toolName = "远程文件权限",
                    riskCategory = "file",
                    riskLevel = "medium",
                    summary = summary,
                    options = listOf(
                        ApprovalOption(optionId = "allow_once", label = "仅本次允许", kind = "allow_once"),
                        ApprovalOption(optionId = "allow_session", label = "本会话允许", kind = "allow_always"),
                        ApprovalOption(optionId = "reject", label = "拒绝", kind = "reject_once")
                    ),
                    createdAtMs = now
                )
            )
        }

        // 5. MCP / SendCommandInput / Browser / Generic ApprovalInteraction
        val confirmKey = when {
            reqInt?.has("mcp") == true || type.contains("MCP", ignoreCase = true) -> "mcp"
            reqInt?.has("sendCommandInput") == true -> "sendCommandInput"
            reqInt?.has("openBrowserUrl") == true -> "openBrowserUrl"
            reqInt?.has("executeBrowserJavascript") == true -> "executeBrowserJavascript"
            reqInt?.has("captureBrowserScreenshot") == true -> "captureBrowserScreenshot"
            reqInt?.has("clickBrowserPixel") == true -> "clickBrowserPixel"
            reqInt?.has("browserAction") == true -> "browserAction"
            reqInt?.has("readUrlContent") == true -> "readUrlContent"
            reqInt?.has("runExtensionCode") == true -> "runExtensionCode"
            reqInt?.has("approvalInteraction") == true -> "approvalInteraction"
            reqInt != null -> reqInt.keys().asSequence().firstOrNull() ?: "approvalInteraction"
            else -> "approvalInteraction"
        }
        val toolLabel = when (confirmKey) {
            "mcp" -> {
                val mcpObj = stepObj.optJSONObject("mcpTool")
                val srv = mcpObj?.optString("serverName").orEmpty()
                val fn = mcpObj?.optJSONObject("toolCall")?.optString("name").orEmpty()
                listOf("MCP", srv, fn).filter { it.isNotBlank() }.joinToString(" · ")
            }
            "sendCommandInput" -> "终端输入确认"
            "openBrowserUrl", "executeBrowserJavascript", "captureBrowserScreenshot", "browserAction" -> "浏览器操作确认"
            else -> "远程操作审批"
        }
        val renderTitle = stepObj.optJSONObject("generic")
            ?.optJSONObject("result")
            ?.optJSONObject("stepRenderInfo")
            ?.optString("title")
            .orEmpty()
            .ifBlank { stepObj.optJSONObject("metadata")?.optJSONObject("toolCall")?.optString("name").orEmpty() }
            .ifBlank { type.removePrefix("CORTEX_STEP_TYPE_").lowercase().replace('_', ' ') }

        return RemotePendingInteraction(
            cascadeId = cascadeId,
            trajectoryId = trajectoryId.ifBlank { cascadeId },
            stepIndex = stepIndex,
            interactionType = confirmKey,
            approval = ApprovalPayload(
                approvalId = approvalId,
                sessionId = cascadeId,
                toolName = toolLabel,
                riskCategory = "interactive",
                riskLevel = "medium",
                summary = "远程主机等待确认：$renderTitle",
                options = listOf(
                    ApprovalOption(optionId = "allow", label = "允许", kind = "allow_once"),
                    ApprovalOption(optionId = "reject", label = "拒绝", kind = "reject_once")
                ),
                createdAtMs = now
            )
        )
    }

    suspend fun handleUserInteraction(
        instanceUuid: String,
        interaction: RemotePendingInteraction,
        approve: Boolean,
        selectedOptionId: String? = null,
        reason: String? = null
    ): Result<Unit> {
        val scope = if (selectedOptionId == "allow_session") {
            "PERMISSION_SCOPE_CONVERSATION"
        } else {
            "PERMISSION_SCOPE_ONCE"
        }
        val body = JSONObject()
            .put("trajectoryId", interaction.trajectoryId.ifBlank { interaction.cascadeId })
            .put("stepIndex", interaction.stepIndex)
        val trimmedReason = reason?.trim()?.takeIf { it.isNotEmpty() }

        when (interaction.interactionType) {
            "runCommand" -> {
                val rc = JSONObject().put("confirm", approve)
                if (!interaction.proposedCommandLine.isNullOrBlank()) {
                    rc.put("proposedCommandLine", interaction.proposedCommandLine)
                    rc.put("submittedCommandLine", interaction.proposedCommandLine)
                }
                if (!approve && trimmedReason != null) {
                    rc.put("denialReason", trimmedReason)
                }
                body.put("runCommand", rc)
            }
            "permission" -> {
                val perm = JSONObject()
                    .put("allow", approve)
                    .put("scope", scope)
                if (!approve && trimmedReason != null) {
                    perm.put("denialReason", trimmedReason)
                }
                body.put("permission", perm)
            }
            "filePermission" -> {
                val fp = JSONObject()
                    .put("allow", approve)
                    .put("scope", scope)
                if (!interaction.absolutePathUri.isNullOrBlank()) {
                    fp.put("absolutePathUri", interaction.absolutePathUri)
                }
                if (!approve && trimmedReason != null) {
                    fp.put("denialReason", trimmedReason)
                }
                body.put("filePermission", fp)
            }
            "askQuestion" -> {
                val respArr = JSONArray()
                if (approve && (!selectedOptionId.isNullOrBlank() || trimmedReason != null)) {
                    val ans = JSONObject().put("question", interaction.questionText.orEmpty())
                    if (!selectedOptionId.isNullOrBlank()) {
                        ans.put("selectedOptionIds", JSONArray().put(selectedOptionId))
                    }
                    if (trimmedReason != null) {
                        ans.put("freeTextResponse", trimmedReason)
                        ans.put("customResponse", trimmedReason)
                    }
                    respArr.put(ans)
                }
                body.put(
                    "askQuestion",
                    JSONObject()
                        .put("responses", respArr)
                        .put("cancelled", !approve)
                )
            }
            else -> {
                val generic = JSONObject().put("confirm", approve)
                if (!approve && trimmedReason != null) {
                    generic.put("denialReason", trimmedReason)
                }
                body.put(interaction.interactionType, generic)
            }
        }

        val req = JSONObject()
            .put("cascadeId", interaction.cascadeId)
            .put("interaction", body)
        return proxyJsonRpc(instanceUuid, "HandleCascadeUserInteraction", req).map { }
    }

    private fun JSONObject.optLongOrNull(key: String): Long? {
        if (!has(key) || isNull(key)) return null
        val raw = opt(key) ?: return null
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull()
            else -> null
        }
    }

    private fun addOptLong(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> a + b
    }

    private fun parseDurationMs(raw: Any?): Long? {
        if (raw == null || raw === JSONObject.NULL) return null
        return when (raw) {
            is String -> {
                val s = raw.trim().removeSuffix("s")
                val sec = s.toDoubleOrNull() ?: return null
                (sec * 1000.0).toLong().takeIf { it >= 0L }
            }
            is JSONObject -> {
                val sec = raw.optLongOrNull("seconds") ?: 0L
                val nanos = raw.optLongOrNull("nanos") ?: 0L
                val ms = sec * 1000L + nanos / 1_000_000L
                ms.takeIf { it > 0L }
            }
            is Number -> raw.toLong().takeIf { it >= 0L }
            else -> null
        }
    }

    private fun parseTimestampMs(raw: Any?): Long? {
        if (raw == null || raw === JSONObject.NULL) return null
        return when (raw) {
            is String -> TokenHeatmapAggregator.parseTimestampStringMs(raw)
            is Number -> {
                val n = raw.toLong()
                val ms = when {
                    n <= 0L -> return null
                    n < 100_000_000_000L -> n * 1000L
                    n > 100_000_000_000_000L -> n / 1_000L
                    else -> n
                }
                ms.takeIf { it >= 946_684_800_000L }
            }
            is JSONObject -> {
                val sec = raw.optLongOrNull("seconds") ?: return null
                val nanos = raw.optLongOrNull("nanos") ?: 0L
                val ms = if (sec <= 0L) null else sec * 1000L + nanos / 1_000_000L
                ms?.takeIf { it >= 946_684_800_000L }
            }
            else -> null
        }
    }

    private fun normalizeTokenTypeKey(rawType: String?, rawNum: Long?): String {
        val t = rawType?.trim()?.uppercase().orEmpty()
        if (t.isNotEmpty()) {
            return when {
                t.contains("SYSTEM_PROMPT") || t == "1" -> "SYSTEM_PROMPT"
                t.contains("MCP_TOOLS") || t == "4" -> "MCP_TOOLS"
                t.contains("TOOLS") || t == "2" -> "TOOLS"
                t.contains("RULES") || t == "3" -> "RULES"
                t.contains("SKILLS") || t == "5" -> "SKILLS"
                t.contains("SUBAGENTS") || t == "6" -> "SUBAGENTS"
                t.contains("CHAT_MESSAGES") || t == "7" -> "CHAT_MESSAGES"
                t.contains("WORKFLOWS") || t == "8" -> "WORKFLOWS"
                t.contains("PLUGINS") || t == "9" -> "PLUGINS"
                t.contains("FLOWS") || t == "10" -> "FLOWS"
                else -> "OTHER"
            }
        }
        return when (rawNum) {
            1L -> "SYSTEM_PROMPT"
            2L -> "TOOLS"
            3L -> "RULES"
            4L -> "MCP_TOOLS"
            5L -> "SKILLS"
            6L -> "SUBAGENTS"
            7L -> "CHAT_MESSAGES"
            8L -> "WORKFLOWS"
            9L -> "PLUGINS"
            10L -> "FLOWS"
            else -> "OTHER"
        }
    }

    private fun tokenTypeLabelZh(typeKey: String, rawName: String): String = when (typeKey) {
        "CHAT_MESSAGES" -> "对话消息"
        "SYSTEM_PROMPT" -> "系统提示词"
        "TOOLS" -> "内置工具"
        "MCP_TOOLS" -> "MCP 工具"
        "RULES" -> "规则"
        "SKILLS" -> "技能"
        "PLUGINS" -> "插件"
        "SUBAGENTS" -> "子代理"
        "WORKFLOWS" -> "工作流"
        "FLOWS" -> "流程"
        else -> rawName.ifBlank { "其他" }
    }

    private fun collectTokenChildren(arr: JsonArray?, prefix: String = "", out: MutableList<ContextTokenChild>) {
        if (arr == null) return
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val name = obj.str("name")
            val fullName = if (prefix.isNotBlank() && name.isNotBlank()) "$prefix / $name" else name.ifBlank { prefix }
            val num = (obj["numTokens"] as? JsonPrimitive)?.longOrNull
                ?: (obj["num_tokens"] as? JsonPrimitive)?.longOrNull
                ?: 0L
            val sub = obj.arr("children")
            if (sub != null && sub.isNotEmpty()) {
                val subBefore = out.size
                collectTokenChildren(sub, fullName, out)
                if (out.size == subBefore && num > 0L && fullName.isNotBlank()) {
                    out += ContextTokenChild(name = fullName, numTokens = num)
                }
            } else if (num > 0L && fullName.isNotBlank()) {
                out += ContextTokenChild(name = fullName, numTokens = num)
            }
        }
    }

    internal fun parseTokenBreakdownJsonString(rawJson: String): Pair<List<ContextTokenGroup>, Long?> {
        val root = runCatching { AgydJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return emptyList<ContextTokenGroup>() to null

        val groupArrays = mutableListOf<JsonArray>()
        var reportedTotal: Long? = null

        fun addBreakdownObj(obj: JsonObject?) {
            if (obj == null) return
            obj.arr("groups")?.takeIf { it.isNotEmpty() }?.let { groupArrays += it }
            val tot = (obj["totalTokens"] as? JsonPrimitive)?.longOrNull
                ?: (obj["total_tokens"] as? JsonPrimitive)?.longOrNull
            if (tot != null && tot > 0L) {
                reportedTotal = maxOf(reportedTotal ?: 0L, tot)
            }
        }

        // Support ContextWindowMetadata, TokenBreakdown, ContextWindowUsage, and GetTokenBaseResponse shapes
        addBreakdownObj(root.obj("tokenBreakdown") ?: root.obj("token_breakdown"))
        addBreakdownObj(root.obj("tokenBase") ?: root.obj("token_base"))
        addBreakdownObj(root.obj("customizationTokenBase") ?: root.obj("customization_token_base"))
        root.arr("tokenGroups")?.takeIf { it.isNotEmpty() }?.let { groupArrays += it }
        root.arr("token_groups")?.takeIf { it.isNotEmpty() }?.let { groupArrays += it }
        if (groupArrays.isEmpty()) {
            addBreakdownObj(root)
        }
        if (groupArrays.isEmpty()) return emptyList<ContextTokenGroup>() to reportedTotal

        data class GroupAcc(
            val type: String,
            val name: String,
            var numTokens: Long = 0L,
            var source: String? = null,
            val children: MutableList<ContextTokenChild> = mutableListOf()
        )

        val merged = linkedMapOf<String, GroupAcc>()
        for (arr in groupArrays) {
            for (el in arr) {
                val g = el as? JsonObject ?: continue
                val rawName = g.str("name")
                val typePrim = g["type"] as? JsonPrimitive
                val typeKey = normalizeTokenTypeKey(typePrim?.contentOrNull, typePrim?.longOrNull)
                val num = (g["numTokens"] as? JsonPrimitive)?.longOrNull
                    ?: (g["num_tokens"] as? JsonPrimitive)?.longOrNull
                    ?: 0L
                val childList = mutableListOf<ContextTokenChild>()
                collectTokenChildren(g.arr("children"), "", childList)
                val effectiveTokens = if (num > 0L) num else childList.sumOf { it.numTokens }
                if (effectiveTokens <= 0L) continue

                val key = if (typeKey == "OTHER") "OTHER:${rawName.lowercase()}" else typeKey
                val label = tokenTypeLabelZh(typeKey, rawName)
                val src = g.str("source").takeIf { it.isNotBlank() }
                val existing = merged[key]
                if (existing == null) {
                    val acc = GroupAcc(type = typeKey, name = label, numTokens = effectiveTokens, source = src)
                    acc.children.addAll(childList)
                    merged[key] = acc
                } else {
                    // When merging tokenBase + customizationTokenBase, avoid double-counting identical categories
                    if (effectiveTokens > existing.numTokens) {
                        existing.numTokens = effectiveTokens
                    }
                    if (existing.children.isEmpty() && childList.isNotEmpty()) {
                        existing.children.addAll(childList)
                    }
                }
            }
        }

        val result = merged.values
            .map { acc ->
                ContextTokenGroup(
                    type = acc.type,
                    name = acc.name,
                    numTokens = acc.numTokens,
                    source = acc.source,
                    children = acc.children
                        .groupBy { it.name }
                        .map { (n, list) -> ContextTokenChild(name = n, numTokens = list.maxOf { it.numTokens }) }
                        .sortedByDescending { it.numTokens }
                )
            }
            .sortedByDescending { it.numTokens }

        val sumTokens = result.sumOf { it.numTokens }.takeIf { it > 0L }
        return result to (reportedTotal ?: sumTokens)
    }

    suspend fun getTokenBaseBreakdown(
        instanceUuid: String,
        workspaceUri: String? = null,
        requestedModel: String? = null
    ): Result<Pair<List<ContextTokenGroup>, Long?>> {
        val req = JSONObject()
        if (!requestedModel.isNullOrBlank()) {
            req.put(
                "cascadeConfig",
                JSONObject().put(
                    "plannerConfig",
                    JSONObject().put(
                        "requestedModel",
                        JSONObject().put("model", requestedModel)
                    )
                )
            )
        }
        if (!workspaceUri.isNullOrBlank()) {
            req.put("workspaceUris", JSONArray().put(workspaceUri))
        }
        return proxyJsonRpc(instanceUuid, "GetTokenBase", req).mapCatching { json ->
            parseTokenBreakdownJsonString(json.toString())
        }
    }

    suspend fun getSessionUsage(
        instanceUuid: String,
        cascadeId: String,
        workspaceUri: String? = null,
        readTimeoutMs: Int = 90_000,
        includeTokenBaseFallback: Boolean = true,
        fallbackModifiedTime: String? = null
    ): Result<RemoteSessionUsageSnapshot> {
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("generatorMetadataOffset", 0)
            .put("includeMessages", false)
        val connectTimeoutMs = minOf(20_000, readTimeoutMs)
        return proxyJsonRpc(
            instanceUuid = instanceUuid,
            methodName = "GetCascadeTrajectoryGeneratorMetadata",
            requestJson = req,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        ).mapCatching { json ->
            val list = json.optJSONArray("generatorMetadata") ?: JSONArray()
            if (list.length() == 0) {
                return@mapCatching RemoteSessionUsageSnapshot(
                    contextWindow = null,
                    turnUsage = null,
                    sessionUsage = null
                )
            }

            var sessUncached: Long? = null
            var sessCacheRead: Long? = null
            var sessCacheWrite: Long? = null
            var sessOutput: Long? = null
            var sessThinking: Long? = null
            var modelStepCount = 0L

            data class ModelAcc(
                var uncached: Long? = null,
                var cacheRead: Long? = null,
                var cacheWrite: Long? = null,
                var output: Long? = null,
                var thinking: Long? = null
            )
            data class TurnAcc(
                var model: String? = null,
                var uncached: Long? = null,
                var cacheRead: Long? = null,
                var cacheWrite: Long? = null,
                var output: Long? = null,
                var thinking: Long? = null,
                var steps: Long = 0L,
                var minStartMs: Long? = null,
                var maxEndMs: Long? = null,
                var summedStepMs: Long = 0L
            )
            data class DayAcc(
                val dateIso: String,
                val epochDay: Long,
                var uncached: Long? = null,
                var cacheRead: Long? = null,
                var cacheWrite: Long? = null,
                var output: Long? = null,
                var thinking: Long? = null,
                var steps: Int = 0,
                val execIds: LinkedHashSet<String> = linkedSetOf(),
                val byModel: LinkedHashMap<String, ModelAcc> = linkedMapOf()
            )

            val byModelMap = linkedMapOf<String, ModelAcc>()
            val turnOrder = mutableListOf<String>()
            val turnMap = linkedMapOf<String, TurnAcc>()
            val dailyMap = linkedMapOf<String, DayAcc>()
            val zoneId = java.time.ZoneId.systemDefault()
            val fallbackTsMs = TokenHeatmapAggregator.parseTimestampStringMs(fallbackModifiedTime)
            var lastKnownStepMs: Long? = null

            var lastModelValue: String? = null
            var lastModelDisplay: String? = null
            var lastCwUsed: Long? = null
            var lastCwMax: Long? = null
            var lastCwCached: Long? = null
            var lastTokenGroups: List<ContextTokenGroup> = emptyList()
            var lastBreakdownTotal: Long? = null

            for (i in 0 until list.length()) {
                val entry = list.optJSONObject(i) ?: continue
                val chatModel = entry.optJSONObject("chatModel") ?: continue
                val usage = chatModel.optJSONObject("usage")
                val modelRaw = chatModel.optString("model").ifBlank {
                    usage?.optString("model").orEmpty()
                }.ifBlank { chatModel.optString("responseModel") }
                val modelDisplay = chatModel.optString("modelDisplayName").ifBlank {
                    chatModel.optString("responseModel").ifBlank { modelRaw }
                }
                if (modelRaw.isNotBlank()) lastModelValue = modelRaw
                if (modelDisplay.isNotBlank()) lastModelDisplay = modelDisplay

                val uncached = usage?.optLongOrNull("inputTokens")
                val cacheRead = usage?.optLongOrNull("cacheReadTokens")
                val cacheWrite = usage?.optLongOrNull("cacheWriteTokens")
                val respOut = usage?.optLongOrNull("responseOutputTokens")
                val totalOut = usage?.optLongOrNull("outputTokens")
                val thinking = usage?.optLongOrNull("thinkingOutputTokens")
                val output = respOut ?: totalOut

                val ttftMs = parseDurationMs(chatModel.opt("timeToFirstToken")) ?: 0L
                val streamMs = parseDurationMs(chatModel.opt("streamingDuration")) ?: 0L
                val stepDurMs = (ttftMs + streamMs).takeIf { it > 0L }
                val startMeta = chatModel.optJSONObject("chatStartMetadata")
                val createdMs = parseTimestampMs(startMeta?.opt("createdAt"))
                    ?: parseTimestampMs(startMeta?.opt("startTime"))
                    ?: parseTimestampMs(chatModel.opt("createdAt"))
                    ?: parseTimestampMs(entry.opt("createdAt"))
                    ?: parseTimestampMs(entry.opt("timestamp"))
                if (createdMs != null && createdMs >= 946_684_800_000L) {
                    lastKnownStepMs = createdMs
                }

                val hasTokenMetrics = uncached != null || cacheRead != null || cacheWrite != null ||
                    output != null || thinking != null
                val hasMetrics = hasTokenMetrics || stepDurMs != null

                if (hasMetrics) {
                    modelStepCount += 1L
                    sessUncached = addOptLong(sessUncached, uncached)
                    sessCacheRead = addOptLong(sessCacheRead, cacheRead)
                    sessCacheWrite = addOptLong(sessCacheWrite, cacheWrite)
                    sessOutput = addOptLong(sessOutput, output)
                    sessThinking = addOptLong(sessThinking, thinking)

                    val modelKey = modelDisplay.ifBlank { modelRaw }.ifBlank { "unknown" }
                    val mAcc = byModelMap.getOrPut(modelKey) { ModelAcc() }
                    mAcc.uncached = addOptLong(mAcc.uncached, uncached)
                    mAcc.cacheRead = addOptLong(mAcc.cacheRead, cacheRead)
                    mAcc.cacheWrite = addOptLong(mAcc.cacheWrite, cacheWrite)
                    mAcc.output = addOptLong(mAcc.output, output)
                    mAcc.thinking = addOptLong(mAcc.thinking, thinking)

                    val execId = entry.optString("executionId").ifBlank { "step-$i" }
                    if (execId !in turnMap) turnOrder += execId
                    val tAcc = turnMap.getOrPut(execId) { TurnAcc() }
                    if (modelKey != "unknown") tAcc.model = modelKey
                    tAcc.uncached = addOptLong(tAcc.uncached, uncached)
                    tAcc.cacheRead = addOptLong(tAcc.cacheRead, cacheRead)
                    tAcc.cacheWrite = addOptLong(tAcc.cacheWrite, cacheWrite)
                    tAcc.output = addOptLong(tAcc.output, output)
                    tAcc.thinking = addOptLong(tAcc.thinking, thinking)
                    tAcc.steps += 1L
                    if (stepDurMs != null) {
                        tAcc.summedStepMs += stepDurMs
                    }
                    if (createdMs != null) {
                        tAcc.minStartMs = tAcc.minStartMs?.let { minOf(it, createdMs) } ?: createdMs
                        val endCandidate = createdMs + (stepDurMs ?: 0L)
                        tAcc.maxEndMs = tAcc.maxEndMs?.let { maxOf(it, endCandidate) } ?: endCandidate
                    }

                    val effectiveDayMs = createdMs?.takeIf { it >= 946_684_800_000L }
                        ?: lastKnownStepMs
                        ?: fallbackTsMs
                    if (hasTokenMetrics && effectiveDayMs != null && effectiveDayMs >= 946_684_800_000L) {
                        val localDate = java.time.Instant.ofEpochMilli(effectiveDayMs).atZone(zoneId).toLocalDate()
                        val iso = localDate.format(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)
                        val dAcc = dailyMap.getOrPut(iso) { DayAcc(iso, localDate.toEpochDay()) }
                        dAcc.uncached = addOptLong(dAcc.uncached, uncached)
                        dAcc.cacheRead = addOptLong(dAcc.cacheRead, cacheRead)
                        dAcc.cacheWrite = addOptLong(dAcc.cacheWrite, cacheWrite)
                        dAcc.output = addOptLong(dAcc.output, output)
                        dAcc.thinking = addOptLong(dAcc.thinking, thinking)
                        dAcc.steps += 1
                        dAcc.execIds.add(execId)
                        if (modelKey != "unknown") {
                            val dm = dAcc.byModel.getOrPut(modelKey) { ModelAcc() }
                            dm.uncached = addOptLong(dm.uncached, uncached)
                            dm.cacheRead = addOptLong(dm.cacheRead, cacheRead)
                            dm.cacheWrite = addOptLong(dm.cacheWrite, cacheWrite)
                            dm.output = addOptLong(dm.output, output)
                            dm.thinking = addOptLong(dm.thinking, thinking)
                        }
                    }
                }

                val cwMeta = startMeta?.optJSONObject("contextWindowMetadata")
                val estUsed = cwMeta?.optLongOrNull("estimatedTokensUsed")?.takeIf { it > 0L }
                val maxCtx = cwMeta?.optLongOrNull("maxContextTokens")?.takeIf { it > 0L }
                val fallbackPrompt = if (uncached != null || cacheRead != null) {
                    (uncached ?: 0L) + (cacheRead ?: 0L)
                } else null
                val stepUsed = estUsed ?: fallbackPrompt?.takeIf { it > 0L }
                if (stepUsed != null) lastCwUsed = stepUsed
                if (maxCtx != null) lastCwMax = maxCtx
                if (cacheRead != null) lastCwCached = cacheRead

                if (cwMeta != null && (cwMeta.has("tokenBreakdown") || cwMeta.has("tokenGroups"))) {
                    val (groups, tot) = parseTokenBreakdownJsonString(cwMeta.toString())
                    if (groups.isNotEmpty()) {
                        lastTokenGroups = groups
                        lastBreakdownTotal = tot
                    }
                }
            }

            // Fallback: if contextWindowMetadata omitted tokenBreakdown (or only reported CHAT_MESSAGES),
            // fetch official instruction/customization breakdown via GetTokenBase.
            val missingInstructionCategories = lastTokenGroups.isEmpty() ||
                lastTokenGroups.none { it.type != "CHAT_MESSAGES" }
            if (includeTokenBaseFallback && missingInstructionCategories && lastCwUsed != null && lastCwUsed > 0L) {
                val basePair = getTokenBaseBreakdown(
                    instanceUuid = instanceUuid,
                    workspaceUri = workspaceUri,
                    requestedModel = lastModelValue
                ).getOrNull()
                val baseGroups = basePair?.first.orEmpty()
                if (baseGroups.isNotEmpty()) {
                    val existingChat = lastTokenGroups.firstOrNull { it.type == "CHAT_MESSAGES" }
                    val baseNonChat = baseGroups.filterNot { it.type == "CHAT_MESSAGES" }
                    val baseHasChat = baseGroups.any { it.type == "CHAT_MESSAGES" }
                    val instrSum = baseNonChat.sumOf { it.numTokens }
                    val combined = when {
                        existingChat != null -> (baseNonChat + existingChat).sortedByDescending { it.numTokens }
                        !baseHasChat && lastCwUsed > instrSum -> (baseGroups + ContextTokenGroup(
                            type = "CHAT_MESSAGES",
                            name = "对话消息",
                            numTokens = lastCwUsed - instrSum,
                            source = "USER"
                        )).sortedByDescending { it.numTokens }
                        else -> baseGroups
                    }
                    lastTokenGroups = combined
                    lastBreakdownTotal = maxOf(lastCwUsed, combined.sumOf { it.numTokens })
                }
            }

            var totalSessionDurationMs = 0L
            var hasAnyTurnDuration = false
            val turnsList = turnOrder.mapIndexed { idx, execId ->
                val t = turnMap[execId]!!
                val spanMs = if (t.minStartMs != null && t.maxEndMs != null && t.maxEndMs!! > t.minStartMs!!) {
                    t.maxEndMs!! - t.minStartMs!!
                } else null
                val durMs = spanMs ?: t.summedStepMs.takeIf { it > 0L }
                if (durMs != null && durMs > 0L) {
                    totalSessionDurationMs += durMs
                    hasAnyTurnDuration = true
                }
                TurnUsage(
                    turnIndex = (idx + 1).toLong(),
                    model = t.model,
                    uncachedInputTokens = t.uncached,
                    cacheReadTokens = t.cacheRead,
                    cacheWriteTokens = t.cacheWrite,
                    outputTokens = t.output,
                    thinkingTokens = t.thinking,
                    stepCount = t.steps.takeIf { it > 0L },
                    durationMs = durMs
                )
            }

            val latestTurnStartedAtMs = turnOrder.lastOrNull()?.let { turnMap[it]?.minStartMs }

            val cacheHitRatio = if (sessCacheRead != null) {
                val denom = (sessUncached ?: 0L) + sessCacheRead
                if (denom > 0L) (sessCacheRead.toDouble() / denom.toDouble()).coerceIn(0.0, 1.0) else null
            } else null

            val sessionUsage = if (modelStepCount > 0L) {
                SessionUsage(
                    uncachedInputTokens = sessUncached,
                    cacheReadTokens = sessCacheRead,
                    cacheWriteTokens = sessCacheWrite,
                    outputTokens = sessOutput,
                    thinkingTokens = sessThinking,
                    turnCount = turnsList.size.toLong().takeIf { it > 0L },
                    stepCount = modelStepCount,
                    cacheHitRatio = cacheHitRatio,
                    byModel = byModelMap.entries.map { (m, a) ->
                        ModelUsageSubtotal(
                            model = m,
                            uncachedInputTokens = a.uncached,
                            cacheReadTokens = a.cacheRead,
                            cacheWriteTokens = a.cacheWrite,
                            outputTokens = a.output,
                            thinkingTokens = a.thinking
                        )
                    },
                    turns = turnsList,
                    totalDurationMs = if (hasAnyTurnDuration) totalSessionDurationMs else null
                )
            } else null

            val contextWindow = if (lastCwUsed != null || lastCwMax != null || lastCwCached != null || lastTokenGroups.isNotEmpty()) {
                val fill = if (lastCwUsed != null && lastCwMax != null && lastCwMax > 0L) {
                    (lastCwUsed.toDouble() / lastCwMax.toDouble()).coerceIn(0.0, 1.0)
                } else null
                ContextWindowUsage(
                    usedTokens = lastCwUsed,
                    maxTokens = lastCwMax,
                    fillRatio = fill,
                    cachedTokens = lastCwCached,
                    totalTokens = lastCwUsed,
                    tokenGroups = lastTokenGroups,
                    breakdownTotalTokens = lastBreakdownTotal
                )
            } else null

            val frozenDailyBuckets = dailyMap.mapValues { (_, d) ->
                DailyTokenBucket(
                    dateIso = d.dateIso,
                    epochDay = d.epochDay,
                    uncachedInputTokens = d.uncached,
                    cacheReadTokens = d.cacheRead,
                    cacheWriteTokens = d.cacheWrite,
                    outputTokens = d.output,
                    thinkingTokens = d.thinking,
                    turnCount = d.execIds.size,
                    stepCount = d.steps,
                    sessionIds = setOf("remote:$instanceUuid:$cascadeId"),
                    byModel = d.byModel.mapValues { (m, a) ->
                        DailyModelBreakdown(
                            model = m,
                            uncachedInputTokens = a.uncached,
                            cacheReadTokens = a.cacheRead,
                            cacheWriteTokens = a.cacheWrite,
                            outputTokens = a.output,
                            thinkingTokens = a.thinking
                        )
                    }
                )
            }

            RemoteSessionUsageSnapshot(
                contextWindow = contextWindow,
                turnUsage = turnsList.lastOrNull(),
                sessionUsage = sessionUsage,
                latestModelValue = lastModelValue,
                latestModelDisplayName = lastModelDisplay,
                latestTurnStartedAtMs = latestTurnStartedAtMs,
                dailyBuckets = frozenDailyBuckets
            )
        }
    }

    private val EFFORT_SUFFIX_REGEX = Regex(
        """^(.*?)\s*\((Minimal|Low|Medium|High|Max|Extra High|XHigh|Thinking|No Thinking|Standard)\)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeEffort(rawSuffix: String?): Pair<String, String>? {
        val s = rawSuffix?.trim()?.lowercase().orEmpty()
        return when (s) {
            "" -> null
            "minimal" -> "minimal" to "Minimal"
            "low" -> "low" to "Low"
            "medium", "med" -> "medium" to "Medium"
            "high" -> "high" to "High"
            "max", "extra high", "xhigh" -> "xhigh" to "Max"
            "thinking" -> "thinking" to "Thinking"
            "no thinking", "standard" -> "standard" to "Standard"
            else -> null
        }
    }

    private fun effortSortRank(effortKey: String): Int = when (effortKey.lowercase()) {
        "standard" -> 0
        "minimal" -> 1
        "low" -> 2
        "medium" -> 3
        "high" -> 4
        "xhigh" -> 5
        "thinking" -> 6
        else -> 7
    }

    private fun inferModelGroup(providerRaw: String, baseName: String, rawModelId: String): String {
        val combined = "$providerRaw $baseName $rawModelId".lowercase()
        return when {
            combined.contains("orchestrator") -> "Orchestrator"
            combined.contains("google") ||
                combined.contains("gemini") ||
                combined.contains("helium") ||
                combined.contains("neon") ||
                combined.contains("carbon") ||
                combined.contains("hydrogen") -> "Gemini"
            combined.contains("anthropic") || combined.contains("claude") -> "Claude"
            combined.contains("openai") || combined.contains("gpt") || combined.contains("o1") || combined.contains("o3") -> "OpenAI"
            else -> "其他模型"
        }
    }

    internal data class RawQuotaPoolEntry(
        val poolFamily: String,
        val baseName: String,
        val bucket: AccountQuotaBucket
    )

    internal fun normalizeQuotaWindow(rawWindow: String?, rawId: String?, resetTimeIso: String?): String {
        val w = rawWindow.orEmpty().trim().lowercase()
        val id = rawId.orEmpty().trim().lowercase()
        return when {
            w.contains("week") || w.contains("7d") || w == "weekly" || id.contains("week") || id.contains("7d") -> "weekly"
            w.contains("5h") || w.contains("5_h") || w.contains("five") || w.contains("session") || w.contains("short") ||
                id.contains("5h") || id.contains("five") -> "5h"
            !resetTimeIso.isNullOrBlank() -> {
                val hoursAhead = runCatching {
                    val target = java.time.Instant.parse(resetTimeIso)
                    if (target.atZone(java.time.ZoneOffset.UTC).year < 2000) null
                    else java.time.Duration.between(java.time.Instant.now(), target).toMinutes() / 60.0
                }.getOrNull()
                when {
                    hoursAhead != null && hoursAhead > 7.5 -> "weekly"
                    hoursAhead != null && hoursAhead >= -0.5 -> "5h"
                    else -> w.ifBlank { "5h" }
                }
            }
            else -> w.ifBlank { "5h" }
        }
    }

    private fun inferQuotaPoolFamily(group: String, baseName: String, modelId: String): String {
        val combined = "$group $baseName $modelId".lowercase()
        return when {
            combined.contains("claude") ||
                combined.contains("anthropic") ||
                combined.contains("gpt") ||
                combined.contains("openai") ||
                combined.contains("3p") ||
                combined.contains("third") -> "Claude & GPT 模型"
            combined.contains("gemini") ||
                combined.contains("google") ||
                combined.contains("helium") ||
                combined.contains("neon") ||
                combined.contains("carbon") ||
                combined.contains("hydrogen") ||
                combined.contains("orchestrator") -> "Gemini 模型"
            else -> group.ifBlank { "其他模型" }
        }
    }

    /**
     * Consolidates per-model `clientModelConfigs[].quotaInfo` entries into shared quota pool cards
     * matching official Antigravity (`Gemini 模型` / `Claude & GPT 模型`), avoiding one progress bar
     * per individual model when models share the same quota pool.
     */
    internal fun consolidateModelQuotaPools(entries: List<RawQuotaPoolEntry>): List<AccountQuotaGroup> {
        if (entries.isEmpty()) return emptyList()
        val familyOrder = listOf("Gemini 模型", "Claude & GPT 模型")
        return entries
            .groupBy { it.poolFamily }
            .entries
            .sortedBy { (fam, _) ->
                val idx = familyOrder.indexOf(fam)
                if (idx >= 0) idx else 100
            }
            .map { (fam, famEntries) ->
                val allModels = famEntries.map { it.baseName }.filter { it.isNotBlank() }.distinct()
                // Collapse models sharing the same (window, remainingFraction, resetTime) into ONE pool bar
                val byPoolSignature = famEntries.groupBy { e ->
                    val normWin = normalizeQuotaWindow(e.bucket.window, e.bucket.id, e.bucket.resetTimeIso)
                    val pctBucket = kotlin.math.round(e.bucket.remainingFraction * 100.0).toInt()
                    val resetMinute = e.bucket.resetTimeIso?.take(16).orEmpty()
                    "$normWin|$pctBucket|$resetMinute|${e.bucket.disabled}"
                }
                val poolsPerWindow = byPoolSignature.keys.groupingBy { it.substringBefore('|') }.eachCount()
                val buckets = byPoolSignature.entries.map { (sig, samePool) ->
                    val normWin = sig.substringBefore('|')
                    val first = samePool.first().bucket
                    val poolModels = samePool.map { it.baseName }.distinct()
                    val isSolePoolForWindow = (poolsPerWindow[normWin] ?: 0) <= 1
                    val coversWholeFamily = isSolePoolForWindow || poolModels.size >= allModels.size
                    val bucketName = when {
                        coversWholeFamily && normWin == "5h" -> "5 小时额度"
                        coversWholeFamily && normWin == "weekly" -> "每周额度"
                        poolModels.size == 1 -> poolModels.first()
                        else -> poolModels.take(3).joinToString(" / ") + if (poolModels.size > 3) " 等" else ""
                    }
                    first.copy(
                        name = bucketName,
                        window = if (coversWholeFamily) normWin else ""
                    )
                }.sortedWith(
                    compareBy<AccountQuotaBucket>(
                        {
                            when (it.window.lowercase()) {
                                "5h" -> 0
                                "weekly" -> 1
                                else -> 2
                            }
                        },
                        { it.remainingFraction }
                    )
                )
                val desc = if (allModels.isNotEmpty()) {
                    "包含模型：${allModels.joinToString("、")}"
                } else null
                AccountQuotaGroup(
                    name = fam,
                    description = desc,
                    buckets = buckets
                )
            }
    }

    private fun parseValidResetIso(raw: Any?): String? {
        if (raw == null || raw === JSONObject.NULL) return null
        return when (raw) {
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.length < 4) return null
                val year = trimmed.substring(0, 4).toIntOrNull() ?: return null
                trimmed.takeIf { year >= 2000 }
            }
            is JSONObject -> {
                val sec = raw.optLongOrNull("seconds") ?: return null
                if (sec < 946_684_800L) return null // < 2000-01-01T00:00:00Z
                val nanos = raw.optLongOrNull("nanos") ?: 0L
                runCatching { java.time.Instant.ofEpochSecond(sec, nanos).toString() }.getOrNull()
            }
            else -> null
        }
    }

    private fun parseQuotaBucketsArray(arr: JSONArray?): List<AccountQuotaBucket> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = mutableListOf<AccountQuotaBucket>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: continue
            val bId = b.optString("bucketId").ifBlank { b.optString("id") }
            val rawWin = b.optString("window")
                .ifBlank { b.optString("windowType") }
                .ifBlank { b.optString("duration") }
            val resetIso = parseValidResetIso(
                if (b.has("resetTime") && !b.isNull("resetTime")) b.opt("resetTime") else b.opt("reset_time")
            )
            val normWin = normalizeQuotaWindow(rawWin, bId, resetIso)
            val rem = when {
                b.has("remainingFraction") -> b.optDouble("remainingFraction", 0.0)
                b.has("remaining_fraction") -> b.optDouble("remaining_fraction", 0.0)
                b.has("remainingPercentage") -> b.optDouble("remainingPercentage", 0.0) / 100.0
                else -> 0.0
            }.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.0
            val bName = b.optString("displayName").ifBlank { b.optString("name") }
                .ifBlank {
                    when (normWin) {
                        "5h" -> "5 小时额度"
                        "weekly" -> "每周额度"
                        else -> bId.ifBlank { "模型额度" }
                    }
                }
            val disabled = b.optBoolean("disabled", false) || b.optBoolean("suspended", false)
            out += AccountQuotaBucket(
                id = bId.ifBlank { normWin },
                name = bName,
                window = normWin,
                remainingFraction = rem,
                resetTimeIso = resetIso,
                description = b.optString("description").takeIf { it.isNotBlank() },
                disabled = disabled
            )
        }
        return out
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun parseValidResetIsoFromElement(el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> parseValidResetIso(el.contentOrNull)
        is JsonObject -> {
            val sec = (el["seconds"] as? JsonPrimitive)?.longOrNull ?: return null
            if (sec < 946_684_800L) return null
            val nanos = (el["nanos"] as? JsonPrimitive)?.longOrNull ?: 0L
            runCatching { java.time.Instant.ofEpochSecond(sec, nanos).toString() }.getOrNull()
        }
        else -> null
    }

    private fun parseQuotaBucketsFromJsonArray(arr: JsonArray?): List<AccountQuotaBucket> {
        if (arr == null || arr.isEmpty()) return emptyList()
        val out = mutableListOf<AccountQuotaBucket>()
        for (item in arr) {
            val b = item as? JsonObject ?: continue
            val bId = b.str("bucketId").ifBlank { b.str("id") }
            val rawWin = b.str("window")
                .ifBlank { b.str("windowType") }
                .ifBlank { b.str("duration") }
            val resetIso = parseValidResetIsoFromElement(b["resetTime"] ?: b["reset_time"])
            val normWin = normalizeQuotaWindow(rawWin, bId, resetIso)
            val rem = when {
                b["remainingFraction"] is JsonPrimitive -> (b["remainingFraction"] as JsonPrimitive).doubleOrNull ?: 0.0
                b["remaining_fraction"] is JsonPrimitive -> (b["remaining_fraction"] as JsonPrimitive).doubleOrNull ?: 0.0
                b["remainingPercentage"] is JsonPrimitive -> ((b["remainingPercentage"] as JsonPrimitive).doubleOrNull ?: 0.0) / 100.0
                else -> 0.0
            }.takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.0
            val bName = b.str("displayName").ifBlank { b.str("name") }
                .ifBlank {
                    when (normWin) {
                        "5h" -> "5 小时额度"
                        "weekly" -> "每周额度"
                        else -> bId.ifBlank { "模型额度" }
                    }
                }
            val disabled = ((b["disabled"] as? JsonPrimitive)?.booleanOrNull == true) ||
                ((b["suspended"] as? JsonPrimitive)?.booleanOrNull == true)
            out += AccountQuotaBucket(
                id = bId.ifBlank { normWin },
                name = bName,
                window = normWin,
                remainingFraction = rem,
                resetTimeIso = resetIso,
                description = b.str("description").takeIf { it.isNotBlank() },
                disabled = disabled
            )
        }
        return out
    }

    private fun extractQuotaContainers(root: JsonObject): List<JsonObject> = listOfNotNull(
        root.obj("response"),
        root.obj("summary")?.obj("response"),
        root.obj("summary"),
        root.obj("quotaSummary"),
        root.obj("userQuotaSummary"),
        root.obj("userStatus")?.obj("quotaSummary"),
        root.obj("userStatus")?.obj("userQuotaSummary"),
        root.obj("userStatus"),
        root
    )

    internal fun parseOfficialQuotaSummaryJsonString(rawJson: String): AccountQuotaState? {
        val root = runCatching { AgydJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull()
            ?: return null
        val containers = extractQuotaContainers(root)
        var parsedGroups: List<AccountQuotaGroup> = emptyList()
        for (container in containers) {
            val arr = container.arr("groups")
                ?: container.arr("quotaGroups")
                ?: container.arr("modelQuotaGroups")
            if (arr != null && arr.isNotEmpty()) {
                val groups = mutableListOf<AccountQuotaGroup>()
                for (elem in arr) {
                    val g = elem as? JsonObject ?: continue
                    val gNameRaw = g.str("displayName").ifBlank { g.str("name") }
                    val buckets = parseQuotaBucketsFromJsonArray(g.arr("buckets") ?: g.arr("quotaBuckets"))
                    if (buckets.isEmpty()) continue
                    val gName = when {
                        gNameRaw.isBlank() -> "模型额度"
                        gNameRaw.contains("gemini", ignoreCase = true) -> "Gemini 模型"
                        gNameRaw.contains("claude", ignoreCase = true) ||
                            gNameRaw.contains("3p", ignoreCase = true) ||
                            gNameRaw.contains("gpt", ignoreCase = true) -> "Claude & GPT 模型"
                        else -> gNameRaw
                    }
                    val modelNames = (g.arr("models") ?: g.arr("modelLabels"))
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotBlank() } }
                        .orEmpty()
                    val desc = g.str("description").takeIf { it.isNotBlank() }
                        ?: if (modelNames.isNotEmpty()) "包含模型：${modelNames.joinToString("、")}" else null
                    groups += AccountQuotaGroup(
                        name = gName,
                        description = desc,
                        buckets = buckets
                    )
                }
                if (groups.isNotEmpty()) {
                    parsedGroups = groups
                    break
                }
            }
            val topBuckets = parseQuotaBucketsFromJsonArray(container.arr("buckets") ?: container.arr("quotaBuckets"))
            if (topBuckets.isNotEmpty()) {
                parsedGroups = topBuckets
                    .groupBy { b -> inferQuotaPoolFamily("", b.name, b.id) }
                    .entries
                    .map { (fam, list) ->
                        AccountQuotaGroup(
                            name = fam.ifBlank { "模型额度" },
                            description = container.str("description").takeIf { it.isNotBlank() },
                            buckets = list
                        )
                    }
                break
            }
        }
        val desc = containers.firstNotNullOfOrNull { it.str("description").takeIf { s -> s.isNotBlank() } }
        if (parsedGroups.isEmpty() && desc == null) return null
        return AccountQuotaState(
            description = desc ?: "远程账号额度",
            groups = parsedGroups,
            supported = true,
            authMode = "remote"
        )
    }

    internal fun parseOfficialQuotaSummaryGroups(root: JSONObject): List<AccountQuotaGroup> =
        parseOfficialQuotaSummaryJsonString(root.toString())?.groups.orEmpty()

    internal fun parseOfficialQuotaSummaryState(root: JSONObject): AccountQuotaState? =
        parseOfficialQuotaSummaryJsonString(root.toString())

    private fun extractQuotaEntriesFromConfigs(configs: JSONArray, groupOrder: List<String>, labelToSortGroup: Map<String, String>): List<RawQuotaPoolEntry> {
        val rawQuotaEntries = mutableListOf<RawQuotaPoolEntry>()
        for (i in 0 until configs.length()) {
            val item = configs.optJSONObject(i) ?: continue
            val disabled = item.optBoolean("disabled", false)
            val label = item.optString("label").trim()
            val moa = item.optJSONObject("modelOrAlias")
            val modelId = moa?.optString("model").orEmpty()
                .ifBlank { moa?.optString("alias").orEmpty() }
                .ifBlank { item.optString("modelId").orEmpty() }
            if (modelId.isBlank() || label.isBlank()) continue

            val m = EFFORT_SUFFIX_REGEX.matchEntire(label)
            val base = m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() } ?: label
            val providerRaw = item.optString("provider").orEmpty()
            val isOrch = base.contains("orchestrator", ignoreCase = true) ||
                modelId.contains("orchestrator", ignoreCase = true)
            val group = if (isOrch) {
                "Orchestrator"
            } else {
                (if (groupOrder.size >= 2) labelToSortGroup[label] else null)
                    ?: inferModelGroup(providerRaw, base, modelId)
            }
            val poolFamily = inferQuotaPoolFamily(group, base, modelId)

            val q = item.optJSONObject("quotaInfo")
            if (q != null) {
                // 1) Multi-window buckets inside quotaInfo if present (e.g. 5h + weekly)
                val nestedBuckets = parseQuotaBucketsArray(
                    q.optJSONArray("buckets")
                        ?: q.optJSONArray("quotaBuckets")
                        ?: q.optJSONArray("windows")
                )
                if (nestedBuckets.isNotEmpty()) {
                    nestedBuckets.forEach { nb ->
                        rawQuotaEntries += RawQuotaPoolEntry(
                            poolFamily = poolFamily,
                            baseName = base,
                            bucket = nb.copy(disabled = nb.disabled || disabled)
                        )
                    }
                } else if (q.has("remainingFraction") || q.has("resetTime")) {
                    val rem = if (q.has("remainingFraction")) q.optDouble("remainingFraction", 0.0) else 0.0
                    if (!rem.isNaN()) {
                        val validReset = parseValidResetIso(q.optString("resetTime"))
                        val normWin = normalizeQuotaWindow(
                            q.optString("window").ifBlank { item.optString("tagTitle") },
                            modelId,
                            validReset
                        )
                        rawQuotaEntries += RawQuotaPoolEntry(
                            poolFamily = poolFamily,
                            baseName = base,
                            bucket = AccountQuotaBucket(
                                id = modelId,
                                name = base,
                                window = normWin,
                                remainingFraction = rem.coerceIn(0.0, 1.0),
                                resetTimeIso = validReset,
                                description = item.optString("description").takeIf { it.isNotBlank() },
                                disabled = disabled
                            )
                        )
                    }
                    // Optional nested weeklyQuotaInfo / weeklyRemainingFraction
                    val wq = q.optJSONObject("weeklyQuotaInfo") ?: q.optJSONObject("weeklyQuota")
                    if (wq != null && (wq.has("remainingFraction") || wq.has("resetTime"))) {
                        val wRem = if (wq.has("remainingFraction")) wq.optDouble("remainingFraction", 0.0) else 0.0
                        if (!wRem.isNaN()) {
                            rawQuotaEntries += RawQuotaPoolEntry(
                                poolFamily = poolFamily,
                                baseName = base,
                                bucket = AccountQuotaBucket(
                                    id = "$modelId-weekly",
                                    name = "每周额度",
                                    window = "weekly",
                                    remainingFraction = wRem.coerceIn(0.0, 1.0),
                                    resetTimeIso = parseValidResetIso(wq.optString("resetTime")),
                                    disabled = disabled
                                )
                            )
                        }
                    } else if (q.has("weeklyRemainingFraction")) {
                        val wRem = q.optDouble("weeklyRemainingFraction", 0.0)
                        if (!wRem.isNaN()) {
                            rawQuotaEntries += RawQuotaPoolEntry(
                                poolFamily = poolFamily,
                                baseName = base,
                                bucket = AccountQuotaBucket(
                                    id = "$modelId-weekly",
                                    name = "每周额度",
                                    window = "weekly",
                                    remainingFraction = wRem.coerceIn(0.0, 1.0),
                                    resetTimeIso = parseValidResetIso(q.optString("weeklyResetTime")),
                                    disabled = disabled
                                )
                            )
                        }
                    }
                }
            }
        }
        return rawQuotaEntries
    }

    /**
     * Fetches official account quota pools from the remote host:
     * 1. Calls `RetrieveUserQuotaSummary` first (official `response.groups[]` with 5h + weekly windows);
     * 2. Tries `GetUserQuotaSummary` (`summary.response.groups[]`) if needed;
     * 3. Falls back to `GetUserStatus` (`userStatus.cascadeModelConfigData.clientModelConfigs`);
     * 4. Finally falls back to pool-consolidated `GetCascadeModelConfigData`.
     */
    suspend fun getRemoteAccountQuota(
        instanceUuid: String,
        fallbackCatalogQuota: AccountQuotaState? = null,
        forceRefresh: Boolean = false
    ): Result<AccountQuotaState?> {
        var lastError: Throwable? = null
        var bestPartialState: AccountQuotaState? = null

        // 1. Primary official RPC: RetrieveUserQuotaSummary -> { response: { groups: [...], buckets: [...] } }
        val retrieveReq = JSONObject()
            .put("request", JSONObject())
            .put("forceRefresh", forceRefresh)
        proxyJsonRpc(instanceUuid, "RetrieveUserQuotaSummary", retrieveReq)
            .onSuccess { resp ->
                val state = parseOfficialQuotaSummaryState(resp)
                if (state != null) {
                    if (state.groups.isNotEmpty()) {
                        return Result.success(state)
                    }
                    bestPartialState = state
                }
            }
            .onFailure { lastError = it }

        // 2. Secondary official RPC: GetUserQuotaSummary -> { summary: { response: { groups: [...] } } }
        proxyJsonRpc(instanceUuid, "GetUserQuotaSummary", JSONObject())
            .onSuccess { resp ->
                val state = parseOfficialQuotaSummaryState(resp)
                if (state != null && state.groups.isNotEmpty()) {
                    return Result.success(state)
                }
                if (bestPartialState == null && state != null) {
                    bestPartialState = state
                }
            }
            .onFailure { if (lastError == null) lastError = it }

        // 3. Tertiary RPC: GetUserStatus (also detects local GEMINI_API_KEY mode on remote host)
        proxyJsonRpc(instanceUuid, "GetUserStatus", JSONObject().put("forceRefresh", forceRefresh))
            .onSuccess { userStatusJson ->
                val userStatus = userStatusJson.optJSONObject("userStatus")
                if (userStatus?.optBoolean("isUsingLocalGeminiApiKey", false) == true) {
                    return Result.success(
                        AccountQuotaState(
                            description = "远程主机当前使用自定义 API Key，无订阅额度。",
                            groups = emptyList(),
                            supported = false,
                            authMode = "gemini_api_key"
                        )
                    )
                }
                val summaryState = parseOfficialQuotaSummaryState(userStatusJson)
                if (summaryState != null && summaryState.groups.isNotEmpty()) {
                    return Result.success(summaryState)
                }
                val embeddedConfigs = userStatus
                    ?.optJSONObject("cascadeModelConfigData")
                    ?.optJSONArray("clientModelConfigs")
                if (embeddedConfigs != null && embeddedConfigs.length() > 0) {
                    val embeddedEntries = extractQuotaEntriesFromConfigs(embeddedConfigs, emptyList(), emptyMap())
                    val consolidated = consolidateModelQuotaPools(embeddedEntries)
                    if (consolidated.isNotEmpty()) {
                        return Result.success(
                            AccountQuotaState(
                                description = "远程主机模型额度",
                                groups = consolidated,
                                supported = true,
                                authMode = "remote"
                            )
                        )
                    }
                }
            }
            .onFailure { if (lastError == null) lastError = it }

        // 4. Fallback: pool-consolidated GetCascadeModelConfigData
        if (fallbackCatalogQuota != null && fallbackCatalogQuota.groups.isNotEmpty()) {
            return Result.success(fallbackCatalogQuota)
        }
        val catalogRes = getModelCatalog(instanceUuid)
        val catalogQuota = catalogRes.getOrNull()?.quota
        if (catalogQuota != null && catalogQuota.groups.isNotEmpty()) {
            return Result.success(catalogQuota)
        }
        if (bestPartialState != null) {
            return Result.success(bestPartialState)
        }
        val err = lastError ?: catalogRes.exceptionOrNull()
        return if (err != null) {
            Result.failure(err)
        } else {
            Result.success(null)
        }
    }

    suspend fun getModelCatalog(instanceUuid: String): Result<RemoteModelCatalog> {
        return proxyJsonRpc(instanceUuid, "GetCascadeModelConfigData", JSONObject()).mapCatching { json ->
            val configs = json.optJSONArray("clientModelConfigs") ?: JSONArray()
            val defaultModelVal = json.optJSONObject("defaultOverrideModelConfig")
                ?.optJSONObject("modelOrAlias")
                ?.optString("model")
                .orEmpty()

            // Read official group ordering from clientModelSorts if provided.
            val labelToSortGroup = linkedMapOf<String, String>()
            val groupOrder = mutableListOf<String>()
            val sorts = json.optJSONArray("clientModelSorts")
            if (sorts != null && sorts.length() > 0) {
                val primarySort = sorts.optJSONObject(0)
                val groups = primarySort?.optJSONArray("groups")
                if (groups != null) {
                    for (gIdx in 0 until groups.length()) {
                        val grp = groups.optJSONObject(gIdx) ?: continue
                        val gName = grp.optString("groupName").trim()
                        if (gName.isNotBlank() && gName !in groupOrder) {
                            groupOrder += gName
                        }
                        val labels = grp.optJSONArray("modelLabels") ?: continue
                        for (lIdx in 0 until labels.length()) {
                            val lbl = labels.optString(lIdx).trim()
                            if (lbl.isNotBlank() && gName.isNotBlank() && lbl !in labelToSortGroup) {
                                labelToSortGroup[lbl] = gName
                            }
                        }
                    }
                }
            }

            data class RawEntry(
                val rawModelId: String,
                val fullLabel: String,
                val baseName: String,
                val effortKey: String?,
                val effortLabel: String?,
                val group: String
            )

            val rawEntries = mutableListOf<RawEntry>()
            for (i in 0 until configs.length()) {
                val item = configs.optJSONObject(i) ?: continue
                val disabled = item.optBoolean("disabled", false)
                val label = item.optString("label").trim()
                val moa = item.optJSONObject("modelOrAlias")
                val modelId = moa?.optString("model").orEmpty()
                    .ifBlank { moa?.optString("alias").orEmpty() }
                    .ifBlank { item.optString("modelId").orEmpty() }
                if (modelId.isBlank() || label.isBlank()) continue

                val m = EFFORT_SUFFIX_REGEX.matchEntire(label)
                val base = m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() } ?: label
                val effortPair = normalizeEffort(m?.groupValues?.getOrNull(2))
                val providerRaw = item.optString("provider").orEmpty()
                val isOrch = base.contains("orchestrator", ignoreCase = true) ||
                    modelId.contains("orchestrator", ignoreCase = true)
                val group = if (isOrch) {
                    "Orchestrator"
                } else {
                    (if (groupOrder.size >= 2) labelToSortGroup[label] else null)
                        ?: inferModelGroup(providerRaw, base, modelId)
                }

                if (!disabled) {
                    rawEntries += RawEntry(
                        rawModelId = modelId,
                        fullLabel = label,
                        baseName = base,
                        effortKey = effortPair?.first,
                        effortLabel = effortPair?.second,
                        group = group
                    )
                }
            }

            // Merge multiple reasoning-effort variants of the same base model into one family.
            val groupedByBase = linkedMapOf<String, MutableList<RawEntry>>()
            rawEntries.forEach { entry ->
                val key = entry.baseName.lowercase()
                groupedByBase.getOrPut(key) { mutableListOf() }.add(entry)
            }

            val fallbackGroupRank = listOf("Gemini", "Claude", "OpenAI", "Orchestrator", "其他模型")
            val families = groupedByBase.entries.map { (key, entries) ->
                val first = entries.first()
                val variants = if (entries.size >= 2) {
                    entries.map { e ->
                        RemoteModelVariant(
                            rawModelValue = e.rawModelId,
                            effortKey = e.effortKey ?: "standard",
                            effortLabel = e.effortLabel ?: "Standard"
                        )
                    }.distinctBy { it.effortKey }
                        .sortedBy { effortSortRank(it.effortKey) }
                } else {
                    listOf(
                        RemoteModelVariant(
                            rawModelValue = first.rawModelId,
                            effortKey = first.effortKey ?: "standard",
                            effortLabel = first.effortLabel ?: "Standard"
                        )
                    )
                }
                val displayName = if (entries.size == 1 && first.effortKey == "thinking") {
                    first.fullLabel
                } else {
                    first.baseName
                }
                RemoteModelFamily(
                    familyKey = "remote-family:$key",
                    baseName = displayName,
                    group = first.group,
                    variants = variants
                )
            }.sortedWith(
                compareBy<RemoteModelFamily> { fam ->
                    val idx = groupOrder.indexOf(fam.group)
                    if (idx >= 0) idx else 100 + (fallbackGroupRank.indexOf(fam.group).takeIf { it >= 0 } ?: 99)
                }
            )

            val rawQuotaEntries = extractQuotaEntriesFromConfigs(configs, groupOrder, labelToSortGroup)
            val quotaGroups = parseOfficialQuotaSummaryGroups(json)
                .ifEmpty { consolidateModelQuotaPools(rawQuotaEntries) }

            val quotaState = if (quotaGroups.isNotEmpty()) {
                AccountQuotaState(
                    description = "远程主机模型额度",
                    groups = quotaGroups,
                    supported = true,
                    authMode = "remote"
                )
            } else null

            val prelim = RemoteModelCatalog(
                config = SessionConfigState(),
                families = families,
                quota = quotaState
            )
            val (resolvedCfg, _) = prelim.resolveConfig(defaultModelVal.takeIf { it.isNotBlank() })
            prelim.copy(config = resolvedCfg)
        }
    }

    suspend fun getSessionArtifacts(
        instanceUuid: String,
        cascadeId: String
    ): Result<RemoteArtifactsSnapshot> {
        val req = JSONObject().put("cascadeId", cascadeId)
        return proxyJsonRpc(instanceUuid, "GetArtifactSnapshots", req).mapCatching { json ->
            val arr = json.optJSONArray("artifactSnapshots") ?: JSONArray()
            val items = mutableListOf<WorkspaceArtifactItem>()
            val inlineContents = linkedMapOf<String, String>()
            for (i in 0 until arr.length()) {
                val snap = arr.optJSONObject(i) ?: continue
                val rawUri = snap.optString("artifactAbsoluteUri").trim()
                val rawName = snap.optString("artifactName").trim()
                val decodedPath = decodeFileUriToPath(rawUri)
                val name = rawName.ifBlank {
                    decodedPath.replace('\\', '/').substringAfterLast('/').ifBlank { "artifact-$i" }
                }
                val pathKey = decodedPath.ifBlank { rawUri }.ifBlank { name }
                val rawContent = snap.optString("content").orEmpty()
                val decodedContent = if (rawContent.isNotEmpty()) {
                    decodeRemoteFilePayload(rawContent = rawContent)
                } else {
                    null
                }
                val contentText = decodedContent?.text.orEmpty()
                if (contentText.isNotBlank()) {
                    inlineContents[pathKey] = contentText
                    if (rawUri.isNotBlank() && rawUri != pathKey) {
                        inlineContents[rawUri] = contentText
                    }
                }
                val metaSize = snap.optLongOrNull("sizeBytes")
                    ?: snap.optLongOrNull("fileSize")
                    ?: snap.optLongOrNull("byteSize")
                    ?: snap.optJSONObject("metadata")?.optLongOrNull("sizeBytes")
                val resolvedSize = when {
                    metaSize != null && metaSize >= 0L -> metaSize
                    decodedContent?.totalBytes != null && rawContent.isNotEmpty() -> decodedContent.totalBytes
                    else -> -1L // Unknown size: UI displays "—" until probed via ReadFile
                }
                val lastEditedObj = snap.optJSONObject("lastEdited")
                val modSec = lastEditedObj?.optLongOrNull("seconds")
                    ?: (System.currentTimeMillis() / 1000L)
                items += WorkspaceArtifactItem(
                    name = name,
                    path = pathKey,
                    sizeBytes = resolvedSize,
                    modifiedSec = modSec,
                    isDirectory = false
                )
            }
            RemoteArtifactsSnapshot(items = items, inlineContents = inlineContents)
        }
    }

    data class RemoteFileReadResult(
        val text: String? = null,
        val bytes: ByteArray? = null,
        val isBinary: Boolean = false,
        val totalBytes: Long? = null
    )

    private fun encodePathToFileUri(rawPathOrUri: String, workspaceUri: String? = null): String {
        val trimmed = rawPathOrUri.trim().substringBefore('#')
            .replace(Regex(""":\d+(?::\d+)?$"""), "")
        if (trimmed.startsWith("file://")) return trimmed

        val normalized = trimmed.replace('\\', '/')
        val isAbs = normalized.startsWith("/") || (normalized.length >= 2 && normalized[1] == ':')
        val absPath = if (isAbs || workspaceUri.isNullOrBlank()) {
            normalized
        } else {
            val base = decodeFileUriToPath(workspaceUri).replace('\\', '/').trimEnd('/')
            if (base.isNotBlank()) "$base/${normalized.trimStart('/')}" else normalized
        }

        // Encode spaces & non-ASCII characters per path segment while keeping '/' and Windows drive ':'
        val segments = absPath.split('/').mapIndexed { idx, seg ->
            if (idx == 0 && seg.length == 2 && seg[1] == ':') {
                seg
            } else {
                java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            }
        }.joinToString("/")
        return if (absPath.startsWith("/")) "file://$segments" else "file:///$segments"
    }

    /**
     * Proto3 `ReadFileResponse.content` is a `bytes` field serialized as standard Base64 in ProtoJSON.
     * Decodes Base64 payloads cleanly to UTF-8 text or raw binary/image bytes while safely preserving
     * plain-text responses from hosts that return unencoded text.
     */
    internal fun decodeRemoteFilePayload(
        rawContent: String,
        rawText: String = "",
        rawData: String = "",
        isImage: Boolean = false,
        reportedTotalBytes: Long? = null
    ): RemoteFileReadResult {
        if (rawText.isNotEmpty()) {
            return RemoteFileReadResult(
                text = rawText,
                totalBytes = reportedTotalBytes ?: rawText.toByteArray(StandardCharsets.UTF_8).size.toLong()
            )
        }
        val candidate = rawContent.ifEmpty { rawData }
        if (candidate.isEmpty()) {
            return RemoteFileReadResult(text = "", totalBytes = reportedTotalBytes ?: 0L)
        }

        val compact = candidate.replace("\r", "").replace("\n", "").trim()
        val looksLikeBase64 = compact.length >= 4 &&
            compact.length % 4 == 0 &&
            compact.all { c ->
                (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '+' || c == '/' || c == '='
            }

        if (looksLikeBase64) {
            val decoded = runCatching {
                java.util.Base64.getMimeDecoder().decode(compact)
            }.getOrNull()
            if (decoded != null && decoded.isNotEmpty()) {
                if (isImage) {
                    return RemoteFileReadResult(
                        bytes = decoded,
                        isBinary = true,
                        totalBytes = reportedTotalBytes ?: decoded.size.toLong()
                    )
                }
                val sampleLen = minOf(decoded.size, 4096)
                var hasNul = false
                for (i in 0 until sampleLen) {
                    if (decoded[i].toInt() == 0) {
                        hasNul = true
                        break
                    }
                }
                if (hasNul) {
                    // If candidate was a tiny unpadded ASCII word (like "pass") that randomly decoded to NUL/junk, keep plain text
                    val hasPadding = compact.endsWith("=")
                    if (hasPadding || compact.length >= 24) {
                        return RemoteFileReadResult(
                            text = null,
                            bytes = decoded,
                            isBinary = true,
                            totalBytes = reportedTotalBytes ?: decoded.size.toLong()
                        )
                    }
                } else {
                    val utf8Text = runCatching {
                        val decoder = StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        decoder.decode(java.nio.ByteBuffer.wrap(decoded)).toString()
                    }.getOrNull()
                    if (utf8Text != null) {
                        val controlCount = utf8Text.take(512).count { ch ->
                            ch.code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t'
                        }
                        if (controlCount == 0) {
                            return RemoteFileReadResult(
                                text = utf8Text,
                                bytes = decoded,
                                isBinary = false,
                                totalBytes = reportedTotalBytes ?: decoded.size.toLong()
                            )
                        }
                    }
                }
            }
        }

        return RemoteFileReadResult(
            text = candidate,
            totalBytes = reportedTotalBytes ?: candidate.toByteArray(StandardCharsets.UTF_8).size.toLong()
        )
    }

    suspend fun readRemoteFileDetailed(
        instanceUuid: String,
        cascadeId: String,
        pathOrUri: String,
        workspaceUri: String? = null,
        isImage: Boolean = false
    ): Result<RemoteFileReadResult> {
        val uri = encodePathToFileUri(pathOrUri, workspaceUri)
        val req = JSONObject()
            .put("uri", uri)
            .put("conversationId", cascadeId)
            .put("userInitiated", true)
        return proxyJsonRpc(instanceUuid, "ReadFile", req).mapCatching { json ->
            val rawContent = json.optString("content").orEmpty()
            val rawText = json.optString("text").orEmpty()
            val rawB64 = json.optString("data").orEmpty()
                .ifBlank { json.optString("bytes").orEmpty() }
                .ifBlank { json.optString("rawBytes").orEmpty() }
            val meta = json.optJSONObject("metadata") ?: json.optJSONObject("fileMetadata")
            val totalSize = meta?.optLongOrNull("sizeBytes")
                ?: json.optLongOrNull("totalSizeBytes")
                ?: json.optLongOrNull("sizeBytes")
            decodeRemoteFilePayload(
                rawContent = rawContent,
                rawText = rawText,
                rawData = rawB64,
                isImage = isImage,
                reportedTotalBytes = totalSize
            )
        }
    }

    suspend fun readRemoteFile(
        instanceUuid: String,
        cascadeId: String,
        pathOrUri: String,
        workspaceUri: String? = null
    ): Result<String> {
        return readRemoteFileDetailed(instanceUuid, cascadeId, pathOrUri, workspaceUri).map { res ->
            res.text ?: if (res.isBinary) "(二进制文件，无法以文本方式预览)" else ""
        }
    }

    suspend fun startSession(instanceUuid: String): Result<String> {
        return proxyJsonRpc(instanceUuid, "StartCascade", JSONObject()).mapCatching { json ->
            val id = json.optString("cascadeId").orEmpty()
            if (id.isBlank()) error("远程主机未返回新会话 ID")
            id
        }
    }

    internal fun buildMediaPayloadMap(
        media: RemoteMediaAttachment,
        uploadedUri: String? = null
    ): Map<String, String> {
        val baseDisplay = media.displayName
            .substringBeforeLast('.')
            .trim()
            .ifBlank { media.displayName }
        return linkedMapOf<String, String>().apply {
            put("mimeType", media.mimeType.ifBlank { "application/octet-stream" })
            put("description", media.displayName)
            put("displayName", baseDisplay)
            if (!uploadedUri.isNullOrBlank()) {
                put("uri", uploadedUri)
            } else {
                put("inlineData", java.util.Base64.getEncoder().encodeToString(media.bytes))
            }
            if (media.thumbnailBytes != null && media.thumbnailBytes.isNotEmpty()) {
                put("thumbnail", java.util.Base64.getEncoder().encodeToString(media.thumbnailBytes))
            }
        }
    }

    internal fun buildMediaJson(
        media: RemoteMediaAttachment,
        uploadedUri: String? = null
    ): JSONObject {
        return JSONObject().apply {
            buildMediaPayloadMap(media, uploadedUri).forEach { (k, v) -> put(k, v) }
        }
    }

    /**
     * Saves an uploaded media file on the remote host via official `SaveMediaAsArtifact`
     * so `SendUserCascadeMessage` can reference it cleanly by `uri` without duplicating payloads.
     */
    suspend fun saveMediaAsArtifact(
        instanceUuid: String,
        media: RemoteMediaAttachment
    ): Result<String> {
        val req = JSONObject().put("media", buildMediaJson(media, uploadedUri = null))
        return proxyJsonRpc(instanceUuid, "SaveMediaAsArtifact", req).mapCatching { json ->
            val uri = json.optString("uri").trim()
            if (uri.isBlank()) error("远程主机未返回媒体 URI")
            uri
        }
    }

    suspend fun sendMessage(
        instanceUuid: String,
        cascadeId: String,
        text: String,
        requestedModel: String? = null,
        approvalMode: RiskPolicyMode? = null,
        mediaList: List<RemoteMediaAttachment> = emptyList()
    ): Result<String> {
        val items = JSONArray()
        val effectiveText = text.trim().ifBlank {
            if (mediaList.isNotEmpty()) "请查看并分析上传的文件。" else ""
        }
        if (effectiveText.isNotBlank()) {
            items.put(JSONObject().put("text", effectiveText))
        }
        val req = JSONObject()
            .put("cascadeId", cascadeId)
            .put("items", items)

        if (mediaList.isNotEmpty()) {
            val mediaArr = JSONArray()
            for (att in mediaList) {
                val uploadedUri = saveMediaAsArtifact(instanceUuid, att).getOrNull()
                mediaArr.put(buildMediaJson(att, uploadedUri = uploadedUri))
            }
            req.put("media", mediaArr)
        }

        val plannerObj = JSONObject()
        if (!requestedModel.isNullOrBlank()) {
            plannerObj.put("requestedModel", JSONObject().put("model", requestedModel))
        }
        if (approvalMode != null) {
            val autoExecEnum = when (approvalMode) {
                RiskPolicyMode.ASK -> 1              // OFF
                RiskPolicyMode.AUTO_INTERACTIVE -> 2 // AUTO
                RiskPolicyMode.FULL_SU -> 3          // EAGER (Turbo)
            }
            val reviewModeEnum = when (approvalMode) {
                RiskPolicyMode.ASK -> 1              // ALWAYS
                RiskPolicyMode.AUTO_INTERACTIVE -> 3 // AUTO
                RiskPolicyMode.FULL_SU -> 2          // TURBO
            }
            val autoCmdCfg = JSONObject().put("autoExecutionPolicy", autoExecEnum)
            plannerObj.put(
                "runCommand",
                JSONObject().put("autoCommandConfig", autoCmdCfg)
            )
            plannerObj.put("artifactReviewMode", reviewModeEnum)
        }
        if (plannerObj.length() > 0) {
            req.put("cascadeConfig", JSONObject().put("plannerConfig", plannerObj))
        }
        return proxyJsonRpc(instanceUuid, "SendUserCascadeMessage", req).map { json ->
            json.optString("cascadeId").ifBlank { cascadeId }
        }
    }

    suspend fun cancelSession(instanceUuid: String, cascadeId: String): Result<Unit> {
        val req = JSONObject().put("cascadeId", cascadeId)
        return proxyJsonRpc(instanceUuid, "CancelCascadeInvocation", req).map { }
    }

    suspend fun deleteSession(instanceUuid: String, cascadeId: String): Result<Unit> {
        val req = JSONObject().put("cascadeId", cascadeId)
        return proxyJsonRpc(instanceUuid, "DeleteCascadeTrajectory", req).map { }
    }

    internal fun decodeFileUriToPath(uriOrPath: String): String {
        val trimmed = uriOrPath.trim()
        if (trimmed.isEmpty()) return ""
        val isFileUri = trimmed.startsWith("file://", ignoreCase = true)
        val decoded = (if (isFileUri) {
            runCatching { java.net.URLDecoder.decode(trimmed.replace("+", "%2B"), "UTF-8") }
                .getOrDefault(trimmed)
        } else {
            trimmed
        })
            .substringBefore('#')
            .replace(Regex(""":\d+(?::\d+)?$"""), "")
        val stripped = when {
            decoded.startsWith("file:///", ignoreCase = true) -> {
                val rest = decoded.substring(8)
                if (rest.length >= 2 && rest[1] == ':') rest else "/$rest"
            }
            decoded.startsWith("file://", ignoreCase = true) -> decoded.substring(7)
            else -> decoded
        }
        return if (stripped.length >= 3 && stripped[0] == '/' && stripped[2] == ':') {
            stripped.drop(1)
        } else {
            stripped
        }
    }

    internal fun normalizePathForMatch(raw: String): String {
        return decodeFileUriToPath(raw).replace('\\', '/').trimEnd('/').lowercase()
    }

    internal fun truncateHeadAndTail(raw: String, maxChars: Int = 4_500): String {
        val trimmed = raw.trim()
        if (trimmed.length <= maxChars) return trimmed
        val headLen = (maxChars * 0.30).toInt().coerceAtLeast(300)
        val tailLen = (maxChars - headLen - 48).coerceAtLeast(600)
        val omitted = trimmed.length - headLen - tailLen
        return "${trimmed.take(headLen)}\n\n…（中间省略 $omitted 字符，点击查看实时日志可看完整内容）…\n\n${trimmed.takeLast(tailLen)}"
    }

    internal fun extractBackgroundCompletionOutput(rawSystemMessage: String): String {
        val trimmed = rawSystemMessage.trim()
        if (trimmed.isEmpty()) return ""
        val body = trimmed
            .substringAfter("finished with result:", trimmed)
            .substringAfter("Command output:", trimmed.substringAfter("finished with result:", trimmed))
            .trim()
            .ifBlank { trimmed }
        val exitLine = Regex("""(?im)^(?:Duration:.*|Command exited with code\s+-?\d+.*|Log:\s*\S+.*)$""")
            .findAll(trimmed)
            .map { it.value.trim() }
            .distinct()
            .joinToString("\n")
        val combined = buildString {
            if (exitLine.isNotBlank() && !body.startsWith(exitLine.lineSequence().firstOrNull().orEmpty())) {
                append(exitLine)
                append("\n\n")
            }
            append(body)
        }.trim()
        return truncateHeadAndTail(combined, 6_000)
    }

    internal fun mergeBackgroundCompletionIntoStep(
        step: RemoteMessageStep,
        completion: RemoteBackgroundTaskCompletion
    ): RemoteMessageStep {
        val nextStatus = if (completion.succeeded) {
            "CORTEX_STEP_STATUS_DONE"
        } else {
            "CORTEX_STEP_STATUS_ERROR"
        }
        val cmdHeader = step.toolDetail
            .lineSequence()
            .takeWhile { it.startsWith("$ ") || it.startsWith("目录:") || it.startsWith("关键词:") }
            .joinToString("\n")
            .trim()
        val mergedDetail = buildString {
            if (cmdHeader.isNotBlank()) {
                append(cmdHeader)
                append("\n\n")
            }
            if (completion.outputText.isNotBlank()) {
                append(completion.outputText)
            } else {
                append(step.toolDetail)
            }
            if (!completion.logPath.isNullOrBlank() && !this.contains(completion.logPath)) {
                append("\n\nLog: ")
                append(completion.logPath)
            }
        }.trim()
        return step.copy(
            status = nextStatus,
            toolDetail = mergedDetail,
            backgroundLogPath = completion.logPath ?: step.backgroundLogPath
        )
    }

    private fun detectShellCommandFileMutation(cmd: String, cwd: String = ""): Pair<String, Boolean>? {
        if (cmd.isBlank()) return null
        fun isValidTarget(raw: String): Boolean {
            val p = raw.trim().trim('"', '\'', ';', ',', ')')
            if (p.isBlank() || p.startsWith("-") || p.startsWith("&") || p.startsWith("$") || p.endsWith("/")) return false
            val low = p.lowercase()
            if (low.startsWith("/dev/") || low.startsWith("/proc/") || low.startsWith("/sys/")) return false
            if (low.endsWith(".tmp") || low.endsWith(".bak") || low.endsWith(".pid") || low.endsWith(".lock")) return false
            if (low == "null" || low == "nul") return false
            return p.contains('/') || p.contains('.')
        }
        fun resolveWithCwd(path: String): String {
            val clean = path.trim('"', '\'')
            return if (clean.startsWith("/") || (clean.length >= 2 && clean[1] == ':') || cwd.isBlank()) {
                clean
            } else {
                "${cwd.trimEnd('/', '\\')}/$clean"
            }
        }
        val mvRegex = Regex("""(?:^|[\s;&|])mv\s+(?:-[a-zA-Z]+\s+)*["']?([^\s"'|;&>]+)["']?\s+["']?([^\s"'|;&>]+)["']?""")
        val mvMatch = mvRegex.findAll(cmd).lastOrNull { isValidTarget(it.groupValues[2]) }
        if (mvMatch != null) {
            val src = mvMatch.groupValues[1].trim('"', '\'')
            val dst = mvMatch.groupValues[2].trim('"', '\'')
            if (src.endsWith(".tmp", ignoreCase = true) || src.endsWith(".new", ignoreCase = true) || cmd.contains(">")) {
                return resolveWithCwd(dst) to false
            }
        }
        val redirRegex = Regex("""(?:(?<![0-9&])(>>?)|(?:^|[\s|;&])(tee(?:\s+-a)?))\s+["']?([^\s"'|;&<>]+)["']?""")
        val redirMatch = redirRegex.findAll(cmd).lastOrNull { isValidTarget(it.groupValues[3]) }
        if (redirMatch != null) {
            val op = redirMatch.groupValues[1].ifBlank { redirMatch.groupValues[2] }.trim()
            val isAppend = op == ">>" || op.contains("-a")
            return resolveWithCwd(redirMatch.groupValues[3]) to !isAppend
        }
        val sedMatch = Regex("""(?:^|[\s;&|])sed\s+-i[^\n;&|]*\s+["']?([^\s"'|;&<>]+)["']?(?:\s*$|[\s;&|])""").find(cmd)
        if (sedMatch != null && isValidTarget(sedMatch.groupValues[1])) {
            return resolveWithCwd(sedMatch.groupValues[1]) to false
        }
        val touchMatch = Regex("""(?:^|[\s;&|])touch\s+(?:-[a-zA-Z]+\s+)*["']?([^\s"'|;&<>]+)["']?""").find(cmd)
        if (touchMatch != null && isValidTarget(touchMatch.groupValues[1])) {
            return resolveWithCwd(touchMatch.groupValues[1]) to true
        }
        return null
    }

    private fun parseDiffBlock(
        diffBlock: JSONObject?,
        outLines: MutableList<RemoteDiffLine>
    ): Pair<Int, Int> {
        var addedCount = 0
        var removedCount = 0
        if (diffBlock == null) return 0 to 0
        val startLine = diffBlock.optInt("startLine", 0)
        val endLine = diffBlock.optInt("endLine", 0)
        val unifiedLines = diffBlock.optJSONObject("unifiedDiff")?.optJSONArray("lines")
        if (unifiedLines != null && unifiedLines.length() > 0) {
            if (startLine > 0) {
                val rangeText = if (endLine >= startLine) "L$startLine–$endLine" else "L$startLine"
                outLines += RemoteDiffLine("hunk", "@@ $rangeText @@")
            }
            for (k in 0 until unifiedLines.length()) {
                val lineObj = unifiedLines.optJSONObject(k) ?: continue
                val lineText = lineObj.optString("text", "")
                val lineType = lineObj.optString("type", "").uppercase()
                val kind = when {
                    lineType.contains("INSERT") || lineType == "1" -> {
                        addedCount++
                        "added"
                    }
                    lineType.contains("DELETE") || lineType == "2" -> {
                        removedCount++
                        "removed"
                    }
                    else -> "context"
                }
                if (outLines.size < 160) {
                    outLines += RemoteDiffLine(kind, lineText)
                }
            }
            if (unifiedLines.length() > 160) {
                outLines += RemoteDiffLine("hunk", "… 其余 ${unifiedLines.length() - 160} 行已省略")
            }
        }
        return addedCount to removedCount
    }

    private fun buildFileEditStep(
        index: Int,
        type: String,
        status: String,
        rawPath: String,
        isCreate: Boolean,
        diffLines: List<RemoteDiffLine>,
        addedCount: Int,
        removedCount: Int,
        desc: String,
        durationMs: Long?
    ): RemoteMessageStep {
        val cleanPath = decodeFileUriToPath(rawPath)
        val fileName = cleanPath.replace('\\', '/').substringAfterLast('/').ifBlank { "文件" }
        val titleLabel = if (isCreate) "新建 $fileName" else "编辑 $fileName"
        return RemoteMessageStep(
            index = index,
            type = type,
            status = status,
            role = RemoteStepRole.TOOL,
            text = "",
            toolTitle = titleLabel,
            toolDetail = desc.ifBlank { cleanPath },
            fileEditPath = cleanPath.takeIf { it.isNotBlank() },
            fileEditIsCreate = isCreate,
            fileEditAddedLines = addedCount,
            fileEditRemovedLines = removedCount,
            fileEditDiffLines = diffLines,
            durationMs = durationMs
        )
    }

    private fun parseGenericFileEditStep(
        index: Int,
        type: String,
        status: String,
        genericObj: JSONObject?,
        metaObj: JSONObject?,
        durationMs: Long?
    ): RemoteMessageStep? {
        val resultObj = genericObj?.optJSONObject("result")
        val renderInfo = resultObj?.optJSONObject("stepRenderInfo")
        val toolCallStep = genericObj?.optJSONObject("toolCallStep")
            ?: resultObj?.optJSONObject("toolCallStep")
        val functionCall = toolCallStep?.optJSONObject("functionCall")
            ?: genericObj?.optJSONObject("functionCall")
        val editFileCall = toolCallStep?.optJSONObject("editFileCall")
            ?: genericObj?.optJSONObject("editFileCall")
        val writeFileCall = toolCallStep?.optJSONObject("writeFileCall")
            ?: genericObj?.optJSONObject("writeFileCall")
        val toolResultStep = resultObj?.optJSONObject("toolResultStep")
            ?: genericObj?.optJSONObject("toolResultStep")
        val editFileResult = toolResultStep?.optJSONObject("editFileResult")
        val writeFileResult = toolResultStep?.optJSONObject("writeFileResult")
        val functionResponse = toolResultStep?.optJSONObject("functionResponse")

        val toolCall = metaObj?.optJSONObject("toolCall")
        val toolName = toolCall?.optString("name").orEmpty()
            .ifBlank { functionCall?.optString("name").orEmpty() }
            .ifBlank { toolCallStep?.optString("toolName").orEmpty() }
            .ifBlank { toolCallStep?.optString("name").orEmpty() }
            .ifBlank { functionResponse?.optString("name").orEmpty() }
            .trim()
        val lower = toolName.lowercase()
        val isKnownFileToolName = lower in setOf(
            "edit_file",
            "write_file",
            "write_to_file",
            "create_file",
            "replace_file_content",
            "multi_replace_file_content",
            "apply_patch",
            "patch_file"
        ) || lower.endsWith(":edit_file") ||
            lower.endsWith(":write_file") ||
            lower.endsWith(":write_to_file") ||
            lower.endsWith(":create_file") ||
            lower.endsWith(":replace_file_content") ||
            lower.endsWith(":multi_replace_file_content")

        val resultText = resultObj?.optString("result").orEmpty()
            .ifBlank {
                functionResponse?.optJSONObject("response")?.optString("output").orEmpty()
            }
            .ifBlank {
                functionResponse?.optJSONObject("response")?.optString("result").orEmpty()
            }
            .ifBlank { renderInfo?.optString("markdown").orEmpty() }

        // Check StepRenderInfo.title + titleParts[] (populated in PROD_UI even when raw args are stripped!)
        var renderFileUri = ""
        var fallbackFileUri = ""
        var renderAdditions = 0
        var renderDeletions = 0
        val titleTextParts = mutableListOf<String>()
        renderInfo?.optString("title")?.takeIf { it.isNotBlank() }?.let { titleTextParts += it }
        val titleParts = renderInfo?.optJSONArray("titleParts")
        if (titleParts != null) {
            for (tpIdx in 0 until titleParts.length()) {
                val tp = titleParts.optJSONObject(tpIdx) ?: continue
                tp.optString("text").takeIf { it.isNotBlank() }?.let { titleTextParts += it }
                val fd = tp.optJSONObject("fileDiff")
                if (fd != null) {
                    if (renderFileUri.isBlank()) {
                        renderFileUri = fd.optString("uri").orEmpty()
                            .ifBlank { fd.optString("path").orEmpty() }
                    }
                    val (fdAdd, fdDel) = extractDiffStatsPair(fd)
                    renderAdditions += fdAdd
                    renderDeletions += fdDel
                } else if (fallbackFileUri.isBlank()) {
                    val fr = tp.optJSONObject("file")
                        ?: tp.optJSONObject("fileReference")
                        ?: tp.optJSONObject("filePath")
                    if (fr != null) {
                        fallbackFileUri = fr.optString("uri").orEmpty()
                            .ifBlank { fr.optString("path").orEmpty() }
                    }
                }
                val badge = tp.optJSONObject("badge")?.optString("label").orEmpty()
                if (badge.isNotBlank()) {
                    titleTextParts += badge
                    Regex("""\+(\d+)""").find(badge)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { a ->
                        if (renderAdditions == 0) renderAdditions = a
                    }
                    Regex("""-(\d+)""").find(badge)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { d ->
                        if (renderDeletions == 0) renderDeletions = d
                    }
                }
            }
        }
        // Also check top-level diffStats on editFileResult / resultObj / renderInfo
        if (renderAdditions == 0 && renderDeletions == 0) {
            val (rAdd, rDel) = extractDiffStatsPair(editFileResult)
                .takeIf { it.first > 0 || it.second > 0 }
                ?: extractDiffStatsPair(writeFileResult).takeIf { it.first > 0 || it.second > 0 }
                ?: extractDiffStatsPair(resultObj).takeIf { it.first > 0 || it.second > 0 }
                ?: extractDiffStatsPair(renderInfo)
            renderAdditions = rAdd
            renderDeletions = rDel
        }

        val combinedRenderTitle = titleTextParts.joinToString(" ").trim()
        val combinedTitleLower = combinedRenderTitle.lowercase()
        val resultLower = resultText.lowercase()
        val titleIndicatesCreate = combinedTitleLower.contains("creat") ||
            combinedTitleLower.contains("wrote") ||
            combinedTitleLower.contains("write") ||
            combinedTitleLower.contains("new file") ||
            combinedRenderTitle.contains("新建") ||
            combinedRenderTitle.contains("创建") ||
            combinedRenderTitle.contains("写入")
        val titleIndicatesEdit = combinedTitleLower.contains("edit") ||
            combinedTitleLower.contains("modif") ||
            combinedTitleLower.contains("updat") ||
            combinedTitleLower.contains("patch") ||
            combinedTitleLower.contains("replac") ||
            combinedTitleLower.contains("overwrit") ||
            combinedTitleLower.contains("append") ||
            combinedTitleLower.contains("rewrit") ||
            combinedRenderTitle.contains("编辑") ||
            combinedRenderTitle.contains("修改") ||
            combinedRenderTitle.contains("更新") ||
            combinedRenderTitle.contains("覆盖")
        val resultIndicatesCreate = resultLower.contains("created file") ||
            resultLower.contains("file created") ||
            resultLower.startsWith("created ") ||
            resultLower.startsWith("wrote ")
        val resultIndicatesEdit = resultLower.contains("applied ") && resultLower.contains("edit")

        if (renderFileUri.isBlank() && fallbackFileUri.isNotBlank()) {
            val allowFallbackFile = isKnownFileToolName ||
                editFileCall != null ||
                writeFileCall != null ||
                editFileResult != null ||
                writeFileResult != null ||
                titleIndicatesCreate ||
                titleIndicatesEdit ||
                resultIndicatesCreate ||
                resultIndicatesEdit
            if (allowFallbackFile) {
                renderFileUri = fallbackFileUri
            }
        }

        val argsObj = runCatching {
            val rawArgs = toolCall?.optString("argumentsJson").orEmpty()
            if (rawArgs.trimStart().startsWith("{")) JSONObject(rawArgs) else null
        }.getOrNull()
            ?: functionCall?.optJSONObject("args")
            ?: runCatching {
                val rawFcArgs = functionCall?.optString("args").orEmpty()
                if (rawFcArgs.trimStart().startsWith("{")) JSONObject(rawFcArgs) else null
            }.getOrNull()
            ?: genericObj?.optJSONObject("args")
            ?: toolCallStep?.optJSONObject("args")

        val isFileEditTool = editFileCall != null ||
            writeFileCall != null ||
            editFileResult != null ||
            writeFileResult != null ||
            renderFileUri.isNotBlank() ||
            isKnownFileToolName ||
            resultIndicatesCreate
        if (!isFileEditTool) {
            val shellCmd = argsObj?.optString("CommandLine").orEmpty()
                .ifBlank { argsObj?.optString("command").orEmpty() }
                .ifBlank { argsObj?.optString("cmd").orEmpty() }
            val shellFile = detectShellCommandFileMutation(shellCmd)
            if (shellFile != null) {
                return buildFileEditStep(
                    index = index,
                    type = type,
                    status = status,
                    rawPath = shellFile.first,
                    isCreate = shellFile.second,
                    diffLines = emptyList(),
                    addedCount = 0,
                    removedCount = 0,
                    desc = resultText.ifBlank { "$ $shellCmd" },
                    durationMs = durationMs
                )
            }
            return null
        }

        val rawPath = renderFileUri
            .ifBlank { editFileCall?.optString("filePath").orEmpty() }
            .ifBlank { editFileCall?.optString("path").orEmpty() }
            .ifBlank { writeFileCall?.optString("filePath").orEmpty() }
            .ifBlank { writeFileCall?.optString("targetFileUri").orEmpty() }
            .ifBlank { writeFileCall?.optString("path").orEmpty() }
            .ifBlank { argsObj?.optString("Path").orEmpty() }
            .ifBlank { argsObj?.optString("TargetFile").orEmpty() }
            .ifBlank { argsObj?.optString("AbsolutePath").orEmpty() }
            .ifBlank { argsObj?.optString("path").orEmpty() }
            .ifBlank { argsObj?.optString("file_path").orEmpty() }
            .ifBlank { argsObj?.optString("filePath").orEmpty() }
            .ifBlank { argsObj?.optString("target_file").orEmpty() }
            .ifBlank { fallbackFileUri }
        if (rawPath.isBlank()) return null

        val diffLines = mutableListOf<RemoteDiffLine>()
        var addedCount = 0
        var removedCount = 0

        // 1. Official genai.EditFileResultStep.diffBlock[] (used by v2.40.0-v2 generic edit_file/write_file!)
        val diffBlocks = editFileResult?.optJSONArray("diffBlock")
            ?: editFileResult?.optJSONArray("diffBlocks")
            ?: writeFileResult?.optJSONArray("diffBlock")
            ?: writeFileResult?.optJSONArray("diffBlocks")
        if (diffBlocks != null && diffBlocks.length() > 0) {
            for (bIdx in 0 until diffBlocks.length()) {
                val block = diffBlocks.optJSONObject(bIdx) ?: continue
                val startLine = block.optInt("startLine", 0)
                val endLine = block.optInt("endLine", 0)
                if (startLine > 0 && diffLines.size < 160) {
                    val rangeText = if (endLine >= startLine) "L$startLine–$endLine" else "L$startLine"
                    diffLines += RemoteDiffLine("hunk", "@@ $rangeText @@")
                }
                val linesArr = block.optJSONArray("lines") ?: continue
                for (lIdx in 0 until linesArr.length()) {
                    val lineObj = linesArr.optJSONObject(lIdx) ?: continue
                    val lineText = lineObj.optString("text", "")
                    val action = lineObj.optString("action", "").uppercase()
                    val kind = when {
                        action.contains("INSERT") || action.contains("ADD") || action == "1" -> {
                            addedCount++
                            "added"
                        }
                        action.contains("DELETE") || action.contains("DEL") || action.contains("REM") || action == "2" -> {
                            removedCount++
                            "removed"
                        }
                        else -> "context"
                    }
                    if (diffLines.size < 160) {
                        diffLines += RemoteDiffLine(kind, lineText)
                    }
                }
            }
        }

        // 1a. Try universal diff parser on editFileResult / writeFileResult / toolResultStep / functionResponse / renderInfo / resultObj
        if (diffLines.isEmpty()) {
            val renderFileDiffs = buildList {
                renderInfo?.optJSONObject("fileDiff")?.let { add(it) }
                if (titleParts != null) {
                    for (tpIdx in 0 until titleParts.length()) {
                        titleParts.optJSONObject(tpIdx)?.optJSONObject("fileDiff")?.let { add(it) }
                    }
                }
            }
            val candidates = buildList {
                add(editFileResult)
                add(writeFileResult)
                add(toolResultStep)
                add(functionResponse?.optJSONObject("response"))
                addAll(renderFileDiffs)
                add(renderInfo)
                add(resultObj)
            }
            for (cand in candidates) {
                if (cand == null) continue
                val (a, d) = parseAnyDiffObject(cand, diffLines)
                if (diffLines.isNotEmpty()) {
                    if (addedCount == 0) addedCount = a
                    if (removedCount == 0) removedCount = d
                    break
                }
            }
        }

        // 1b. Check StepRenderInfo.contentBlocks[].markdown / codeBlock / markdown for diff or created content
        if (diffLines.isEmpty() && renderInfo != null) {
            val mdSources = mutableListOf<String>()
            val codeSources = mutableListOf<String>()
            renderInfo.optString("markdown").takeIf { it.isNotBlank() }?.let { mdSources += it }
            val cbs = renderInfo.optJSONArray("contentBlocks")
            if (cbs != null) {
                for (cbIdx in 0 until cbs.length()) {
                    val cb = cbs.optJSONObject(cbIdx) ?: continue
                    val md = cb.optString("markdown").orEmpty()
                    if (md.isNotBlank()) mdSources += md
                    val codeText = cb.optJSONObject("codeBlock")?.optString("content").orEmpty()
                        .ifBlank { cb.optJSONObject("code")?.optString("content").orEmpty() }
                    if (codeText.isNotBlank()) codeSources += codeText
                }
            }
            for (md in mdSources) {
                if (md.contains("\n+") || md.contains("\n-") || md.contains("@@")) {
                    var inDiff = false
                    for (line in md.lines()) {
                        when {
                            line.startsWith("```") -> continue
                            line.startsWith("@@") -> {
                                inDiff = true
                                if (diffLines.size < 160) diffLines += RemoteDiffLine("hunk", line)
                            }
                            line.startsWith("+") && !line.startsWith("+++") -> {
                                inDiff = true
                                addedCount++
                                if (diffLines.size < 160) diffLines += RemoteDiffLine("added", line.drop(1))
                            }
                            line.startsWith("-") && !line.startsWith("---") -> {
                                inDiff = true
                                removedCount++
                                if (diffLines.size < 160) diffLines += RemoteDiffLine("removed", line.drop(1))
                            }
                            inDiff && line.startsWith(" ") -> {
                                if (diffLines.size < 160) diffLines += RemoteDiffLine("context", line.drop(1))
                            }
                        }
                    }
                    if (diffLines.isNotEmpty()) break
                }
            }
            if (diffLines.isEmpty() && codeSources.isNotEmpty()) {
                val cLines = codeSources.first().lines()
                addedCount = cLines.size
                cLines.take(120).forEach { diffLines += RemoteDiffLine("added", it) }
                if (cLines.size > 120) {
                    diffLines += RemoteDiffLine("hunk", "… 共 ${cLines.size} 行（已截取前 120 行）")
                }
            }
        }

        // 2. Fallback: parse Edits[] / ReplacementChunks[] / Target/Replacement / old_string/new_string / Content from args
        var diffDerivedFromFullContent = false
        if (diffLines.isEmpty()) {
            val editsArr = argsObj?.optJSONArray("Edits")
                ?: argsObj?.optJSONArray("edits")
                ?: argsObj?.optJSONArray("ReplacementChunks")
            if (editsArr != null && editsArr.length() > 0) {
                for (k in 0 until editsArr.length()) {
                    val e = editsArr.optJSONObject(k) ?: continue
                    if (editsArr.length() > 1 && diffLines.size < 200) {
                        diffLines += RemoteDiffLine("hunk", "@@ 修改 #${k + 1} @@")
                    }
                    val target = e.optString("Target")
                        .ifBlank { e.optString("target") }
                        .ifBlank { e.optString("TargetContent") }
                        .ifBlank { e.optString("old_string") }
                        .ifBlank { e.optString("oldString") }
                        .ifBlank { e.optString("old_text") }
                    val repl = e.optString("Replacement")
                        .ifBlank { e.optString("replacement") }
                        .ifBlank { e.optString("ReplacementContent") }
                        .ifBlank { e.optString("new_string") }
                        .ifBlank { e.optString("newString") }
                        .ifBlank { e.optString("new_text") }
                    if (target.isNotEmpty() || repl.isNotEmpty()) {
                        val (a, r) = computeLineDiff(target, repl, diffLines, maxLines = 200)
                        addedCount += a
                        removedCount += r
                    }
                }
            } else {
                val target = argsObj?.optString("Target").orEmpty()
                    .ifBlank { argsObj?.optString("target").orEmpty() }
                    .ifBlank { argsObj?.optString("TargetContent").orEmpty() }
                    .ifBlank { argsObj?.optString("old_string").orEmpty() }
                    .ifBlank { argsObj?.optString("oldString").orEmpty() }
                    .ifBlank { argsObj?.optString("old_text").orEmpty() }
                val repl = argsObj?.optString("Replacement").orEmpty()
                    .ifBlank { argsObj?.optString("replacement").orEmpty() }
                    .ifBlank { argsObj?.optString("ReplacementContent").orEmpty() }
                    .ifBlank { argsObj?.optString("new_string").orEmpty() }
                    .ifBlank { argsObj?.optString("newString").orEmpty() }
                    .ifBlank { argsObj?.optString("new_text").orEmpty() }
                val content = argsObj?.optString("Content").orEmpty()
                    .ifBlank { argsObj?.optString("CodeContent").orEmpty() }
                    .ifBlank { argsObj?.optString("content").orEmpty() }
                    .ifBlank { argsObj?.optString("file_content").orEmpty() }
                    .ifBlank { writeFileCall?.optString("content").orEmpty() }
                if (target.isNotEmpty() || repl.isNotEmpty()) {
                    val (a, r) = computeLineDiff(target, repl, diffLines, maxLines = 200)
                    addedCount += a
                    removedCount += r
                } else if (content.isNotBlank()) {
                    diffDerivedFromFullContent = true
                    val cLines = content.lines()
                    addedCount = cLines.size
                    cLines.take(120).forEach { diffLines += RemoteDiffLine("added", it) }
                    if (cLines.size > 120) {
                        diffLines += RemoteDiffLine("hunk", "… 共 ${cLines.size} 行（已截取前 120 行）")
                    }
                }
            }
        }

        // Prefer StepRenderInfo diffStats (exact additions/deletions), especially when write_file overwrote an existing file.
        val isOverwriteCall = argsObj?.optBoolean("Overwrite", false) == true &&
            !resultIndicatesCreate &&
            !titleIndicatesCreate
        if (renderAdditions > 0 || renderDeletions > 0) {
            if (isOverwriteCall && diffDerivedFromFullContent) {
                addedCount = renderAdditions
                removedCount = renderDeletions
                // Do not show the entire overwritten file as all-green "+" lines when only a slice changed;
                // let trajectory diff supply the real hunk instead.
                diffLines.clear()
            } else {
                if (addedCount == 0) addedCount = renderAdditions
                if (removedCount == 0) removedCount = renderDeletions
            }
        }
        if (addedCount == 0 && removedCount == 0) {
            val (tAdd, tDel) = extractInlineDiffStatsFromText(resultText)
                .takeIf { it.first > 0 || it.second > 0 }
                ?: extractInlineDiffStatsFromText(combinedRenderTitle)
            if (tAdd > 0 || tDel > 0) {
                addedCount = tAdd
                removedCount = tDel
            }
        }
        if (addedCount == 0 && removedCount == 0) {
            Regex("""(?i)(?:wrote|created|added)\s+(\d+)\s+lines?""").find(resultText)
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.let { addedCount = it }
        }

        val isCreate = (
            writeFileCall != null ||
                lower.contains("write_file") ||
                lower.contains("write_to_file") ||
                lower.contains("create_file") ||
                titleIndicatesCreate ||
                resultIndicatesCreate
            ) && !isOverwriteCall && (removedCount == 0 || resultIndicatesCreate)

        return buildFileEditStep(
            index = index,
            type = type,
            status = status,
            rawPath = rawPath,
            isCreate = isCreate,
            diffLines = diffLines,
            addedCount = addedCount,
            removedCount = removedCount,
            desc = resultText,
            durationMs = durationMs
        )
    }

    internal fun normalizeTodoStatus(raw: String?): String {
        val low = raw?.trim()?.lowercase().orEmpty()
        return when {
            low.contains("done") || low.contains("complet") || low.contains("finish") -> "done"
            low.contains("progress") || low.contains("running") || low.contains("active") -> "in_progress"
            low.contains("skip") || low.contains("cancel") -> "skipped"
            low.contains("fail") || low.contains("error") -> "failed"
            else -> "pending"
        }
    }

    private fun parseJsonArrayFlexible(rawValue: Any?): JSONArray? {
        return when (rawValue) {
            is JSONArray -> rawValue
            is String -> {
                val trimmed = rawValue.trim()
                if (trimmed.isEmpty()) return null
                if (trimmed.startsWith("[")) {
                    runCatching { JSONArray(trimmed) }.getOrNull()
                } else if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                    // Handle double-encoded JSON array strings ("\"[{...}]\"")
                    runCatching {
                        val unwrapped = JSONObject("{\"v\":$trimmed}").optString("v").trim()
                        if (unwrapped.startsWith("[")) JSONArray(unwrapped) else null
                    }.getOrNull()
                } else if (trimmed.startsWith("{")) {
                    runCatching {
                        val obj = JSONObject(trimmed)
                        extractFlexibleJsonArray(obj, "steps", "todos", "items", "entries", "tasks")
                    }.getOrNull()
                } else {
                    null
                }
            }
            is JSONObject -> extractFlexibleJsonArray(rawValue, "steps", "todos", "items", "entries", "tasks")
            else -> null
        }
    }

    private fun extractFlexibleJsonArray(obj: JSONObject?, vararg keys: String): JSONArray? {
        if (obj == null) return null
        for (key in keys) {
            if (!obj.has(key)) continue
            val parsed = parseJsonArrayFlexible(obj.opt(key))
            if (parsed != null && parsed.length() > 0) return parsed
        }
        return null
    }

    internal fun parseTodoStepsFromJsonArray(arr: JSONArray?): List<TodoStepItem> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = mutableListOf<TodoStepItem>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
                .ifBlank { item.optString("content").trim() }
                .ifBlank { item.optString("text").trim() }
                .ifBlank { item.optString("label").trim() }
                .ifBlank { item.optString("description").trim() }
                .ifBlank { item.optString("subject").trim() }
                .ifBlank { item.optString("task").trim() }
                .ifBlank { item.optString("activeForm").trim() }
            if (title.isBlank()) continue
            val rawStatus = item.optString("status").trim()
                .ifBlank { item.optString("state").trim() }
                .ifBlank { item.optString("stepStatus").trim() }
                .ifBlank { item.optString("todoStatus").trim() }
            val status = when {
                rawStatus.isNotBlank() -> normalizeTodoStatus(rawStatus)
                item.optBoolean("done", false) || item.optBoolean("completed", false) -> "done"
                else -> "pending"
            }
            out += TodoStepItem(title = title, status = status)
        }
        return out
    }

    private val REMOTE_MD_TODO_LINE_REGEX = Regex(
        """^\s*(?:[-*+]|\d+[.)])\s+\[([ xX/~!\->•·●*✓✔☑✗✘×])\]\s+(.+)$"""
    )

    internal fun parseTodoStepsFromMarkdown(markdown: String?): List<TodoStepItem> {
        if (markdown.isNullOrBlank()) return emptyList()
        val out = mutableListOf<TodoStepItem>()
        for (rawLine in markdown.lineSequence()) {
            val m = REMOTE_MD_TODO_LINE_REGEX.matchEntire(rawLine) ?: continue
            val marker = m.groupValues[1]
            val title = m.groupValues[2].trim()
            if (title.isBlank()) continue
            val status = when (marker) {
                "x", "X", "✓", "✔", "☑" -> "done"
                "/", "~", ">", "•", "·", "●", "*" -> "in_progress"
                "-" -> "skipped"
                "!", "✗", "✘", "×" -> "failed"
                else -> "pending"
            }
            out += TodoStepItem(title = title, status = status)
        }
        return out
    }

    private fun isTodoToolName(rawName: String): Boolean {
        val low = rawName.trim().lowercase()
        if (low.isEmpty()) return false
        val short = low.substringAfterLast(':')
        return short in setOf("update_steps", "todo_write", "todowrite", "update_todo", "write_todos", "manage_task") ||
            low.contains("update_steps") ||
            low.contains("todo_write") ||
            low.contains("write_todos")
    }

    private fun isSuppressedInternalToolName(rawName: String): Boolean {
        val low = rawName.trim().lowercase()
        if (low.isEmpty()) return false
        val short = low.substringAfterLast(':')
        return isTodoToolName(low) ||
            short == "update_focus" ||
            low.contains("update_focus")
    }

    internal fun extractTodoStepsFromToolCallsArray(toolCalls: JSONArray?): List<TodoStepItem> {
        if (toolCalls == null || toolCalls.length() == 0) return emptyList()
        var latestSteps: List<TodoStepItem> = emptyList()
        for (i in 0 until toolCalls.length()) {
            val tc = toolCalls.optJSONObject(i) ?: continue
            val fnCall = tc.optJSONObject("functionCall")
            val name = tc.optString("name").trim()
                .ifBlank { tc.optString("toolName").trim() }
                .ifBlank { fnCall?.optString("name").orEmpty().trim() }
            if (!isTodoToolName(name)) continue
            val argsObj = tc.optJSONObject("args")
                ?: fnCall?.optJSONObject("args")
                ?: tc.optJSONObject("arguments")
                ?: runCatching {
                    val raw = tc.optString("argumentsJson")
                        .ifBlank { tc.optString("arguments") }
                        .ifBlank { fnCall?.optString("args").orEmpty() }
                        .trim()
                    if (raw.startsWith("{")) JSONObject(raw) else null
                }.getOrNull()
                ?: continue
            val parsed = parseTodoStepsFromJsonArray(
                extractFlexibleJsonArray(argsObj, "steps", "todos", "items", "entries", "tasks")
            )
            if (parsed.isNotEmpty()) {
                latestSteps = parsed
            }
        }
        return latestSteps
    }

    private fun extractGenericToolNameAndArgs(
        genericObj: JSONObject?,
        metaObj: JSONObject?
    ): Pair<String, JSONObject?> {
        val resultObj = genericObj?.optJSONObject("result")
        val toolCallStep = genericObj?.optJSONObject("toolCallStep") ?: resultObj?.optJSONObject("toolCallStep")
        val functionCall = toolCallStep?.optJSONObject("functionCall") ?: genericObj?.optJSONObject("functionCall")
        val toolCall = metaObj?.optJSONObject("toolCall")
        val rawName = toolCall?.optString("name").orEmpty()
            .ifBlank { functionCall?.optString("name").orEmpty() }
            .ifBlank { toolCallStep?.optString("toolName").orEmpty() }
            .ifBlank { toolCallStep?.optString("name").orEmpty() }
            .ifBlank {
                if (toolCallStep?.optJSONObject("manageTaskCall") != null) "manage_task" else ""
            }
            .trim()
        val argsObj = runCatching {
            val rawArgs = toolCall?.optString("argumentsJson").orEmpty()
            if (rawArgs.trimStart().startsWith("{")) JSONObject(rawArgs) else null
        }.getOrNull()
            ?: functionCall?.optJSONObject("args")
            ?: runCatching {
                val rawFc = functionCall?.optString("args").orEmpty()
                if (rawFc.trimStart().startsWith("{")) JSONObject(rawFc) else null
            }.getOrNull()
            ?: genericObj?.optJSONObject("args")
            ?: toolCallStep?.optJSONObject("args")
            ?: toolCallStep?.optJSONObject("manageTaskCall")
        return rawName to argsObj
    }

    private fun isSuppressedInternalGenericTool(genericObj: JSONObject?, metaObj: JSONObject?): Boolean {
        val (name, _) = extractGenericToolNameAndArgs(genericObj, metaObj)
        return isSuppressedInternalToolName(name)
    }

    private fun parseGenericTodoStep(
        index: Int,
        type: String,
        status: String,
        genericObj: JSONObject?,
        metaObj: JSONObject?,
        durationMs: Long?
    ): RemoteMessageStep? {
        val (rawName, argsObj) = extractGenericToolNameAndArgs(genericObj, metaObj)
        val resultObj = genericObj?.optJSONObject("result")
        val renderInfo = resultObj?.optJSONObject("stepRenderInfo")
        val renderTitle = renderInfo?.optString("title").orEmpty().trim()
        val toolCallStep = genericObj?.optJSONObject("toolCallStep") ?: resultObj?.optJSONObject("toolCallStep")
        val toolResultStep = resultObj?.optJSONObject("toolResultStep") ?: genericObj?.optJSONObject("toolResultStep")
        val fnRespObj = toolResultStep?.optJSONObject("functionResponse")?.optJSONObject("response")
        val isTodoTool = isTodoToolName(rawName)

        // 1. Check structured args / result payloads (supports both real JSON arrays and
        //    string-encoded JSON arrays inside CortexStepGeneric.args map<string, string>!)
        val candidateObjs = listOfNotNull(
            argsObj,
            genericObj?.optJSONObject("args"),
            toolCallStep?.optJSONObject("manageTaskCall"),
            resultObj?.optJSONObject("resultStruct"),
            resultObj?.optJSONObject("resultValue"),
            fnRespObj
        )
        var parsed: List<TodoStepItem> = emptyList()
        for (cand in candidateObjs) {
            val arr = extractFlexibleJsonArray(cand, "steps", "todos", "items", "entries", "tasks")
            val items = parseTodoStepsFromJsonArray(arr)
            if (items.isNotEmpty()) {
                // If tool name was stripped (PROD_UI), guard against unrelated tools accidentally having an `items` array.
                val looksLikeTodo = isTodoTool ||
                    cand.has("steps") ||
                    cand.has("todos") ||
                    items.any { it.status != "pending" } ||
                    renderTitle.contains("step", ignoreCase = true) ||
                    renderTitle.contains("todo", ignoreCase = true) ||
                    renderTitle.contains("plan", ignoreCase = true) ||
                    renderTitle.contains("任务") ||
                    renderTitle.contains("步骤") ||
                    renderTitle.contains("清单")
                if (looksLikeTodo) {
                    parsed = items
                    break
                }
            }
        }

        // 2. Fallback for PROD_UI where raw args & toolCall metadata are stripped:
        //    inspect StepRenderInfo.contentBlocks / markdown (never stripped in PROD_UI).
        if (parsed.isEmpty() && renderInfo != null) {
            val contentBlocks = renderInfo.optJSONArray("contentBlocks")
            if (contentBlocks != null) {
                for (cbIdx in 0 until contentBlocks.length()) {
                    val cb = contentBlocks.optJSONObject(cbIdx) ?: continue
                    val cbArr = extractFlexibleJsonArray(
                        cb,
                        "steps",
                        "todos",
                        "items",
                        "entries",
                        "tasks",
                        "checklist"
                    ) ?: extractFlexibleJsonArray(
                        cb.optJSONObject("todoList") ?: cb.optJSONObject("checklist") ?: cb.optJSONObject("stepsList"),
                        "steps",
                        "todos",
                        "items",
                        "entries",
                        "tasks"
                    )
                    val cbParsed = parseTodoStepsFromJsonArray(cbArr)
                    if (cbParsed.isNotEmpty()) {
                        parsed = cbParsed
                        break
                    }
                    val cbMd = cb.optString("markdown").orEmpty()
                    val mdParsed = parseTodoStepsFromMarkdown(cbMd)
                    if (mdParsed.isNotEmpty()) {
                        parsed = mdParsed
                        break
                    }
                }
            }
            if (parsed.isEmpty()) {
                val mdParsed = parseTodoStepsFromMarkdown(renderInfo.optString("markdown"))
                if (mdParsed.isNotEmpty()) {
                    parsed = mdParsed
                }
            }
        }

        if (parsed.isEmpty()) return null
        val lowTitle = renderTitle.lowercase()
        val genericTodoTitles = setOf(
            "update_steps",
            "update steps",
            "updated steps",
            "updating steps",
            "steps",
            "todo_write",
            "todowrite",
            "todo",
            "todos",
            "todo list",
            "task list",
            "plan"
        )
        val displayTitle = renderTitle.takeIf {
            it.isNotBlank() && lowTitle !in genericTodoTitles && !lowTitle.endsWith(":update_steps")
        } ?: "任务清单"
        return RemoteMessageStep(
            index = index,
            type = type,
            status = status,
            role = RemoteStepRole.TOOL,
            text = "",
            toolTitle = displayTitle,
            todoSteps = parsed,
            durationMs = durationMs
        )
    }

    private fun parseGenericActiveOrBackgroundStep(
        index: Int,
        type: String,
        status: String,
        genericObj: JSONObject?,
        metaObj: JSONObject?,
        durationMs: Long?
    ): RemoteMessageStep? {
        val statusUp = status.uppercase()
        val resultObj = genericObj?.optJSONObject("result")
        val renderInfo = resultObj?.optJSONObject("stepRenderInfo")
        val resultText = resultObj?.optString("result").orEmpty()
        val toolCallStep = genericObj?.optJSONObject("toolCallStep") ?: resultObj?.optJSONObject("toolCallStep")
        val functionCall = toolCallStep?.optJSONObject("functionCall") ?: genericObj?.optJSONObject("functionCall")
        val toolCall = metaObj?.optJSONObject("toolCall")
        val rawToolName = toolCall?.optString("name").orEmpty()
            .ifBlank { functionCall?.optString("name").orEmpty() }
            .ifBlank { toolCallStep?.optString("toolName").orEmpty() }
            .trim()
        val toolNameLow = rawToolName.lowercase()
        val isSearchTool = toolNameLow in setOf("search_web", "grep_search", "find_by_name", "search", "web_search") ||
            toolNameLow.endsWith(":search_web") || toolNameLow.endsWith(":grep_search")

        val isRunning = statusUp.contains("RUNNING") || statusUp.contains("PENDING") || statusUp.contains("WAITING")
        val isBackgroundLaunch = resultText.contains("background task", ignoreCase = true) ||
            resultText.contains("Task Description:", ignoreCase = true)
        if (!isRunning && !isBackgroundLaunch && !isSearchTool) return null

        val argsObj = runCatching {
            val rawArgs = toolCall?.optString("argumentsJson").orEmpty()
            if (rawArgs.trimStart().startsWith("{")) JSONObject(rawArgs) else null
        }.getOrNull() ?: functionCall?.optJSONObject("args")

        val titlePartsText = buildString {
            val arr = renderInfo?.optJSONArray("titleParts")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val tp = arr.optJSONObject(i) ?: continue
                    val t = tp.optString("text").orEmpty()
                    if (t.isNotBlank()) append(t)
                }
            }
        }.trim()
        val renderTitle = renderInfo?.optString("title").orEmpty().ifBlank { titlePartsText }
        val queryArg = argsObj?.optString("query").orEmpty()
            .ifBlank { argsObj?.optString("Query").orEmpty() }
            .ifBlank { argsObj?.optString("Pattern").orEmpty() }
            .ifBlank { argsObj?.optString("SearchTerm").orEmpty() }
            .ifBlank { argsObj?.optString("q").orEmpty() }
            .trim()
        val cmdLine = argsObj?.optString("CommandLine").orEmpty()
            .ifBlank { argsObj?.optString("command").orEmpty() }

        val summary = when {
            isSearchTool && queryArg.isNotBlank() -> "搜索 · ${queryArg.take(44)}"
            isSearchTool && renderTitle.isNotBlank() -> renderTitle
            isSearchTool -> "搜索"
            else -> argsObj?.optString("toolSummary").orEmpty()
                .ifBlank { argsObj?.optString("Description").orEmpty() }
                .ifBlank { renderTitle }
                .ifBlank { rawToolName }
                .ifBlank { "后台任务" }
        }
        val detail = buildString {
            if (queryArg.isNotBlank()) append("关键词: $queryArg")
            if (cmdLine.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("$ $cmdLine")
            }
            val effectiveOut = resultText.ifBlank {
                extractStepInlineOutput(
                    stepObj = JSONObject(),
                    genericObj = genericObj,
                    resultObj = resultObj,
                    renderInfo = renderInfo
                )
            }
            if (effectiveOut.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(truncateHeadAndTail(effectiveOut, 4_500))
            }
        }.trim()

        val logPath = LIVE_LOG_PATH_REGEX.find(resultText)?.groupValues?.getOrNull(1)
            ?.let { decodeFileUriToPath(it) }
            ?: resultObj?.optString("fullOutputUri")?.trim()?.takeIf { it.isNotBlank() }?.let { decodeFileUriToPath(it) }
        val resolvedType = when {
            isSearchTool -> "CORTEX_STEP_TYPE_SEARCH_WEB"
            cmdLine.isNotBlank() -> "CORTEX_STEP_TYPE_RUN_COMMAND"
            else -> type
        }
        return RemoteMessageStep(
            index = index,
            type = resolvedType,
            status = if (isBackgroundLaunch && !isRunning) "CORTEX_STEP_STATUS_RUNNING" else status,
            role = RemoteStepRole.TOOL,
            text = "",
            toolTitle = summary,
            toolDetail = detail,
            backgroundLogPath = logPath,
            durationMs = durationMs
        )
    }

    internal fun parseStep(index: Int, obj: JSONObject): RemoteMessageStep? {
        val type = obj.optString("type", "")
        val status = obj.optString("status", "")
        val metaObj = obj.optJSONObject("metadata")
        val stepStartMs = parseTimestampMs(metaObj?.opt("startedAt"))
            ?: parseTimestampMs(metaObj?.opt("createdAt"))
        val stepEndMs = parseTimestampMs(metaObj?.opt("completedAt"))
            ?: parseTimestampMs(metaObj?.opt("finishedGeneratingAt"))
        val stepDurationMs = if (stepStartMs != null && stepEndMs != null && stepEndMs > stepStartMs) {
            stepEndMs - stepStartMs
        } else null

        val userInput = obj.optJSONObject("userInput")
        if (userInput != null || type.contains("USER_INPUT", ignoreCase = true)) {
            val direct = userInput?.optString("userResponse").orEmpty()
            val items = userInput?.optJSONArray("items")
            val fromItems = buildString {
                if (items != null) {
                    for (k in 0 until items.length()) {
                        val t = items.optJSONObject(k)?.optString("text").orEmpty()
                        if (t.isNotBlank()) {
                            if (isNotEmpty()) append('\n')
                            append(t)
                        }
                    }
                }
            }
            val mediaLabels = mutableListOf<String>()
            val mediaArr = userInput?.optJSONArray("media")
            if (mediaArr != null) {
                for (mIdx in 0 until mediaArr.length()) {
                    val mObj = mediaArr.optJSONObject(mIdx) ?: continue
                    val desc = mObj.optString("description").trim()
                    val disp = mObj.optString("displayName").trim()
                    val uriName = decodeFileUriToPath(mObj.optString("uri"))
                        .replace('\\', '/')
                        .substringAfterLast('/')
                        .trim()
                    val mime = mObj.optString("mimeType").trim()
                    val label = desc.ifBlank { disp }.ifBlank { uriName }.ifBlank {
                        if (mime.startsWith("image/")) "图片" else "附件"
                    }
                    mediaLabels += "📎 $label"
                }
            }
            val imagesArr = userInput?.optJSONArray("images")
            if (imagesArr != null && mediaLabels.isEmpty()) {
                for (imgIdx in 0 until imagesArr.length()) {
                    val imgObj = imagesArr.optJSONObject(imgIdx) ?: continue
                    val caption = imgObj.optString("caption").trim()
                        .ifBlank { imgObj.optString("mimeType").trim() }
                        .ifBlank { "图片 ${imgIdx + 1}" }
                    mediaLabels += "📎 $caption"
                }
            }
            val bodyText = fromItems.ifBlank { direct }.trim()
            val text = when {
                mediaLabels.isEmpty() -> bodyText
                bodyText.isBlank() -> mediaLabels.joinToString("  ")
                else -> "${mediaLabels.joinToString("  ")}\n\n$bodyText"
            }
            if (text.isBlank()) return null
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.USER,
                text = text,
                durationMs = stepDurationMs
            )
        }

        val planner = obj.optJSONObject("plannerResponse")
        if (planner != null || type.contains("PLANNER_RESPONSE", ignoreCase = true)) {
            val resp = planner?.optString("modifiedResponse").orEmpty()
                .ifBlank { planner?.optString("response").orEmpty() }
                .trim()
            val thinking = planner?.optString("thinking").orEmpty().trim()
            val plannerTodos = extractTodoStepsFromToolCallsArray(
                planner?.optJSONArray("toolCalls") ?: obj.optJSONArray("toolCalls")
            )
            if (resp.isBlank() && thinking.isBlank() && plannerTodos.isEmpty()) return null
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.ASSISTANT,
                text = resp,
                thinking = thinking,
                todoSteps = plannerTodos,
                durationMs = stepDurationMs
            )
        }

        val runCmd = obj.optJSONObject("runCommand")
        if (runCmd != null || type.contains("RUN_COMMAND", ignoreCase = true)) {
            val cmd = runCmd?.optString("commandLine").orEmpty()
                .ifBlank { runCmd?.optString("command").orEmpty() }
            val cwd = runCmd?.optString("cwd").orEmpty()
            val combinedObj = runCmd?.optJSONObject("combinedOutput")
            val out = combinedObj?.optString("full").orEmpty()
                .ifBlank { runCmd?.optString("combinedOutput").orEmpty().takeUnless { it.startsWith("{") } .orEmpty() }
                .ifBlank { runCmd?.optString("output").orEmpty() }
            val detail = buildString {
                if (cwd.isNotBlank()) append("目录: $cwd\n")
                if (cmd.isNotBlank()) append("$ $cmd")
                if (out.isNotBlank()) append("\n\n${truncateHeadAndTail(out, 4_500)}")
            }.trim()
            val shellFile = detectShellCommandFileMutation(cmd, cwd)
            if (shellFile != null) {
                return buildFileEditStep(
                    index = index,
                    type = type,
                    status = status,
                    rawPath = shellFile.first,
                    isCreate = shellFile.second,
                    diffLines = emptyList(),
                    addedCount = 0,
                    removedCount = 0,
                    desc = detail,
                    durationMs = stepDurationMs
                )
            }
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.TOOL,
                text = "",
                toolTitle = "终端命令",
                toolDetail = detail,
                durationMs = stepDurationMs
            )
        }

        val viewFile = obj.optJSONObject("viewFile")
        if (viewFile != null) {
            val uri = viewFile.optString("absolutePathUri").ifBlank { viewFile.optString("path") }
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.TOOL,
                text = "",
                toolTitle = "查看文件",
                toolDetail = decodeFileUriToPath(uri),
                durationMs = stepDurationMs
            )
        }

        val writeToFile = obj.optJSONObject("writeToFile")
        if (writeToFile != null) {
            val rawPath = writeToFile.optString("targetFileUri")
                .ifBlank { writeToFile.optString("targetFile") }
                .ifBlank { writeToFile.optString("absolutePathUri") }
                .ifBlank { writeToFile.optString("path") }
            val isCreate = writeToFile.optBoolean("fileCreated", true)
            val diffLines = mutableListOf<RemoteDiffLine>()
            var (addedCount, removedCount) = parseDiffBlock(writeToFile.optJSONObject("diff"), diffLines)
            if (diffLines.isEmpty()) {
                val content = writeToFile.optString("codeContent").orEmpty()
                    .ifBlank { writeToFile.optString("content").orEmpty() }
                if (content.isNotBlank()) {
                    val split = content.lines()
                    addedCount = split.size
                    split.take(120).forEach { diffLines += RemoteDiffLine("added", it) }
                    if (split.size > 120) {
                        diffLines += RemoteDiffLine("hunk", "… 共 ${split.size} 行（已截取前 120 行）")
                    }
                }
            }
            return buildFileEditStep(
                index = index,
                type = type,
                status = status,
                rawPath = rawPath,
                isCreate = isCreate,
                diffLines = diffLines,
                addedCount = addedCount,
                removedCount = removedCount,
                desc = "",
                durationMs = stepDurationMs
            )
        }

        val fileChange = obj.optJSONObject("fileChange")
        if (fileChange != null) {
            val rawPath = fileChange.optString("absolutePathUri").ifBlank { fileChange.optString("path") }
            val changeType = fileChange.optString("fileChangeType").uppercase()
            val isCreate = changeType.contains("CREATE") || fileChange.optBoolean("overwrite", false)
            val diffLines = mutableListOf<RemoteDiffLine>()
            var (addedCount, removedCount) = parseDiffBlock(fileChange.optJSONObject("diff"), diffLines)
            if (diffLines.isEmpty()) {
                val chunks = fileChange.optJSONArray("replacementChunks")
                if (chunks != null) {
                    for (k in 0 until chunks.length()) {
                        val c = chunks.optJSONObject(k) ?: continue
                        val target = c.optString("targetContent")
                        val repl = c.optString("replacementContent")
                        if (target.isNotEmpty() || repl.isNotEmpty()) {
                            val (a, r) = computeLineDiff(target, repl, diffLines, maxLines = 200)
                            addedCount += a
                            removedCount += r
                        }
                    }
                }
            }
            return buildFileEditStep(
                index = index,
                type = type,
                status = status,
                rawPath = rawPath,
                isCreate = isCreate,
                diffLines = diffLines,
                addedCount = addedCount,
                removedCount = removedCount,
                desc = fileChange.optString("instruction").orEmpty(),
                durationMs = stepDurationMs
            )
        }

        val codeAction = obj.optJSONObject("codeAction")
        if (codeAction != null) {
            val spec = codeAction.optJSONObject("actionSpec")
            val result = codeAction.optJSONObject("actionResult")
            val edit = result?.optJSONObject("edit")
            val createSpec = spec?.optJSONObject("createFile")
            val editSpec = spec?.optJSONObject("editFile")
            val rawPath = edit?.optString("absoluteUri").orEmpty()
                .ifBlank { edit?.optString("absolutePathMigrateMeToUri").orEmpty() }
                .ifBlank { createSpec?.optJSONObject("path")?.optString("absoluteUri").orEmpty() }
                .ifBlank { createSpec?.optString("path").orEmpty() }
                .ifBlank { createSpec?.optString("absolutePathUri").orEmpty() }
                .ifBlank { editSpec?.optString("path").orEmpty() }
                .ifBlank { editSpec?.optString("absolutePathUri").orEmpty() }
                .ifBlank { spec?.optString("targetFile").orEmpty() }
            val isCreate = edit?.optBoolean("createFile", false) == true || createSpec != null

            val diffLines = mutableListOf<RemoteDiffLine>()
            var (addedCount, removedCount) = parseDiffBlock(edit?.optJSONObject("diff"), diffLines)
            val caDiffStats = codeAction.optJSONObject("diffStats")
                ?: edit?.optJSONObject("diffStats")
            if (caDiffStats != null) {
                if (addedCount == 0) addedCount = caDiffStats.optInt("additions", 0)
                if (removedCount == 0) removedCount = caDiffStats.optInt("deletions", 0)
            }
            if (diffLines.isEmpty() && isCreate) {
                val createdContent = createSpec?.optString("content").orEmpty()
                if (createdContent.isNotBlank()) {
                    val split = createdContent.lines()
                    addedCount = split.size
                    split.take(120).forEach { diffLines += RemoteDiffLine("added", it) }
                    if (split.size > 120) {
                        diffLines += RemoteDiffLine("hunk", "… 共 ${split.size} 行（已截取前 120 行）")
                    }
                }
            }
            val desc = codeAction.optString("description").ifBlank {
                spec?.optString("description").orEmpty()
            }.ifBlank {
                codeAction.optString("codeInstruction").orEmpty()
            }
            return buildFileEditStep(
                index = index,
                type = type,
                status = status,
                rawPath = rawPath,
                isCreate = isCreate,
                diffLines = diffLines,
                addedCount = addedCount,
                removedCount = removedCount,
                desc = desc,
                durationMs = stepDurationMs
            )
        }

        val todoListObj = obj.optJSONObject("todoList")
            ?: obj.optJSONObject("plan")
            ?: obj.optJSONObject("updateSteps")
            ?: obj.optJSONObject("stepsUpdate")
            ?: obj.optJSONObject("todo")
            ?: obj.optJSONObject("checklist")
        if (todoListObj != null || type.contains("TODO", ignoreCase = true) || type.contains("UPDATE_STEPS", ignoreCase = true)) {
            val parsedTodos = parseTodoStepsFromJsonArray(
                extractFlexibleJsonArray(todoListObj, "steps", "todos", "items", "entries", "tasks")
                    ?: extractFlexibleJsonArray(obj, "steps", "todos", "items", "entries", "tasks")
            )
            if (parsedTodos.isNotEmpty()) {
                return RemoteMessageStep(
                    index = index,
                    type = type,
                    status = status,
                    role = RemoteStepRole.TOOL,
                    text = "",
                    toolTitle = todoListObj?.optString("title").orEmpty().ifBlank { "任务清单" },
                    todoSteps = parsedTodos,
                    durationMs = stepDurationMs
                )
            }
        }

        val genericObj = obj.optJSONObject("generic")
        if (genericObj != null || type.contains("GENERIC", ignoreCase = true)) {
            parseGenericTodoStep(index, type, status, genericObj, metaObj, stepDurationMs)?.let { return it }
            if (isSuppressedInternalGenericTool(genericObj, metaObj)) return null
            parseGenericFileEditStep(index, type, status, genericObj, metaObj, stepDurationMs)?.let { return it }
            return parseGenericActiveOrBackgroundStep(index, type, status, genericObj, metaObj, stepDurationMs)
        }

        val errorMessageObj = obj.optJSONObject("errorMessage")
        if (errorMessageObj != null || type.contains("ERROR_MESSAGE", ignoreCase = true) || type.contains("RETRY", ignoreCase = true)) {
            val innerErr = errorMessageObj?.optJSONObject("error") ?: obj.optJSONObject("error")
            val retryObj = obj.optJSONObject("retry") ?: errorMessageObj?.optJSONObject("retry")
            val attempt = retryObj?.optInt("attempt", 0)?.takeIf { it > 0 }
                ?: errorMessageObj?.optInt("retryAttempt", 0)?.takeIf { it > 0 }
            val maxAttempts = retryObj?.optInt("maxAttempts", 0)?.takeIf { it > 0 }
                ?: errorMessageObj?.optInt("maxRetries", 0)?.takeIf { it > 0 }
            val realMsg = innerErr?.optString("userErrorMessage").orEmpty()
                .ifBlank { innerErr?.optString("shortError").orEmpty() }
                .ifBlank { innerErr?.optString("modelErrorMessage").orEmpty() }
                .ifBlank { innerErr?.optString("message").orEmpty() }
                .ifBlank { innerErr?.optString("fullError").orEmpty() }
                .ifBlank { errorMessageObj?.optString("userErrorMessage").orEmpty() }
                .ifBlank { errorMessageObj?.optString("shortError").orEmpty() }
                .ifBlank { errorMessageObj?.optString("message").orEmpty() }
                .ifBlank { errorMessageObj?.optString("errorMessage").orEmpty() }
                .ifBlank { retryObj?.optString("reason").orEmpty() }
                .ifBlank { obj.optString("message").orEmpty() }
                .trim()
            val formattedText = buildString {
                if (attempt != null) {
                    val countPart = if (maxAttempts != null) "第 $attempt/$maxAttempts 次" else "第 $attempt 次"
                    append("断线重连中（$countPart）")
                    if (realMsg.isNotBlank()) append("：")
                }
                if (realMsg.isNotBlank()) {
                    append(realMsg.take(400))
                } else if (isEmpty()) {
                    append("连接异常或正在重试（${status.removePrefix("CORTEX_STEP_STATUS_")}）")
                }
            }
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.SYSTEM,
                text = formattedText,
                toolTitle = if (attempt != null) "断线重连" else "错误提示",
                toolDetail = formattedText,
                durationMs = stepDurationMs
            )
        }

        val searchWebObj = obj.optJSONObject("searchWeb")
        if (searchWebObj != null || type.contains("SEARCH_WEB", ignoreCase = true)) {
            val q = searchWebObj?.optString("query").orEmpty()
                .ifBlank { searchWebObj?.optString("searchQuery").orEmpty() }
                .trim()
            val summary = searchWebObj?.optString("summary").orEmpty().trim()
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.TOOL,
                text = "",
                toolTitle = if (q.isNotBlank()) "搜索 · ${q.take(44)}" else "网页搜索",
                toolDetail = buildString {
                    if (q.isNotBlank()) append("关键词: $q")
                    if (summary.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(summary.take(600))
                    }
                },
                durationMs = stepDurationMs
            )
        }

        val grepObj = obj.optJSONObject("grepSearch")
        if (grepObj != null || type.contains("GREP_SEARCH", ignoreCase = true)) {
            val q = grepObj?.optString("query").orEmpty()
                .ifBlank { grepObj?.optString("pattern").orEmpty() }
                .trim()
            val dir = decodeFileUriToPath(grepObj?.optString("searchPathUri").orEmpty().ifBlank { grepObj?.optString("searchPath").orEmpty() })
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.TOOL,
                text = "",
                toolTitle = if (q.isNotBlank()) "代码搜索 · ${q.take(40)}" else "代码搜索",
                toolDetail = listOfNotNull(
                    q.takeIf { it.isNotBlank() }?.let { "关键词: $it" },
                    dir.takeIf { it.isNotBlank() }?.let { "目录: $it" }
                ).joinToString("\n"),
                durationMs = stepDurationMs
            )
        }

        val findObj = obj.optJSONObject("findByName")
        if (findObj != null || type.contains("FIND_BY_NAME", ignoreCase = true)) {
            val pat = findObj?.optString("pattern").orEmpty()
                .ifBlank { findObj?.optString("query").orEmpty() }
                .trim()
            return RemoteMessageStep(
                index = index,
                type = type,
                status = status,
                role = RemoteStepRole.TOOL,
                text = "",
                toolTitle = if (pat.isNotBlank()) "查找文件 · ${pat.take(40)}" else "查找文件",
                toolDetail = pat,
                durationMs = stepDurationMs
            )
        }

        val notifyUser = obj.optJSONObject("notifyUser")
        if (notifyUser != null) {
            val msg = notifyUser.optString("message").trim()
            if (msg.isNotBlank()) {
                return RemoteMessageStep(
                    index = index,
                    type = type,
                    status = status,
                    role = RemoteStepRole.ASSISTANT,
                    text = msg,
                    durationMs = stepDurationMs
                )
            }
        }

        val shortType = type.removePrefix("CORTEX_STEP_TYPE_")
        if (shortType.isBlank() || shortType in setOf(
                "CHECKPOINT",
                "EPHEMERAL_MESSAGE",
                "TASK_BOUNDARY",
                "SYSTEM_MESSAGE",
                "GENERIC"
            )
        ) {
            return null
        }
        return RemoteMessageStep(
            index = index,
            type = type,
            status = status,
            role = RemoteStepRole.TOOL,
            text = "",
            toolTitle = shortType.lowercase().replace('_', ' '),
            toolDetail = status.removePrefix("CORTEX_STEP_STATUS_"),
            durationMs = stepDurationMs
        )
    }
}
