package com.remoteby.app.ui.components

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.remoteby.app.R
import com.remoteby.app.util.AppLogger
import kotlin.math.abs

/**
 * 笔记本风格的独立触摸板区域。
 *
 * 行为：
 * - 单指滑动：产生相对位移（dx/dy），上层据此移动远端虚拟指针；
 * - 轻点：左键单击；
 * - 长按：右键单击；
 * - 双击：左键双击。
 *
 * 实现说明：使用**原生 View + GestureDetector**（与 VncGlView 一致），而不是
 * Compose 的 detectDragGestures + detectTapGestures。后者拆成两个 pointerInput
 * 会互相争抢同一串触摸事件，tap 消费后 drag 拿不到 MOVE，表现为“触摸板没反应”。
 * 原生 GestureDetector 内部已正确处理单击/长按/双击的互斥，滑动则手动按 MOVE 计算。
 */
@Composable
fun TouchpadArea(
    modifier: Modifier = Modifier,
    onMove: (dx: Float, dy: Float) -> Unit,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDoubleTap: () -> Unit = {},
    sensitivity: Float = 1f
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(150.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.touchpad_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        // 透明触摸层覆盖在提示文字之上，独占触摸事件
        AndroidView(
            factory = { ctx -> TouchpadNativeView(ctx) },
            update = { view ->
                view.onMove = onMove
                view.onTap = onTap
                view.onLongPress = onLongPress
                view.onDoubleTap = onDoubleTap
                view.sensitivity = sensitivity
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** 原生触摸板视图：GestureDetector 判定点击/长按/双击，MOVE 手动算相对位移 */
private class TouchpadNativeView(context: Context) : View(context) {
    var onMove: (dx: Float, dy: Float) -> Unit = { _, _ -> }
    var onTap: () -> Unit = {}
    var onLongPress: () -> Unit = {}
    var onDoubleTap: () -> Unit = {}
    var sensitivity: Float = 1f

    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var lastLog = 0L
    private var hasDown = false

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            // onDown 必须返回 true，否则后续 MOVE/UP 不会送达
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!moved) onTap()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (!moved) onLongPress()
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                onDoubleTap()
                return true
            }
        })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                moved = false
                isPressed = true
                hasDown = true
                AppLogger.d("VNC-触摸板", "原生触摸区: ACTION_DOWN (${event.x},${event.y})")
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                if (abs(dx) > 0.5f || abs(dy) > 0.5f) moved = true
                if (moved) onMove(dx * sensitivity, dy * sensitivity)
                lastX = event.x
                lastY = event.y
                val now = System.currentTimeMillis()
                if (now - lastLog > 700) {
                    lastLog = now
                    AppLogger.d("VNC-触摸板", "原生触摸区: ACTION_MOVE dx=$dx dy=$dy moved=$moved sensitivity=$sensitivity")
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (hasDown) {
                    AppLogger.d("VNC-触摸板", "原生触摸区: ACTION_${if (event.actionMasked == MotionEvent.ACTION_UP) "UP" else "CANCEL"} moved=$moved")
                    hasDown = false
                }
            }
        }
        return true
    }
}
