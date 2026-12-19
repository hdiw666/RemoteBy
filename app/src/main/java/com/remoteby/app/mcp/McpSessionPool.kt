package com.remoteby.app.mcp

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.ssh.SftpEntry
import com.remoteby.app.ssh.SftpManager
import com.remoteby.app.util.AppLogger
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * MCP 专用的 SSH 会话池。与 UI 终端的 SshSessionStore 完全解耦：
 * 后台服务独立建立 JSch Session，即使 App 停留在任意页面也能响应外部 AI 的工具调用。
 *
 * 所有方法都是同步阻塞的（网络 I/O），调用方必须运行在 IO 线程。
 */
class McpSessionPool {

    data class SessionInfo(
        val id: String,
        val name: String,
        val host: String,
        val port: Int,
        val username: String,
        val connectedAt: Long = System.currentTimeMillis()
    )

    /** 一条会话：JSch Session + 复用的 SFTP 通道。 */
    private class Entry(
        val info: SessionInfo,
        val session: Session,
        val sftp: SftpManager
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    /** 已连接会话列表（快照）。 */
    fun list(): List<SessionInfo> = entries.values.map { it.info }
        .sortedBy { it.connectedAt }

    fun has(id: String): Boolean = entries.containsKey(id)

    /**
     * 建立 SSH 连接并登记会话。认证逻辑与 SshManager 保持一致：
     * StrictHostKeyChecking=no、私钥优先/密码优先、keyboard-interactive、keepalive。
     * @param id 会话标识，AI 客户端后续用此 id 调用 exec/sftp。
     */
    fun connect(profile: ConnectionProfile, id: String, timeoutSec: Int, keepAliveSec: Int): SessionInfo {
        // 同 id 已存在则先断开，避免泄漏
        disconnect(id)
        JSch.setConfig("StrictHostKeyChecking", "no")
        val authOrder = if (profile.usePrivateKey && profile.privateKeyContent.isNotBlank())
            "publickey,password,keyboard-interactive"
        else
            "password,keyboard-interactive,publickey"
        JSch.setConfig("PreferredAuthentications", authOrder)

        val jsch = JSch()
        if (profile.usePrivateKey && profile.privateKeyContent.isNotBlank()) {
            try {
                jsch.addIdentity(
                    "mcpKey",
                    profile.privateKeyContent.toByteArray(Charsets.UTF_8),
                    if (profile.password.isNotBlank()) profile.password.toByteArray(Charsets.UTF_8) else null,
                    null
                )
            } catch (e: Exception) {
                AppLogger.w("MCP", "私钥解析失败，将尝试密码: ${e.message}")
            }
        }
        val session = jsch.getSession(profile.username, profile.host, profile.port)
        session.setUserInfo(object : UserInfo {
            override fun getPassword(): String = profile.password
            override fun getPassphrase(): String = profile.password
            override fun promptPassword(message: String?): Boolean = profile.password.isNotBlank()
            override fun promptPassphrase(message: String?): Boolean = profile.password.isNotBlank()
            override fun promptYesNo(message: String?): Boolean = true
            override fun showMessage(message: String?) {}
        })
        if (profile.password.isNotBlank()) session.setPassword(profile.password)
        val keep = keepAliveSec.coerceIn(0, 300)
        if (keep > 0) {
            session.serverAliveInterval = keep
            session.serverAliveCountMax = 3
        }
        session.connect(timeoutSec.coerceIn(5, 120) * 1000)

        val info = SessionInfo(
            id = id,
            name = profile.name,
            host = profile.host,
            port = profile.port,
            username = profile.username
        )
        val sftp = SftpManager(session)
        sftp.connect()
        entries[id] = Entry(info, session, sftp)
        AppLogger.i("MCP", "会话已连接: $id ${profile.username}@${profile.host}:${profile.port}")
        return info
    }

    /**
     * 单条命令执行：用 ChannelExec 开独立通道，等待命令结束并收集 stdout+stderr。
     * 不用交互 shell，避免与 UI 终端输出串台。
     */
    fun exec(id: String, command: String, timeoutSec: Int): String {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        if (!entry.session.isConnected) throw IllegalStateException("会话已断开: $id")
        val channel = entry.session.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        channel.setPty(false)
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        channel.outputStream // 触发初始化，确保 stdin 可用
        channel.setInputStream(null)
        channel.setErrStream(err)
        channel.connect(timeoutSec.coerceIn(1, 120) * 1000)
        val input = channel.inputStream
        val buf = ByteArray(8192)
        val deadline = System.currentTimeMillis() + timeoutSec.coerceIn(1, 120) * 1000L
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) out.write(buf, 0, n)
                if (System.currentTimeMillis() > deadline && !channel.isEOF) break
            }
        } finally {
            val errBytes = err.toByteArray()
            if (errBytes.isNotEmpty()) {
                out.write("\n[stderr]\n".toByteArray(Charsets.UTF_8))
                out.write(errBytes)
            }
            try { channel.disconnect() } catch (_: Exception) {}
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    // ============ SFTP ============

    fun sftpList(id: String, path: String): List<SftpEntry> {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path.ifBlank { "~" })
        return entry.sftp.list(p)
    }

    /** 读取文本文件（UTF-8）。二进制文件请用 sftpReadBase64。 */
    fun sftpRead(id: String, path: String): String {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        val out = ByteArrayOutputStream()
        entry.sftp.download(p, out)
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** 读取文件并以 Base64 返回，适合二进制。 */
    fun sftpReadBase64(id: String, path: String): String {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        val out = ByteArrayOutputStream()
        entry.sftp.download(p, out)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    /** 写入文本文件（UTF-8）。Full=true 覆盖，否则追加。这里统一覆盖写。 */
    fun sftpWrite(id: String, path: String, content: String) {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        entry.sftp.upload(content.byteInputStream(Charsets.UTF_8), p)
    }

    /** 写入 Base64 解码后的二进制内容。 */
    fun sftpWriteBase64(id: String, path: String, base64: String) {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
        entry.sftp.upload(bytes.inputStream(), p)
    }

    fun sftpMkdir(id: String, path: String) {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        // SftpManager.mkdir 吞异常；用底层 channel 不便访问，这里做存在性判断兜底
        if (entry.sftp.list(p.substringBeforeLast('/').ifEmpty { "/" })
                .any { it.name == p.substringAfterLast('/') && it.isDirectory }) return
        entry.sftp.mkdir(p)
    }

    fun sftpDelete(id: String, path: String, isDirectory: Boolean) {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        val p = entry.sftp.expandHome(path)
        entry.sftp.delete(p, isDirectory)
    }

    fun sftpRename(id: String, from: String, to: String) {
        val entry = entries[id] ?: throw IllegalStateException("会话不存在: $id")
        entry.sftp.rename(entry.sftp.expandHome(from), entry.sftp.expandHome(to))
    }

    fun disconnect(id: String) {
        val entry = entries.remove(id) ?: return
        try { entry.sftp.disconnect() } catch (_: Exception) {}
        try { entry.session.disconnect() } catch (_: Exception) {}
        AppLogger.i("MCP", "会话已断开: $id")
    }

    fun disconnectAll() {
        entries.keys.toList().forEach { disconnect(it) }
    }
}
