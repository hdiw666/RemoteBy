package com.remoteby.app.mcp

import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.ssh.SftpEntry
import com.remoteby.app.util.AppLogger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * MCP 工具集：SSH 执行 / SFTP 文件管理 / 会话管理。
 * 工具描述与返回值面向 AI 客户端，统一用英文（协议 schema 惯例，非 UI 文案）。
 */
class McpTools(
    private val pool: McpSessionPool,
    private val profilesProvider: () -> List<ConnectionProfile>,
    private val timeoutSec: Int,
    private val keepAliveSec: Int
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }

    /** 生成 JSON Schema 的辅助函数。 */
    private fun schema(
        properties: Map<String, JsonObject>,
        required: List<String> = emptyList()
    ): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { properties.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }

    private fun str(desc: String) = buildJsonObject {
        put("type", "string"); put("description", desc)
    }
    private fun int(desc: String) = buildJsonObject {
        put("type", "integer"); put("description", desc)
    }
    private fun bool(desc: String) = buildJsonObject {
        put("type", "boolean"); put("description", desc)
    }

    /** 工具清单。 */
    fun list(): List<ToolDescriptor> = listOf(
        ToolDescriptor(
            "ssh_list_profiles",
            "List saved SSH connection profiles. Returns id/name/host/port/username. Use the id with ssh_connect.",
            schema(emptyMap())
        ),
        ToolDescriptor(
            "ssh_connect",
            "Connect to an SSH host and register a session. Provide either profile_id (from ssh_list_profiles) or explicit host/port/username with password/private_key. Returns a session_id used by all other tools.",
            schema(
                mapOf(
                    "profile_id" to str("Saved profile id. If provided, host/port/username/auth are taken from it."),
                    "session_id" to str("Optional custom session id. Defaults to profile id or host."),
                    "name" to str("Display name for a direct (non-profile) connection."),
                    "host" to str("Hostname or IP (required when profile_id is not set)."),
                    "port" to int("SSH port, default 22."),
                    "username" to str("SSH user (required when profile_id is not set)."),
                    "password" to str("Password or private-key passphrase."),
                    "private_key" to str("PEM private key content, if authenticating by key.")
                )
            )
        ),
        ToolDescriptor(
            "ssh_list_sessions",
            "List currently connected SSH sessions with their session_id, name, host and connection time.",
            schema(emptyMap())
        ),
        ToolDescriptor(
            "ssh_exec",
            "Execute a single shell command on a connected session and return its stdout/stderr. Runs in a one-shot exec channel (does not affect the interactive terminal).",
            schema(
                mapOf(
                    "session_id" to str("Session id from ssh_connect or ssh_list_sessions."),
                    "command" to str("Shell command to execute."),
                    "timeout_sec" to int("Command timeout in seconds, default 30.")
                ),
                listOf("session_id", "command")
            )
        ),
        ToolDescriptor(
            "ssh_disconnect",
            "Disconnect and remove a session.",
            schema(mapOf("session_id" to str("Session id to disconnect.")), listOf("session_id"))
        ),
        ToolDescriptor(
            "sftp_list",
            "List files in a remote directory. Returns name/path/is_dir/size/modified for each entry.",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote directory path. '~' means home. Default '/'.")
                ),
                listOf("session_id")
            )
        ),
        ToolDescriptor(
            "sftp_read",
            "Read a remote text file as UTF-8 string.",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote file path (supports leading ~).")
                ),
                listOf("session_id", "path")
            )
        ),
        ToolDescriptor(
            "sftp_read_base64",
            "Read a remote file and return its content as Base64 (for binary files).",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote file path (supports leading ~).")
                ),
                listOf("session_id", "path")
            )
        ),
        ToolDescriptor(
            "sftp_write",
            "Write UTF-8 text content to a remote file (overwrites).",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote file path."),
                    "content" to str("Text content to write.")
                ),
                listOf("session_id", "path", "content")
            )
        ),
        ToolDescriptor(
            "sftp_write_base64",
            "Write Base64-decoded binary content to a remote file (overwrites).",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote file path."),
                    "content_base64" to str("Base64 encoded content.")
                ),
                listOf("session_id", "path", "content_base64")
            )
        ),
        ToolDescriptor(
            "sftp_mkdir",
            "Create a remote directory.",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote directory path to create.")
                ),
                listOf("session_id", "path")
            )
        ),
        ToolDescriptor(
            "sftp_delete",
            "Delete a remote file or directory.",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "path" to str("Remote path to delete."),
                    "is_directory" to bool("True if the path is a directory. Default false.")
                ),
                listOf("session_id", "path")
            )
        ),
        ToolDescriptor(
            "sftp_rename",
            "Rename/move a remote file or directory.",
            schema(
                mapOf(
                    "session_id" to str("Session id."),
                    "from" to str("Current remote path."),
                    "to" to str("New remote path.")
                ),
                listOf("session_id", "from", "to")
            )
        )
    )

    /** 解析工具名白名单，避免任意方法调用。 */
    private val knownNames by lazy { list().map { it.name }.toSet() }

    fun isKnown(name: String): Boolean = name in knownNames

    /** 调用工具，返回 ToolResult（isError=true 时仍为合法结果）。 */
    fun call(name: String, args: JsonObject): ToolResult = try {
        when (name) {
            "ssh_list_profiles" -> okJson(profilesJson())
            "ssh_connect" -> okText(doConnect(args))
            "ssh_list_sessions" -> okJson(sessionsJson())
            "ssh_exec" -> okText(doExec(args))
            "ssh_disconnect" -> { doDisconnect(args); okText("Disconnected") }
            "sftp_list" -> okJson(sftpListJson(args))
            "sftp_read" -> okText(pool.sftpRead(str(args, "session_id"), str(args, "path")))
            "sftp_read_base64" -> okText(pool.sftpReadBase64(str(args, "session_id"), str(args, "path")))
            "sftp_write" -> {
                pool.sftpWrite(str(args, "session_id"), str(args, "path"), str(args, "content"))
                okText("Written")
            }
            "sftp_write_base64" -> {
                pool.sftpWriteBase64(str(args, "session_id"), str(args, "path"), str(args, "content_base64"))
                okText("Written")
            }
            "sftp_mkdir" -> {
                pool.sftpMkdir(str(args, "session_id"), str(args, "path")); okText("Directory created")
            }
            "sftp_delete" -> {
                pool.sftpDelete(str(args, "session_id"), str(args, "path"), bool(args, "is_directory"))
                okText("Deleted")
            }
            "sftp_rename" -> {
                pool.sftpRename(str(args, "session_id"), str(args, "from"), str(args, "to"))
                okText("Renamed")
            }
            else -> err("Unknown tool: $name")
        }
    } catch (e: Exception) {
        AppLogger.w("MCP", "tool $name failed: ${e.message}")
        err("${e.javaClass.simpleName}: ${e.message ?: "error"}")
    }

    // ============ 参数提取 ============

    private fun str(args: JsonObject, key: String): String =
        (args[key] as? JsonPrimitive)?.content ?: throw IllegalArgumentException("Missing parameter: $key")

    private fun int(args: JsonObject, key: String, default: Int): Int =
        (args[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: default

    private fun bool(args: JsonObject, key: String): Boolean =
        (args[key] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) ?: false

    private fun optionalStr(args: JsonObject, key: String): String? =
        (args[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    // ============ 各工具实现 ============

    private fun doConnect(args: JsonObject): String {
        val profileId = optionalStr(args, "profile_id")
        val profile = if (profileId != null) {
            profilesProvider().firstOrNull { it.id == profileId }
                ?: throw IllegalArgumentException("Profile not found: $profileId")
        } else {
            val host = str(args, "host")
            val user = str(args, "username")
            val key = optionalStr(args, "private_key") ?: ""
            ConnectionProfile.ssh(
                name = optionalStr(args, "name") ?: host,
                host = host,
                port = int(args, "port", 22),
                username = user,
                password = optionalStr(args, "password") ?: "",
                privateKey = key
            )
        }
        val sid = optionalStr(args, "session_id") ?: profileId ?: profile.host
        val info = pool.connect(profile, sid, timeoutSec, keepAliveSec)
        return "Connected: session_id=${info.id}, ${info.username}@${info.host}:${info.port} (${info.name})"
    }

    private fun doExec(args: JsonObject): String {
        val sid = str(args, "session_id")
        val command = str(args, "command")
        val t = int(args, "timeout_sec", 30)
        val output = pool.exec(sid, command, t)
        return if (output.isEmpty()) "(no output)" else output
    }

    private fun doDisconnect(args: JsonObject) = pool.disconnect(str(args, "session_id"))

    // ============ 结果序列化 ============

    private fun okText(text: String) = ToolResult(listOf(ToolContent(text = text)), isError = false)
    private fun err(text: String) = ToolResult(listOf(ToolContent(text = text)), isError = true)

    private fun okJson(builder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        okText(json.encodeToString(JsonObject.serializer(), buildJsonObject(builder)))

    private fun okJson(obj: JsonObject) =
        okText(json.encodeToString(JsonObject.serializer(), obj))

    private fun profilesJson() = buildJsonObject {
        putJsonArray("profiles") {
            profilesProvider().filter { it.type == com.remoteby.app.data.ConnectionType.SSH }
                .forEach { p ->
                    add(buildJsonObject {
                        put("id", p.id); put("name", p.name); put("host", p.host)
                        put("port", p.port); put("username", p.username)
                    })
                }
        }
    }

    private fun sessionsJson() = buildJsonObject {
        putJsonArray("sessions") {
            pool.list().forEach { s ->
                add(buildJsonObject {
                    put("session_id", s.id); put("name", s.name); put("host", s.host)
                    put("port", s.port); put("username", s.username); put("connected_at", s.connectedAt)
                })
            }
        }
    }

    private fun sftpListJson(args: JsonObject) = buildJsonObject {
        val entries: List<SftpEntry> = pool.sftpList(str(args, "session_id"), optionalStr(args, "path") ?: "/")
        putJsonArray("entries") {
            entries.forEach { e ->
                add(buildJsonObject {
                    put("name", e.name); put("path", e.path); put("is_dir", e.isDirectory)
                    put("size", e.size); put("modified", e.modified)
                })
            }
        }
    }
}
