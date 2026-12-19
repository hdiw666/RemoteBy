package com.remoteby.app.mcp

import com.remoteby.app.util.AppLogger
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 轻量 HTTP 服务器（基于 ServerSocket，不引入第三方依赖，控制 APK 体积）。
 *
 * 实现 MCP Streamable HTTP 的服务端最小子集：
 *  - POST /mcp  : JSON-RPC 2.0（initialize / notifications/initialized / tools/list / tools/call / ping）
 *  - GET  /health: 健康检查（无需鉴权，返回 ok + 版本）
 * Bearer token 鉴权：Authorization: Bearer <token>。
 */
class McpHttpServer(
    private val port: Int,
    private val token: String,
    private val tools: McpTools,
    private val serverVersion: String,
    private val onRequest: ((String) -> Unit)? = null
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var acceptThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        pool = Executors.newFixedThreadPool(4)
        acceptThread = Thread({
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress("0.0.0.0", port))
                serverSocket = ss
                AppLogger.i("MCP", "HTTP 服务已启动 0.0.0.0:$port")
                while (running.get()) {
                    try {
                        val client = ss.accept()
                        pool?.execute { handleClient(client) }
                    } catch (e: Exception) {
                        if (running.get()) AppLogger.w("MCP", "accept 异常: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("MCP", "HTTP 服务启动失败", e)
            } finally {
                running.set(false)
            }
        }, "MCP-Accept").apply { isDaemon = true }
        acceptThread?.start()
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        pool?.shutdownNow()
        pool = null
        serverSocket = null
        AppLogger.i("MCP", "HTTP 服务已停止")
    }

    fun isRunning(): Boolean = running.get()

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 60_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val out = socket.getOutputStream()

            // 解析请求行
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) { writeResponse(out, 400, "Bad Request", "text/plain", "Bad Request"); return }
            val method = parts[0]
            val path = parts[1].substringBefore('?')

            // 读取 headers
            var auth: String? = null
            var contentLength = 0
            var line: String?
            while (true) {
                line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Authorization:", ignoreCase = true)) {
                    auth = line.substringAfter(':').trim()
                }
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }

            when {
                path == "/health" && method == "GET" -> {
                    val body = buildJsonObject {
                        put("status", "ok"); put("service", "remoteby-mcp"); put("version", serverVersion)
                    }.toString()
                    writeResponse(out, 200, "OK", "application/json", body)
                }

                path == "/mcp" && method == "POST" -> {
                    // Bearer 鉴权
                    if (auth != "Bearer $token") {
                        writeResponse(out, 401, "Unauthorized", "application/json", "{\"error\":\"unauthorized\"}")
                        return
                    }
                    val body = CharArray(contentLength.coerceAtLeast(0))
                    var read = 0
                    while (read < body.size) {
                        val n = reader.read(body, read, body.size - read)
                        if (n < 0) break
                        read += n
                    }
                    val payload = String(body, 0, read)
                    onRequest?.invoke(payload.take(500))
                    val response = handleJsonRpc(payload)
                    writeResponse(out, 200, "OK", "application/json", response, sessionId = extractSessionId(payload))
                }

                else -> writeResponse(out, 404, "Not Found", "text/plain", "Not Found")
            }
        } catch (e: Exception) {
            AppLogger.w("MCP", "处理请求异常: ${e.message}")
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    /** JSON-RPC 分发。返回字符串（单个 JSON-RPC 响应，非 SSE 流）。 */
    private fun handleJsonRpc(payload: String): String {
        val request = try {
            json.decodeFromString(JsonRpcRequest.serializer(), payload)
        } catch (e: Exception) {
            return errorResponse(null, -32700, "Parse error: ${e.message}")
        }

        // 通知（无 id）：如 notifications/initialized，按规范不返回响应体。
        if (request.id == null) {
            // 仍返回 202 语义；此处统一由 writeResponse 输出，body 用空对象占位
            return ""
        }

        val id = request.id
        return try {
            val result = when (request.method) {
                "initialize" -> json.encodeToString(
                    InitializeResult.serializer(),
                    InitializeResult(
                        protocolVersion = "2024-11-05",
                        capabilities = ServerCapabilities(),
                        serverInfo = ServerInfo("remoteby-mcp", serverVersion)
                    )
                )
                "ping" -> "{}"
                "tools/list" -> buildJsonObjectWith(tools.list().map { json.encodeToString(ToolDescriptor.serializer(), it) })
                "tools/call" -> {
                    val params = request.params
                    val name = (params?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
                    val args = (params?.get("arguments") as? JsonObject) ?: JsonObject(emptyMap())
                    if (!tools.isKnown(name)) {
                        return errorResponse(id, -32602, "Unknown tool: $name")
                    }
                    json.encodeToString(ToolResult.serializer(), tools.call(name, args))
                }
                else -> return errorResponse(id, -32601, "Method not found: ${request.method}")
            }
            json.encodeToString(JsonRpcResponse.serializer(), JsonRpcResponse(id = id, result = json.parseToJsonElement(result)))
        } catch (e: Exception) {
            AppLogger.w("MCP", "RPC 处理异常: ${e.message}")
            errorResponse(id, -32603, "Internal error: ${e.message}")
        }
    }

    private fun errorResponse(id: kotlinx.serialization.json.JsonElement?, code: Int, message: String): String =
        json.encodeToString(
            JsonRpcResponse.serializer(),
            JsonRpcResponse(id = id, error = JsonRpcError(code, message))
        )

    /** 尝试从 initialize 的 params 中取 protocolVersion（仅用于日志/未来扩展）。 */
    private fun extractSessionId(payload: String): String? = try {
        val obj = json.parseToJsonElement(payload) as? JsonObject
        val params = obj?.get("params") as? JsonObject
        (params?.get("protocolVersion") as? kotlinx.serialization.json.JsonPrimitive)?.content
    } catch (_: Exception) { null }

    /** 构造 {"tools":[...]} ——元素是已序列化的 JSON 字符串，需解析回 JsonElement。 */
    private fun buildJsonObjectWith(rawTools: List<String>): String {
        val array = kotlinx.serialization.json.JsonArray(rawTools.map { json.parseToJsonElement(it) })
        return buildJsonObject { put("tools", array) }.toString()
    }

    private fun writeResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: String,
        sessionId: String? = null
    ) {
        val reasonText = if (body.isEmpty()) "Accepted" else reason
        val statusCode = if (body.isEmpty() && code == 200) 202 else code
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = StringBuilder()
        header.append("HTTP/1.1 $statusCode $reasonText\r\n")
        header.append("Content-Type: $contentType; charset=utf-8\r\n")
        header.append("Content-Length: ${bytes.size}\r\n")
        header.append("Cache-Control: no-cache\r\n")
        header.append("Connection: close\r\n")
        if (sessionId != null) header.append("Mcp-Session-Id: $sessionId\r\n")
        header.append("\r\n")
        out.write(header.toString().toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }
}
