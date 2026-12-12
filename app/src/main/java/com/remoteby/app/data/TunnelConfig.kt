package com.remoteby.app.data

import kotlinx.serialization.Serializable
import java.util.UUID

/** SSH 端口转发类型 */
@Serializable
enum class TunnelType {
    /** 本地转发：手机本地端口 -> 经 SSH 服务器访问目标主机:端口 */
    LOCAL,
    /** 远程转发：SSH 服务器端口 -> 反向访问手机侧可达的主机:端口 */
    REMOTE,
    /** 动态转发：手机本地端口作为 SOCKS 代理，流量经 SSH 服务器转发 */
    DYNAMIC
}

/**
 * 一条 SSH 隧道配置。
 * - LOCAL/DYNAMIC：listenPort 是手机本机监听端口。
 * - REMOTE：listenPort 是远端服务器监听端口，targetHost/targetPort 是手机侧可达目标。
 * - DYNAMIC：仅需 listenPort，targetHost/targetPort 忽略。
 */
@Serializable
data class TunnelConfig(
    val id: String = UUID.randomUUID().toString(),
    val type: TunnelType = TunnelType.LOCAL,
    val listenPort: Int = 1080,
    val targetHost: String = "127.0.0.1",
    val targetPort: Int = 80,
    val enabled: Boolean = true,
    val name: String = ""
)
