package com.remoteby.app.vnc

import android.util.Log
import com.gaurav.avnc.vnc.UserCredential
import com.gaurav.avnc.vnc.VncClient
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.L10n
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AVNC native VNC 内核（libvncclient）门面。
 *
 * 与旧的纯 Java RfbClient 接口保持兼容：connect/disconnect/sendPointer/sendKey，
 * 但底层换成 AVNC 的 VncClient（JNI 到 libnative-vnc.so），支持
 * Raw/CopyRect/Hextile/ZRLE/Tight 及 VNC Auth/TLS/VeNCrypt。
 *
 * 帧不再以 Bitmap 输出，而是由 [VncGlView] 的渲染线程调用
 * [VncClient.uploadFrameTexture] 直接把 native 帧缓冲上传为 OpenGL 纹理。
 */
class AvncVncEngine(
    private val host: String,
    private val port: Int,
    private val password: String,
    private val quality: Int,
    private val listener: Listener
) : VncClient.Observer {

    interface Listener {
        fun onState(state: VncState, message: String)
        fun onFrameSize(width: Int, height: Int)
        fun onFrameUpdated()
        fun onBell()
        fun onCutText(text: String) {}
    }

    @Volatile var client: VncClient? = null
    @Volatile var frameWidth: Int = 0
    @Volatile var frameHeight: Int = 0

    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    fun connect() {
        disconnect()
        running.set(true)
        listener.onState(VncState.CONNECTING, L10n.pick("正在连接", "Connecting to") + " $host:$port")
        try {
            VncClient.loadLibrary()
        } catch (t: Throwable) {
            listener.onState(VncState.ERROR, L10n.pick("加载 VNC 内核失败", "Failed to load VNC core") + ": ${t.message}")
            return
        }
        thread = Thread({
            val c = VncClient(this)
            client = c
            try {
                // securityType=0 自动协商；useLocalCursor=true；imageQuality 映射；
                // useRawEncoding=false 让 libvncclient 自选高效编码（含 Tight/ZRLE）
                c.configure(0, true, quality.coerceIn(0, 9), false)
                listener.onState(VncState.CONNECTING, L10n.pick("正在握手", "Handshaking with") + " $host:$port")
                c.connect(host, port)
                AppLogger.i("VNC", "native 握手完成 connected=${c.connected}")
                listener.onState(VncState.CONNECTED, L10n.pick("已连接", "Connected to") + " $host:$port")
                // 主动请求首帧：部分服务端不会在握手后主动推送，需显式请求才会出画面
                try { c.refreshFrameBuffer() } catch (_: Throwable) {}
                while (running.get()) {
                    c.processServerMessage()
                }
            } catch (t: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "VNC 会话异常", t)
                    AppLogger.e("VNC", "native 会话异常: ${friendlyError(t)}", t)
                    listener.onState(VncState.ERROR, friendlyError(t))
                }
            } finally {
                try { c.cleanup() } catch (_: Throwable) {}
                client = null
                if (running.get()) listener.onState(VncState.DISCONNECTED, L10n.pick("已断开", "Disconnected"))
                running.set(false)
            }
        }, "VNC-AVNC-Engine").apply { isDaemon = true; start() }
    }

    fun disconnect() {
        running.set(false)
        val c = client
        client = null
        // cleanup 需要在会话线程执行以避免 native 重入；这里仅置位并打断阻塞读取
        try { c?.setFrameBufferUpdatesPaused(false) } catch (_: Throwable) {}
        val t = thread
        thread = null
        if (t != null && t.isAlive && t !== Thread.currentThread()) {
            try { t.join(800) } catch (_: InterruptedException) {}
        }
        listener.onState(VncState.DISCONNECTED, L10n.pick("已断开", "Disconnected"))
    }

    fun sendPointer(x: Int, y: Int, mask: Int) {
        val c = client
        if (c == null) { AppLogger.w("VNC-指针", "sendPointer: client 为 null，丢弃"); return }
        try {
            // 用可靠版本：阻塞读锁确保相对移动的每个 PointerEvent 都写入 native socket，
            // 并据实记录 native 返回值（之前无条件打印“已发送”掩盖了静默丢弃）。
            val sent = c.sendPointerEventReliable(x, y, mask)
            AppLogger.d("VNC-指针", "native sendPointerEvent x=$x y=$y mask=$mask connected=${c.connected} sent=$sent")
        } catch (t: Throwable) {
            AppLogger.e("VNC-指针", "native sendPointerEvent 异常", t)
        }
    }

    /** 仅更新客户端指针位置（不发网络事件），用于触摸板滑动时立即渲染光标 */
    fun movePointer(x: Int, y: Int) {
        try { client?.moveClientPointer(x, y) } catch (_: Throwable) {}
    }

    /** native 侧当前指针坐标（触摸板相对模式的起始位置） */
    fun getPointerPosition(): Pair<Int, Int> {
        val c = client
        return if (c != null) c.pointerX to c.pointerY else 0 to 0
    }

    /** 触摸板/相对模式下忽略服务端指针回传，避免光标被服务端拉回原位 */
    fun setIgnoreServerPointer(ignore: Boolean) {
        try { client?.ignorePointerMovesByServer = ignore } catch (_: Throwable) {}
    }

    fun sendKey(keysym: Int, down: Boolean) {
        try { client?.sendKeyEvent(keysym, 0, down) } catch (_: Throwable) {}
    }

    fun refresh() {
        try { client?.refreshFrameBuffer() } catch (_: Throwable) {}
    }

    /** 发送剪贴板文本到远端（ClientCutText，支持 UTF-8）。 */
    fun sendCutText(text: String) {
        try { client?.sendCutText(text) } catch (_: Throwable) {}
    }

    // ============ VncClient.Observer ============

    override fun getVncPassword(): String = password

    override fun getVncCredentials(): UserCredential = UserCredential("", password)

    override fun verifyVncServerCertificate(certificate: X509Certificate): Boolean = true

    override fun onCutTextReceived(text: String) { listener.onCutText(text) }

    override fun onFramebufferUpdated() {
        listener.onFrameUpdated()
    }

    override fun onFramebufferSizeChanged(width: Int, height: Int) {
        frameWidth = width
        frameHeight = height
        listener.onFrameSize(width, height)
    }

    override fun onPointerMoved(x: Int, y: Int) { /* 客户端指针位置由 GL 渲染维护 */ }

    override fun onBell() { listener.onBell() }

    private fun friendlyError(t: Throwable): String {
        val m = t.message ?: t.javaClass.simpleName
        return when {
            m.contains("refused", true) -> L10n.pick("连接被拒绝，请确认 VNC 服务已启动", "Connection refused. Please check the VNC service is running")
            m.contains("timeout", true) -> L10n.pick("连接超时，请检查主机与端口", "Connection timed out. Please check the host and port")
            m.contains("auth", true) || m.contains("password", true) -> L10n.pick("认证失败，请检查 VNC 密码", "Authentication failed. Please check the VNC password")
            else -> m
        }
    }

    companion object {
        private const val TAG = "AvncVncEngine"
    }
}
