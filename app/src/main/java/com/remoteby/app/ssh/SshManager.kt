package com.remoteby.app.ssh

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.L10n
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

enum class SshState {
    IDLE, CONNECTING, CONNECTED, DISCONNECTED, ERROR
}

/** 基于 JSch 的 SSH 会话管理：建立连接、启动交互式 shell、发送输入。 */
class SshManager(private val profile: ConnectionProfile) {

    private val _state = MutableStateFlow(SshState.IDLE)
    val state: StateFlow<SshState> = _state.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private var jsch: JSch? = null
    private var session: Session? = null
    private var shell: ChannelShell? = null
    private val running = AtomicBoolean(false)
    /**
     * 参考 ConnectBot / YukiSSH：JSch 的 channel.write() 底层是 socket 网络写，
     * 绝不能在 UI 主线程执行（会抛 NetworkOnMainThreadException）。
     * UI 线程只把字节放入队列，由专用后台写线程串行取出并写入 channel。
     */
    private val writeQueue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
    @Volatile private var writeThread: Thread? = null
    /** 记住 PTY 尺寸，shell 重建时复用 */
    private var shellCols: Int = 80
    private var shellRows: Int = 24

    /** SSH 隧道管理器（连接成功后创建） */
    @Volatile var tunnelManager: SshTunnelManager? = null
        private set
    /** 连接成功回调，用于让 ViewModel 应用隧道配置 */
    var onConnected: ((Session) -> Unit)? = null
    /** 诊断日志回调（由 ViewModel 注入，仅调试开关打开时记录到终端面板） */
    var onLog: ((String) -> Unit)? = null
    /** SSH 模块日志统一落盘到全局日志（不受调试开关影响，便于事后导出排查） */
    private fun log(msg: String) {
        AppLogger.i("SSH", msg)
        onLog?.invoke(msg)
    }

    fun connect(cols: Int, rows: Int, timeoutSec: Int = 15, keepAliveSec: Int = 30) {
        _state.value = SshState.CONNECTING
        _message.value = L10n.pick("正在连接", "Connecting to") + " ${profile.host}:${profile.port}"
        log("connect: 开始 ${profile.username}@${profile.host}:${profile.port}")
        try {
            JSch.setConfig("StrictHostKeyChecking", "no")
            // 认证顺序：配置了私钥则优先公钥，否则优先密码。keyboard-interactive
            // 在多数 Linux 服务器（如 Ubuntu 默认配置）上是必需项。
            val authOrder = if (profile.usePrivateKey && profile.privateKeyContent.isNotBlank())
                "publickey,password,keyboard-interactive"
            else
                "password,keyboard-interactive,publickey"
            JSch.setConfig("PreferredAuthentications", authOrder)

            val j = JSch()
            var identityAdded = false
            if (profile.usePrivateKey && profile.privateKeyContent.isNotBlank()) {
                try {
                    j.addIdentity(
                        "remoteByKey",
                        profile.privateKeyContent.toByteArray(Charsets.UTF_8),
                        if (profile.password.isNotBlank()) profile.password.toByteArray(Charsets.UTF_8) else null,
                        null
                    )
                    identityAdded = true
                } catch (e: Exception) {
                    _message.value = L10n.pick("私钥解析失败", "Private key parsing failed") + ": ${e.message ?: e.javaClass.simpleName}" + L10n.pick("，将尝试密码登录", ", trying password authentication")
                }
            }
            // 关键：必须设置 UserInfo，否则 keyboard-interactive / password 认证
            // 无法响应服务器的凭据挑战，导致 "Auth fail"。
            val s = j.getSession(profile.username, profile.host, profile.port)
            val userInfo = object : UserInfo {
                override fun getPassword(): String = profile.password
                override fun getPassphrase(): String = profile.password
                override fun promptPassword(message: String?): Boolean = profile.password.isNotBlank()
                override fun promptPassphrase(message: String?): Boolean = profile.password.isNotBlank()
                override fun promptYesNo(message: String?): Boolean = true
                override fun showMessage(message: String?) {
                    if (!message.isNullOrBlank()) _message.value = message
                }
            }
            s.setUserInfo(userInfo)
            if (profile.password.isNotBlank()) s.setPassword(profile.password)
            // KeepAlive：定期发送 SSH 级心跳，避免 NAT/防火墙因空闲断开长连接。0=关闭。
            val keep = keepAliveSec.coerceIn(0, 300)
            if (keep > 0) {
                s.serverAliveInterval = keep
                s.serverAliveCountMax = 3
            }
            val timeoutMs = timeoutSec.coerceIn(5, 120) * 1000
            log("connect: timeout=${timeoutSec}s keepAlive=${if (keep > 0) "${keep}s" else "off"}")
            s.connect(timeoutMs)
            log("connect: session 已连接 isConnected=${s.isConnected}")
            jsch = j
            session = s
            tunnelManager = SshTunnelManager(s)
            _state.value = SshState.CONNECTED
            _message.value = if (identityAdded) L10n.pick("已连接（私钥）", "Connected (private key)") else L10n.pick("已连接", "Connected")
            // 通知 ViewModel 应用隧道配置（在 IO 线程，隧道 start 含网络操作）
            try { onConnected?.invoke(s) } catch (_: Exception) {}
            startShell(cols, rows)
        } catch (e: Exception) {
            log("connect: 失败 ${e.javaClass.simpleName}: ${e.message}")
            _state.value = SshState.ERROR
            _message.value = L10n.pick("连接失败", "Connection failed") + ": ${friendlyError(e)}"
        }
    }

