package com.remoteby.app.vnc

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.gaurav.avnc.ui.vnc.gl.Cursor
import com.gaurav.avnc.ui.vnc.gl.Frame
import com.gaurav.avnc.ui.vnc.gl.Program
import com.remoteby.app.util.AppLogger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.min

/**
 * VNC 输入模式：
 * - MOUSE    : 虚拟鼠标（默认）。手指位置映射为远端绝对坐标，按下=左键拖动，长按=右键。
 * - TOUCHPAD : 触摸板相对模式（画面内滑动）。手指滑动产生相对位移；轻点=左键，长按=右键。
 * - TRACKPAD : 独立触摸板模式。画面仅查看/缩放/平移，指针由画面下方的独立触摸板区域控制。
 * - CLICK    : 点击模式。轻触即移动指针到该点并单击左键，拖动只平移画面；长按=右键。
 */
enum class VncInputMode { MOUSE, TOUCHPAD, TRACKPAD, CLICK }

/**
 * 基于 OpenGL ES 的 VNC 画面视图：AVNC 的 libnative-vnc.so 直接把帧缓冲
 * 上传为 GL 纹理（nativeUploadFrameTexture），本视图负责绘制该纹理并处理触摸。
 *
 * 关键：Renderer 每帧通过 [engineProvider] 动态获取当前 engine/client，
 * 与 AVNC 原版 `viewModel.client` 的读取方式一致，避免异步连接时
 * 一次性注入导致的空 client 黑屏。
 */
class VncGlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    private val renderer = VncRenderer()
    private var pointerListener: ((x: Int, y: Int, mask: Int) -> Unit)? = null

    /** 每帧动态获取 engine（连接是异步的，不能在构造时固定） */
    private var engineProvider: () -> AvncVncEngine? = { null }

    @Volatile private var frameW = 0
    @Volatile private var frameH = 0
    @Volatile private var userScale = 1f
    @Volatile private var panX = 0f
    @Volatile private var panY = 0f
    /** 画面缩放模式：fit(适应) / fill(填充裁切) / stretch(拉伸) / original(1:1原始)。 */
    @Volatile private var scaleMode = "fit"

    /** 设置画面缩放模式并重置平移/缩放，使其立即生效。 */
    fun setScaleMode(mode: String) {
        if (scaleMode != mode) {
            scaleMode = mode
            userScale = 1f
            panX = 0f
            panY = 0f
            requestRender()
        }
    }

    /**
     * 按缩放模式计算 X/Y 方向的缩放因子（不含用户捏合缩放）。
     * fit=等比完整显示，fill=等比铺满裁切，stretch=非等比铺满，original=1像素对1像素。
     */
    private fun baseScale(mode: String, viewW: Float, viewH: Float, drawW: Float, drawH: Float): Pair<Float, Float> {
        if (drawW <= 0f || drawH <= 0f) return 1f to 1f
        return when (mode) {
            "fill" -> {
                val s = maxOf(viewW / drawW, viewH / drawH); s to s
            }
            "stretch" -> viewW / drawW to viewH / drawH
            "original" -> 1f to 1f
            else -> {
                val s = minOf(viewW / drawW, viewH / drawH); s to s
            }
        }
    }

    // ===== 输入模式状态 =====
    @Volatile private var inputMode = VncInputMode.MOUSE
    @Volatile private var pointerSpeed = 1f
    // 本地光标显隐：仅当弹出独立触摸板浮层（相对指针操作）时需要看见光标；
    // 点击/鼠标/画板滑动模式下手指即指针，显示本地光标反而多余、易混淆。
    @Volatile private var localCursorVisible = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downPointerX = 0
    private var downPointerY = 0
    private var hasMoved = false
    private var longPressFired = false
    private var touching = false

    /** 虚拟指针位置：触摸板模式用累积位移维护；鼠标模式等于最后一次触摸的远端坐标 */
    private var virtualX = 0
    private var virtualY = 0
    /** 触摸板相对位移的亚像素残差，避免小滑动被整数截断 */
    private var accumX = 0f
    private var accumY = 0f
    /** TRACKPAD 模式的 ignore 是否已应用（engine 异步建立，需首帧兜底补设） */
    private var trackpadIgnoreApplied = false
    private var touchLogThrottle = 0L

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                userScale = (userScale * detector.scaleFactor).coerceIn(0.5f, 8f)
                requestRender()
                return true
            }
        })

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (inputMode == VncInputMode.TRACKPAD) return // 画面仅查看，右键由独立触摸板长按产生
                longPressFired = true
                val (x, y) = if (inputMode == VncInputMode.TOUCHPAD) virtualX to virtualY else map(e.x, e.y)
                pointerListener?.invoke(x, y, 4) // 右键按下
                pointerListener?.invoke(x, y, 0) // 右键释放
            }
        })

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        // 按需渲染：仅在新帧到达或用户交互时绘制，静止画面下 GL 线程休眠，不再每帧空转上传纹理。
        // 相比 CONTINUOUSLY 满帧渲染，可显著降低 MT8183 等入门芯片的 GPU 占用、功耗与发热。
        // 所有会改变画面的入口（帧回调 / 触摸 / 缩放 / 光标移动 / 尺寸 / 模式）均已 requestRender。
        renderMode = RENDERMODE_WHEN_DIRTY
        setOnTouchListener { _, event -> handleTouch(event); requestRender(); true }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Compose 导航会反复 attach/detach，显式恢复渲染线程，避免返回页面后黑屏
        try { onResume() } catch (_: Throwable) {}
    }

    override fun onDetachedFromWindow() {
        try { onPause() } catch (_: Throwable) {}
        super.onDetachedFromWindow()
    }

    fun setOnPointerListener(listener: (x: Int, y: Int, buttonMask: Int) -> Unit) {
        pointerListener = listener
    }

    /** 注入 engine 提供者；Renderer 每帧调用，解决异步连接注入时机问题 */
    fun setEngineProvider(provider: () -> AvncVncEngine?) {
        engineProvider = provider
    }

    /** 兼容旧调用：固定注入一个 engine */
    fun setEngine(engine: AvncVncEngine?) {
        engineProvider = { engine }
    }

    fun setInputMode(mode: VncInputMode) {
        AppLogger.i("VNC-触摸板", "setInputMode: $inputMode -> $mode frame=${frameW}x${frameH} engine=${engineProvider() != null}")
        if (mode != inputMode) {
            // 离开相对模式时务必关闭“忽略服务端指针”，否则绝对模式光标会被冻结
            if (inputMode == VncInputMode.TOUCHPAD || inputMode == VncInputMode.TRACKPAD) {
                engineProvider()?.setIgnoreServerPointer(false)
            }
            trackpadIgnoreApplied = false
            // 进入独立触摸板模式：忽略服务端指针回传，由触摸板区独占控制光标
            if (mode == VncInputMode.TRACKPAD) {
                val eng = engineProvider()
                if (eng != null) { eng.setIgnoreServerPointer(true); trackpadIgnoreApplied = true }
                else AppLogger.w("VNC-触摸板", "setInputMode: 进入 TRACKPAD 但 engine 为 null，等待首帧兜底补设")
            }
        }
        inputMode = mode
        accumX = 0f
        accumY = 0f
        if (frameW > 0 && frameH > 0) {
            virtualX = frameW / 2
            virtualY = frameH / 2
        }
        requestRender()
    }

    fun getInputMode(): VncInputMode = inputMode

    /** 本地光标显隐：仅弹出触摸板浮层时显示，其余输入模式隐藏。 */
    fun setLocalCursorVisible(visible: Boolean) {
        if (localCursorVisible == visible) return
        localCursorVisible = visible
        requestRender()
    }

    /** 相对指针速度：100=原速，范围 25%~250%。 */
    fun setPointerSpeed(percent: Int) {
        pointerSpeed = (percent.coerceIn(25, 250) / 100f)
    }

    /**
     * 独立触摸板区域调用：按当前显示缩放把屏幕位移折算为远端像素，移动虚拟指针。
     * 复用相对模式的亚像素残差与边界约束，保证手感与画面内滑动一致。
     */
    fun movePointerRelative(dx: Float, dy: Float) {
        val eng = engineProvider()
        val scale = currentScale()
        val now = System.currentTimeMillis()
        // 高频路径：每 400ms 最多记一条，避免刷屏；但异常（无 engine/无监听）始终记录
        val throttled = now - touchLogThrottle > 400
        if (throttled) touchLogThrottle = now
        if (scale <= 0f) {
            AppLogger.w("VNC-触摸板", "movePointerRelative: scale<=0 丢弃 dx=$dx dy=$dy frame=${frameW}x${frameH}")
            return
        }
        accumX += dx * pointerSpeed / scale
        accumY += dy * pointerSpeed / scale
        val stepX = accumX.toInt()
        val stepY = accumY.toInt()
        if (stepX == 0 && stepY == 0) {
            if (throttled) AppLogger.d("VNC-触摸板", "movePointerRelative: 亚像素累积中 dx=$dx dy=$dy accum=$accumX,$accumY")
            return
        }
        accumX -= stepX
        accumY -= stepY
        virtualX = (virtualX + stepX).coerceIn(0, (frameW - 1).coerceAtLeast(0))
        virtualY = (virtualY + stepY).coerceIn(0, (frameH - 1).coerceAtLeast(0))
        // 关键：movePointer 只更新 native 内部坐标与本地光标渲染，并向 observer 报告，
        // 但绝不向 VNC 服务端发包（见 VncClient.moveClientPointer 注释）。
        // 必须再发一次 mask=0 的 PointerEvent，远端光标才会真正移动。
        eng?.movePointer(virtualX, virtualY)
        val listener = pointerListener
        if (listener == null) {
            AppLogger.e("VNC-触摸板", "movePointerRelative: !! pointerListener 为 null，无法发包")
        } else {
            listener.invoke(virtualX, virtualY, 0)
        }
        if (throttled) AppLogger.i("VNC-触摸板",
            "movePointerRelative: dx=$dx dy=$dy scale=$scale step=$stepX,$stepY => ($virtualX,$virtualY) engine=${eng != null} listener=${listener != null}")
        // 按需渲染下光标位置变化需主动请求重绘，否则本地光标会“停住”
        requestRender()
    }

    fun notifyFrameUpdated() {
        // 首帧兜底：TRACKPAD 模式下若进入时 engine 尚未建立，这里补设 ignore 并居中指针
        if (inputMode == VncInputMode.TRACKPAD && !trackpadIgnoreApplied) {
            val eng = engineProvider()
            if (eng != null && frameW > 0 && frameH > 0) {
                eng.setIgnoreServerPointer(true)
                virtualX = frameW / 2
                virtualY = frameH / 2
                // 同步 native 指针坐标，使本地光标从首帧就渲染在中心
                eng.movePointer(virtualX, virtualY)
                trackpadIgnoreApplied = true
                AppLogger.i("VNC-触摸板", "首帧兜底: 已补设 ignoreServerPointer=true，指针居中 ($virtualX,$virtualY)")
            }
        }
        requestRender()
    }

    fun setFrameSize(w: Int, h: Int) {
        frameW = w
        frameH = h
        virtualX = w / 2
        virtualY = h / 2
        renderer.updateSize(w, h)
        userScale = 1f
        panX = 0f
        panY = 0f
        requestRender()
    }

    private fun handleTouch(event: MotionEvent) {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        val action = event.actionMasked
        // 多指手势交给 scale/pan，不发送指针事件
        if (event.pointerCount > 1) {
            if (scaleDetector.isInProgress) return
            if (action == MotionEvent.ACTION_MOVE) {
                panX += event.x - lastTouchX
                panY += event.y - lastTouchY
            }
            lastTouchX = event.x
            lastTouchY = event.y
            return
        }

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                hasMoved = false
                longPressFired = false
                lastTouchX = event.x
                lastTouchY = event.y
                downX = event.x
                downY = event.y
                val (rx, ry) = map(event.x, event.y)
                downPointerX = rx
                downPointerY = ry

                when (inputMode) {
                    VncInputMode.MOUSE -> {
                        virtualX = rx; virtualY = ry
                        // 立即按下左键，实现“点哪按哪”
                        pointerListener?.invoke(rx, ry, 1)
                    }
                    VncInputMode.TOUCHPAD -> {
                        // 相对模式：从 native 当前指针位置起步，而非手指落点
                        val eng = engineProvider()
                        if (eng != null) {
                            val (px, py) = eng.getPointerPosition()
                            if (px > 0 && py > 0) { virtualX = px; virtualY = py }
                            eng.setIgnoreServerPointer(true)
                        }
                    }
                    VncInputMode.TRACKPAD -> { /* 画面仅查看：按下先不发送，拖动平移画面 */ }
                    VncInputMode.CLICK -> { /* 按下先不发送，等待判定点击/拖动 */ }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                if (kotlin.math.abs(event.x - downX) > 8 || kotlin.math.abs(event.y - downY) > 8) {
                    hasMoved = true
                }
                when (inputMode) {
                    VncInputMode.MOUSE -> {
                        val (rx, ry) = map(event.x, event.y)
                        virtualX = rx; virtualY = ry
                        pointerListener?.invoke(rx, ry, 1) // 按住左键拖动
                    }
                    VncInputMode.TOUCHPAD -> {
                        // 相对位移：按显示缩放折算为远端像素，先更新本地光标渲染再发事件。
                        // 用累计浮点残差，避免小位移被 toInt() 截断导致“没反应”。
                        // 方向取反：手指往右滑 → 画面内容往右跟手（等价于指针往左移），
                        // 符合“拖动画面”的直觉；如需指针对称跟随，把下面的负号去掉即可。
                        val scale = currentScale()
                        if (scale > 0f) {
                            accumX += -dx * pointerSpeed / scale
                            accumY += -dy * pointerSpeed / scale
                            val stepX = accumX.toInt()
                            val stepY = accumY.toInt()
                            if (stepX != 0 || stepY != 0) {
                                accumX -= stepX
                                accumY -= stepY
                                virtualX = (virtualX + stepX).coerceIn(0, (frameW - 1).coerceAtLeast(0))
                                virtualY = (virtualY + stepY).coerceIn(0, (frameH - 1).coerceAtLeast(0))
                                // movePointer 仅更新本地光标，必须补发 PointerEvent 远端才会动
                                engineProvider()?.movePointer(virtualX, virtualY)
                                pointerListener?.invoke(virtualX, virtualY, 0)
                                // 让画面跟随指针居中（相对模式手感）
                                centerOnPointer(virtualX, virtualY)
                            }
                        }
                    }
                    VncInputMode.TRACKPAD, VncInputMode.CLICK -> {
                        // 拖动只平移画面，不发送鼠标事件（指针由独立触摸板控制）
                        panX += dx
                        panY += dy
                    }
                }
                lastTouchX = event.x
                lastTouchY = event.y
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!touching) return
                touching = false
                when (inputMode) {
                    VncInputMode.MOUSE -> {
                        val (rx, ry) = map(event.x, event.y)
                        pointerListener?.invoke(rx, ry, 0) // 释放左键
                    }
                    VncInputMode.TOUCHPAD -> {
                        if (!hasMoved && !longPressFired) {
                            pointerListener?.invoke(virtualX, virtualY, 1)
                            pointerListener?.invoke(virtualX, virtualY, 0)
                        }
                        engineProvider()?.setIgnoreServerPointer(false)
                    }
                    VncInputMode.CLICK -> {
                        if (!hasMoved && !longPressFired) {
                            pointerListener?.invoke(downPointerX, downPointerY, 1)
                            pointerListener?.invoke(downPointerX, downPointerY, 0)
                        }
                    }
                    VncInputMode.TRACKPAD -> { /* 画面仅查看，指针操作交给独立触摸板区 */ }
                }
            }
        }
    }

    private fun currentScale(): Float {
        if (frameW == 0 || frameH == 0 || width == 0 || height == 0) return 1f
        val (bx, by) = baseScale(scaleMode, width.toFloat(), height.toFloat(), frameW.toFloat(), frameH.toFloat())
        // 相对位移用较小的方向作为灵敏度基准，避免拉伸模式某一方向过快
        return minOf(bx, by) * userScale
    }

    /** 当前 X/Y 方向的缩放因子（含用户捏合缩放），用于精确坐标映射与居中。 */
    private fun currentScales(): Pair<Float, Float> {
        if (frameW == 0 || frameH == 0 || width == 0 || height == 0) return 1f to 1f
        val (bx, by) = baseScale(scaleMode, width.toFloat(), height.toFloat(), frameW.toFloat(), frameH.toFloat())
        return (bx * userScale) to (by * userScale)
    }

    /** 相对模式：把虚拟指针保持大致居中，手指不动也能继续滑动（对齐 AVNC 手感） */
    private fun centerOnPointer(px: Int, py: Int) {
        val (sx, sy) = currentScales()
        if (sx <= 0f || sy <= 0f) return
        val screenX = px * sx
        val screenY = py * sy
        val offXBase = (width - frameW * sx) / 2f
        val offYBase = (height - frameH * sy) / 2f
        panX = width / 2f - offXBase - screenX
        panY = height / 2f - offYBase - screenY
    }

    /** 把屏幕坐标映射到远端帧缓冲坐标 */
    private fun map(screenX: Float, screenY: Float): Pair<Int, Int> {
        if (frameW == 0 || frameH == 0 || width == 0 || height == 0) return 0 to 0
        val (sx, sy) = currentScales()
        val offX = (width - frameW * sx) / 2f + panX
        val offY = (height - frameH * sy) / 2f + panY
        val x = ((screenX - offX) / sx).toInt().coerceIn(0, frameW - 1)
        val y = ((screenY - offY) / sy).toInt().coerceIn(0, frameH - 1)
        return x to y
    }

    private inner class VncRenderer : Renderer {
        private val projection = FloatArray(16)
        private lateinit var program: Program
        private lateinit var frame: Frame
        private lateinit var cursor: Cursor
        @Volatile private var fbW = 0f
        @Volatile private var fbH = 0f
        private var loggedOnce = false

        fun updateSize(w: Int, h: Int) {
            fbW = w.toFloat()
            fbH = h.toFloat()
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            program = Program()
            frame = Frame()
            cursor = Cursor()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            // 每帧动态获取 engine/client（对齐 AVNC 原版读取方式）
            val engine = engineProvider()
            val client = engine?.client
            val viewW = width.toFloat()
            val viewH = height.toFloat()

            // 诊断日志：仅在首帧打印一次，便于定位黑屏原因
            // 尺寸兜底：优先 setFrameSize 传入的，其次 engine 里 native 回调记录的帧缓冲尺寸。
            // 双保险，避免 LaunchedEffect 时序导致尺寸始终为 0 而黑屏。
            var drawW = fbW
            var drawH = fbH
            if (drawW <= 0f || drawH <= 0f) {
                if (engine != null && engine.frameWidth > 0 && engine.frameHeight > 0) {
                    drawW = engine.frameWidth.toFloat()
                    drawH = engine.frameHeight.toFloat()
                }
            }

            if (!loggedOnce) {
                Log.d(TAG, "onDrawFrame: engine=${engine != null}, client=${client != null}, " +
                        "connected=${client?.connected}, fb=${drawW}x${drawH}, view=${viewW}x${viewH}")
                loggedOnce = true
            }

            if (client == null) return
            if (!client.connected) return
            if (drawW <= 0f || drawH <= 0f) return
            if (viewW <= 0f || viewH <= 0f) return

            val (baseX, baseY) = baseScale(scaleMode, viewW, viewH, drawW, drawH)
            val sx = baseX * userScale
            val sy = baseY * userScale
            val offX = (viewW - drawW * sx) / 2f + panX
            val offY = (viewH - drawH * sy) / 2f + panY

            // 正交投影：GL 的 Y 轴向上，帧坐标 Y 向下，翻转 Y（与原版一致）
            Matrix.setIdentityM(projection, 0)
            Matrix.orthoM(projection, 0, 0f, viewW, -viewH, 0f, -1f, 1f)
            Matrix.translateM(projection, 0, offX, -offY, 0f)
            Matrix.scaleM(projection, 0, sx, -sy, 1f)

            program.useProgram()
            program.setUniforms(projection)

            frame.updateFbSize(drawW, drawH)
            frame.bind(program)
            client.uploadFrameTexture()
            frame.draw()

            // ===== 本地光标渲染 =====
            // Linux 服务端（x11vnc/TigerVNC 等）在 useLocalCursor=true 时把光标绘制交给客户端：
            // 服务端收到 mask=0 只更新内部指针、不在屏幕画光标；客户端若不画，用户就“看不到任何移动”，
            // 这正是触摸板反复修不好的根因。用 AVNC 自带的 Cursor 组件把 native 光标纹理按
            // native 指针位置绘制出来，滑动即时可见。
            //
            // 光标纹理带 alpha 通道（native 把服务端下发的 mask 合成为 alpha），透明区域 alpha=0。
            // 该 fragment shader 原本只用于不透明的帧缓冲，未开启混合；直接拿它画光标会把透明
            // 区域当成不透明黑色输出，于是指针周围出现一大块黑框。绘制光标时必须临时开启
            // alpha 混合，让透明像素透出底层画面，画完立即恢复，避免影响下一帧的帧缓冲绘制。
            try {
                val ci = client.cursorInfo
                if (localCursorVisible && ci.width > 0 && ci.height > 0) {
                    val blendWasEnabled = GLES20.glIsEnabled(GLES20.GL_BLEND)
                    val srcFactor = IntArray(1)
                    val dstFactor = IntArray(1)
                    GLES20.glGetIntegerv(GLES20.GL_BLEND_SRC_RGB, srcFactor, 0)
                    GLES20.glGetIntegerv(GLES20.GL_BLEND_DST_RGB, dstFactor, 0)
                    try {
                        GLES20.glEnable(GLES20.GL_BLEND)
                        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                        cursor.bind(program)
                        client.uploadCursorTexture()
                        cursor.update(client.pointerX.toFloat(), client.pointerY.toFloat(), ci, frame)
                        cursor.draw()
                    } finally {
                        // 恢复原有混合状态，保证帧缓冲绘制不受影响
                        if (blendWasEnabled) {
                            GLES20.glBlendFunc(srcFactor[0], dstFactor[0])
                        } else {
                            GLES20.glDisable(GLES20.GL_BLEND)
                        }
                    }
                }
            } catch (_: Throwable) {}

            program.validate()
        }
    }

    companion object {
        private const val TAG = "VncGlView"
    }
}
