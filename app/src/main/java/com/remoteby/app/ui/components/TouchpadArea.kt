package com.remoteby.app.ui.components

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
    /** 双指竖向滑动手势：dy>0 向下滚，dy<0 向上滚；用于映射远端滚轮。 */
    onScroll: ((dy: Float) -> Unit)? = null,
    sensitivity: Float = 1f,
    compact: Boolean = false,
    /** 覆盖默认宽高；传 null 时用 compact/普通档默认值。横竖屏可据此精确控制尺寸。 */
    width: Dp? = null,
    height: Dp? = null
) {
    Box(
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .height(height ?: (if (compact) 96.dp else 150.dp))
            .padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (compact) 0.92f else 0.5f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (!compact) {
            Text(
                text = stringResource(R.string.touchpad_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
        }
        // 透明触摸层覆盖在提示文字之上，独占触摸事件
        AndroidView(
            factory = { ctx -> TouchpadNativeView(ctx) },
            update = { view ->
                view.onMove = onMove
                view.onTap = onTap
                view.onLongPress = onLongPress
                view.onDoubleTap = onDoubleTap
                view.onScroll = onScroll
                view.sensitivity = sensitivity
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** 原生触摸板视图：单指=移动指针，双指=滚动手势，GestureDetector 判定点击/长按/双击 */
private class TouchpadNativeView(context: Context) : View(context) {
    var onMove: (dx: Float, dy: Float) -> Unit = { _, _ -> }
    var onTap: () -> Unit = {}
    var onLongPress: () -> Unit = {}
    var onDoubleTap: () -> Unit = {}
    var onScroll: ((dy: Float) -> Unit)? = null
    var sensitivity: Float = 1f

    private var lastX = 0f
    private var lastY = 0f
    private var lastMidY = 0f
    private var pointerCount = 0
    private var moved = false
    private var lastLog = 0L
    private var hasDown = false

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!moved && pointerCount < 2) onTap()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (!moved && pointerCount < 2) onLongPress()
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (pointerCount < 2) onDoubleTap()
                return true
            }
        })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                pointerCount = event.pointerCount
                moved = false
                isPressed = true
                hasDown = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二指落下：切到滚动手势，记录双指中点 Y
                pointerCount = event.pointerCount
                if (pointerCount >= 2) lastMidY = (event.getY(0) + event.getY(1)) / 2f
                moved = true // 避免双指手势结束后误触发单指点击
            }
            MotionEvent.ACTION_MOVE -> {
                pointerCount = event.pointerCount
                if (pointerCount >= 2 && onScroll != null) {
                    // 双指竖向滑动 = 滚轮手势
                    val midY = (event.getY(0) + event.getY(1)) / 2f
                    val scrollDy = midY - lastMidY
                    lastMidY = midY
                    if (abs(scrollDy) > 0.5f) onScroll?.invoke(scrollDy)
                } else if (pointerCount == 1) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (abs(dx) > 0.5f || abs(dy) > 0.5f) moved = true
                    if (moved) onMove(dx * sensitivity, dy * sensitivity)
                    lastX = event.x
                    lastY = event.y
                    val now = System.currentTimeMillis()
                    if (now - lastLog > 700) {
                        lastLog = now
                        AppLogger.d("VNC-触摸板", "ACTION_MOVE dx=$dx dy=$dy moved=$moved sensitivity=$sensitivity")
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // 抬起一指后，用剩余指针重置单指基准，避免跳变
                pointerCount = event.pointerCount
                if (pointerCount == 1) {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    lastX = event.getX(remaining)
                    lastY = event.getY(remaining)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                hasDown = false
                pointerCount = 0
            }
        }
        return true
    }
}

/**
 * 紧凑触摸板浮层：触摸区 + 左右键 + 关闭按钮。
 * 单指滑动移指针、双指滑动滚动、轻点左键、长按右键；左右键为显式按钮兜底。
 */
@Composable
fun MiniTouchpad(
    width: Dp,
    height: Dp,
    onMove: (dx: Float, dy: Float) -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    onScroll: (dy: Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** 相对锚点的初始偏移，用于把触摸板放在画面一侧。 */
    initialOffsetX: Dp = 0.dp,
    initialOffsetY: Dp = 0.dp
) {
    var dragX by remember { mutableStateOf(0f) }
    var dragY by remember { mutableStateOf(0f) }
    val density = LocalDensity.current
    Column(
        modifier = modifier
            .width(width)
            .offset(
                x = initialOffsetX + with(density) { dragX.toDp() },
                y = initialOffsetY + with(density) { dragY.toDp() }
            )
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 顶部拖动手柄：按住此处可把小触摸板拖到画面任意位置；关闭 × 放右端，不占触摸区
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f))
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        dragX += dragAmount.x
                        dragY += dragAmount.y
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.tp_drag_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            androidx.compose.material3.IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(20.dp)
            ) {
                androidx.compose.material3.Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_cancel),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        TouchpadArea(
            compact = true,
            width = width,
            height = height,
            onMove = onMove,
            onTap = onLeftClick,
            onLongPress = onRightClick,
            onDoubleTap = { onLeftClick(); onLeftClick() },
            onScroll = onScroll
        )
        // 显式左右键：纯图标、加高好按，触摸板上无需文字说明
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 1.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onLeftClick,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                androidx.compose.material3.Icon(
                    Icons.Default.Check,
                    contentDescription = stringResource(R.string.tp_left_click),
                    modifier = Modifier.size(22.dp)
                )
            }
            TextButton(
                onClick = onRightClick,
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                androidx.compose.material3.Icon(
                    Icons.Default.Menu,
                    contentDescription = stringResource(R.string.tp_right_click),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
