package io.github.comicfly.agyd.data.runtime

import io.github.comicfly.agyd.data.protocol.AgydJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

enum class McpServerHealth {
    CONNECTED,
    ERROR,
    DISABLED,
    CHECKING,
    UNKNOWN
}

data class McpProbeResult(
    val health: McpServerHealth,
    val tools: List<McpDiscoveredToolInfo> = emptyList(),
    val errorSummary: String? = null,
    val remediationHint: String? = null,
    val httpStatusCode: Int? = null
)

data class McpConfigServerEntry(
    val name: String,
    val type: String,
    val command: String? = null,
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val disabled: Boolean = false
)

object McpProbeHelper {
    const val MCP_PROTOCOL_VERSION = "2025-03-26"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val HEADER_NAME_REGEX = Regex("^[!#\$%&'*+\\-.^_`|~0-9A-Za-z]+$")

    private val REDACTION_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("(?i)(authorization\\s*[:=]\\s*(?:bearer|basic)\\s+)[^\\s\"',;]+") to "$1[REDACTED]",
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}") to "$1[REDACTED]",
        Regex("(?i)((?:x-api-key|api[-_]?key|token|secret|password|cookie)\\s*[:=]\\s*)[^\\s\"',;]+") to "$1[REDACTED]",
        Regex("\\b(ghp_[A-Za-z0-9]{16,}|gho_[A-Za-z0-9]{16,}|sk-[A-Za-z0-9_-]{12,}|AIza[0-9A-Za-z_-]{20,})") to "[REDACTED]"
    )

    fun redactSensitiveText(raw: String?, maxChars: Int = 240): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        var sanitized = trimmed
            .replace("\r\n", " ")
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(Regex("\\s{2,}"), " ")
        for ((regex, replacement) in REDACTION_PATTERNS) {
            sanitized = regex.replace(sanitized, replacement)
        }
        return if (sanitized.length > maxChars) {
            sanitized.take(maxChars - 1) + "…"
        } else {
            sanitized
        }
    }

    /**
     * Parses optional Bearer token + newline-separated `Header-Name: value` lines into a validated
     * header map. Rejects invalid RFC 7230 header names and CR/LF header injection.
     */
    fun parseCustomHeaders(
        rawLines: String,
        bearerToken: String = ""
    ): Result<Map<String, String>> {
        val result = LinkedHashMap<String, String>()
        val cleanToken = bearerToken.trim()
        if (cleanToken.isNotEmpty()) {
            if (cleanToken.contains('\r') || cleanToken.contains('\n')) {
                return Result.failure(IllegalArgumentException("Bearer Token 不能包含换行符"))
            }
            val authVal = if (cleanToken.startsWith("Bearer ", ignoreCase = true)) {
                cleanToken
            } else {
                "Bearer $cleanToken"
            }
            result["Authorization"] = authVal
        }

        val lines = rawLines.lines()
        for ((idx, rawLine) in lines.withIndex()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val sep = line.indexOf(':')
            if (sep <= 0) {
                return Result.failure(
                    IllegalArgumentException("第 ${idx + 1} 行请求头格式无效，请使用 Key: Value")
                )
            }
            val key = line.substring(0, sep).trim()
            val value = line.substring(sep + 1).trim()
            if (!HEADER_NAME_REGEX.matches(key)) {
                return Result.failure(
                    IllegalArgumentException("请求头名称不合法：$key")
                )
            }
            if (value.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException("请求头 $key 的值不能为空")
                )
            }
            if (value.contains('\r') || value.contains('\n')) {
                return Result.failure(
                    IllegalArgumentException("请求头 $key 的值不能包含换行符")
                )
            }
            // Replace any existing key differing only by case.
            val existingKey = result.keys.firstOrNull { it.equals(key, ignoreCase = true) }
            if (existingKey != null && existingKey != key) {
                result.remove(existingKey)
            }
            result[key] = value
        }
        return Result.success(result)
    }

    /**
     * Parses `mcp_config.json` and extracts per-server entries (`command`/`args`/`env`/`url`/`headers`).
     */
    fun extractMcpServerEntries(mcpConfigJson: String): Map<String, McpConfigServerEntry> {
        val root = runCatching { AgydJson.parseToJsonElement(mcpConfigJson).jsonObject }.getOrNull()
            ?: return emptyMap()
        val serversObj = root["mcpServers"] as? JsonObject ?: return emptyMap()
        val entries = LinkedHashMap<String, McpConfigServerEntry>()
        for ((name, elem) in serversObj) {
            val obj = elem as? JsonObject ?: continue
            val command = obj["command"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val url = (obj["url"] ?: obj["serverUrl"] ?: obj["httpUrl"])
                ?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val explicitType = obj["type"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            val type = when {
                explicitType == "http" || explicitType == "sse" || explicitType == "streamable-http" -> "http"
                explicitType == "stdio" -> "stdio"
                url != null -> "http"
                else -> "stdio"
            }
            val args = (obj["args"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val env = (obj["env"] as? JsonObject)?.mapNotNull { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { k to it }
            }?.toMap().orEmpty()
            val headers = (obj["headers"] as? JsonObject)?.mapNotNull { (k, v) ->
                v.jsonPrimitive.contentOrNull?.let { k to it }
            }?.toMap().orEmpty()
            val disabled = obj["disabled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
            entries[name] = McpConfigServerEntry(
                name = name,
                type = type,
                command = command,
                args = args,
                env = env,
                url = url,
                headers = headers,
                disabled = disabled
            )
        }
        return entries
    }

    /**
     * Merges custom HTTP headers into an existing `mcp_config.json` string for `serverName`,
     * preserving all unrelated top-level keys and other `mcpServers` entries.
     */
    fun mergeMcpConfigHeaders(
        existingJson: String,
        serverName: String,
        url: String,
        headers: Map<String, String>
    ): String {
        val rootMap = runCatching {
            AgydJson.parseToJsonElement(existingJson).jsonObject.toMutableMap()
        }.getOrElse { LinkedHashMap() }

        val serversMap = (rootMap["mcpServers"] as? JsonObject)
            ?.toMutableMap()
            ?: LinkedHashMap()

        val existingEntry = (serversMap[serverName] as? JsonObject)
            ?.toMutableMap()
            ?: LinkedHashMap()

        if (url.isNotBlank()) {
            existingEntry["url"] = JsonPrimitive(url.trim())
        }
        if (headers.isNotEmpty()) {
            existingEntry["headers"] = buildJsonObject {
                headers.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            }
        } else {
            existingEntry.remove("headers")
        }

        serversMap[serverName] = JsonObject(existingEntry)
        rootMap["mcpServers"] = JsonObject(serversMap)
        return AgydJson.encodeToString(JsonObject.serializer(), JsonObject(rootMap)) + "\n"
    }

    /**
     * Builds the standard 3-line NDJSON MCP handshake sent over stdio (`initialize` -> `initialized` -> `tools/list`).
     */
    fun buildStdioHandshakeInput(): String {
        val initReq = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"$MCP_PROTOCOL_VERSION","capabilities":{},"clientInfo":{"name":"agyd","version":"1.0"}}}"""
        val initNotif = """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}"""
        val listReq = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""
        return "$initReq\n$initNotif\n$listReq\n"
    }

    /**
     * Evaluates the captured stdout/stderr/exitCode from a dropped-UID stdio MCP handshake probe.
     */
    fun evaluateStdioProbeOutput(
        exitCode: Int?,
        stdout: String,
        stderr: String,
        command: String,
        dropUid: Int = 2000,
        timedOut: Boolean = false
    ): McpProbeResult {
        var initSucceeded = false
        var toolsList: List<McpDiscoveredToolInfo>? = null
        var rpcError: String? = null

        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("{")) continue
            val obj = runCatching { AgydJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
            val id = obj["id"]?.jsonPrimitive?.contentOrNull
            val errObj = obj["error"] as? JsonObject
            if (errObj != null) {
                val msg = errObj["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val code = errObj["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                rpcError = redactSensitiveText("JSON-RPC 错误 ($code): $msg")
                continue
            }
            val resultObj = obj["result"] as? JsonObject ?: continue
            if (id == "1" || resultObj.containsKey("protocolVersion") || resultObj.containsKey("serverInfo")) {
                initSucceeded = true
            }
            if (id == "2" || resultObj.containsKey("tools")) {
                toolsList = parseToolsArray(resultObj["tools"])
            }
        }

        if (initSucceeded && toolsList != null) {
            return McpProbeResult(
                health = McpServerHealth.CONNECTED,
                tools = toolsList.sortedBy { it.name }
            )
        }

        if (rpcError != null) {
            return McpProbeResult(
                health = McpServerHealth.ERROR,
                errorSummary = rpcError,
                remediationHint = "请检查 MCP 服务的协议版本与启动参数。"
            )
        }

        val (summary, hint) = classifyStdioFailure(
            exitCode = exitCode,
            stderr = stderr,
            command = command,
            dropUid = dropUid,
            timedOut = timedOut
        )
        return McpProbeResult(
            health = McpServerHealth.ERROR,
            errorSummary = summary,
            remediationHint = hint
        )
    }

    fun classifyStdioFailure(
        exitCode: Int?,
        stderr: String,
        command: String,
        dropUid: Int = 2000,
        timedOut: Boolean = false
    ): Pair<String, String?> {
        val cleanErr = redactSensitiveText(stderr)
        val lower = cleanErr.lowercase()

        if (timedOut || exitCode == 124) {
            return "MCP 握手超时" to "服务启动后未在时限内响应 initialize / tools/list，请检查命令参数或日志输出是否污染 stdout。"
        }

        val isPermissionDenied = exitCode == 126 ||
            lower.contains("permission denied") ||
            lower.contains("eacces") ||
            lower.contains("operation not permitted")
        if (isPermissionDenied) {
            val detail = if (cleanErr.isNotEmpty()) {
                "$cleanErr (exit=${exitCode ?: 126})"
            } else {
                "Permission denied (exit=${exitCode ?: 126})"
            }
            return detail to "当前以 UID $dropUid 降权运行，无法访问受限目录或可执行文件；请将可执行文件迁移到目标 UID 可访问路径，或改用本地 HTTP MCP 网关。"
        }

        val isNotFound = exitCode == 127 ||
            lower.contains("not found") ||
            lower.contains("no such file")
        if (isNotFound) {
            val detail = if (cleanErr.isNotEmpty()) {
                "$cleanErr (exit=${exitCode ?: 127})"
            } else {
                "可执行文件不存在 (exit=${exitCode ?: 127})"
            }
            return detail to "请检查命令路径 `$command` 是否存在且已赋予可执行权限。"
        }

        val summary = when {
            cleanErr.isNotEmpty() && exitCode != null -> "$cleanErr (exit=$exitCode)"
            cleanErr.isNotEmpty() -> cleanErr
            exitCode != null && exitCode != 0 -> "进程异常退出 (exit=$exitCode)"
            else -> "未收到有效的 MCP 握手响应"
        }
        return summary to "请确认该命令以 MCP stdio 模式运行，且未向 stdout 输出非 JSON-RPC 日志。"
    }

    fun classifyHttpFailure(
        statusCode: Int? = null,
        throwable: Throwable? = null,
        responseBody: String? = null
    ): Pair<String, String?> {
        if (statusCode != null) {
            val bodyHint = redactSensitiveText(responseBody, maxChars = 120)
            return when (statusCode) {
                401 -> "未授权 (HTTP 401)" to "请填写正确的 Bearer Token 或自定义鉴权请求头。"
                403 -> "拒绝访问 (HTTP 403)" to "凭据有效但权限不足，请检查令牌作用域或服务端访问策略。"
                404, 405 -> "端点不可用 (HTTP $statusCode)" to "请确认填写的是完整的 MCP Streamable HTTP 端点 URL。"
                in 500..599 -> {
                    val msg = if (bodyHint.isNotEmpty()) "服务端错误 (HTTP $statusCode): $bodyHint" else "服务端错误 (HTTP $statusCode)"
                    msg to "远程或本地 MCP 服务内部异常，请查看服务端日志。"
                }
                else -> {
                    val msg = if (bodyHint.isNotEmpty()) "HTTP $statusCode: $bodyHint" else "HTTP 请求失败 ($statusCode)"
                    msg to "请检查服务 URL、鉴权头及协议兼容性。"
                }
            }
        }

        return when (throwable) {
            is SSLHandshakeException, is SSLException -> {
                "TLS 证书或握手失败" to "请检查 HTTPS 证书是否受信任、域名是否匹配，或本地服务是否应使用 http://。"
            }
            is ConnectException -> {
                "连接被拒绝" to "目标端口未监听或服务未启动，请检查主机地址与端口。"
            }
            is UnknownHostException -> {
                "域名无法解析" to "请检查网络连接、DNS 或代理设置。"
            }
            is SocketTimeoutException -> {
                "连接或响应超时" to "服务端未在超时时间内响应，请检查网络连通性与代理配置。"
            }
            else -> {
                val msg = redactSensitiveText(throwable?.message).ifBlank { "网络请求失败" }
                msg to "请检查服务地址与网络连通性。"
            }
        }
    }

    /**
     * Parses a JSON-RPC 2.0 object from either `application/json` or `text/event-stream` (`data: {...}`).
     */
    fun extractJsonRpcObjects(body: String): List<JsonObject> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("{")) {
            val single = runCatching { AgydJson.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            if (single != null) return listOf(single)
        }
        val results = mutableListOf<JsonObject>()
        val dataBuf = StringBuilder()

        fun flushSseEvent() {
            val payload = dataBuf.toString().trim()
            dataBuf.clear()
            if (payload.startsWith("{")) {
                runCatching { AgydJson.parseToJsonElement(payload).jsonObject }
                    .getOrNull()
                    ?.let { results.add(it) }
            }
        }

        for (line in trimmed.lineSequence()) {
            when {
                line.startsWith("data:") -> {
                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                    dataBuf.append(line.removePrefix("data:").trim())
                }
                line.isBlank() -> flushSseEvent()
                line.trimStart().startsWith("{") -> {
                    runCatching { AgydJson.parseToJsonElement(line.trim()).jsonObject }
                        .getOrNull()
                        ?.let { results.add(it) }
                }
            }
        }
        flushSseEvent()
        return results
    }

    fun parseMcpJsonRpcTools(body: String): List<McpDiscoveredToolInfo>? {
        for (obj in extractJsonRpcObjects(body)) {
            val resultObj = obj["result"] as? JsonObject ?: continue
            if (resultObj.containsKey("tools")) {
                return parseToolsArray(resultObj["tools"]).sortedBy { it.name }
            }
        }
        return null
    }

    private fun parseToolsArray(elem: JsonElement?): List<McpDiscoveredToolInfo> {
        val arr = elem as? JsonArray ?: return emptyList()
        val out = mutableListOf<McpDiscoveredToolInfo>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (name.isNotEmpty()) {
                out.add(McpDiscoveredToolInfo(name = name, description = desc))
            }
        }
        return out
    }

    /**
     * Performs a real MCP Streamable HTTP handshake (`initialize` -> `notifications/initialized` -> `tools/list`)
     * using generic HTTP headers without following cross-origin redirects.
     */
    fun probeHttpMcpServer(
        url: String,
        headers: Map<String, String> = emptyMap(),
        baseClient: OkHttpClient? = null
    ): McpProbeResult {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return McpProbeResult(
                health = McpServerHealth.ERROR,
                errorSummary = "无效的 HTTP/HTTPS URL",
                remediationHint = "请输入以 http:// 或 https:// 开头的 MCP 服务地址。"
            )
        }

        val client = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        fun buildRequest(bodyJson: String, sessionId: String?): Request {
            val builder = Request.Builder()
                .url(cleanUrl)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json")
            if (!sessionId.isNullOrBlank()) {
                builder.header("Mcp-Session-Id", sessionId)
            }
            for ((k, v) in headers) {
                builder.header(k, v)
            }
            return builder.build()
        }

        // 1. initialize
        val initPayload =
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"$MCP_PROTOCOL_VERSION","capabilities":{},"clientInfo":{"name":"agyd","version":"1.0"}}}"""
        val sessionId: String?
        try {
            client.newCall(buildRequest(initPayload, null)).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val (summary, hint) = classifyHttpFailure(statusCode = resp.code, responseBody = body)
                    return McpProbeResult(
                        health = McpServerHealth.ERROR,
                        errorSummary = summary,
                        remediationHint = hint,
                        httpStatusCode = resp.code
                    )
                }
                val rpcObjs = extractJsonRpcObjects(body)
                val rpcErr = rpcObjs.firstNotNullOfOrNull { it["error"] as? JsonObject }
                if (rpcErr != null) {
                    val msg = redactSensitiveText(rpcErr["message"]?.jsonPrimitive?.contentOrNull)
                    return McpProbeResult(
                        health = McpServerHealth.ERROR,
                        errorSummary = "initialize 失败: ${msg.ifBlank { "JSON-RPC error" }}",
                        remediationHint = "请检查服务端 MCP 协议版本与请求头配置。",
                        httpStatusCode = resp.code
                    )
                }
                val hasInitResult = rpcObjs.any { it["result"] is JsonObject }
                if (!hasInitResult) {
                    return McpProbeResult(
                        health = McpServerHealth.ERROR,
                        errorSummary = "服务端未返回合法的 MCP initialize 响应",
                        remediationHint = "请确认该 URL 为 MCP Streamable HTTP 端点。",
                        httpStatusCode = resp.code
                    )
                }
                sessionId = resp.header("Mcp-Session-Id")?.trim()?.takeIf { it.isNotEmpty() }
            }
        } catch (t: Throwable) {
            val (summary, hint) = classifyHttpFailure(throwable = t)
            return McpProbeResult(
                health = McpServerHealth.ERROR,
                errorSummary = summary,
                remediationHint = hint
            )
        }

        // 2. notifications/initialized (best-effort; servers typically return 202/204)
        val initializedPayload = """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}"""
        runCatching {
            client.newCall(buildRequest(initializedPayload, sessionId)).execute().close()
        }

        // 3. tools/list
        val toolsPayload = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""
        return try {
            client.newCall(buildRequest(toolsPayload, sessionId)).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val (summary, hint) = classifyHttpFailure(statusCode = resp.code, responseBody = body)
                    return McpProbeResult(
                        health = McpServerHealth.ERROR,
                        errorSummary = summary,
                        remediationHint = hint,
                        httpStatusCode = resp.code
                    )
                }
                val rpcObjs = extractJsonRpcObjects(body)
                val rpcErr = rpcObjs.firstNotNullOfOrNull { it["error"] as? JsonObject }
                if (rpcErr != null) {
                    val msg = redactSensitiveText(rpcErr["message"]?.jsonPrimitive?.contentOrNull)
                    return McpProbeResult(
                        health = McpServerHealth.ERROR,
                        errorSummary = "tools/list 失败: ${msg.ifBlank { "JSON-RPC error" }}",
                        remediationHint = "握手成功但获取工具列表失败，请检查服务端权限或日志。",
                        httpStatusCode = resp.code
                    )
                }
                val tools = parseMcpJsonRpcTools(body) ?: emptyList()
                McpProbeResult(
                    health = McpServerHealth.CONNECTED,
                    tools = tools,
                    httpStatusCode = resp.code
                )
            }
        } catch (t: Throwable) {
            val (summary, hint) = classifyHttpFailure(throwable = t)
            McpProbeResult(
                health = McpServerHealth.ERROR,
                errorSummary = summary,
                remediationHint = hint
            )
        }
    }
}
