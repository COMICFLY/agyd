package io.github.comicfly.agyd.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.thread

class McpProbeHelperTest {

    @Test
    fun redactSensitiveText_masksBearerAndApiKeys() {
        val raw = "HTTP 401 Authorization: Bearer secret_token_1234567890 x-api-key=sk-testkey1234567890"
        val redacted = McpProbeHelper.redactSensitiveText(raw)
        assertFalse(redacted.contains("secret_token_1234567890"))
        assertFalse(redacted.contains("sk-testkey1234567890"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun parseCustomHeaders_handlesBearerAndCustomLines() {
        val parsed = McpProbeHelper.parseCustomHeaders(
            rawLines = "X-Workspace: dev\n# comment\nX-Custom-Id: 42",
            bearerToken = "tok_abc123"
        ).getOrThrow()

        assertEquals("Bearer tok_abc123", parsed["Authorization"])
        assertEquals("dev", parsed["X-Workspace"])
        assertEquals("42", parsed["X-Custom-Id"])
    }

    @Test
    fun parseCustomHeaders_doesNotDoublePrefixBearerAndRejectsInvalidHeader() {
        val parsed = McpProbeHelper.parseCustomHeaders(
            rawLines = "",
            bearerToken = "Bearer already_prefixed"
        ).getOrThrow()
        assertEquals("Bearer already_prefixed", parsed["Authorization"])

        val invalid = McpProbeHelper.parseCustomHeaders(
            rawLines = "Bad Header Name: value",
            bearerToken = ""
        )
        assertTrue(invalid.isFailure)
    }

    @Test
    fun mergeMcpConfigHeaders_preservesOtherServersAndWritesHeaders() {
        val existing = """
            {
              "theme": "dark",
              "mcpServers": {
                "agyd": { "command": "/data/local/tmp/agyd/bin/agyd", "args": ["mcp"] }
              }
            }
        """.trimIndent()

        val merged = McpProbeHelper.mergeMcpConfigHeaders(
            existingJson = existing,
            serverName = "remote-api",
            url = "https://example.com/mcp",
            headers = mapOf("Authorization" to "Bearer demo-token", "X-Env" to "prod")
        )
        val entries = McpProbeHelper.extractMcpServerEntries(merged)
        assertNotNull(entries["agyd"])
        val remote = entries["remote-api"]
        assertNotNull(remote)
        assertEquals("http", remote?.type)
        assertEquals("https://example.com/mcp", remote?.url)
        assertEquals("Bearer demo-token", remote?.headers?.get("Authorization"))
        assertEquals("prod", remote?.headers?.get("X-Env"))
    }

    @Test
    fun evaluateStdioProbeOutput_reportsPermissionDeniedWithDropUidHint() {
        val res = McpProbeHelper.evaluateStdioProbeOutput(
            exitCode = 126,
            stdout = "",
            stderr = "env: exec /restricted/path/mcp-server: Permission denied",
            command = "/restricted/path/mcp-server",
            dropUid = 2000
        )
        assertEquals(McpServerHealth.ERROR, res.health)
        assertTrue(res.errorSummary.orEmpty().contains("Permission denied"))
        assertTrue(res.errorSummary.orEmpty().contains("126"))
        assertTrue(res.remediationHint.orEmpty().contains("UID 2000"))
    }

    @Test
    fun evaluateStdioProbeOutput_marksConnectedOnlyWhenInitializeAndToolsListSucceed() {
        val stdout = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"demo"}}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"ping","description":"Health check"}]}}"""
        ).joinToString("\n")

        val res = McpProbeHelper.evaluateStdioProbeOutput(
            exitCode = 0,
            stdout = stdout,
            stderr = "",
            command = "/usr/bin/demo-mcp",
            dropUid = 2000
        )
        assertEquals(McpServerHealth.CONNECTED, res.health)
        assertEquals(1, res.tools.size)
        assertEquals("ping", res.tools.first().name)
    }

    @Test
    fun parseMcpJsonRpcTools_parsesStreamableHttpSseFrames() {
        val sse = """
            event: message
            data: {"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"search","description":"Search docs"}]}}

        """.trimIndent()
        val tools = McpProbeHelper.parseMcpJsonRpcTools(sse)
        assertNotNull(tools)
        assertEquals(1, tools?.size)
        assertEquals("search", tools?.first()?.name)
    }

    @Test
    fun classifyHttpFailure_distinguishesAuthTlsAndNetworkErrors() {
        val (s401, h401) = McpProbeHelper.classifyHttpFailure(statusCode = 401)
        assertTrue(s401.contains("401"))
        assertNotNull(h401)

        val (sTls, _) = McpProbeHelper.classifyHttpFailure(throwable = SSLHandshakeException("cert error"))
        assertTrue(sTls.contains("TLS"))

        val (sConn, _) = McpProbeHelper.classifyHttpFailure(throwable = ConnectException("refused"))
        assertTrue(sConn.contains("拒绝"))

        val (sTimeout, _) = McpProbeHelper.classifyHttpFailure(throwable = SocketTimeoutException("timeout"))
        assertTrue(sTimeout.contains("超时"))
    }

    @Test
    fun probeHttpMcpServer_realLoopbackHandshakeAnd401() {
        val receivedAuth = AtomicReference<String?>()
        val server = ServerSocket(0)
        val port = server.localPort
        val worker = thread(isDaemon = true) {
            try {
                repeat(4) {
                    val socket = server.accept()
                    socket.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                        reader.readLine() ?: return@use
                        var contentLength = 0
                        var authHeader: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            } else if (line.startsWith("Authorization:", ignoreCase = true)) {
                                authHeader = line.substringAfter(':').trim()
                            }
                        }
                        val bodyChars = CharArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = reader.read(bodyChars, read, contentLength - read)
                            if (n <= 0) break
                            read += n
                        }
                        val body = String(bodyChars, 0, read)
                        receivedAuth.set(authHeader)

                        val out = sock.getOutputStream()
                        if (authHeader != "Bearer valid-test-token") {
                            val resp = "HTTP/1.1 401 Unauthorized\r\nContent-Type: application/json\r\nContent-Length: 24\r\nConnection: close\r\n\r\n{\"error\":\"unauthorized\"}"
                            out.write(resp.toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                            return@use
                        }

                        val (status, respBody, contentType) = when {
                            body.contains("\"initialize\"") -> Triple(
                                "200 OK",
                                """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"test-http-mcp"}}}""",
                                "application/json"
                            )
                            body.contains("\"notifications/initialized\"") -> Triple("202 Accepted", "", "text/plain")
                            body.contains("\"tools/list\"") -> Triple(
                                "200 OK",
                                "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"list_items\",\"description\":\"List items\"}]}}\n\n",
                                "text/event-stream"
                            )
                            else -> Triple("400 Bad Request", "{}", "application/json")
                        }
                        val respBytes = respBody.toByteArray(StandardCharsets.UTF_8)
                        val headers = buildString {
                            append("HTTP/1.1 $status\r\n")
                            append("Content-Type: $contentType\r\n")
                            append("Mcp-Session-Id: sess-123\r\n")
                            append("Content-Length: ${respBytes.size}\r\n")
                            append("Connection: close\r\n\r\n")
                        }
                        out.write(headers.toByteArray(StandardCharsets.UTF_8))
                        out.write(respBytes)
                        out.flush()
                    }
                }
            } catch (_: Throwable) {
                // Socket closed after test
            }
        }

        try {
            val url = "http://127.0.0.1:$port/mcp"
            val unauth = McpProbeHelper.probeHttpMcpServer(url = url, headers = emptyMap())
            assertEquals(McpServerHealth.ERROR, unauth.health)
            assertEquals(401, unauth.httpStatusCode)

            val ok = McpProbeHelper.probeHttpMcpServer(
                url = url,
                headers = mapOf("Authorization" to "Bearer valid-test-token")
            )
            assertEquals(McpServerHealth.CONNECTED, ok.health)
            assertEquals(1, ok.tools.size)
            assertEquals("list_items", ok.tools.first().name)
            assertEquals("Bearer valid-test-token", receivedAuth.get())
        } finally {
            runCatching { server.close() }
            worker.join(2000)
        }
    }
}
