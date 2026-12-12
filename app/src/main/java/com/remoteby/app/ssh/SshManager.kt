package com.remoteby.app.ssh

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import com.remoteby.app.data.ConnectionProfile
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
    /** 写入需串行化：UI 输入与虚拟键可能并发调用 */
    private val writeLock = Any()
    /** 记住 PTY 尺寸，shell 重建时复用 */
    private var shellCols: Int = 80
    private var shellRows: Int = 24

    /** SSH 隧道管理器（连接成功后创建） */
    @Volatile var tunnelManager: SshTunnelManager? = null
        private set
    /** 连接成功回调，用于让 ViewModel 应用隧道配置 */
    var onConnected: ((Session) -> Unit)? = null
    /** 诊断日志回调（由 ViewModel 注入，仅调试开关打开时记录） */
    var onLog: ((String) -> Unit)? = null
    private fun log(msg: String) { onLog?.invoke(msg) }

    fun connect(cols: Int, rows: Int) {
        _state.value = SshState.CONNECTING
        _message.value = "正在连接 ${profile.host}:${profile.port}"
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
                    _message.value = "私钥解析失败: ${e.message ?: e.javaClass.simpleName}，将尝试密码登录"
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
            s.connect(15_000)
            log("connect: session 已连接 isConnected=${s.isConnected}")
            jsch = j
            session = s
            tunnelManager = SshTunnelManager(s)
            _state.value = SshState.CONNECTED
            _message.value = if (identityAdded) "已连接（私钥）" else "已连接"
            // 通知 ViewModel 应用隧道配置（在 IO 线程，隧道 start 含网络操作）
            try { onConnected?.invoke(s) } catch (_: Exception) {}
            startShell(cols, rows)
        } catch (e: Exception) {
            log("connect: 失败 ${e.javaClass.simpleName}: ${e.message}")
            _state.value = SshState.ERROR
            _message.value = "连接失败: ${friendlyError(e)}"
        }
    }

    /** 把底层异常翻译成中文提示，方便用户自查连接参数。 */
    private fun friendlyError(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("Auth fail", true) || msg.contains("authentication", true) ->
                "认证失败，请核对用户名/密码或私钥（服务器可能禁用密码登录）"
            msg.contains("timeout", true) || e is java.net.SocketTimeoutException ->
                "连接超时，请检查主机地址、端口及网络连通性"
            msg.contains("refused", true) ->
                "连接被拒绝，请确认 SSH 服务已启动、端口正确"
            msg.contains("UnknownHost", true) || e is java.net.UnknownHostException ->
                "无法解析主机地址，请检查地址是否填写正确"
            msg.contains("unreachable", true) ->
                "网络不可达，请检查路由或防火墙"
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
            // 关键修复：JSch 的 getOutputStream() 每次都 new 一个全新的流实例，
            // 绝不能缓存复用——一旦该实例被关闭，之后所有写入都会抛 "Already closed"。
            // 因此这里不再保存 writer，sendInput 每次都向 channel 现取新流。
            running.set(true)

            Thread({
                val buf = ByteArray(8192)
                var reason = "shell 读取结束"
                try {
                    val input = ch.inputStream
                    log("shell reader: 开始读取，流可用")
                    while (running.get()) {
                        val n = input.read(buf)
                        if (n < 0) { reason = "服务端关闭了 shell（EOF）"; break }
                        if (n > 0) onShellData?.invoke(buf.copyOf(n))
                    }
                    if (running.get()) reason = "读取循环正常结束"
                } catch (e: Exception) {
                    reason = "读取异常 ${e.javaClass.simpleName}: ${e.message}"
                } finally {
                    log("shell reader: 退出（$reason）isConnected=${ch.isConnected} isClosed=${ch.isClosed}")
                    if (running.getAndSet(false)) {
                        _state.value = SshState.DISCONNECTED
                        _message.value = "Shell 已断开：$reason"
                        onShellClosed?.invoke()
                    }
                }
            }, "SSH-Shell-Reader").apply { isDaemon = true; start() }
        } catch (e: Exception) {
            log("startShell: 异常 ${e.javaClass.simpleName}: ${e.message}")
            _state.value = SshState.ERROR
            _message.value = "启动 Shell 失败: ${e.message}"
        }
    }

    /** shell 输出字节回调（后台线程） */
    var onShellData: ((ByteArray) -> Unit)? = null
    var onShellClosed: (() -> Unit)? = null

    fun sendInput(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val ch = shell
        log("sendInput: len=${bytes.size} text=[${text.take(12).replace("\r", "\\r").replace("\n", "\\n")}] shell=${ch != null} isConnected=${ch?.isConnected} isClosed=${ch?.isClosed}")
        if (ch == null || !ch.isConnected || ch.isClosed) {
            log("sendInput: !! shell 不可用（null/未连接/已关闭），数据丢弃，尝试重连")
            return
        }
        synchronized(writeLock) {
            try {
                // 每次现取全新 outputStream，绝不复用缓存实例（复用会 Already closed）
                val stream = ch.outputStream
                stream.write(bytes)
                stream.flush()
                log("sendInput: 写入成功（新流）len=${bytes.size}")
            } catch (e: Exception) {
                log("sendInput: !! 写入异常 ${e.javaClass.simpleName}: ${e.message}")
            }
        }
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
        _message.value = "已断开"
    }
}
