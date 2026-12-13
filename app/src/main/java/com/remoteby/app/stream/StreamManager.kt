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
import com.limelight.nvstream.jni.MoonBridge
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
        scaleMode: String = "fit"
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

        val config = StreamConfiguration.Builder()
            .setResolution(quality.width, quality.height)
            .setLaunchRefreshRate(quality.fps)
            .setRefreshRate(quality.fps)
            .setApp(app)
            .setBitrate(quality.bitrateKbps)
            .setMaxPacketSize(1392)
            .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO)
            .setSupportedVideoFormats(MoonBridge.VIDEO_FORMAT_H264 or MoonBridge.VIDEO_FORMAT_H265)
            .setClientRefreshRateX100((quality.fps * 100))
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
        try { MoonBridge.cleanupBridge() } catch (_: Throwable) {}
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
}
