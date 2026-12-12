package com.remoteby.app.vnc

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
import com.remoteby.app.vnc.rfb.FrameSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * 负责绘制远端帧缓冲，并把触摸映射为 RFB 指针事件。
 *
 * 稳定性要点：本 View 独占持有绘制用 Bitmap，只有 [drawLoop] 线程会对其进行
 * setPixels / drawBitmap。RFB 引擎线程只写 int[] 像素并通过 frameSeq 通知，
 * 完全不接触 Bitmap —— 从根本上杜绝了跨线程并发读写同一 Bitmap 引发的
 * native SIGSEGV（此前"画面出来后过一会闪退"的根因）。
 */
class VncSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    private val surface = holder
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val running = AtomicBoolean(false)
    private var drawThread: Thread? = null
    @Volatile private var dirty = false

    /** 帧数据提供者（通常是 VncViewModel.frameSource），动态读取以适配重连 */
    @Volatile private var frameSourceProvider: (() -> FrameSource?)? = null

    /** 绘制线程独占的 Bitmap，仅 drawLoop 访问 */
    private var bitmap: Bitmap? = null
    private var bitmapW = 0
    private var bitmapH = 0
    private var lastSeq = -1

    private var fitScale = 1f
    private var userScale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    private var pointerListener: ((x: Int, y: Int, buttonMask: Int) -> Unit)? = null

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                val (x, y) = map(e.x, e.y)
                pointerListener?.invoke(x, y, 4) // 右键按下
                pointerListener?.invoke(x, y, 0) // 释放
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
            if (event.actionMasked == MotionEvent.ACTION_DOWN ||
                event.actionMasked == MotionEvent.ACTION_MOVE ||
                event.actionMasked == MotionEvent.ACTION_UP
            ) {
                val (x, y) = map(event.x, event.y)
                val mask = if (event.actionMasked == MotionEvent.ACTION_UP) 0 else 1
                pointerListener?.invoke(x, y, mask)
            }
            true
        }
    }

    fun setOnPointerListener(listener: (x: Int, y: Int, buttonMask: Int) -> Unit) {
        pointerListener = listener
    }

    /** 由界面层注入帧数据提供者，返回 null 表示尚未连接 */
    fun setFrameSourceProvider(provider: () -> FrameSource?) {
        frameSourceProvider = provider
    }

    fun render() {
        dirty = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        running.set(true)
        drawThread = Thread({ drawLoop() }, "VNC-Draw").apply { isDaemon = true; start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        recalc(w, h)
        render()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running.set(false)
        try {
            drawThread?.join(500)
        } catch (_: InterruptedException) {
        }
        drawThread = null
        // 释放独占 Bitmap
        synchronized(this) {
            bitmap?.recycle()
            bitmap = null
            bitmapW = 0
            bitmapH = 0
            lastSeq = -1
        }
    }

    private fun drawLoop() {
        while (running.get()) {
            try {
                val src = frameSourceProvider?.invoke()
                if (src != null) {
                    val seq = src.frameSeq
                    val w = src.frameWidth
                    val h = src.frameHeight
                    if (seq != lastSeq && w > 0 && h > 0) {
                        lastSeq = seq
                        val pixels = src.framePixels
                        if (pixels != null) {
                            // 仅绘制线程访问 bitmap：尺寸变化时重建（帧缓冲尺寸改变）
                            if (bitmap == null || bitmapW != w || bitmapH != h) {
                                bitmap?.recycle()
                                bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bitmapW = w
                                bitmapH = h
                                recalc(width, height)
                            }
                            bitmap?.let { bmp ->
                                if (!bmp.isRecycled) {
                                    try {
                                        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
                                        dirty = true
                                    } catch (t: Throwable) {
                                        android.util.Log.e("VncSurfaceView", "setPixels 失败", t)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("VncSurfaceView", "取帧异常", t)
            }

            if (dirty) {
                dirty = false
                val canvas: Canvas? = try {
                    surface.lockCanvas()
                } catch (_: Exception) {
                    null
                }
                if (canvas == null) {
                    try { Thread.sleep(16) } catch (_: InterruptedException) {}
                    continue
                }
                try {
                    canvas.drawColor(Color.BLACK)
                    bitmap?.let { bmp ->
                        if (!bmp.isRecycled) {
                            canvas.save()
                            canvas.translate(offsetX, offsetY)
                            canvas.scale(fitScale * userScale, fitScale * userScale)
                            canvas.drawBitmap(bmp, 0f, 0f, paint)
                            canvas.restore()
                        }
                    }
                } finally {
                    try {
                        surface.unlockCanvasAndPost(canvas)
                    } catch (_: Exception) {
                    }
                }
            }
            try {
                Thread.sleep(16)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun recalc(viewW: Int, viewH: Int) {
        val w = bitmapW
        val h = bitmapH
        if (w == 0 || h == 0 || viewW == 0 || viewH == 0) return
        fitScale = min(viewW.toFloat() / w, viewH.toFloat() / h)
        val total = fitScale * userScale
        offsetX = (viewW - w * total) / 2f
        offsetY = (viewH - h * total) / 2f
    }

    private fun map(screenX: Float, screenY: Float): Pair<Int, Int> {
        val w = bitmapW
        val h = bitmapH
        if (w == 0 || h == 0) return 0 to 0
        val total = fitScale * userScale
        val x = ((screenX - offsetX) / total).toInt().coerceIn(0, w - 1)
        val y = ((screenY - offsetY) / total).toInt().coerceIn(0, h - 1)
        return x to y
    }
}
