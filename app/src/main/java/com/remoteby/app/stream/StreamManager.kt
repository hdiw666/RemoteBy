package com.remoteby.app.stream

import android.content.Context
import android.util.Base64
import com.limelight.binding.audio.AndroidAudioRenderer
import com.limelight.binding.crypto.AndroidCryptoProvider
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.NvConnectionListener
import com.limelight.nvstream.StreamConfiguration
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.nvstream.input.MouseButtonPacket
import com.limelight.nvstream.jni.MoonBridge
import com.remoteby.app.data.GameKeyBinding
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.L10n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Moonlight/Sunshine 串流管理器。
 *
 * 封装配对（PIN）、主机信息获取、证书持久化与 NvConnection 生命周期。
 * native 层 libmoonlight-core.so 负责 GameStream 协议（RTSP/RTP/ENet），
 * Java 层渲染器负责 MediaCodec 硬解与 AudioTrack 播放。
 */
class StreamManager(private val context: Context) {

    companion object {
        private const val TAG = "STREAM"
        private const val PREFS = "stream_hosts"
        private const val UNIQUE_ID = "0123456789ABCDEF"
        private const val KEY_DOWN: Byte = 3
        private const val KEY_UP: Byte = 4
        // Moonlight evdev 扫描码：W/A/S/D
        private const val KEY_W: Short = 17
        private const val KEY_A: Short = 30
        private const val KEY_S: Short = 31
        private const val KEY_D: Short = 32

        @Volatile
        private var nativeLoaded = false

        /** 必须在任何 MoonBridge 调用前执行一次。MoonBridge 的 static 块已负责 loadLibrary + init。 */
        fun ensureNative(): Boolean {
            if (nativeLoaded) return true
            return try {
                // 访问静态字段触发 MoonBridge static 块（System.loadLibrary + init）
                @Suppress("UNUSED_EXPRESSION")
                MoonBridge.DR_OK
                nativeLoaded = true
                AppLogger.i(TAG, "native moonlight-core 已加载并初始化")
                true
            } catch (t: Throwable) {
                AppLogger.e(TAG, "native 加载失败", t)
                false
            }
        }
    }

    private val cryptoProvider = AndroidCryptoProvider(context.applicationContext)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var connection: NvConnection? = null

    /** 虚拟手柄是否已注册（每个串流连接注册一次，供模拟摇杆使用）。 */
    @Volatile
    private var gamepadRegistered = false

    /** PC 预设 WASD 摇杆当前按下的键码，避免每帧重复发送按下事件。 */
    private val wasdHeld = mutableSetOf<Short>()
    private val wasdLock = Any()

    /**
     * 手柄完整状态。Moonlight 的 sendMultiControllerInput 每次调用都会用传入值
     * 覆盖整只手柄状态，因此按键/摇杆/扳机必须合成同一份状态再发送，
     * 否则后发的事件会把先前的按键清掉（例如按着 A 推摇杆时 A 被松开）。
     */
    private val padLock = Any()
    private var padButtons = 0
    private var padLT = 0
    private var padRT = 0
    private var padLX: Short = 0
    private var padLY: Short = 0
    private var padRX: Short = 0
    private var padRY: Short = 0

    /** 当前连接是否在进行中 */
    fun isConnected(): Boolean = connection != null

    private fun certKey(host: String, port: Int) = "cert_${host}_${port}"

    /** 保存配对成功的服务器证书（DER Base64）。 */
    private fun saveCert(host: String, port: Int, cert: X509Certificate?) {
        if (cert == null) return
        prefs.edit().putString(certKey(host, port), Base64.encodeToString(cert.encoded, Base64.NO_WRAP)).apply()
    }

    /** 读取已配对证书。 */
    private fun loadCert(host: String, port: Int): X509Certificate? {
        val b64 = prefs.getString(certKey(host, port), null) ?: return null
        return try {
            val der = Base64.decode(b64, Base64.NO_WRAP)
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        } catch (t: Throwable) {
            AppLogger.w(TAG, "证书解析失败: ${t.message}")
            null
        }
    }

    private fun newHttp(host: String, port: Int, cert: X509Certificate?): NvHTTP {
        return NvHTTP(ComputerDetails.AddressTuple(host, port), port, UNIQUE_ID, cert, cryptoProvider)
    }

    data class HostInfo(
        val name: String,
        val uuid: String,
        val httpsPort: Int,
        val paired: Boolean,
        val pairState: PairingManager.PairState,
        val serverInfo: String
    )

