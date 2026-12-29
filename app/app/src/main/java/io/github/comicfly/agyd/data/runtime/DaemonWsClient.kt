package io.github.comicfly.agyd.data.runtime

import io.github.comicfly.agyd.data.protocol.AccountQuotaBucket
import io.github.comicfly.agyd.data.protocol.AccountQuotaGroup
import io.github.comicfly.agyd.data.protocol.AccountQuotaState
import io.github.comicfly.agyd.data.protocol.ActiveTurnStatus
import io.github.comicfly.agyd.data.protocol.AgydJson
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.protocol.DaemonEvent
import io.github.comicfly.agyd.data.protocol.EXPECTED_DAEMON_PROTOCOL_VERSION
import io.github.comicfly.agyd.data.protocol.InputOverlayEvent
import io.github.comicfly.agyd.data.protocol.ModelChoice
import io.github.comicfly.agyd.data.protocol.RuntimeJson
import io.github.comicfly.agyd.data.protocol.ServerHello
import io.github.comicfly.agyd.data.protocol.SessionConfigState
import io.github.comicfly.agyd.data.protocol.SessionSummary
import io.github.comicfly.agyd.data.protocol.SessionUsage
import io.github.comicfly.agyd.data.protocol.SlashCommandInfo
import io.github.comicfly.agyd.data.protocol.TodoStepItem
import io.github.comicfly.agyd.data.protocol.TurnUsage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Authenticated loopback WebSocket client for `app/` <-> `agyd serve`.
 *
 * Reads `{ port, token, pid, daemon_protocol_version }` from the app-private `0o600`
 * `runtime.json`, sends Bearer Token + `Origin: app://agyd` on upgrade, and tracks
 * `last_seen_seq` for seamless reconnect replay.
 */
