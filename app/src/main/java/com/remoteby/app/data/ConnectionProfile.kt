package com.remoteby.app.data

import kotlinx.serialization.Serializable
import java.util.UUID

enum class ConnectionType {
    VNC, SSH, RDP, STREAM
}

/** 一条远程连接配置。生产环境应对 password 做 Keystore 加密存储。 */
@Serializable
data class ConnectionProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: ConnectionType,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val usePrivateKey: Boolean = false,
    val privateKeyContent: String = "",
    val tunnels: List<TunnelConfig> = emptyList(),
    /** VNC 专用：经哪条 SSH 连接建立隧道（存 SSH profile 的 id，空=直连） */
    val viaSshId: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        fun vnc(name: String, host: String, port: Int = 5900, password: String = "", viaSshId: String = "") =
            ConnectionProfile(
                name = name,
                type = ConnectionType.VNC,
                host = host,
                port = port,
                password = password,
                viaSshId = viaSshId
            )

        fun ssh(
            name: String,
            host: String,
            port: Int = 22,
            username: String,
            password: String = "",
            privateKey: String = ""
        ) = ConnectionProfile(
            name = name,
            type = ConnectionType.SSH,
            host = host,
            port = port,
            username = username,
            password = password,
            usePrivateKey = privateKey.isNotBlank(),
            privateKeyContent = privateKey
        )

        fun rdp(
            name: String,
            host: String,
            port: Int = 3389,
            username: String = "",
            password: String = ""
        ) = ConnectionProfile(
            name = name,
            type = ConnectionType.RDP,
            host = host,
            port = port,
            username = username,
            password = password
        )

        /** Moonlight/Sunshine 游戏串流主机。port 为 HTTPS 端口（默认 47989）。 */
        fun stream(
            name: String,
            host: String,
            port: Int = 47989
        ) = ConnectionProfile(
            name = name,
            type = ConnectionType.STREAM,
            host = host,
            port = port
        )
    }
}
