package com.remoteby.app.vnc

import com.remoteby.app.util.L10n
import com.remoteby.app.vnc.rfb.FrameSource
import com.remoteby.app.vnc.rfb.OpenSourceVncEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VncState {
    IDLE, CONNECTING, CONNECTED, DISCONNECTED, ERROR
}

/**
 * VNC 客户端门面。
 *
 * 协议内核已替换为从 android-vnc-viewer (GPLv2) 移植的 [OpenSourceVncEngine]，
 * 支持 RFB 3.3/3.8 握手、VNC/DES 认证，以及 Raw/CopyRect/RRE/CoRRE/
 * Hextile/ZRLE/Zlib 多种编码。此类保持与界面层原有的接口不变。
 */
class RfbClient(
    private val host: String,
    private val port: Int,
    private val password: String,
    private val quality: Int = 1
) {

    private val _state = MutableStateFlow(VncState.IDLE)
    val state: StateFlow<VncState> = _state.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    @Volatile
    var frameWidth: Int = 0

    @Volatile
    var frameHeight: Int = 0

    /** 帧数据源，供绘制线程读取像素（不传递 Bitmap 引用，避免跨线程共享） */
    val frameSource: FrameSource?
        get() = engine

    private var engine: OpenSourceVncEngine? = null
    private var thread: Thread? = null
    @Volatile
    private var running = false

    private val callback = object : OpenSourceVncEngine.FrameCallback {
        override fun onFrameSize(width: Int, height: Int) {
            frameWidth = width
            frameHeight = height
        }

        override fun onFrame() {
            // 帧已就绪；绘制线程通过 frameSource 轮询 frameSeq 自行取帧，无需在这里传 Bitmap。
        }

        override fun onState(state: String, message: String) {
            _state.value = when (state) {
                "connecting" -> VncState.CONNECTING
                "connected" -> VncState.CONNECTED
                "disconnected" -> VncState.DISCONNECTED
                "error" -> VncState.ERROR
                else -> _state.value
            }
            if (message.isNotBlank()) _message.value = message
        }
    }

    /** 在后台线程建立连接并进入消息循环，非阻塞。 */
    fun connect() {
        disconnect()
        running = true
        _state.value = VncState.CONNECTING
        _message.value = L10n.pick("正在连接", "Connecting to") + " $host:$port"
        val eng = OpenSourceVncEngine(host, port, password, quality, callback)
        engine = eng
        thread = Thread({
            try {
                eng.run()
            } catch (_: Throwable) {
                // 异常已由引擎通过 onState 上报
            } finally {
                running = false
            }
        }, "VNC-RFB-Engine").apply { isDaemon = true; start() }
    }

    fun disconnect() {
        running = false
        engine?.close()
        engine = null
        val t = thread
        thread = null
        if (t != null && t.isAlive && t !== Thread.currentThread()) {
            try { t.join(500) } catch (_: InterruptedException) {}
        }
        _state.value = VncState.DISCONNECTED
    }

    fun sendPointer(x: Int, y: Int, mask: Int) {
        engine?.sendPointer(x, y, 0, mask)
    }

    fun sendKey(keysym: Int, down: Boolean) {
        engine?.sendKey(keysym, down)
    }

    /** 向远端发送一段文本（逐字符按下/抬起）。 */
    fun sendText(text: String) {
        text.forEach { c ->
            val key = charToKeysym(c)
            sendKey(key, true)
            sendKey(key, false)
        }
    }

    companion object {
        /** 常用 X11 keysym，供虚拟键盘使用 */
        const val KEY_BACKSPACE = 0xff08
        const val KEY_TAB = 0xff09
        const val KEY_RETURN = 0xff0d
        const val KEY_ESCAPE = 0xff1b
        const val KEY_DELETE = 0xffff
        const val KEY_INSERT = 0xff63
        const val KEY_HOME = 0xff50
        const val KEY_END = 0xff57
        const val KEY_PAGE_UP = 0xff55
        const val KEY_PAGE_DOWN = 0xff56
        const val KEY_LEFT = 0xff51
        const val KEY_UP = 0xff52
        const val KEY_RIGHT = 0xff53
        const val KEY_DOWN = 0xff54
        const val KEY_SHIFT = 0xffe1
        const val KEY_CONTROL = 0xffe3
        const val KEY_ALT = 0xffe9
        const val KEY_SUPER = 0xffeb          // Windows/Meta 键
        const val KEY_SPACE = 0x20
        // 功能键 F1–F12
        val KEY_F1 = intArrayOf(
            0xffbe, 0xffbf, 0xffc0, 0xffc1, 0xffc2, 0xffc3,
            0xffc4, 0xffc5, 0xffc6, 0xffc7, 0xffc8, 0xffc9
        )

        fun charToKeysym(c: Char): Int = when (c) {
            in 'a'..'z' -> c.code
            in 'A'..'Z' -> c.code
            in '0'..'9' -> c.code
            ' ' -> 0x20
            else -> c.code
        }
    }
}
