package com.remoteby.app.rdp

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RdpViewModel(app: Application) : AndroidViewModel(app) {

    private var engine: RdpEngine? = null

    private val _state = MutableStateFlow(RdpState.IDLE)
    val state: StateFlow<RdpState> = _state.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _frameW = MutableStateFlow(0)
    private val _frameH = MutableStateFlow(0)
    private val _frameTick = MutableStateFlow(0)
    val frameW: StateFlow<Int> = _frameW.asStateFlow()
    val frameH: StateFlow<Int> = _frameH.asStateFlow()
    val frameTick: StateFlow<Int> = _frameTick.asStateFlow()

    /** 供 RdpSurfaceView 轮询帧 */
    val frameSource: FrameSource?
        get() = engine

    private val listener = object : RdpEngine.Listener {
        override fun onState(state: RdpState, message: String) {
            AppLogger.i("RDP", "状态=$state $message")
            _state.value = state
            if (message.isNotBlank()) _message.value = message
        }
        override fun onFrameSize(width: Int, height: Int) {
            AppLogger.i("RDP", "帧尺寸 ${width}x${height}")
            _frameW.value = width
            _frameH.value = height
        }
        override fun onFrameUpdated() { _frameTick.value++ }
        override fun onRemoteClipboard(text: String) { _remoteClipboard.value = text }
    }

    private val _remoteClipboard = MutableStateFlow("")
    /** 远端发来的剪贴板文本，UI 层监听后写入系统剪贴板 */
    val remoteClipboard: StateFlow<String> = _remoteClipboard.asStateFlow()

    fun connect(profile: ConnectionProfile) {
        AppLogger.i("RDP", "connect: ${profile.host}:${profile.port} user=${profile.username}")
        disconnect()
        val eng = RdpEngine(getApplication(), profile.host, profile.port, profile.username, profile.password, listener)
        engine = eng
        eng.connect()
    }

    fun getEngine(): RdpEngine? = engine

    // 当前指针坐标（RDP native 无查询接口，由 UI 层触摸/触摸板维护）
    private var lastX = 0
    private var lastY = 0

    fun sendPointer(x: Int, y: Int, mask: Int) {
        if (mask != 0) { lastX = x; lastY = y }
        engine?.sendPointer(x, y, mask)
    }

    /** 仅移动指针（不发按键） */
    fun movePointer(x: Int, y: Int) {
        lastX = x; lastY = y
        engine?.sendPointer(x, y, 0)
    }

    fun getPointer(): Pair<Int, Int> = lastX to lastY

    /** 在当前指针位置点击，掩码同 VNC：1=左 2=中 4=右 8=滚轮上 16=滚轮下 */
    fun mouseClick(mask: Int) {
        engine?.sendPointer(lastX, lastY, mask)
        engine?.sendPointer(lastX, lastY, 0)
    }

    fun sendKey(keycode: Int, down: Boolean) { engine?.sendKey(keycode, down) }
    fun sendText(text: String) { engine?.sendUnicodeText(text) }
    fun sendCutText(text: String) { engine?.sendCutText(text) }

    /** 供截图读取当前帧像素 */
    fun getFramePixels(): IntArray? = engine?.getFramePixels()
    fun getFrameWidth(): Int = engine?.getFrameWidth() ?: 0
    fun getFrameHeight(): Int = engine?.getFrameHeight() ?: 0

    fun disconnect() {
        engine?.disconnect()
        engine = null
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}

/** RDP 帧数据接口：绘制线程只读像素，engine 负责写入 */
interface FrameSource {
    fun getFramePixels(): IntArray?
    fun getFrameSeq(): Int
    fun getFrameWidth(): Int
    fun getFrameHeight(): Int
}