class DaemonWsClient(
    private val runtimeJsonFile: File,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
) {
    private class UnlimitedEventBus {
        private val channel = Channel<DaemonEvent>(Channel.UNLIMITED)
        val flow: Flow<DaemonEvent> = channel.receiveAsFlow()
        fun tryEmit(event: DaemonEvent): Boolean = channel.trySend(event).isSuccess
    }

    private val _events = UnlimitedEventBus()
    val events: Flow<DaemonEvent> = _events.flow

    @Volatile
    private var webSocket: WebSocket? = null
    private val socketGeneration = AtomicLong(0L)
    private val lastSeenSeq = AtomicLong(0L)
    private val highestDeliveredSeq = AtomicLong(0L)
    @Volatile
    private var lastDaemonPid: Int = -1
    @Volatile
    private var lastHello: ServerHello? = null
    // Track ACP toolCallId -> special kind ("todo" | "focus") across two-phase tool_call -> tool_call_update frames.
    private val specialToolCallKindsById = LinkedHashMap<String, String>()

    fun readRuntimeJson(): Result<RuntimeJson> = runCatching {
        require(runtimeJsonFile.exists()) { "runtime.json not found at ${runtimeJsonFile.absolutePath}" }
        AgydJson.decodeFromString<RuntimeJson>(runtimeJsonFile.readText())
    }

    /**
     * Handshake probe used before restarting or replacing a running `agyd` daemon:
     * verifies `daemon_protocol_version` and checks whether any active turn is in flight.
     */
    suspend fun probeRunningDaemonStatus(timeoutMs: Long = 3_000L): Result<ServerHello> {
        val rt = readRuntimeJson().getOrElse { return Result.failure(it) }
        return probeEndpointStatus(
            url = "ws://127.0.0.1:${rt.port}/",
            bearerToken = rt.token,
            timeoutMs = timeoutMs
        )
    }

    suspend fun probeRemoteDaemonStatus(
        rawUrl: String,
        bearerToken: String,
        timeoutMs: Long = 5_000L
    ): Result<ServerHello> {
        val url = normalizeRemoteWsUrl(rawUrl).getOrElse { return Result.failure(it) }
        val token = bearerToken.trim()
        if (token.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先填写远程 PC 的 Bearer Token"))
        }
        return probeEndpointStatus(url = url, bearerToken = token, timeoutMs = timeoutMs)
    }

    private suspend fun probeEndpointStatus(
        url: String,
        bearerToken: String,
        timeoutMs: Long
    ): Result<ServerHello> {
        val deferred = CompletableDeferred<Result<ServerHello>>()

        val req = runCatching {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $bearerToken")
                .header("Origin", "app://agyd")
                .build()
        }.getOrElse { return Result.failure(it) }

        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = buildJsonObject {
                    put("type", "client_hello")
                    put("daemon_protocol_version", EXPECTED_DAEMON_PROTOCOL_VERSION)
                    put("client_name", "agyd-android-probe")
                    put("client_version", io.github.comicfly.agyd.BuildConfig.VERSION_NAME)
                }.toString()
                webSocket.send(hello)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { AgydJson.parseToJsonElement(text).jsonObject }.getOrNull()
                if (obj?.get("type")?.jsonPrimitive?.contentOrNull == "server_hello") {
                    val parsed = runCatching { AgydJson.decodeFromString<ServerHello>(text) }
                    deferred.complete(parsed)
                    webSocket.close(1000, "probe_done")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!deferred.isCompleted) {
                    val codeHint = response?.code?.let { " (HTTP $it)" }.orEmpty()
                    deferred.complete(Result.failure(IllegalStateException("${t.message ?: "连接失败"}$codeHint", t)))
                }
            }
        })

        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: run {
                ws.cancel()
                Result.failure(IllegalStateException("探测守护进程状态超时"))
            }
    }

    fun normalizeRemoteWsUrl(raw: String): Result<String> = runCatching {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "请先填写远程 PC 的 WebSocket 地址" }
        val wsUrl = when {
            trimmed.startsWith("wss://", ignoreCase = true) ||
                trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
            else -> "wss://$trimmed"
        }
        // Validate URL syntax eagerly via OkHttp Request.Builder
        Request.Builder().url(wsUrl).build()
        wsUrl
    }

    fun resetSequenceState() {
        lastSeenSeq.set(0L)
        highestDeliveredSeq.set(0L)
        lastDaemonPid = -1
        lastHello = null
        synchronized(specialToolCallKindsById) {
            specialToolCallKindsById.clear()
        }
    }

    fun connect(): Result<Unit> {
        val rt = readRuntimeJson().getOrElse { return Result.failure(it) }
        if (rt.daemonProtocolVersion != EXPECTED_DAEMON_PROTOCOL_VERSION) {
            return Result.failure(
                IllegalStateException(
                    "Protocol mismatch: daemon=${rt.daemonProtocolVersion}, expected=$EXPECTED_DAEMON_PROTOCOL_VERSION"
                )
            )
        }
        return openWebSocket(url = "ws://127.0.0.1:${rt.port}/", bearerToken = rt.token)
    }

    fun connectRemote(rawUrl: String, bearerToken: String): Result<Unit> {
        val url = normalizeRemoteWsUrl(rawUrl).getOrElse { return Result.failure(it) }
        val token = bearerToken.trim()
        if (token.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先填写远程 PC 的 Bearer Token"))
        }
        return openWebSocket(url = url, bearerToken = token)
    }

    private fun openWebSocket(url: String, bearerToken: String): Result<Unit> {
        disconnect()
        val gen = socketGeneration.incrementAndGet()
        val req = runCatching {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $bearerToken")
                .header("Origin", "app://agyd")
                .build()
        }.getOrElse { return Result.failure(it) }

        webSocket = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (socketGeneration.get() != gen) {
                    webSocket.close(1000, "stale_socket")
                    return
                }
                val seq = lastSeenSeq.get()
                val hello = buildJsonObject {
                    put("type", "client_hello")
                    put("daemon_protocol_version", EXPECTED_DAEMON_PROTOCOL_VERSION)
                    put("client_name", "agyd-android")
                    put("client_version", io.github.comicfly.agyd.BuildConfig.VERSION_NAME)
                    if (seq > 0L) put("last_seen_seq", seq)
                }.toString()
                webSocket.send(hello)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socketGeneration.get() != gen) return
                handleServerMessage(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socketGeneration.get() != gen) return
                _events.tryEmit(DaemonEvent.Disconnected(reason.ifBlank { "closed($code)" }))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socketGeneration.get() != gen) return
                val codeHint = response?.code?.let { " (HTTP $it)" }.orEmpty()
                _events.tryEmit(DaemonEvent.Disconnected((t.message ?: "connection failed") + codeHint))
            }
        })
        return Result.success(Unit)
    }

    fun disconnect() {
        socketGeneration.incrementAndGet()
        webSocket?.close(1000, "client_disconnect")
        webSocket = null
        synchronized(specialToolCallKindsById) {
            specialToolCallKindsById.clear()
        }
    }

    fun sendApprovalResponse(
        approvalId: String,
        approve: Boolean,
        selectedOptionId: String? = null,
        reason: String? = null
    ): Boolean {
        val payload = buildJsonObject {
            put("type", "approval_response")
            put("approval_id", approvalId)
            put("decision", if (approve) "approve_once" else "deny")
            if (selectedOptionId != null) put("selected_option_id", selectedOptionId)
            if (reason != null) put("reason", reason)
        }.toString()
        return webSocket?.send(payload) == true
    }

    fun sendSetPolicyMode(mode: String, sessionId: String? = null): Boolean {
        val payload = buildJsonObject {
            put("type", "set_policy_mode")
            put("mode", mode)
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }.toString()
        return webSocket?.send(payload) == true
    }

    fun sendEmergencyStop(forceKillGroup: Boolean = false, sessionId: String? = null): Boolean {
        val payload = buildJsonObject {
            put("type", "emergency_stop")
            put("request_id", "stop-${UUID.randomUUID()}")
            if (sessionId != null) put("session_id", sessionId)
            put("mode", if (forceKillGroup) "force_kill_process_group" else "cancel_turn")
        }.toString()
        return webSocket?.send(payload) == true
    }

    fun requestExportDiagnostics(): String? {
        val reqId = "diag-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "export_diagnostics")
            put("request_id", reqId)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun sendPromptText(
        sessionId: String?,
        text: String,
        workDir: String,
        model: String? = null,
        thoughtLevel: String? = null
    ): Boolean {
        val payload = buildJsonObject {
            put("type", "prompt")
            if (sessionId != null) put("session_id", sessionId)
            put("work_dir", workDir)
            put("text", text)
            model?.trim()?.takeIf { it.isNotEmpty() }?.let { put("model", it) }
            thoughtLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { put("thought_level", it) }
        }.toString()
        return webSocket?.send(payload) == true
    }

    fun requestSessionList(): String? {
        val reqId = "slist-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "session_list")
            put("request_id", reqId)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestSessionLoad(sessionId: String, workDir: String): String? {
        val reqId = "sload-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "session_load")
            put("request_id", reqId)
            put("session_id", sessionId)
            put("work_dir", workDir)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestSetSessionConfig(sessionId: String?, configId: String, value: String): String? {
        val reqId = "scfg-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "session_set_config")
            put("request_id", reqId)
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
            put("config_id", configId)
            put("value", value)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestAccountUsage(forceRefresh: Boolean = false): String? {
        val reqId = "usage-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "account_usage")
            put("request_id", reqId)
            put("force_refresh", forceRefresh)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestSessionUsage(sessionId: String? = null): String? {
        val reqId = "susage-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "session_usage")
            put("request_id", reqId)
            if (!sessionId.isNullOrBlank()) put("session_id", sessionId)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestMcpConfigApply(targetPath: String? = null): String? {
        val reqId = "mcpapply-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "mcp_config_apply")
            put("request_id", reqId)
            if (!targetPath.isNullOrBlank()) put("target_path", targetPath)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestWorkspaceList(workDir: String? = null, touchedPaths: List<String> = emptyList()): String? {
        val reqId = "wslist-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "workspace_list")
            put("request_id", reqId)
            if (!workDir.isNullOrBlank()) put("work_dir", workDir)
            if (touchedPaths.isNotEmpty()) {
                put("touched_paths", kotlinx.serialization.json.JsonArray(touchedPaths.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            }
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestWorkspaceRead(path: String, workDir: String? = null): String? {
        val reqId = "wsread-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "workspace_read")
            put("request_id", reqId)
            put("path", path)
            if (!workDir.isNullOrBlank()) put("work_dir", workDir)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestWorkspaceDirs(path: String? = null): String? {
        val reqId = "wsdirs-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "workspace_dirs")
            put("request_id", reqId)
            if (!path.isNullOrBlank()) put("path", path)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    fun requestWorkspaceMkdir(parentPath: String, folderName: String): String? {
        val reqId = "wsmkdir-${UUID.randomUUID()}"
        val payload = buildJsonObject {
            put("type", "workspace_mkdir")
            put("request_id", reqId)
            put("parent_path", parentPath)
            put("folder_name", folderName)
        }.toString()
        return if (webSocket?.send(payload) == true) reqId else null
    }

    private fun handleServerMessage(raw: String) {
        val obj = runCatching { AgydJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return
        val seq = obj["seq"]?.jsonPrimitive?.longOrNull ?: 0L
        if (seq > 0L) {
            // Strictly drop duplicate sequenced frames (e.g. overlapping replay_slice + live broadcast
            // on WebSocket reconnect) so TextDelta / ToolCallUpdate never render twice.
            var dropped = false
            while (true) {
                val prev = highestDeliveredSeq.get()
                if (seq <= prev) {
                    dropped = true
                    break
                }
                if (highestDeliveredSeq.compareAndSet(prev, seq)) {
                    break
                }
            }
            if (dropped) return
            lastSeenSeq.accumulateAndGet(seq) { cur, next -> maxOf(cur, next) }
        }

        when (type) {
            "server_hello" -> {
                val hello = runCatching { AgydJson.decodeFromString<ServerHello>(raw) }.getOrNull() ?: return
                lastHello = hello
                if (hello.pid > 0 && lastDaemonPid > 0 && hello.pid != lastDaemonPid) {
                    // Daemon restarted with a fresh seq counter; reset deduplication watermark.
                    highestDeliveredSeq.set(0L)
                    lastSeenSeq.set(0L)
                }
                if (hello.pid > 0) {
                    lastDaemonPid = hello.pid
                }
                // Only initialize lastSeenSeq from server_hello on a fresh connection (when no prior
                // watermark exists). During reconnect catch-up, keep lastSeenSeq at the last actually
                // delivered seq so a mid-replay drop can cleanly resume without skipping events.
                if (lastSeenSeq.get() == 0L && hello.latestSeq > 0L) {
                    lastSeenSeq.set(hello.latestSeq)
                }
                _events.tryEmit(DaemonEvent.Connected(hello))
            }
            "turn_status" -> {
                val turnJson = obj["active_turn"]?.toString() ?: return
                val activeTurn = runCatching { AgydJson.decodeFromString<ActiveTurnStatus>(turnJson) }.getOrNull() ?: return
                _events.tryEmit(DaemonEvent.TurnStatusUpdated(seq, activeTurn))
            }
            "approval_request" -> {
                val aprJson = obj["approval"]?.toString() ?: return
                val payload = runCatching { AgydJson.decodeFromString<ApprovalPayload>(aprJson) }.getOrNull() ?: return
                _events.tryEmit(DaemonEvent.ApprovalRequested(seq, payload))
            }
            "approval_resolved" -> {
                val id = obj["approval_id"]?.jsonPrimitive?.contentOrNull ?: return
                val outcome = obj["outcome"]?.jsonPrimitive?.contentOrNull ?: "denied"
                _events.tryEmit(DaemonEvent.ApprovalResolved(seq, id, outcome))
            }
            "tool_progress" -> {
                val sid = obj["session_id"]?.jsonPrimitive?.contentOrNull
                val callId = obj["call_id"]?.jsonPrimitive?.contentOrNull ?: ""
                val toolName = obj["tool_name"]?.jsonPrimitive?.contentOrNull ?: ""
                val stage = obj["stage"]?.jsonPrimitive?.contentOrNull ?: ""
                val overlay = obj["overlay"]?.let {
                    runCatching { AgydJson.decodeFromString<InputOverlayEvent>(it.toString()) }.getOrNull()
                }
                _events.tryEmit(DaemonEvent.ToolProgress(seq, callId, toolName, stage, overlay, sessionId = sid))
            }
            "emergency_stop_ack" -> {
                val stage = obj["stage"]?.jsonPrimitive?.contentOrNull ?: "settled"
                val settled = obj["settled"]?.jsonPrimitive?.booleanOrNull ?: true
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull
                _events.tryEmit(DaemonEvent.EmergencyStopAck(seq, stage, settled, msg))
            }
            "usage_update" -> {
                val sid = obj["session_id"]?.jsonPrimitive?.contentOrNull
                val ctx = obj["context_window"]?.let {
                    runCatching { AgydJson.decodeFromString<ContextWindowUsage>(it.toString()) }.getOrNull()
                }
                val turnUsage = obj["turn_usage"]?.let {
                    runCatching { AgydJson.decodeFromString<TurnUsage>(it.toString()) }.getOrNull()
                }
                val sessionUsage = obj["session_usage"]?.let {
                    runCatching { AgydJson.decodeFromString<SessionUsage>(it.toString()) }.getOrNull()
                }
                val source = obj["source"]?.jsonPrimitive?.contentOrNull
                _events.tryEmit(
                    DaemonEvent.UsageUpdated(
                        seq = seq,
                        contextWindow = ctx,
                        turnUsage = turnUsage,
                        sessionUsage = sessionUsage,
                        source = source,
                        sessionId = sid
                    )
                )
            }
            "rpc_result" -> {
                val rpc = obj["rpc"]?.jsonPrimitive?.contentOrNull
                val reqId = obj["request_id"]?.jsonPrimitive?.contentOrNull ?: ""
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false
                when (rpc) {
                    "export_diagnostics" -> {
                        _events.tryEmit(
                            DaemonEvent.DiagnosticsReady(
                                requestId = reqId,
                                ok = ok,
                                jsonPayload = obj["payload"]?.toString() ?: "{}"
                            )
                        )
                    }
                    "session_list" -> if (ok) {
                        val payloadObj = obj["payload"] as? JsonObject
                        val arr = payloadObj?.get("sessions") as? JsonArray
                        val list = arr?.mapNotNull { elem ->
                            val sObj = elem as? JsonObject ?: return@mapNotNull null
                            val sid = sObj["sessionId"]?.jsonPrimitive?.contentOrNull
                                ?: sObj["session_id"]?.jsonPrimitive?.contentOrNull
                                ?: return@mapNotNull null
                            val title = sObj["title"]?.jsonPrimitive?.contentOrNull
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() }
                                ?: sid.take(8)
                            val cwd = sObj["cwd"]?.jsonPrimitive?.contentOrNull
                            SessionSummary(
                                sessionId = sid,
                                title = title,
                                workDir = cwd,
                                updatedAtMs = 0L
                            )
                        }.orEmpty()
                        _events.tryEmit(DaemonEvent.SessionsLoaded(list))
                    }
                    "session_load" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        val sid = payloadObj?.get("session_id")?.jsonPrimitive?.contentOrNull
                            ?: payloadObj?.get("sessionId")?.jsonPrimitive?.contentOrNull
                        if (!sid.isNullOrBlank()) {
                            _events.tryEmit(DaemonEvent.SessionLoadCompleted(sid))
                        }
                    }
                    "workspace_list" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (ok && payloadObj != null) {
                            val wd = payloadObj["work_dir"]?.jsonPrimitive?.contentOrNull
                            val arr = payloadObj["artifacts"] as? JsonArray
                            val items = arr?.mapNotNull { elem ->
                                val itemObj = elem as? JsonObject ?: return@mapNotNull null
                                val name = itemObj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                val path = itemObj["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                WorkspaceArtifactItem(
                                    name = name,
                                    path = path,
                                    sizeBytes = itemObj["size_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                                    modifiedSec = itemObj["modified_sec"]?.jsonPrimitive?.longOrNull ?: 0L,
                                    isDirectory = itemObj["is_directory"]?.jsonPrimitive?.booleanOrNull ?: false
                                )
                            }.orEmpty()
                            _events.tryEmit(DaemonEvent.WorkspaceArtifactsLoaded(reqId, true, wd, items))
                        } else {
                            val err = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull ?: "工作区文件列表获取失败"
                            _events.tryEmit(DaemonEvent.WorkspaceArtifactsLoaded(reqId, false, null, emptyList(), err))
                        }
                    }
                    "workspace_read" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (ok && payloadObj != null) {
                            _events.tryEmit(
                                DaemonEvent.WorkspaceArtifactRead(
                                    requestId = reqId,
                                    ok = true,
                                    path = payloadObj["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                    isImage = payloadObj["is_image"]?.jsonPrimitive?.booleanOrNull ?: false,
                                    content = payloadObj["content"]?.jsonPrimitive?.contentOrNull,
                                    imageBase64 = payloadObj["image_base64"]?.jsonPrimitive?.contentOrNull
                                )
                            )
                        } else {
                            val err = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull ?: "文件读取失败"
                            _events.tryEmit(DaemonEvent.WorkspaceArtifactRead(reqId, false, error = err))
                        }
                    }
                    "workspace_dirs" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (ok && payloadObj != null) {
                            val curPath = payloadObj["current_path"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val parentPath = payloadObj["parent_path"]?.jsonPrimitive?.contentOrNull
                            val arr = payloadObj["entries"] as? JsonArray
                            val entries = arr?.mapNotNull { elem ->
                                val itemObj = elem as? JsonObject ?: return@mapNotNull null
                                val name = itemObj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                val path = itemObj["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                DirectoryEntry(name = name, path = path)
                            }.orEmpty()
                            _events.tryEmit(DaemonEvent.WorkspaceDirsLoaded(reqId, true, curPath, parentPath, entries))
                        } else {
                            val err = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull ?: "目录列表获取失败"
                            _events.tryEmit(DaemonEvent.WorkspaceDirsLoaded(reqId, false, error = err))
                        }
                    }
                    "workspace_mkdir" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (ok && payloadObj != null) {
                            val createdPath = payloadObj["path"]?.jsonPrimitive?.contentOrNull
                            _events.tryEmit(DaemonEvent.WorkspaceMkdirResult(reqId, true, path = createdPath))
                        } else {
                            val err = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull ?: "新建文件夹失败"
                            _events.tryEmit(DaemonEvent.WorkspaceMkdirResult(reqId, false, error = err))
                        }
                    }
                    "account_usage" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (ok && payloadObj != null) {
                            val supported = payloadObj["supported"]?.jsonPrimitive?.booleanOrNull ?: true
                            val authMode = payloadObj["auth_mode"]?.jsonPrimitive?.contentOrNull
                            val cached = payloadObj["cached"]?.jsonPrimitive?.booleanOrNull ?: false
                            val debounced = payloadObj["debounced"]?.jsonPrimitive?.booleanOrNull ?: false
                            val fetchedAtMs = payloadObj["fetched_at_ms"]?.jsonPrimitive?.longOrNull
                                ?: System.currentTimeMillis()
                            val quotaDesc = payloadObj["description"]?.jsonPrimitive?.contentOrNull
                            val groupsArr = payloadObj["groups"] as? JsonArray
                            val groups = groupsArr?.mapNotNull { gElem ->
                                val gObj = gElem as? JsonObject ?: return@mapNotNull null
                                val gName = gObj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                                val gDesc = gObj["description"]?.jsonPrimitive?.contentOrNull
                                val buckets = (gObj["buckets"] as? JsonArray)?.mapNotNull { bElem ->
                                    val bObj = bElem as? JsonObject ?: return@mapNotNull null
                                    val bId = bObj["id"]?.jsonPrimitive?.contentOrNull ?: ""
                                    val bName = bObj["name"]?.jsonPrimitive?.contentOrNull ?: bId
                                    val bWindow = bObj["window"]?.jsonPrimitive?.contentOrNull ?: ""
                                    val rem = bObj["remaining_fraction"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                                    val reset = bObj["reset_time"]?.jsonPrimitive?.contentOrNull
                                        ?.takeIf { isValidResetIso(it) }
                                    val bDesc = bObj["description"]?.jsonPrimitive?.contentOrNull
                                    val disabled = bObj["disabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                                    AccountQuotaBucket(
                                        id = bId,
                                        name = bName,
                                        window = bWindow,
                                        remainingFraction = rem.coerceIn(0.0, 1.0),
                                        resetTimeIso = reset,
                                        description = bDesc,
                                        disabled = disabled
                                    )
                                }.orEmpty()
                                AccountQuotaGroup(
                                    name = gName,
                                    description = gDesc,
                                    buckets = buckets
                                )
                            }.orEmpty()
                            _events.tryEmit(
                                DaemonEvent.AccountUsageResult(
                                    ok = true,
                                    quota = AccountQuotaState(
                                        description = quotaDesc,
                                        groups = groups,
                                        updatedAtMs = fetchedAtMs,
                                        supported = supported,
                                        authMode = authMode,
                                        cached = cached,
                                        debounced = debounced
                                    )
                                )
                            )
                        } else {
                            val rawErr = payloadObj?.get("error")?.jsonPrimitive?.contentOrNull
                                ?: "查询账号额度失败"
                            val friendlyErr = when {
                                rawErr.contains("not currently available in your location", ignoreCase = true) ||
                                    rawErr.contains("Eligibility check failed", ignoreCase = true) ->
                                    "当前网络/代理出口地区不受 Google Antigravity 支持（官方 agy 地区资格校验未通过）。请切换 VPN/代理节点至美、日、新、台等地区后点击刷新。\n\n原始信息：$rawErr"
                                rawErr.contains("timed out", ignoreCase = true) ->
                                    "查询额度超时（超过 20 秒未响应），请检查网络代理后点击刷新。"
                                else -> rawErr
                            }
                            _events.tryEmit(DaemonEvent.AccountUsageResult(ok = false, error = friendlyErr))
                        }
                    }
                    "mcp_config_apply" -> {
                        val payloadObj = obj["payload"] as? JsonObject
                        val msg = if (ok) {
                            val target = payloadObj?.get("target_path")?.jsonPrimitive?.contentOrNull
                            if (!target.isNullOrBlank()) "已同步内置 agyd MCP 至 $target" else "已同步内置 agyd MCP 配置"
                        } else {
                            payloadObj?.get("error")?.jsonPrimitive?.contentOrNull ?: "同步 MCP 配置失败"
                        }
                        _events.tryEmit(DaemonEvent.McpConfigApplied(ok = ok, message = msg))
                    }
                    "session_usage" -> if (ok) {
                        val payloadObj = obj["payload"] as? JsonObject
                        if (payloadObj != null) {
                            val sid = payloadObj["session_id"]?.jsonPrimitive?.contentOrNull
                            val ctx = payloadObj["context_window"]?.let {
                                runCatching { AgydJson.decodeFromString<ContextWindowUsage>(it.toString()) }.getOrNull()
                            }
                            val tu = payloadObj["turn_usage"]?.let {
                                runCatching { AgydJson.decodeFromString<TurnUsage>(it.toString()) }.getOrNull()
                            }
                            val su = payloadObj["session_usage"]?.let {
                                runCatching { AgydJson.decodeFromString<SessionUsage>(it.toString()) }.getOrNull()
                            }
                            if (ctx != null || tu != null || su != null) {
                                _events.tryEmit(
                                    DaemonEvent.UsageUpdated(
                                        seq = seq,
                                        contextWindow = ctx,
                                        turnUsage = tu,
                                        sessionUsage = su,
                                        source = "transcript_reconciled",
                                        sessionId = sid
                                    )
                                )
                            }
                        }
                    }
                }
            }
            "acp_frame" -> {
                val frameObj = obj["frame"] as? JsonObject ?: return
                val resultObj = frameObj["result"] as? JsonObject
                if (resultObj != null) {
                    val resultSid = resultObj["sessionId"]?.jsonPrimitive?.contentOrNull
                        ?: resultObj["session_id"]?.jsonPrimitive?.contentOrNull
                        ?: obj["session_id"]?.jsonPrimitive?.contentOrNull
                    parseSessionConfig(resultObj)?.let { cfg ->
                        _events.tryEmit(DaemonEvent.SessionConfigUpdated(cfg, sessionId = resultSid))
                    }
                }
                val params = frameObj["params"] as? JsonObject
                // Always prefer the inner ACP notification's sessionId over the daemon envelope's
                // previous active_session_id so session/load replay routes to the target session!
                val sid = params?.get("sessionId")?.jsonPrimitive?.contentOrNull
                    ?: obj["session_id"]?.jsonPrimitive?.contentOrNull
                val update = params?.get("update") as? JsonObject
                val updateKind = update?.get("sessionUpdate")?.jsonPrimitive?.contentOrNull
                when (updateKind) {
                    "config_option_update" -> {
                        parseSessionConfig(update)?.let { cfg ->
                            _events.tryEmit(DaemonEvent.SessionConfigUpdated(cfg, sessionId = sid))
                            return
                        }
                    }
                    "available_commands_update" -> {
                        val cmdsArr = (update["availableCommands"] as? JsonArray)
                            ?: (update["commands"] as? JsonArray)
                        if (cmdsArr != null) {
                            val cmds = cmdsArr.mapNotNull { elem ->
                                val cObj = elem as? JsonObject ?: return@mapNotNull null
                                val name = cObj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.removePrefix("/")
                                    ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                                val desc = cObj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                                SlashCommandInfo(name = name, description = desc, source = "agy")
                            }
                            if (cmds.isNotEmpty()) {
                                _events.tryEmit(DaemonEvent.AvailableCommandsUpdated(sid, cmds))
                                return
                            }
                        }
                    }
                    "usage_update" -> {
                        val used = update["used"]?.jsonPrimitive?.longOrNull
                            ?: update["usedTokens"]?.jsonPrimitive?.longOrNull
                        val size = update["size"]?.jsonPrimitive?.longOrNull
                            ?: update["maxTokens"]?.jsonPrimitive?.longOrNull
                        val cached = update["cachedTokens"]?.jsonPrimitive?.longOrNull
                            ?: update["cached_tokens"]?.jsonPrimitive?.longOrNull
                            ?: update["cacheReadTokens"]?.jsonPrimitive?.longOrNull
                            ?: update["cache_read_tokens"]?.jsonPrimitive?.longOrNull
                            ?: update["cachedReadTokens"]?.jsonPrimitive?.longOrNull
                        val total = update["totalTokens"]?.jsonPrimitive?.longOrNull
                            ?: update["total_tokens"]?.jsonPrimitive?.longOrNull
                        val (parsedGroups, parsedBreakdownTotal) = run {
                            val top = io.github.comicfly.agyd.data.remote.AntigravityRemoteClient
                                .parseTokenBreakdownJsonString(update.toString())
                            if (top.first.isNotEmpty()) {
                                top
                            } else {
                                val agMeta = (update["_meta"] as? JsonObject)?.get("antigravity") as? JsonObject
                                if (agMeta != null) {
                                    io.github.comicfly.agyd.data.remote.AntigravityRemoteClient
                                        .parseTokenBreakdownJsonString(agMeta.toString())
                                } else {
                                    emptyList<io.github.comicfly.agyd.data.protocol.ContextTokenGroup>() to null
                                }
                            }
                        }
                        if (used != null || size != null || cached != null || total != null || parsedGroups.isNotEmpty()) {
                            val ratio = if (used != null && size != null && size > 0L) {
                                used.toDouble() / size.toDouble()
                            } else {
                                null
                            }
                            _events.tryEmit(
                                DaemonEvent.UsageUpdated(
                                    seq = seq,
                                    contextWindow = ContextWindowUsage(
                                        usedTokens = used,
                                        maxTokens = size,
                                        fillRatio = ratio,
                                        cachedTokens = cached,
                                        totalTokens = total,
                                        tokenGroups = parsedGroups,
                                        breakdownTotalTokens = parsedBreakdownTotal
                                    ),
                                    source = "acp_live",
                                    sessionId = sid
                                )
                            )
                            return
                        }
                    }
                    "session_info_update" -> {
                        val title = update["title"]?.jsonPrimitive?.contentOrNull?.trim()
                        if (!sid.isNullOrBlank() && !title.isNullOrEmpty()) {
                            _events.tryEmit(DaemonEvent.SessionInfoUpdated(seq, sid, title))
                            return
                        }
                    }
                    "user_message_chunk" -> {
                        val contentElem = update["content"]
                        val userText = when (contentElem) {
                            is JsonObject -> contentElem["text"]?.jsonPrimitive?.contentOrNull
                            is JsonArray -> contentElem.mapNotNull { item ->
                                (item as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
                            }.joinToString("\n")
                            else -> null
                        } ?: update["text"]?.jsonPrimitive?.contentOrNull
                            ?: update["delta"]?.jsonPrimitive?.contentOrNull
                        if (!userText.isNullOrEmpty()) {
                            _events.tryEmit(DaemonEvent.UserMessageReplay(seq, sid, userText))
                            return
                        }
                    }
                    "agent_thought_chunk" -> {
                        val content = update["content"] as? JsonObject
                        val thoughtText = content?.get("text")?.jsonPrimitive?.contentOrNull
                            ?: update["delta"]?.jsonPrimitive?.contentOrNull
                            ?: update["text"]?.jsonPrimitive?.contentOrNull
                        if (!thoughtText.isNullOrEmpty()) {
                            _events.tryEmit(DaemonEvent.ThoughtDelta(seq, sid, thoughtText))
                            return
                        }
                    }
                    "plan" -> {
                        val parsed = parsePlanTodoUpdate(seq, sid, update)
                        if (parsed != null) {
                            _events.tryEmit(parsed)
                            return
                        }
                    }
                    "tool_call", "tool_call_update" -> {
                        val special = parseSpecialToolCallEvent(seq, sid, update)
                        if (special != null) {
                            _events.tryEmit(special)
                            return
                        }
                        if (isSuppressedSpecialToolCall(update)) {
                            return
                        }
                        val parsed = parseAcpToolCall(seq, sid, updateKind, update)
                        if (parsed != null) {
                            _events.tryEmit(parsed)
                            return
                        }
                    }
                    "compaction", "context_compaction", "session_compaction",
                    "compaction_started", "compaction_completed", "history_compacted" -> {
                        val phase = update["status"]?.jsonPrimitive?.contentOrNull
                            ?: update["phase"]?.jsonPrimitive?.contentOrNull
                            ?: when (updateKind) {
                                "compaction_started" -> "started"
                                "compaction_completed", "history_compacted" -> "completed"
                                else -> "completed"
                            }
                        val summary = update["summary"]?.jsonPrimitive?.contentOrNull
                            ?: update["message"]?.jsonPrimitive?.contentOrNull
                            ?: (update["content"] as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull
                        val beforeTokens = update["beforeTokens"]?.jsonPrimitive?.longOrNull
                            ?: update["before_tokens"]?.jsonPrimitive?.longOrNull
                        val afterTokens = update["afterTokens"]?.jsonPrimitive?.longOrNull
                            ?: update["after_tokens"]?.jsonPrimitive?.longOrNull
                        _events.tryEmit(
                            DaemonEvent.ContextCompaction(
                                seq = seq,
                                sessionId = sid,
                                phase = phase,
                                summary = summary,
                                beforeTokens = beforeTokens,
                                afterTokens = afterTokens
                            )
                        )
                        return
                    }
                }
                val delta = extractDeltaText(frameObj)
                if (!delta.isNullOrEmpty()) {
                    _events.tryEmit(DaemonEvent.TextDelta(seq, sid, delta))
                } else {
                    _events.tryEmit(DaemonEvent.RawAcpFrame(seq, frameObj))
                }
            }
            "error" -> {
                val code = obj["code"]?.jsonPrimitive?.contentOrNull ?: "unknown"
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull ?: "daemon error"
                val recoverable = obj["recoverable"]?.jsonPrimitive?.booleanOrNull ?: true
                _events.tryEmit(DaemonEvent.ErrorNotice(code, msg, recoverable))
            }
        }
    }

    private fun rememberSpecialToolCallKind(callId: String?, kind: String) {
        if (callId.isNullOrBlank()) return
        synchronized(specialToolCallKindsById) {
            specialToolCallKindsById[callId] = kind
            while (specialToolCallKindsById.size > 512) {
                val oldest = specialToolCallKindsById.keys.firstOrNull() ?: break
                specialToolCallKindsById.remove(oldest)
            }
        }
    }

    private fun lookupSpecialToolCallKind(callId: String?): String? {
        if (callId.isNullOrBlank()) return null
        return synchronized(specialToolCallKindsById) {
            specialToolCallKindsById[callId]
        }
    }

    private fun extractJsonArrayFlexible(elem: kotlinx.serialization.json.JsonElement?): JsonArray? {
        if (elem == null) return null
        if (elem is JsonArray) return elem
        if (elem is JsonObject) {
            for (k in listOf("steps", "todos", "items", "entries", "tasks")) {
                val nested = extractJsonArrayFlexible(elem[k])
                if (nested != null && nested.isNotEmpty()) return nested
            }
            return null
        }
        val str = (elem as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        if (str.startsWith("[")) {
            return runCatching { AgydJson.parseToJsonElement(str) as? JsonArray }.getOrNull()
        }
        if (str.startsWith("{")) {
            val nestedObj = runCatching { AgydJson.parseToJsonElement(str) as? JsonObject }.getOrNull()
            if (nestedObj != null) return extractJsonArrayFlexible(nestedObj)
        }
        if (str.startsWith("\"") && str.endsWith("\"")) {
            val unwrapped = runCatching {
                (AgydJson.parseToJsonElement(str) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()
            }.getOrNull()
            if (!unwrapped.isNullOrEmpty() && unwrapped.startsWith("[")) {
                return runCatching { AgydJson.parseToJsonElement(unwrapped) as? JsonArray }.getOrNull()
            }
        }
        return null
    }

    private fun extractTodoStepsFromJsonObject(obj: JsonObject?): List<TodoStepItem> {
        if (obj == null) return emptyList()
        for (key in listOf("entries", "steps", "todos", "items", "tasks", "plan", "todoList")) {
            val arr = extractJsonArrayFlexible(obj[key]) ?: continue
            val parsed = parseTodoStepsArray(arr)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    private fun parsePlanTodoUpdate(
        seq: Long,
        sid: String?,
        update: JsonObject
    ): DaemonEvent.TodoListUpdated? {
        val steps = extractTodoStepsFromJsonObject(update)
        if (steps.isEmpty()) return null
        val planTitle = (update["plan"] as? JsonObject)?.get("title")?.jsonPrimitive?.contentOrNull?.trim()
            ?: update["title"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: "任务清单"
        return DaemonEvent.TodoListUpdated(
            seq = seq,
            sessionId = sid,
            callId = "plan-${sid ?: "cur"}",
            title = planTitle.ifBlank { "任务清单" },
            steps = steps
        )
    }

    private fun detectSpecialToolKind(update: JsonObject, callId: String?): String? {
        val name = update["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { update["toolName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }
        val title = update["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val nameLow = name.lowercase()
        val shortName = nameLow.substringAfterLast(':')
        val titleLow = title.lowercase()

        val isTodoByName = shortName in setOf("update_steps", "todo_write", "todowrite", "update_todo", "write_todos") ||
            nameLow.contains("update_steps") ||
            nameLow.contains("todo_write") ||
            nameLow.contains("write_todos") ||
            titleLow.contains("update_steps") ||
            titleLow.contains("update steps") ||
            titleLow.contains("todo_write") ||
            titleLow.contains("todowrite") ||
            titleLow.contains("update_todo") ||
            titleLow.contains("update todo")
        if (isTodoByName) {
            rememberSpecialToolCallKind(callId, "todo")
            return "todo"
        }

        val isFocusByName = shortName == "update_focus" ||
            nameLow.contains("update_focus") ||
            titleLow.contains("update_focus") ||
            titleLow.contains("update focus")
        if (isFocusByName) {
            rememberSpecialToolCallKind(callId, "focus")
            return "focus"
        }

        return lookupSpecialToolCallKind(callId)
    }

    private fun isSuppressedSpecialToolCall(update: JsonObject): Boolean {
        val callId = update["toolCallId"]?.jsonPrimitive?.contentOrNull
            ?: update["callId"]?.jsonPrimitive?.contentOrNull
            ?: update["id"]?.jsonPrimitive?.contentOrNull
        return detectSpecialToolKind(update, callId) != null
    }

    private fun extractArgsJsonObject(update: JsonObject): JsonObject? {
        for (key in listOf("args", "rawInput", "arguments", "input")) {
            val elem = update[key] ?: continue
            if (elem is JsonObject) return elem
            val str = (elem as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim()
            if (!str.isNullOrEmpty() && str.startsWith("{")) {
                val parsed = runCatching { AgydJson.parseToJsonElement(str) as? JsonObject }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    private fun parseSpecialToolCallEvent(
        seq: Long,
        sid: String?,
        update: JsonObject
    ): DaemonEvent? {
        val callId = update["toolCallId"]?.jsonPrimitive?.contentOrNull
            ?: update["callId"]?.jsonPrimitive?.contentOrNull
            ?: update["id"]?.jsonPrimitive?.contentOrNull
            ?: "special-$seq"
        val argsObj = extractArgsJsonObject(update)
        var specialKind = detectSpecialToolKind(update, callId)

        // Structural fallback: when ACP omits tool name/title on tool_call_update, detect pure
        // {steps/todos/entries: [{title/content, status}]} payloads without shell/file fields.
        if (specialKind == null && argsObj != null) {
            val hasUnrelatedToolArgs = argsObj.containsKey("CommandLine") ||
                argsObj.containsKey("command") ||
                argsObj.containsKey("Path") ||
                argsObj.containsKey("path") ||
                argsObj.containsKey("Target") ||
                argsObj.containsKey("Content")
            if (!hasUnrelatedToolArgs && (argsObj.containsKey("steps") || argsObj.containsKey("todos") || argsObj.containsKey("entries"))) {
                val probed = extractTodoStepsFromJsonObject(argsObj)
                if (probed.isNotEmpty()) {
                    rememberSpecialToolCallKind(callId, "todo")
                    specialKind = "todo"
                }
            }
        }

        if (specialKind == "todo") {
            val steps = extractTodoStepsFromJsonObject(argsObj)
                .ifEmpty { extractTodoStepsFromJsonObject(update) }
            if (steps.isNotEmpty()) {
                return DaemonEvent.TodoListUpdated(
                    seq = seq,
                    sessionId = sid,
                    callId = callId,
                    title = "任务清单",
                    steps = steps
                )
            }
        }

        if (specialKind == "focus") {
            val focusText = argsObj?.get("focus")?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (focusText != null) {
                return DaemonEvent.FocusUpdated(seq = seq, sessionId = sid, focus = focusText)
            }
        }

        return null
    }

    internal fun parseAcpTodoOrFocusForTest(
        seq: Long,
        sid: String?,
        updateKind: String,
        update: JsonObject
    ): Pair<DaemonEvent?, Boolean> {
        if (updateKind == "plan") {
            val parsed = parsePlanTodoUpdate(seq, sid, update)
            return parsed to (parsed != null)
        }
        val special = parseSpecialToolCallEvent(seq, sid, update)
        if (special != null) return special to true
        return null to isSuppressedSpecialToolCall(update)
    }

    private fun normalizeTodoStatusString(raw: String?): String {
        val low = raw?.trim()?.lowercase().orEmpty()
        return when {
            low.contains("done") || low.contains("complet") || low.contains("finish") -> "done"
            low.contains("progress") || low.contains("running") || low.contains("active") -> "in_progress"
            low.contains("skip") || low.contains("cancel") -> "skipped"
            low.contains("fail") || low.contains("error") -> "failed"
            else -> "pending"
        }
    }

    private fun parseTodoStepsArray(arr: JsonArray): List<TodoStepItem> {
        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val stepTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["content"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["text"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["label"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["description"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["subject"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["task"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: obj["activeForm"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: return@mapNotNull null
            if (stepTitle.isEmpty()) return@mapNotNull null
            val rawStatus = obj["status"]?.jsonPrimitive?.contentOrNull
                ?: obj["state"]?.jsonPrimitive?.contentOrNull
                ?: obj["stepStatus"]?.jsonPrimitive?.contentOrNull
                ?: obj["todoStatus"]?.jsonPrimitive?.contentOrNull
            val status = if (!rawStatus.isNullOrBlank()) {
                normalizeTodoStatusString(rawStatus)
            } else if (obj["done"]?.jsonPrimitive?.booleanOrNull == true ||
                obj["completed"]?.jsonPrimitive?.booleanOrNull == true
            ) {
                "done"
            } else {
                "pending"
            }
            TodoStepItem(title = stepTitle, status = status)
        }
    }

    private fun parseAcpToolCall(
        seq: Long,
        sid: String?,
        updateKind: String,
        update: JsonObject
    ): DaemonEvent.AcpToolCall? {
        val callId = update["toolCallId"]?.jsonPrimitive?.contentOrNull
            ?: update["callId"]?.jsonPrimitive?.contentOrNull
            ?: update["id"]?.jsonPrimitive?.contentOrNull
            ?: "acp-tool-$seq"
        val rawTitle = update["title"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: update["toolName"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: update["name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: ""
        val rawKind = update["kind"]?.jsonPrimitive?.contentOrNull?.trim()
        val status = update["status"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: if (updateKind == "tool_call") "in_progress" else ""
        val rawInputElem = update["rawInput"] ?: update["arguments"] ?: update["input"]
        val rawInputObj = rawInputElem as? JsonObject
        val outputSummary = extractToolCallContentText(update["content"])
            ?: update["rawOutput"]?.let { formatJsonPreview(it) }?.takeIf { it.isNotBlank() }
        val locations = (update["locations"] as? JsonArray)?.mapNotNull { loc ->
            val locObj = loc as? JsonObject ?: return@mapNotNull null
            val path = locObj["path"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val line = locObj["line"]?.jsonPrimitive?.longOrNull
            if (line != null) "$path:$line" else path
        }.orEmpty()

        fun cleanArg(key: String): String? =
            rawInputObj?.get(key)?.jsonPrimitive?.contentOrNull
                ?.trim()
                ?.removeSurrounding("\"")
                ?.trim()
                ?.takeIf { it.isNotBlank() }

        val roleArg = cleanArg("Role") ?: cleanArg("role")
        val modelArg = cleanArg("Model") ?: cleanArg("model")
        val promptArg = cleanArg("Prompt") ?: cleanArg("prompt")
        val typeNameArg = cleanArg("TypeName") ?: cleanArg("typeName")
        val cmdArg = cleanArg("CommandLine") ?: cleanArg("command") ?: cleanArg("cmd")
        val toolSummaryArg = cleanArg("toolSummary") ?: cleanArg("description")
        val queryArg = cleanArg("query")
            ?: cleanArg("Query")
            ?: cleanArg("Pattern")
            ?: cleanArg("SearchTerm")
            ?: cleanArg("q")
        val pathArg = cleanArg("Path")
            ?: cleanArg("path")
            ?: cleanArg("TargetFile")
            ?: cleanArg("AbsolutePath")
            ?: cleanArg("file_path")
            ?: cleanArg("filePath")
        val contentArg = rawInputObj?.get("Content")?.jsonPrimitive?.contentOrNull
            ?: rawInputObj?.get("CodeContent")?.jsonPrimitive?.contentOrNull
            ?: rawInputObj?.get("content")?.jsonPrimitive?.contentOrNull
            ?: rawInputObj?.get("file_content")?.jsonPrimitive?.contentOrNull
        val hasEditsArg = rawInputObj != null && (
            rawInputObj.containsKey("Edits") ||
                rawInputObj.containsKey("edits") ||
                rawInputObj.containsKey("ReplacementChunks") ||
                rawInputObj.containsKey("Target") ||
                rawInputObj.containsKey("target") ||
                rawInputObj.containsKey("Replacement") ||
                rawInputObj.containsKey("replacement") ||
                rawInputObj.containsKey("TargetContent") ||
                rawInputObj.containsKey("ReplacementContent") ||
                rawInputObj.containsKey("old_string") ||
                rawInputObj.containsKey("new_string") ||
                rawInputObj.containsKey("oldString") ||
                rawInputObj.containsKey("newString") ||
                rawInputObj.containsKey("old_text") ||
                rawInputObj.containsKey("new_text")
            )

        val isSubagent = rawTitle.contains("subagent", ignoreCase = true) ||
            (roleArg != null && (promptArg != null || typeNameArg != null || modelArg != null)) ||
            (outputSummary?.contains("Created the following subagent", ignoreCase = true) == true)

        val rawTitleLower = rawTitle.lowercase()
        val isFileWriteCall = rawKind.equals("write", ignoreCase = true) ||
            rawKind.equals("create", ignoreCase = true) ||
            rawTitleLower.contains("write_file") ||
            rawTitleLower.contains("write_to_file") ||
            rawTitleLower.contains("create_file") ||
            (pathArg != null && contentArg != null && !hasEditsArg)
        val isFileEditCall = rawKind.equals("edit", ignoreCase = true) ||
            rawTitleLower.contains("edit_file") ||
            rawTitleLower.contains("replace_file") ||
            rawTitleLower.contains("multi_replace") ||
            rawTitleLower.contains("apply_patch") ||
            (pathArg != null && hasEditsArg)

        val resolvedLocations = if (locations.isNotEmpty()) {
            locations
        } else if (!pathArg.isNullOrBlank()) {
            listOf(pathArg)
        } else {
            emptyList()
        }

        val inputSummary = when {
            rawInputObj != null && (isFileWriteCall || isFileEditCall) ->
                formatFileToolInputPreview(rawInputObj, pathArg, contentArg)
            rawInputElem != null -> formatJsonPreview(rawInputElem)
            else -> null
        }?.takeIf { it.isNotBlank() }

        val isGenericTitle = rawTitle.isBlank() ||
            rawTitle.equals("other", ignoreCase = true) ||
            rawTitle.equals("tool", ignoreCase = true) ||
            rawTitle.equals("invoke_subagent", ignoreCase = true)

        val isSearchCall = rawKind.equals("search", ignoreCase = true) ||
            rawTitleLower.contains("search_web") ||
            rawTitleLower.contains("grep_search") ||
            rawTitleLower.contains("find_by_name") ||
            rawTitleLower == "search" ||
            (!isSubagent && !isFileWriteCall && !isFileEditCall && cmdArg == null && queryArg != null)

        val resolvedKind = when {
            isSubagent -> "subagent"
            isFileWriteCall -> "write"
            isFileEditCall -> "edit"
            isSearchCall -> "search"
            rawKind.equals("execute", ignoreCase = true) || cmdArg != null -> "execute"
            else -> rawKind
        }

        val resolvedTitle = when {
            isSubagent -> when {
                roleArg != null && modelArg != null -> "$roleArg · $modelArg"
                roleArg != null -> roleArg
                !isGenericTitle -> rawTitle
                else -> "Subagent"
            }
            isSearchCall && !queryArg.isNullOrBlank() -> "搜索 · ${queryArg.take(44)}"
            isGenericTitle && !toolSummaryArg.isNullOrBlank() -> toolSummaryArg
            isGenericTitle && !cmdArg.isNullOrBlank() -> cmdArg.lineSequence().firstOrNull()?.take(48) ?: "终端命令"
            isGenericTitle && !pathArg.isNullOrBlank() -> {
                val fn = pathArg.replace('\\', '/').substringAfterLast('/').ifBlank { pathArg }
                when {
                    isFileWriteCall -> "新建 $fn"
                    isFileEditCall -> "编辑 $fn"
                    else -> fn
                }
            }
            isGenericTitle && resolvedLocations.isNotEmpty() -> resolvedLocations.first().substringAfterLast('/')
            else -> rawTitle
        }

        return DaemonEvent.AcpToolCall(
            seq = seq,
            sessionId = sid,
            callId = callId,
            title = resolvedTitle,
            kind = resolvedKind,
            status = status,
            inputSummary = inputSummary,
            outputSummary = outputSummary,
            locations = resolvedLocations
        )
    }

    private fun countChangedLines(oldText: String?, newText: String?): Pair<Int, Int> {
        val oldLines = if (oldText.isNullOrEmpty()) emptyList() else oldText.replace("\r\n", "\n").lines()
        val newLines = if (newText.isNullOrEmpty()) emptyList() else newText.replace("\r\n", "\n").lines()
        if (oldLines.isEmpty() && newLines.isEmpty()) return 0 to 0
        var prefix = 0
        val minLen = minOf(oldLines.size, newLines.size)
        while (prefix < minLen && oldLines[prefix] == newLines[prefix]) prefix++
        var suffix = 0
        while (suffix < (minLen - prefix) &&
            oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
        ) suffix++
        val remCount = (oldLines.size - prefix - suffix).coerceAtLeast(0)
        val addCount = (newLines.size - prefix - suffix).coerceAtLeast(0)
        return addCount to remCount
    }

    private fun computeEditLineCounts(rawInputObj: JsonObject): Pair<Int, Int> {
        var added = 0
        var removed = 0
        val editsArr = rawInputObj["Edits"] as? JsonArray
            ?: rawInputObj["edits"] as? JsonArray
            ?: rawInputObj["ReplacementChunks"] as? JsonArray
        if (editsArr != null && editsArr.isNotEmpty()) {
            for (elem in editsArr) {
                val e = elem as? JsonObject ?: continue
                val t = e["Target"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["target"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["TargetContent"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["old_string"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["oldString"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["old_text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                val r = e["Replacement"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["replacement"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["ReplacementContent"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["new_string"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["newString"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?: e["new_text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                val (a, d) = countChangedLines(t, r)
                added += a
                removed += d
            }
        } else {
            val t = rawInputObj["Target"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["target"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["TargetContent"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["old_string"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["oldString"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["old_text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
            val r = rawInputObj["Replacement"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["replacement"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["ReplacementContent"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["new_string"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["newString"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?: rawInputObj["new_text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
            val (a, d) = countChangedLines(t, r)
            added += a
            removed += d
        }
        return added to removed
    }

    private fun formatFileToolInputPreview(
        rawInputObj: JsonObject,
        pathArg: String?,
        contentArg: String?
    ): String {
        val raw = rawInputObj.toString()
        if (raw.length <= 4000) return raw
        val (computedAdded, computedRemoved) = if (contentArg == null) computeEditLineCounts(rawInputObj) else (0 to 0)
        fun firstStr(obj: JsonObject, vararg keys: String): String? =
            keys.firstNotNullOfOrNull { k -> obj[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() } }
        return buildJsonObject {
            if (!pathArg.isNullOrBlank()) put("Path", pathArg)
            rawInputObj["Overwrite"]?.jsonPrimitive?.booleanOrNull?.let { put("Overwrite", it) }
            rawInputObj["Append"]?.jsonPrimitive?.booleanOrNull?.let { put("Append", it) }
            if (contentArg != null) {
                val allLines = contentArg.lines()
                put("ContentLineCount", allLines.size)
                val snippet = allLines.take(120).joinToString("\n").take(3500)
                put("Content", snippet)
            } else {
                if (computedAdded > 0) put("AddedLines", computedAdded)
                if (computedRemoved > 0) put("RemovedLines", computedRemoved)
                firstStr(rawInputObj, "Target", "target", "TargetContent", "old_string", "oldString", "old_text")
                    ?.let { put("Target", it.take(1200)) }
                firstStr(rawInputObj, "Replacement", "replacement", "ReplacementContent", "new_string", "newString", "new_text")
                    ?.let { put("Replacement", it.take(1200)) }
                val editsArr = rawInputObj["Edits"] as? JsonArray
                    ?: rawInputObj["edits"] as? JsonArray
                    ?: rawInputObj["ReplacementChunks"] as? JsonArray
                if (editsArr != null) {
                    val trimmedEdits = kotlinx.serialization.json.buildJsonArray {
                        editsArr.take(8).forEach { elem ->
                            val e = elem as? JsonObject ?: return@forEach
                            val t = firstStr(e, "Target", "target", "TargetContent", "old_string", "oldString", "old_text")
                                ?.lines()?.take(24)?.joinToString("\n")?.take(750)
                            val r = firstStr(e, "Replacement", "replacement", "ReplacementContent", "new_string", "newString", "new_text")
                                ?.lines()?.take(24)?.joinToString("\n")?.take(750)
                            add(buildJsonObject {
                                if (!t.isNullOrBlank()) put("Target", t)
                                if (!r.isNullOrBlank()) put("Replacement", r)
                            })
                        }
                    }
                    put("Edits", trimmedEdits)
                }
            }
        }.toString()
    }

    private fun extractToolCallContentText(contentElem: kotlinx.serialization.json.JsonElement?): String? {
        val arr = contentElem as? JsonArray ?: return null
        val parts = arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "content" -> {
                    val inner = obj["content"] as? JsonObject
                    inner?.get("text")?.jsonPrimitive?.contentOrNull
                }
                "diff" -> {
                    val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: "diff"
                    val oldText = obj["oldText"]?.jsonPrimitive?.contentOrNull
                    val newText = obj["newText"]?.jsonPrimitive?.contentOrNull
                    buildUnifiedDiffPreview(path, oldText, newText)
                }
                "terminal" -> {
                    val termId = obj["terminalId"]?.jsonPrimitive?.contentOrNull
                    termId?.let { "终端输出 ($it)" }
                }
                else -> obj["text"]?.jsonPrimitive?.contentOrNull
            }
        }.filter { it.isNotBlank() }
        return parts.joinToString("\n").take(5000).takeIf { it.isNotBlank() }
    }

    private fun buildUnifiedDiffPreview(path: String, oldText: String?, newText: String?): String {
        if (oldText.isNullOrEmpty() && !newText.isNullOrEmpty()) {
            val newLines = newText.lines()
            return buildString {
                append("创建文件: ").append(path).append(" (+").append(newLines.size).append("/-0)\n")
                newLines.take(120).forEach { line ->
                    append('+').append(line).append('\n')
                }
            }.trimEnd()
        }
        if (oldText != null && newText != null) {
            val oldLines = oldText.lines()
            val newLines = newText.lines()
            var prefix = 0
            val minLen = minOf(oldLines.size, newLines.size)
            while (prefix < minLen && oldLines[prefix] == newLines[prefix]) {
                prefix++
            }
            var suffix = 0
            while (suffix < (minLen - prefix) &&
                oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
            ) {
                suffix++
            }
            val removedSlice = oldLines.subList(prefix, oldLines.size - suffix)
            val addedSlice = newLines.subList(prefix, newLines.size - suffix)
            return buildString {
                append("修改文件: ").append(path)
                    .append(" (+").append(addedSlice.size)
                    .append("/-").append(removedSlice.size).append(")\n")
                if (removedSlice.isNotEmpty() || addedSlice.isNotEmpty()) {
                    append("@@ L").append(prefix + 1).append(" @@\n")
                    removedSlice.take(60).forEach { append('-').append(it).append('\n') }
                    addedSlice.take(60).forEach { append('+').append(it).append('\n') }
                }
            }.trimEnd()
        }
        return "修改文件: $path"
    }

    private fun formatJsonPreview(elem: kotlinx.serialization.json.JsonElement): String {
        val raw = when (elem) {
            is kotlinx.serialization.json.JsonPrimitive -> elem.contentOrNull ?: elem.toString()
            else -> elem.toString()
        }
        return if (raw.length > 2000) raw.take(2000) + "…" else raw
    }

    private fun parseSessionConfig(obj: JsonObject): SessionConfigState? {
        var currentModelValue: String? = null
        var currentModelName: String? = null
        var availableModels = emptyList<ModelChoice>()
        var currentThoughtLevel: String? = null
        var availableThoughtLevels = emptyList<ModelChoice>()

        val configOptions = obj["configOptions"] as? JsonArray
        if (configOptions != null) {
            for (elem in configOptions) {
                val opt = elem as? JsonObject ?: continue
                val id = opt["id"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val category = opt["category"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val currentVal = opt["currentValue"]?.jsonPrimitive?.contentOrNull
                val choices = (opt["options"] as? JsonArray)?.mapNotNull { c ->
                    val cObj = c as? JsonObject ?: return@mapNotNull null
                    val v = cObj["value"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val n = cObj["name"]?.jsonPrimitive?.contentOrNull ?: v
                    val g = cObj["group"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ModelChoice(value = v, name = n, group = g)
                }.orEmpty()

                when {
                    id == "model" || category == "model" -> {
                        if (currentVal != null) currentModelValue = currentVal
                        if (choices.isNotEmpty()) availableModels = choices
                        currentModelName = choices.firstOrNull { it.value == currentVal }?.name ?: currentVal
                    }
                    id == "thought_level" || category == "thought_level" -> {
                        if (currentVal != null) currentThoughtLevel = currentVal
                        if (choices.isNotEmpty()) availableThoughtLevels = choices
                    }
                }
            }
        }

        if (availableModels.isEmpty() || currentModelValue == null) {
            val modelsObj = obj["models"] as? JsonObject
            if (modelsObj != null) {
                val curId = modelsObj["currentModelId"]?.jsonPrimitive?.contentOrNull
                val avail = (modelsObj["availableModels"] as? JsonArray)?.mapNotNull { m ->
                    val mObj = m as? JsonObject ?: return@mapNotNull null
                    val mid = mObj["modelId"]?.jsonPrimitive?.contentOrNull
                        ?: mObj["id"]?.jsonPrimitive?.contentOrNull
                        ?: return@mapNotNull null
                    val mname = mObj["name"]?.jsonPrimitive?.contentOrNull ?: mid
                    ModelChoice(value = mid, name = mname)
                }.orEmpty()
                if (availableModels.isEmpty() && avail.isNotEmpty()) {
                    availableModels = avail
                }
                if (currentModelValue == null && curId != null) {
                    currentModelValue = curId
                    currentModelName = avail.firstOrNull { it.value == curId }?.name ?: curId
                }
            }
        }

        if (
            currentModelValue == null &&
            availableModels.isEmpty() &&
            currentThoughtLevel == null &&
            availableThoughtLevels.isEmpty()
        ) {
            return null
        }

        return SessionConfigState(
            currentModelValue = currentModelValue,
            currentModelName = currentModelName,
            availableModels = availableModels,
            currentThoughtLevel = currentThoughtLevel,
            availableThoughtLevels = availableThoughtLevels
        )
    }

    private fun extractDeltaText(frame: JsonObject): String? {
        val params = frame["params"] as? JsonObject ?: return null
        val update = params["update"] as? JsonObject ?: params
        val updateKind = update["sessionUpdate"]?.jsonPrimitive?.contentOrNull
        if (updateKind != null && updateKind != "agent_message_chunk") {
            return null
        }
        val content = update["content"] as? JsonObject
        return content?.get("text")?.jsonPrimitive?.contentOrNull
            ?: update["delta"]?.jsonPrimitive?.contentOrNull
            ?: update["text"]?.jsonPrimitive?.contentOrNull
    }

    private fun isValidResetIso(iso: String): Boolean {
        val trimmed = iso.trim()
        val year = trimmed.take(4).toIntOrNull() ?: return false
        return year >= 2000
    }

    /**
     * One-shot WebSocket RPC to fetch per-session daily token heatmap buckets from the paired
     * Remote PC daemon (`token_heatmap`). Works regardless of whether the main WS connection is
     * currently in ON_DEVICE or REMOTE_PC mode.
     */
    suspend fun fetchRemotePcTokenHeatmap(
        rawUrl: String,
        bearerToken: String,
        rangeDays: Int,
        tzOffsetMinutes: Int = java.time.ZonedDateTime.now().offset.totalSeconds / 60,
        timeoutMs: Long = 20_000L
    ): Result<Pair<Map<String, Map<String, io.github.comicfly.agyd.data.usage.DailyTokenBucket>>, Int>> {
        val url = normalizeRemoteWsUrl(rawUrl).getOrElse { return Result.failure(it) }
        val token = bearerToken.trim()
        if (token.isEmpty()) {
            return Result.failure(IllegalArgumentException("尚未配置远程 PC 的 Bearer Token"))
        }
        val reqId = "req-hm-${UUID.randomUUID().toString().take(8)}"
        val deferred = CompletableDeferred<Result<Pair<Map<String, Map<String, io.github.comicfly.agyd.data.usage.DailyTokenBucket>>, Int>>>()

        val req = runCatching {
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("Origin", "app://agyd")
                .build()
        }.getOrElse { return Result.failure(it) }

        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = buildJsonObject {
                    put("type", "client_hello")
                    put("daemon_protocol_version", EXPECTED_DAEMON_PROTOCOL_VERSION)
                    put("client_name", "agyd-android-heatmap")
                    put("client_version", io.github.comicfly.agyd.BuildConfig.VERSION_NAME)
                    put("resume_from_seq", 0)
                    put("max_replay", 0)
                }
                webSocket.send(hello.toString())
                val cmd = buildJsonObject {
                    put("type", "token_heatmap")
                    put("request_id", reqId)
                    put("range_days", rangeDays.coerceIn(7, 730))
                    put("tz_offset_minutes", tzOffsetMinutes)
                }
                webSocket.send(cmd.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (deferred.isCompleted) return
                val obj = runCatching { AgydJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return
                if ((type == "rpc_result" || type == "command_result") && obj["request_id"]?.jsonPrimitive?.contentOrNull == reqId) {
                    val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                    val payload = obj["payload"] as? JsonObject
                    if (!ok || payload == null) {
                        val err = payload?.get("error")?.jsonPrimitive?.contentOrNull ?: "读取远程 PC 热力图失败"
                        deferred.complete(Result.failure(IllegalStateException(err)))
                        webSocket.close(1000, "done")
                        return
                    }
                    val scanned = payload["scanned_sessions"]?.jsonPrimitive?.intOrNull ?: 0
                    val sessionsArr = payload["sessions"] as? JsonArray
                    val bySession = linkedMapOf<String, Map<String, io.github.comicfly.agyd.data.usage.DailyTokenBucket>>()
                    sessionsArr?.forEach { sElem ->
                        val sObj = sElem as? JsonObject ?: return@forEach
                        val sid = sObj["session_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (sid.isEmpty()) return@forEach
                        val daysArr = sObj["days"] as? JsonArray ?: return@forEach
                        val dayMap = linkedMapOf<String, io.github.comicfly.agyd.data.usage.DailyTokenBucket>()
                        daysArr.forEach { dElem ->
                            val dObj = dElem as? JsonObject ?: return@forEach
                            val dateIso = dObj["date_iso"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val epochDay = dObj["epoch_day"]?.jsonPrimitive?.longOrNull ?: return@forEach
                            if (dateIso.isEmpty()) return@forEach
                            val modelsMap = linkedMapOf<String, io.github.comicfly.agyd.data.usage.DailyModelBreakdown>()
                            (dObj["by_model"] as? JsonArray)?.forEach { mElem ->
                                val mObj = mElem as? JsonObject ?: return@forEach
                                val model = mObj["model"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                                if (model.isEmpty()) return@forEach
                                modelsMap[model] = io.github.comicfly.agyd.data.usage.DailyModelBreakdown(
                                    model = model,
                                    uncachedInputTokens = mObj["uncached_input_tokens"]?.jsonPrimitive?.longOrNull,
                                    cacheReadTokens = mObj["cache_read_tokens"]?.jsonPrimitive?.longOrNull,
                                    cacheWriteTokens = mObj["cache_write_tokens"]?.jsonPrimitive?.longOrNull,
                                    outputTokens = mObj["output_tokens"]?.jsonPrimitive?.longOrNull,
                                    thinkingTokens = mObj["thinking_tokens"]?.jsonPrimitive?.longOrNull
                                )
                            }
                            dayMap[dateIso] = io.github.comicfly.agyd.data.usage.DailyTokenBucket(
                                dateIso = dateIso,
                                epochDay = epochDay,
                                uncachedInputTokens = dObj["uncached_input_tokens"]?.jsonPrimitive?.longOrNull,
                                cacheReadTokens = dObj["cache_read_tokens"]?.jsonPrimitive?.longOrNull,
                                cacheWriteTokens = dObj["cache_write_tokens"]?.jsonPrimitive?.longOrNull,
                                outputTokens = dObj["output_tokens"]?.jsonPrimitive?.longOrNull,
                                thinkingTokens = dObj["thinking_tokens"]?.jsonPrimitive?.longOrNull,
                                turnCount = dObj["turn_count"]?.jsonPrimitive?.intOrNull ?: 0,
                                stepCount = dObj["step_count"]?.jsonPrimitive?.intOrNull ?: 0,
                                sessionIds = setOf(sid),
                                byModel = modelsMap
                            )
                        }
                        if (dayMap.isNotEmpty()) {
                            bySession[sid] = dayMap
                        }
                    }
                    deferred.complete(Result.success(bySession to scanned.coerceAtLeast(bySession.size)))
                    webSocket.close(1000, "done")
                } else if (type == "error") {
                    val msg = obj["message"]?.jsonPrimitive?.contentOrNull ?: "远程 PC 连接错误"
                    deferred.complete(Result.failure(IllegalStateException(msg)))
                    webSocket.close(1000, "error")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!deferred.isCompleted) {
                    deferred.complete(Result.failure(IllegalStateException(t.message ?: "无法连接远程 PC")))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!deferred.isCompleted) {
                    deferred.complete(Result.failure(IllegalStateException(reason.ifBlank { "远程 PC 连接已关闭" })))
                }
            }
        })

        return try {
            kotlinx.coroutines.withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            ws.cancel()
            Result.failure(IllegalStateException("拉取远程 PC 热力图超时"))
        }
    }
}
