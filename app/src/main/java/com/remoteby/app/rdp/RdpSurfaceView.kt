package com.remoteby.app.rdp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/** RDP 画面视图：绘制线程独占 Bitmap，engine 只写像素数组，杜绝并发崩溃 */
class RdpSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    private val surface = holder
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val running = AtomicBoolean(false)
    private var drawThread: Thread? = null
    @Volatile private var dirty = false
    /** 绘制线程的休眠/唤醒监视器：无新帧时真正休眠，避免 16ms 轮询空转耗电。 */
    private val drawLock = Object()

    @Volatile private var frameSource: FrameSource? = null
    private var bitmap: Bitmap? = null
    private var bitmapW = 0
    private var bitmapH = 0
    private var lastSeq = -1

    private var scaleX = 1f
    private var scaleY = 1f
    private var userScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    /** 画面缩放模式：fit / fill / stretch / original */
    @Volatile private var scaleMode = "fit"
    /** 指针输入模式：absolute=点哪按哪，relative=画面当触摸板 */
    @Volatile private var relativeMode = false
    @Volatile private var pointerSpeed = 1f
    private var virtualX = 0
    private var virtualY = 0
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var relativeMoved = false

    /** 设置指针输入模式。 */
    fun setPointerInputMode(mode: String) {
        relativeMode = mode == "relative"
        virtualX = bitmapW / 2
        virtualY = bitmapH / 2
    }

    /** 相对指针速度：100=原速，范围 25%~250%。 */
    fun setPointerSpeed(percent: Int) {
        pointerSpeed = percent.coerceIn(25, 250) / 100f
    }

    /** 设置画面缩放模式并重新计算缩放。 */
    fun setScaleMode(mode: String) {
        if (scaleMode != mode) {
            scaleMode = mode
            userScale = 1f
            recalc(width, height)
            render()
        }
    }

    private var pointerListener: ((x: Int, y: Int, mask: Int) -> Unit)? = null

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                val (x, y) = if (relativeMode) virtualX to virtualY else map(e.x, e.y)
                pointerListener?.invoke(x, y, 4)
                pointerListener?.invoke(x, y, 0)
            }
        })
    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                userScale = (userScale * detector.scaleFactor).coerceIn(0.5f, 5f)
                recalc(width, height)
                render()
                return true
            }
        })

    init {
        surface.addCallback(this)
        setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = event.x
                    lastRawY = event.y
                    relativeMoved = false
                    if (!relativeMode) {
                        val (x, y) = map(event.x, event.y)
                        pointerListener?.invoke(x, y, 1)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (relativeMode) {
                        val dx = event.x - lastRawX
                        val dy = event.y - lastRawY
                        lastRawX = event.x
                        lastRawY = event.y
                        if (kotlin.math.abs(dx) > 0.5f || kotlin.math.abs(dy) > 0.5f) {
                            relativeMoved = true
                            virtualX = (virtualX + dx * pointerSpeed).toInt().coerceIn(0, (bitmapW - 1).coerceAtLeast(0))
                            virtualY = (virtualY + dy * pointerSpeed).toInt().coerceIn(0, (bitmapH - 1).coerceAtLeast(0))
                            pointerListener?.invoke(virtualX, virtualY, 0)
                        }
                    } else {
                        val (x, y) = map(event.x, event.y)
                        pointerListener?.invoke(x, y, 1)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (relativeMode) {
                        if (!relativeMoved) {
                            pointerListener?.invoke(virtualX, virtualY, 1)
                            pointerListener?.invoke(virtualX, virtualY, 0)
                        }
                    } else {
                        val (x, y) = map(event.x, event.y)
                        pointerListener?.invoke(x, y, 0)
                    }
                }
            }
            true
        }
    }

    fun setFrameSource(src: FrameSource?) { frameSource = src }
    fun setOnPointerListener(l: (x: Int, y: Int, mask: Int) -> Unit) { pointerListener = l }
    fun render() {
        dirty = true
        // 唤醒休眠中的绘制线程立即处理新帧 / 失效重绘
        synchronized(drawLock) { drawLock.notifyAll() }
    }

    /** 当前显示缩放（fit × 用户捏合缩放），供独立触摸板把屏幕位移折算为远端像素 */
    fun getDisplayScale(): Float = minOf(scaleX, scaleY)

    override fun surfaceCreated(holder: SurfaceHolder) {
        running.set(true)
        drawThread = Thread({ drawLoop() }, "RDP-Draw").apply { isDaemon = true; start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        recalc(w, h); render()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running.set(false)
        // 唤醒休眠的绘制线程，使其立即检查 running 并退出，不必等满超时
        synchronized(drawLock) { drawLock.notifyAll() }
        try { drawThread?.join(500) } catch (_: InterruptedException) {}
        drawThread = null
        synchronized(this) { bitmap?.recycle(); bitmap = null; bitmapW = 0; bitmapH = 0; lastSeq = -1 }
    }

    private fun drawLoop() {
        while (running.get()) {
            try {
                val src = frameSource
                if (src != null) {
                    val seq = src.getFrameSeq()
                    val w = src.getFrameWidth()
                    val h = src.getFrameHeight()
                    if (seq != lastSeq && w > 0 && h > 0) {
                        lastSeq = seq
                        val pixels = src.getFramePixels()
                        if (pixels != null && pixels.size >= w * h) {
                            if (bitmap == null || bitmapW != w || bitmapH != h) {
                                bitmap?.recycle()
                                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bitmapW = w; bitmapH = h
                                recalc(width, height)
                            }
                            bitmap?.let { bmp ->
                                if (!bmp.isRecycled) {
                                    bmp.setPixels(pixels, 0, w, 0, 0, w, h)
                                    dirty = true
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("RdpSurfaceView", "取帧异常", t)
            }

            if (dirty) {
                dirty = false
                val canvas: Canvas? = try { surface.lockCanvas() } catch (_: Exception) { null }
                if (canvas == null) {
                    // Surface 尚未就绪：休眠等待唤醒，带超时兜底
                    try { synchronized(drawLock) { drawLock.wait(200) } } catch (_: InterruptedException) { break }
                    continue
                }
                try {
                    canvas.drawColor(Color.BLACK)
                    bitmap?.let { bmp ->
                        if (!bmp.isRecycled) {
                            canvas.save()
                            canvas.translate(offsetX, offsetY)
                            canvas.scale(scaleX, scaleY)
                            canvas.drawBitmap(bmp, 0f, 0f, paint)
                            canvas.restore()
                        }
                    }
                } finally {
                    try { surface.unlockCanvasAndPost(canvas) } catch (_: Exception) {}
                }
            }
            // 事件驱动休眠：无新帧时线程真正挂起，由 render() 唤醒；200ms 超时兜底防止丢帧。
            // 相比每 16ms 轮询空转，静止画面下大幅降低 CPU 占用与功耗（MT8183 等入门芯片优先）。
            try { synchronized(drawLock) { drawLock.wait(200) } } catch (_: InterruptedException) { break }
        }
    }

    private fun recalc(viewW: Int, viewH: Int) {
        val w = bitmapW; val h = bitmapH
        if (w == 0 || h == 0 || viewW == 0 || viewH == 0) return
        val (baseX, baseY) = when (scaleMode) {
            "fill" -> { val s = maxOf(viewW.toFloat() / w, viewH.toFloat() / h); s to s }
            "stretch" -> viewW.toFloat() / w to viewH.toFloat() / h
            "original" -> 1f to 1f
            else -> { val s = minOf(viewW.toFloat() / w, viewH.toFloat() / h); s to s }
        }
        scaleX = baseX * userScale
        scaleY = baseY * userScale
        offsetX = (viewW - w * scaleX) / 2f
        offsetY = (viewH - h * scaleY) / 2f
    }

    private fun map(screenX: Float, screenY: Float): Pair<Int, Int> {
        val w = bitmapW; val h = bitmapH
        if (w == 0 || h == 0 || scaleX <= 0f || scaleY <= 0f) return 0 to 0
        val x = ((screenX - offsetX) / scaleX).toInt().coerceIn(0, w - 1)
        val y = ((screenY - offsetY) / scaleY).toInt().coerceIn(0, h - 1)
        return x to y
    }
}
