package com.remoteby.app.rdp

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.freerdp.freerdpcore.services.LibFreeRDP
import com.remoteby.app.util.L10n
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FreeRDP 引擎门面（libfreerdp2，Apache-2.0）。
 *
 * 连接参数经 freerdp_parse_arguments 传给 native；native 在 graphics 回调中
 * 报告尺寸，本引擎分配全屏 Bitmap，并用定时器循环调用 [LibFreeRDP.updateGraphics]
 * 让 native 把脏区画入该 Bitmap，再通过 [Listener] 通知界面刷新。
 */
class RdpEngine(
    private val context: Context,
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
    private val listener: Listener
) : LibFreeRDP.UITaskListener, FrameSource {

    interface Listener {
        fun onState(state: RdpState, message: String)
        fun onFrameSize(width: Int, height: Int)
        fun onFrameUpdated()
        fun onRemoteClipboard(text: String) {}
    }

    @Volatile private var inst = 0L
    @Volatile private var frameBitmap: Bitmap? = null
    @Volatile private var fbWidth = 0
    @Volatile private var fbHeight = 0
    private val running = AtomicBoolean(false)
    private var sessionThread: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 绘制线程读取的帧快照（只有 UI 绘制线程 setPixels/绘制，避免并发） */
    @Volatile private var framePixels: IntArray? = null
    @Volatile private var frameSeq = 0

    fun connect() {
        disconnect()
        running.set(true)
        listener.onState(RdpState.CONNECTING, L10n.pick("正在连接 RDP", "Connecting to RDP") + " $host:$port")
        sessionThread = Thread({
            var created = false
            try {
                inst = LibFreeRDP.newInstance(context.applicationContext)
                created = inst != 0L
                if (!created) throw RuntimeException(L10n.pick("创建 FreeRDP 实例失败", "Failed to create FreeRDP instance"))

                val args = buildArgs()
                if (!LibFreeRDP.parseArguments(inst, args)) {
                    throw RuntimeException(L10n.pick("解析 RDP 连接参数失败", "Failed to parse RDP connection parameters"))
                }

                listener.onState(RdpState.CONNECTING, L10n.pick("正在握手", "Handshaking with") + " $host:$port")
                val ok = LibFreeRDP.connect(inst)
                if (!ok) {
                    val err = runCatching { LibFreeRDP.getLastErrorString(inst) }.getOrNull()
                    throw RuntimeException(err ?: L10n.pick("RDP 连接失败", "RDP connection failed"))
                }
                listener.onState(RdpState.CONNECTED, L10n.pick("已连接", "Connected to") + " $host:$port")
                startGraphicsLoop()
            } catch (t: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "RDP 会话异常", t)
                    listener.onState(RdpState.ERROR, friendlyError(t))
                }
            } finally {
                stopGraphicsLoop()
                if (created && inst != 0L) {
                    runCatching { LibFreeRDP.disconnect(inst) }
                    runCatching { LibFreeRDP.free(inst) }
                }
                inst = 0L
                if (running.get()) listener.onState(RdpState.DISCONNECTED, L10n.pick("已断开", "Disconnected"))
                running.set(false)
            }
        }, "RDP-FreeRDP-Engine").apply { isDaemon = true; start() }
    }

    private fun buildArgs(): Array<String> {
        // /cert-ignore 允许自签名证书（已知限制：不做严格主机校验）
        val list = mutableListOf(
            "/v:$host",
            "/port:$port",
            "/cert-ignore",
            "/gfx",              // 使用图形管道，配合 updateGraphics
            "/rfx",              // 远程 FX 编解码，移动端效率较好
            "/scale:100"
        )
        if (username.isNotBlank()) list.add("/u:$username")
        if (password.isNotBlank()) list.add("/p:$password")
        // 键盘布局：中文输入法时不强指定，保持服务端默认
        return list.toTypedArray()
    }

    private val graphicsRunnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            val bm = frameBitmap
            if (inst != 0L && bm != null && fbWidth > 0 && fbHeight > 0) {
                try {
                    LibFreeRDP.updateGraphics(inst, bm, 0, 0, fbWidth, fbHeight)
                    // 拷贝 native 写入的 bitmap 到像素数组（绘制线程独占消费）
                    val w = fbWidth
                    val h = fbHeight
                    var px = framePixels
                    if (px == null || px.size != w * h) {
                        px = IntArray(w * h)
                        framePixels = px
                    }
                    bm.getPixels(px, 0, w, 0, 0, w, h)
                    frameSeq++
                    listener.onFrameUpdated()
                } catch (t: Throwable) {
                    Log.w(TAG, "updateGraphics", t)
                }
            }
            mainHandler.postDelayed(this, 40) // ~25fps
        }
    }

    private fun startGraphicsLoop() {
        mainHandler.post(graphicsRunnable)
    }

    private fun stopGraphicsLoop() {
        mainHandler.removeCallbacks(graphicsRunnable)
    }

    fun disconnect() {
        running.set(false)
        stopGraphicsLoop()
        val i = inst
        inst = 0L
        if (i != 0L) {
            runCatching { LibFreeRDP.disconnect(i) }
            runCatching { LibFreeRDP.free(i) }
        }
        val t = sessionThread
        sessionThread = null
        if (t != null && t.isAlive && t !== Thread.currentThread()) {
            try { t.join(800) } catch (_: InterruptedException) {}
        }
        listener.onState(RdpState.DISCONNECTED, L10n.pick("已断开", "Disconnected"))
    }

    // ============ 输入 ============
    fun sendPointer(x: Int, y: Int, mask: Int) {
        // FreeRDP PTR_FLAGS: 1=DOWN 2=UP, 0x100=LEFT 0x200=MIDDLE 0x400=RIGHT, 0x800/0x1000=WHEEL
        var flags = 0
        if (mask and 1 != 0) flags = 0x108          // left down
        else if (mask and 2 != 0) flags = 0x208     // middle down
        else if (mask and 4 != 0) flags = 0x408     // right down
        else if (mask and 8 != 0) flags = 0x800     // wheel up
        else if (mask and 16 != 0) flags = 0x1000   // wheel down
        else flags = 2                              // release/move
        try { if (inst != 0L) LibFreeRDP.sendCursorEvent(inst, x, y, flags) } catch (_: Throwable) {}
    }

    /** 发送剪贴板文本到远端 */
    fun sendCutText(text: String) {
        try { if (inst != 0L) LibFreeRDP.sendClipboardData(inst, text) } catch (_: Throwable) {}
    }

    /** 发送 Android KeyEvent keycode */
    fun sendKey(keycode: Int, down: Boolean) {
        try { if (inst != 0L) LibFreeRDP.sendKeyEvent(inst, keycode, down) } catch (_: Throwable) {}
    }

    /** 发送 Unicode 文本（系统输入法上屏的中文/英文/数字），逐字符成对按下/抬起 */
    fun sendUnicodeText(text: String) {
        if (inst == 0L || text.isEmpty()) return
        try {
            for (cp in text.codePoints().toArray()) {
                LibFreeRDP.sendUnicodeKeyEvent(inst, cp, true)
                LibFreeRDP.sendUnicodeKeyEvent(inst, cp, false)
            }
        } catch (_: Throwable) {}
    }

    // ============ 供绘制线程读取 ============
    override fun getFramePixels(): IntArray? = framePixels
    override fun getFrameSeq(): Int = frameSeq
    override fun getFrameWidth(): Int = fbWidth
    override fun getFrameHeight(): Int = fbHeight

    // ============ UITaskListener 回调（native 线程调用）============

    override fun OnConnectionSuccess(inst: Long) {}

    override fun OnConnectionFailure(inst: Long) {
        if (running.get()) listener.onState(RdpState.ERROR, L10n.pick("RDP 连接失败", "RDP connection failed"))
    }

    override fun OnPreConnect(inst: Long) {}

    override fun OnDisconnecting(inst: Long) {}

    override fun OnDisconnected(inst: Long) {
        running.set(false)
        listener.onState(RdpState.DISCONNECTED, L10n.pick("远端已断开连接", "Remote host disconnected the connection"))
    }

    override fun OnSettingsChanged(inst: Long, width: Int, height: Int, bpp: Int) {}

    override fun OnAuthenticate(inst: Long, username: StringBuilder, domain: StringBuilder, password: StringBuilder): Boolean {
        username.clear(); username.append(this@RdpEngine.username)
        password.clear(); password.append(this@RdpEngine.password)
        return true
    }

    override fun OnGatewayAuthenticate(inst: Long, username: StringBuilder, domain: StringBuilder, password: StringBuilder): Boolean = false

    override fun OnVerifyCertificate(inst: Long, commonName: String?, subject: String?, issuer: String?, fingerprint: String?, hostMismatch: Boolean): Int = 1

    override fun OnVerifyChangedCertificate(inst: Long, commonName: String?, subject: String?, issuer: String?, fingerprint: String?, oldSubject: String?, oldIssuer: String?, oldFingerprint: String?): Int = 1

    override fun OnGraphicsUpdate(inst: Long, x: Int, y: Int, width: Int, height: Int) {}

    override fun OnGraphicsResize(inst: Long, width: Int, height: Int, bpp: Int) {
        if (width <= 0 || height <= 0 || width > 4096 || height > 4096) return
        fbWidth = width
        fbHeight = height
        frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        framePixels = IntArray(width * height)
        listener.onFrameSize(width, height)
    }

    override fun OnRemoteClipboardChanged(inst: Long, data: String?) {
        if (!data.isNullOrBlank()) listener.onRemoteClipboard(data)
    }

    private fun friendlyError(t: Throwable): String {
        val m = t.message ?: t.javaClass.simpleName
        return when {
            m.contains("refused", true) -> L10n.pick("连接被拒绝，请确认远程桌面已启用", "Connection refused. Please check Remote Desktop is enabled")
            m.contains("timeout", true) -> L10n.pick("连接超时，请检查主机与端口", "Connection timed out. Please check the host and port")
            m.contains("credential", true) || m.contains("auth", true) -> L10n.pick("认证失败，请检查用户名密码", "Authentication failed. Please check the username and password")
            m.contains("证书", true) || m.contains("cert", true) -> L10n.pick("证书校验失败", "Certificate verification failed")
            else -> m
        }
    }

    companion object {
        private const val TAG = "RdpEngine"
        init {
            // 按 FreeRDP 依赖顺序加载（ClassLoader 默认会按需加载，这里显式保证顺序）
            val libs = arrayOf("c++_shared", "crypto", "ssl", "winpr2", "freerdp2", "freerdp-client2", "freerdp-android")
            for (l in libs) {
                runCatching { System.loadLibrary(l) }.onFailure { Log.w(TAG, "预加载 $l 失败: ${it.message}") }
            }
        }
    }
}

enum class RdpState {
    IDLE, CONNECTING, CONNECTED, DISCONNECTED, ERROR
}
