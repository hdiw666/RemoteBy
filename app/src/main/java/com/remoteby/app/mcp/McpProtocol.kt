package com.remoteby.app.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * MCP（Model Context Protocol）Streamable HTTP 的 JSON-RPC 2.0 数据模型。
 * 仅实现服务端所需的最小子集：initialize / tools/list / tools/call / ping。
 *
 * 所有字段配合 kotlinx.serialization 使用；[params] 用 JsonObject 保留原始结构，
 * 由工具层按需解析，避免为每种工具定义大量数据类。
 */

@Serializable
data class JsonRpcRequest(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val method: String,
    val params: JsonObject? = null
)

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null
)

@Serializable
data class JsonRpcResponse(
    val jsonrpc: String = "2.0",
    val id: JsonElement? = null,
    val result: JsonElement? = null,
    val error: JsonRpcError? = null
)

/** tools/list 中的工具描述。 */
@Serializable
data class ToolDescriptor(
    val name: String,
    val description: String,
    @SerialName("inputSchema") val inputSchema: JsonObject
)

/** tools/call 内容块（文本）。 */
@Serializable
data class ToolContent(
    val type: String = "text",
    val text: String
)

/** tools/call 返回值。isError=true 表示工具执行失败（仍是合法 JSON-RPC 结果）。 */
@Serializable
data class ToolResult(
    val content: List<ToolContent>,
    @SerialName("isError") val isError: Boolean = false
)

/** initialize 结果中的 serverInfo。 */
@Serializable
data class ServerInfo(val name: String, val version: String)

/** initialize 结果中的 capabilities。 */
@Serializable
data class ServerCapabilities(val tools: JsonObject = JsonObject(emptyMap()))

@Serializable
data class InitializeResult(
    @SerialName("protocolVersion") val protocolVersion: String,
    @SerialName("capabilities") val capabilities: ServerCapabilities,
    @SerialName("serverInfo") val serverInfo: ServerInfo
)
