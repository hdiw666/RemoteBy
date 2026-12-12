package com.remoteby.app.rdp

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import com.remoteby.app.data.ConnectionProfile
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
            _state.value = state
            if (message.isNotBlank()) _message.value = message
        }
        override fun onFrameSize(width: Int, height: Int) {
            _frameW.value = width
            _frameH.value = height
        }
        override fun onFrameUpdated() { _frameTick.value++ }
    }

    fun connect(profile: ConnectionProfile) {
        disconnect()
        val eng = RdpEngine(getApplication(), profile.host, profile.port, profile.username, profile.password, listener)
        engine = eng
        eng.connect()
    }

    fun getEngine(): RdpEngine? = engine

    fun sendPointer(x: Int, y: Int, mask: Int) { engine?.sendPointer(x, y, mask) }
    fun sendKey(keycode: Int, down: Boolean) { engine?.sendKey(keycode, down) }
    fun sendText(text: String) { engine?.sendUnicodeText(text) }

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
