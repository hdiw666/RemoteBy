package com.remoteby.app.vnc

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.ssh.VncSshTunnel
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.L10n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VncViewModel : ViewModel() {

    private var engine: AvncVncEngine? = null
    private var tunnel: VncSshTunnel? = null

    private val _state = MutableStateFlow(VncState.IDLE)
    val state: StateFlow<VncState> = _state.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    /** 帧尺寸与刷新信号，驱动 GL 视图更新 */
    private val _frameW = MutableStateFlow(0)
    private val _frameH = MutableStateFlow(0)
    private val _frameTick = MutableStateFlow(0)
    val frameW: StateFlow<Int> = _frameW.asStateFlow()
    val frameH: StateFlow<Int> = _frameH.asStateFlow()
    val frameTick: StateFlow<Int> = _frameTick.asStateFlow()

    private val listener = object : AvncVncEngine.Listener {
        override fun onState(state: VncState, message: String) {
            AppLogger.i("VNC", "状态=$state $message")
            _state.value = state
            if (message.isNotBlank()) _message.value = message
        }

        override fun onFrameSize(width: Int, height: Int) {
            AppLogger.i("VNC", "帧尺寸 ${width}x${height}")
            _frameW.value = width
            _frameH.value = height
        }

        override fun onFrameUpdated() {
            _frameTick.value++
        }

        override fun onBell() { /* 可播放提示音 */ }

        override fun onCutText(text: String) {
            _remoteClipboard.value = text
        }
    }

    private val _remoteClipboard = MutableStateFlow("")
    /** 远端发来的剪贴板文本，UI 层监听后写入系统剪贴板 */
    val remoteClipboard: StateFlow<String> = _remoteClipboard.asStateFlow()

    /**
     * 连接 VNC。[sshProfile] 非空时先经该 SSH 连接建立本地端口转发，
     * VNC 客户端改连 127.0.0.1:<隧道端口>，实现“VNC over SSH 隧道”。
     */
    fun connect(profile: ConnectionProfile, quality: Int, sshProfile: ConnectionProfile? = null) {
        AppLogger.i("VNC", "connect: ${profile.host}:${profile.port} quality=$quality viaSsh=${sshProfile != null}")
        disconnect()
        if (sshProfile == null) {
            startEngine(profile.host, profile.port, profile.password, quality)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = VncState.CONNECTING
            _message.value = L10n.pick("正在建立 SSH 隧道…", "Establishing SSH tunnel…")
            try {
                val t = VncSshTunnel()
                val boundPort = t.open(sshProfile, profile.host, profile.port)
                tunnel = t
                AppLogger.i("VNC", "SSH 隧道已建立 本地端口=$boundPort")
                _message.value = L10n.pick(
                    "SSH 隧道已建立，正在连接 VNC（本地端口 $boundPort）",
                    "SSH tunnel established, connecting to VNC (local port $boundPort)"
                )
                withContext(Dispatchers.Main) {
                    startEngine("127.0.0.1", boundPort, profile.password, quality)
                }
            } catch (e: Exception) {
                AppLogger.e("VNC", "SSH 隧道建立失败", e)
                _state.value = VncState.ERROR
                _message.value = L10n.pick("SSH 隧道建立失败", "SSH tunnel setup failed") + ": " + (e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun startEngine(host: String, port: Int, password: String, quality: Int) {
        val eng = AvncVncEngine(host, port, password, quality, listener)
        engine = eng
        eng.connect()
    }

    fun getEngine(): AvncVncEngine? = engine

    fun disconnect() {
        engine?.disconnect()
        engine = null
        tunnel?.close()
        tunnel = null
    }

    fun sendPointer(x: Int, y: Int, mask: Int) {
        // 触摸板滑动发的是 mask=0，也必须更新坐标，否则 subsequent 点击会用旧落脚点
        lastX = x; lastY = y
        AppLogger.d("VNC-指针", "sendPointer x=$x y=$y mask=$mask engine=${engine != null}")
        engine?.sendPointer(x, y, mask)
    }

    /** 触摸板模式：滑动时先更新本地光标渲染，再发送相对移动 */
    fun movePointer(x: Int, y: Int) {
        lastX = x; lastY = y
        AppLogger.d("VNC-触摸板", "movePointer x=$x y=$y engine=${engine != null}")
        engine?.movePointer(x, y)
        engine?.sendPointer(x, y, 0)
    }

    /** 进入/退出触摸板相对模式时切换，防止服务端指针回传把光标拉回 */
    fun setIgnoreServerPointer(ignore: Boolean) {
        engine?.setIgnoreServerPointer(ignore)
    }

    /** 读取 native 侧当前指针坐标（触摸板模式进入时作为初值） */
    fun getPointerPosition(): Pair<Int, Int> {
        val c = engine?.client
        return if (c != null) c.pointerX to c.pointerY else lastX to lastY
    }

    fun sendKey(keysym: Int, down: Boolean) {
        engine?.sendKey(keysym, down)
    }

    fun refresh() {
        engine?.refresh()
    }

    /** 把本地剪贴板文本发送到远端 */
    fun sendCutText(text: String) {
        engine?.sendCutText(text)
    }

    /** 在当前指针位置点击一次（虚拟鼠标菜单）。RFB 按钮掩码：1=左 2=中 4=右 8=滚轮上 16=滚轮下 */
    fun mouseClick(mask: Int) {
        AppLogger.d("VNC-指针", "mouseClick mask=$mask at ($lastX,$lastY) engine=${engine != null}")
        engine?.sendPointer(lastX, lastY, mask)
        engine?.sendPointer(lastX, lastY, 0)
    }

    /** 拖动：从当前位置按下并移动到目标后释放 */
    fun mouseDrag(toX: Int, toY: Int) {
        engine?.sendPointer(lastX, lastY, 1)
        engine?.sendPointer(toX, toY, 1)
        engine?.sendPointer(toX, toY, 0)
        lastX = toX; lastY = toY
    }

    /** 向远端逐字符发送文本 */
    fun sendText(text: String) {
        text.forEach { c ->
            val key = charToKeysym(c)
            engine?.sendKey(key, true)
            engine?.sendKey(key, false)
        }
    }

    private fun charToKeysym(c: Char): Int = when (c) {
        in 'a'..'z', in 'A'..'Z', in '0'..'9' -> c.code
        ' ' -> 0x20
        '\n' -> 0xff0d
        else -> c.code
    }

    // 最后触摸位置（相对帧缓冲），供鼠标菜单使用
    @Volatile var lastX = 0
    @Volatile var lastY = 0

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}
