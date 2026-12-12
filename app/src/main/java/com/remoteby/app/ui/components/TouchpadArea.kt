package com.remoteby.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * 笔记本风格的独立触摸板区域。
 *
 * 行为：
 * - 在区域内单指滑动：产生相对位移（dx/dy），上层据此移动远端虚拟指针；
 * - 轻点：左键单击；
 * - 长按：右键单击；
 * - 双指轻点：中键单击。
 *
 * 与画面本身解耦：画面仅用于查看/缩放/绝对定位，触摸板专用于相对指针操作，
 * 手感与笔记本触摸板一致。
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
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            // 拖动：相对位移（乘以灵敏度）。用独立 pointerInput 避免与点击手势争抢事件。
            .pointerInput(Unit) {
                detectDragGestures { _, dragAmount ->
                    onMove(dragAmount.x * sensitivity, dragAmount.y * sensitivity)
                }
            }
            // 点击/长按/双击
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() },
                    onDoubleTap = { onDoubleTap() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "触摸板 · 滑动移动指针 · 轻点左键 · 长按右键 · 双击左键",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
    }
}
