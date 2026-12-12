package com.remoteby.app.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.remoteby.app.data.ConnectionProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 为 VNC 连接提供 SSH 本地端口转发隧道。
 *
 * 使用一条已保存的 SSH 连接作为跳板：
 *   手机 127.0.0.1:<本地随机端口>  --SSH 隧道-->  SSH 服务器 --(targetHost:targetPort)--> VNC 服务
 *
 * [targetHost] 是从 SSH 服务器视角可达的地址；若 VNC 服务与 SSH 在同一台机器，
 * 填 127.0.0.1 即可（即 VNC 连接配置里填写的 host）。
 *
 * 只建立认证会话与端口转发，不启动交互式 shell，避免占用终端通道。
 */
class VncSshTunnel {

    @Volatile private var session: Session? = null
    @Volatile var localPort: Int = 0
        private set

    /**
     * 在 IO 线程调用。建立 SSH 会话并监听一个本地随机端口转发到目标。
     * 返回实际绑定的本地端口；失败抛出异常由调用方翻译成中文提示。
     */
    suspend fun open(ssh: ConnectionProfile, targetHost: String, targetPort: Int): Int =
        withContext(Dispatchers.IO) {
            JSch.setConfig("StrictHostKeyChecking", "no")
            val authOrder = if (ssh.usePrivateKey && ssh.privateKeyContent.isNotBlank())
                "publickey,password,keyboard-interactive"
            else
                "password,keyboard-interactive,publickey"
            JSch.setConfig("PreferredAuthentications", authOrder)

            val j = JSch()
            if (ssh.usePrivateKey && ssh.privateKeyContent.isNotBlank()) {
                j.addIdentity(
                    "remoteByKey",
                    ssh.privateKeyContent.toByteArray(Charsets.UTF_8),
                    if (ssh.password.isNotBlank()) ssh.password.toByteArray(Charsets.UTF_8) else null,
                    null
                )
            }
            val s = j.getSession(ssh.username, ssh.host, ssh.port)
            val userInfo = object : UserInfo {
                override fun getPassword(): String = ssh.password
                override fun getPassphrase(): String = ssh.password
                override fun promptPassword(message: String?): Boolean = ssh.password.isNotBlank()
                override fun promptPassphrase(message: String?): Boolean = ssh.password.isNotBlank()
                override fun promptYesNo(message: String?): Boolean = true
                override fun showMessage(message: String?) {}
            }
            s.setUserInfo(userInfo)
            if (ssh.password.isNotBlank()) s.setPassword(ssh.password)
            s.connect(15_000)
            session = s
            // port=0 由系统分配空闲端口，返回值为实际绑定端口
            val bound = s.setPortForwardingL("127.0.0.1", 0, targetHost, targetPort)
            localPort = bound
            bound
        }

    fun close() {
        try { session?.disconnect() } catch (_: Exception) {}
        session = null
    }
}