    /** 获取主机信息（HTTPS/HTTP serverinfo）。 IO 操作，需在后台线程调用。 */
    suspend fun fetchHostInfo(host: String, port: Int): HostInfo = withContext(Dispatchers.IO) {
        if (!ensureNative()) throw IllegalStateException(L10n.pick("native 核心库加载失败", "Failed to load native core library"))
        val cert = loadCert(host, port)
        val http = newHttp(host, port, cert)
        val serverInfo = http.getServerInfo(true)
        val details = http.getComputerDetails(serverInfo)
        AppLogger.i(TAG, "主机信息 ${details.name} uuid=${details.uuid} paired=${details.pairState}")
        HostInfo(
            name = details.name,
            uuid = details.uuid ?: UNIQUE_ID,
            httpsPort = if (details.httpsPort > 0) details.httpsPort else port,
            paired = details.pairState == PairingManager.PairState.PAIRED,
            pairState = details.pairState,
            serverInfo = serverInfo
        )
    }

    /** PIN 配对。成功返回 true 并保存证书。 */
    suspend fun pair(host: String, port: Int, pin: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val http = newHttp(host, port, null)
            val serverInfo = http.getServerInfo(true)
            val pm = http.getPairingManager()
            val state = pm.pair(serverInfo, pin)
            AppLogger.i(TAG, "配对结果 $state")
            if (state == PairingManager.PairState.PAIRED) {
                saveCert(host, port, pm.getPairedCert())
                true
            } else {
                AppLogger.w(TAG, "配对未完成: $state")
                false
            }
        } catch (t: Throwable) {
            AppLogger.e(TAG, "配对异常", t)
            false
        }
    }

    /** 获取应用列表。 */
    suspend fun getApps(host: String, port: Int): List<NvApp> = withContext(Dispatchers.IO) {
        try {
            val cert = loadCert(host, port)
            val http = newHttp(host, port, cert)
            http.appList
        } catch (t: Throwable) {
            AppLogger.e(TAG, "获取应用列表失败", t)
            emptyList()
        }
    }

    /** 串流画质档位。 */
    enum class Quality(val width: Int, val height: Int, val fps: Int, val bitrateKbps: Int) {
        LOW(1280, 720, 30, 4000),
        MEDIUM(1920, 1080, 60, 10000),
        HIGH(1920, 1080, 60, 20000)
    }

    /**
     * 启动串流。
     * @param surfaceProvider 视频渲染 Surface 提供者
     * @param listener 连接状态回调
     */
    suspend fun startStream(
        host: String,
        port: Int,
        app: NvApp,
        quality: Quality,
        surfaceProvider: SimpleVideoRenderer.SurfaceProvider,
        listener: StreamListener,
        scaleMode: String = "fit",
        maxFps: Int = 0,           // 帧率上限：0=跟随画质档位，否则取 min(画质帧率, 此值)
        maxBitrateKbps: Int = 0    // 码率上限：0=跟随画质档位，否则取 min(画质码率, 此值)
    ) = withContext(Dispatchers.IO) {
        if (!ensureNative()) throw IllegalStateException(L10n.pick("native 核心库加载失败", "Failed to load native core library"))
        stopStreamInternal()

        val cert = loadCert(host, port)
        val http = newHttp(host, port, cert)
        val serverInfo = http.getServerInfo(true)
        val httpsPort = http.getHttpsPort(serverInfo).let { if (it > 0) it else port }

        val videoRenderer = SimpleVideoRenderer(surfaceProvider)
        videoRenderer.setScaleMode(scaleMode)
        val audioRenderer = AndroidAudioRenderer(context.applicationContext, false)

        val nvListener = object : NvConnectionListener {
            override fun stageStarting(stage: String) {
                AppLogger.i(TAG, "stage starting: $stage")
                listener.onStage(stage)
            }
            override fun stageComplete(stage: String) {
                AppLogger.i(TAG, "stage complete: $stage")
            }
            override fun stageFailed(stage: String, portFlags: Int, errorCode: Int) {
                AppLogger.e(TAG, "stage failed: $stage code=$errorCode flags=$portFlags")
                listener.onError(L10n.pick("阶段 $stage 失败", "Stage $stage failed") + " (code=$errorCode)")
            }
            override fun connectionStarted() {
                AppLogger.i(TAG, "connection started")
                registerGamepad()
                listener.onConnected()
            }
            override fun connectionTerminated(errorCode: Int) {
                AppLogger.i(TAG, "connection terminated code=$errorCode")
                listener.onTerminated(errorCode)
            }
            override fun connectionStatusUpdate(connectionStatus: Int) {
                listener.onStatus(connectionStatus)
            }
            override fun displayMessage(message: String) {
                AppLogger.i(TAG, "message: $message")
                listener.onMessage(message)
            }
            override fun displayTransientMessage(message: String) {
                listener.onMessage(message)
            }
            override fun rumble(controllerNumber: Short, lowFreqMotor: Short, highFreqMotor: Short) {}
            override fun rumbleTriggers(controllerNumber: Short, leftTrigger: Short, rightTrigger: Short) {}
            override fun setHdrMode(enabled: Boolean, hdrMetadata: ByteArray?) {}
            override fun setMotionEventState(controllerNumber: Short, motionType: Byte, reportRateHz: Short) {}
            override fun setControllerLED(controllerNumber: Short, r: Byte, g: Byte, b: Byte) {}
        }

        MoonBridge.setupBridge(videoRenderer, audioRenderer, nvListener)

        // 用户自定义上限只在低于画质档位时生效（取较小值）：既能给高性能设备拉满，
        // 也能让低性能设备手动降帧/降码率换取流畅，不影响画质档位本身的选择。
        val fps = if (maxFps in 15..240) minOf(quality.fps, maxFps) else quality.fps
        val bitrate = if (maxBitrateKbps in 1000..100000) minOf(quality.bitrateKbps, maxBitrateKbps) else quality.bitrateKbps
        AppLogger.i(TAG, "串流参数: ${quality.width}x${quality.height} fps=$fps bitrate=$bitrate (画质 ${quality.fps}fps/${quality.bitrateKbps}k)")

        val config = StreamConfiguration.Builder()
            .setResolution(quality.width, quality.height)
            .setLaunchRefreshRate(fps)
            .setRefreshRate(fps)
            .setApp(app)
            .setBitrate(bitrate)
            .setMaxPacketSize(1392)
            .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO)
            .setSupportedVideoFormats(MoonBridge.VIDEO_FORMAT_H264 or MoonBridge.VIDEO_FORMAT_H265)
            .setClientRefreshRateX100((fps * 100))
            .setAudioConfiguration(MoonBridge.AUDIO_CONFIGURATION_STEREO)
            .build()

        val conn = NvConnection(
            context.applicationContext,
            ComputerDetails.AddressTuple(host, port),
            httpsPort,
            UNIQUE_ID,
            config,
            cryptoProvider,
            cert
        )
        connection = conn
        try {
            conn.start(audioRenderer, videoRenderer, nvListener)
        } catch (t: Throwable) {
            AppLogger.e(TAG, "启动连接异常", t)
            listener.onError(t.message ?: L10n.pick("启动失败", "Failed to start"))
            connection = null
        }
    }

    private fun stopStreamInternal() {
        connection?.let {
            try { it.stop() } catch (_: Throwable) {}
        }
        connection = null
        gamepadRegistered = false
        synchronized(wasdLock) {
            wasdHeld.forEach { sendKey(it, KEY_UP, 0) }
            wasdHeld.clear()
        }
        resetPadState()
        try { MoonBridge.cleanupBridge() } catch (_: Throwable) {}
    }

    /**
     * 注册一个虚拟 Xbox 手柄，使宿主识别到 gamepad，模拟摇杆轴才有接收方。
     * 支持全套标准按钮 + 模拟扳机；回调里在连接线程调用。
     */
    private fun registerGamepad() {
        if (gamepadRegistered) return
        try {
            val flags = ControllerPacket.A_FLAG or ControllerPacket.B_FLAG or
                ControllerPacket.X_FLAG or ControllerPacket.Y_FLAG or
                ControllerPacket.UP_FLAG or ControllerPacket.DOWN_FLAG or
                ControllerPacket.LEFT_FLAG or ControllerPacket.RIGHT_FLAG or
                ControllerPacket.LB_FLAG or ControllerPacket.RB_FLAG or
                ControllerPacket.PLAY_FLAG or ControllerPacket.BACK_FLAG or
                ControllerPacket.LS_CLK_FLAG or ControllerPacket.RS_CLK_FLAG or
                ControllerPacket.SPECIAL_BUTTON_FLAG
            val caps = MoonBridge.LI_CCAP_ANALOG_TRIGGERS
            val ret = MoonBridge.sendControllerArrivalEvent(0, 1, MoonBridge.LI_CTYPE_XBOX, flags, caps)
            gamepadRegistered = ret == MoonBridge.DR_OK
            AppLogger.i(TAG, "虚拟手柄注册 ret=$ret ok=$gamepadRegistered")
        } catch (t: Throwable) {
            AppLogger.w(TAG, "虚拟手柄注册失败: ${t.message}")
        }
    }

    fun stopStream() {
        stopStreamInternal()
        AppLogger.i(TAG, "串流已停止")
    }

    /** 连接状态回调。所有方法都在 native 线程调用，UI 层需自行切回主线程。 */
    interface StreamListener {
        fun onStage(stage: String) {}
        fun onConnected() {}
        fun onTerminated(errorCode: Int) {}
        fun onStatus(status: Int) {}
        fun onMessage(message: String) {}
        fun onError(message: String) {}
    }

    // ============ 输入回传 ============

    fun sendMouseMove(dx: Short, dy: Short) {
        try { MoonBridge.sendMouseMove(dx, dy) } catch (_: Throwable) {}
    }
    fun sendMouseButton(event: Byte, button: Byte) {
        try { MoonBridge.sendMouseButton(event, button) } catch (_: Throwable) {}
    }
    fun sendKey(keyMap: Short, direction: Byte, modifier: Byte) {
        try { MoonBridge.sendKeyboardInput(keyMap, direction, modifier, 0) } catch (_: Throwable) {}
    }

    /**
     * 发送模拟摇杆轴位置（参考 moonlight-qt 的 gamepad 轴映射）。
     * @param stickIndex 0=左摇杆 LX/LY，1=右摇杆 RX/RY
     * @param x 归一化横轴 -1..1（右为正）
     * @param y 归一化纵轴 -1..1（上为正）
     */
    fun sendStick(stickIndex: Int, x: Float, y: Float) {
        if (!gamepadRegistered) registerGamepad()
        synchronized(padLock) {
            if (stickIndex == 1) {
                padRX = (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                padRY = (-y.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            } else {
                padLX = (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                padLY = (-y.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            flushPadLocked()
        }
    }

    /** 一次性下发当前完整手柄状态。调用方需持有 padLock。 */
    private fun flushPadLocked() {
        try {
            MoonBridge.sendMultiControllerInput(0, 1, padButtons, padLT.toByte(), padRT.toByte(),
                padLX, padLY, padRX, padRY)
        } catch (t: Throwable) {
            AppLogger.w(TAG, "发送手柄状态失败: ${t.message}")
        }
    }

    private fun resetPadState() {
        synchronized(padLock) {
            padButtons = 0; padLT = 0; padRT = 0
            padLX = 0; padLY = 0; padRX = 0; padRY = 0
        }
    }

    // ===== 实体手柄/键盘输入（由 PhysicalInputManager 路由） =====

    /** 实体按键：按下置位、抬起清位，然后连同当前摇杆/扳机一起下发。 */
    fun setPadButton(bit: Int, down: Boolean): Boolean {
        if (!isConnected()) return false
        if (!gamepadRegistered) registerGamepad()
        synchronized(padLock) {
            padButtons = if (down) (padButtons or bit) else (padButtons and bit.inv())
            flushPadLocked()
        }
        return true
    }

    /** 实体摇杆：更新对应轴，保留其它键位状态。 */
    fun setPadStick(stickIndex: Int, x: Float, y: Float): Boolean {
        if (!isConnected()) return false
        sendStick(stickIndex, x, y)
        return true
    }

    /** 实体扳机：0..1 映射到 0..255。 */
    fun setPadTrigger(left: Float, right: Float): Boolean {
        if (!isConnected()) return false
        if (!gamepadRegistered) registerGamepad()
        synchronized(padLock) {
            padLT = (left.coerceIn(0f, 1f) * 255f).toInt()
            padRT = (right.coerceIn(0f, 1f) * 255f).toInt()
            flushPadLocked()
        }
        return true
    }

    /** 实体键盘：evdev 扫描码 + 修饰键，按下/抬起。 */
    fun sendPhysicalKey(down: Boolean, evdev: Short?, modifier: Byte): Boolean {
        if (!isConnected() || evdev == null) return false
        sendKey(evdev, if (down) KEY_DOWN else KEY_UP, modifier)
        return true
    }

    /**
     * PC 预设摇杆：把摇杆方向转换为 WASD 按键数据，而不是虚拟手柄轴。
     * 只在按键状态变化时发送按下/抬起，避免拖动过程中每帧重复发送。
     */
    fun sendWasdStick(x: Float, y: Float) {
        val threshold = 0.35f
        val wanted = mutableSetOf<Short>()
        if (y > threshold) wanted.add(KEY_W)          // 上
        if (y < -threshold) wanted.add(KEY_S)         // 下
        if (x < -threshold) wanted.add(KEY_A)         // 左
        if (x > threshold) wanted.add(KEY_D)          // 右
        synchronized(wasdLock) {
            (wasdHeld - wanted).forEach { sendKey(it, KEY_UP, 0) }
            (wanted - wasdHeld).forEach { sendKey(it, KEY_DOWN, 0) }
            wasdHeld.clear()
            wasdHeld.addAll(wanted)
        }
    }

    /** 发送一次自定义游戏键位（按下 + 抬起）。 */
    fun sendGameKey(binding: GameKeyBinding) {
        binding.mouseButton?.let { button ->
            sendMouseButton(MouseButtonPacket.PRESS_EVENT, button)
            sendMouseButton(MouseButtonPacket.RELEASE_EVENT, button)
            return
        }
        if (binding.keyCode == 0.toShort()) return
        sendKey(binding.keyCode, KEY_DOWN, binding.modifier)
        sendKey(binding.keyCode, KEY_UP, binding.modifier)
    }
}