    /** 把底层异常翻译成中文提示，方便用户自查连接参数。 */
    private fun friendlyError(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("Auth fail", true) || msg.contains("authentication", true) ->
                L10n.pick("认证失败，请核对用户名/密码或私钥（服务器可能禁用密码登录）", "Authentication failed. Check username/password or private key (password auth may be disabled)")
            msg.contains("timeout", true) || e is java.net.SocketTimeoutException ->
                L10n.pick("连接超时，请检查主机地址、端口及网络连通性", "Connection timed out. Check the host, port and network connectivity")
            msg.contains("refused", true) ->
                L10n.pick("连接被拒绝，请确认 SSH 服务已启动、端口正确", "Connection refused. Check the SSH service is running and the port is correct")
            msg.contains("UnknownHost", true) || e is java.net.UnknownHostException ->
                L10n.pick("无法解析主机地址，请检查地址是否填写正确", "Cannot resolve the host address. Check the address is correct")
            msg.contains("unreachable", true) ->
                L10n.pick("网络不可达，请检查路由或防火墙", "Network unreachable. Check routing or firewall")
            else -> msg
        }
    }

    private fun startShell(cols: Int, rows: Int) {
        val s = session ?: run { log("startShell: session 为 null，跳过"); return }
        shellCols = cols
        shellRows = rows
        try {
            val ch = s.openChannel("shell") as ChannelShell
            ch.setPtyType("xterm-256color")
            ch.setPtySize(cols, rows, 0, 0)
            log("startShell: 正在连接 shell channel")
            ch.connect(10_000)
            log("startShell: shell channel 已连接 isConnected=${ch.isConnected} isClosed=${ch.isClosed}")
            shell = ch
            // 启动专用后台写线程：UI 只入队，socket 写在此线程完成（参考 ConnectBot）
            running.set(true)
            startWriterThread()

            Thread({
                val buf = ByteArray(8192)
                var reason = L10n.pick("shell 读取结束", "shell read ended")
                try {
                    val input = ch.inputStream
                    log("shell reader: 开始读取，流可用")
                    while (running.get()) {
                        val n = input.read(buf)
                        if (n < 0) { reason = L10n.pick("服务端关闭了 shell（EOF）", "server closed the shell (EOF)"); break }
                        if (n > 0) onShellData?.invoke(buf.copyOf(n))
                    }
                    if (running.get()) reason = L10n.pick("读取循环正常结束", "read loop ended normally")
                } catch (e: Exception) {
                    reason = L10n.pick("读取异常", "read error") + " ${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    log("shell reader: 退出（$reason）isConnected=${ch.isConnected} isClosed=${ch.isClosed}")
                    if (running.getAndSet(false)) {
                        _state.value = SshState.DISCONNECTED
                        _message.value = L10n.pick("Shell 已断开", "Shell disconnected") + ": $reason"
                        onShellClosed?.invoke()
                    }
                }
            }, "SSH-Shell-Reader").apply { isDaemon = true; start() }
        } catch (e: Exception) {
            log("startShell: 异常 ${e.javaClass.simpleName}: ${e.message}")
            _state.value = SshState.ERROR
            _message.value = L10n.pick("启动 Shell 失败", "Failed to start shell") + ": ${e.message}"
        }
    }

    /** shell 输出字节回调（后台线程） */
    var onShellData: ((ByteArray) -> Unit)? = null
    var onShellClosed: (() -> Unit)? = null

    /**
     * 专用写线程：阻塞取队列，在后台完成真正的 socket 写入。
     * 这是修复 NetworkOnMainThreadException 的核心——UI 线程绝不碰网络写。
     */
    private fun startWriterThread() {
        if (writeThread?.isAlive == true) return
        val t = Thread({
            log("writer: 写线程启动")
            while (running.get()) {
                try {
                    // poll 带超时，便于断开时能及时退出
                    val bytes = writeQueue.poll(300, java.util.concurrent.TimeUnit.MILLISECONDS)
                        ?: continue
                    val ch = shell
                    if (ch == null || !ch.isConnected || ch.isClosed) {
                        log("writer: !! shell 不可用，丢弃 ${bytes.size} 字节")
                        continue
                    }
                    // 每次现取全新 outputStream，绝不缓存复用（复用会 Already closed）
                    val stream = ch.outputStream
                    stream.write(bytes)
                    stream.flush()
                    log("writer: 写入成功 len=${bytes.size}")
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    log("writer: !! 写入异常 ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            log("writer: 写线程退出")
        }, "SSH-Shell-Writer").apply { isDaemon = true }
        writeThread = t
        t.start()
    }

    /** UI 线程调用：只负责任务入队，绝不在此做网络写。 */
    fun sendInput(text: String) {
        if (text.isEmpty()) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        log("sendInput: 入队 len=${bytes.size} text=[${text.take(12).replace("\r", "\\r").replace("\n", "\\n")}]")
        writeQueue.offer(bytes)
    }

    fun resize(cols: Int, rows: Int) {
        try {
            (shell as? ChannelShell)?.setPtySize(cols, rows, 0, 0)
        } catch (_: Exception) {
        }
    }

    fun getSession(): Session? = session

    fun disconnect() {
        running.set(false)
        writeThread?.interrupt()
        writeThread = null
        writeQueue.clear()
        try {
            tunnelManager?.close()
        } catch (_: Exception) {
        }
        tunnelManager = null
        try {
            shell?.disconnect()
        } catch (_: Exception) {
        }
        try {
            session?.disconnect()
        } catch (_: Exception) {
        }
        shell = null
        session = null
        jsch = null
        _state.value = SshState.DISCONNECTED
        _message.value = L10n.pick("已断开", "Disconnected")
    }
}
