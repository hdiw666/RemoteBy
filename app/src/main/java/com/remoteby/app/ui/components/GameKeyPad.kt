package com.remoteby.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.remoteby.app.data.GameKeyBinding

/**
 * 游戏键位画布：按每个 binding 的 x/y 归一化坐标自由摆放控件。
 * - onPress/onStick 非空：串流界面，按键发送按键、摇杆发送模拟轴；
 * - onMove 非空：编辑界面，拖拽调整坐标；
 * - 两者皆空：只读预览。
 */
@Composable
fun GameKeyPad(
    bindings: List<GameKeyBinding>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    selectedId: String? = null,
    onPress: ((GameKeyBinding) -> Unit)? = null,
    onStick: ((GameKeyBinding, Float, Float) -> Unit)? = null,
    onSelect: ((GameKeyBinding) -> Unit)? = null,
    onMove: ((GameKeyBinding, Float, Float) -> Unit)? = null
) {
    val baseSize = if (compact) 40.dp else 52.dp
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.TopStart) {
        val canvasW = maxWidth
        val canvasH = maxHeight
        bindings.forEach { binding ->
            val size = baseSize * binding.size
            val centerX = binding.x * canvasW.value
            val centerY = binding.y * canvasH.value
            val half = size.value / 2f
            val offsetX = (centerX - half).coerceIn(0f, (canvasW.value - size.value).coerceAtLeast(0f)).dp
            val offsetY = (centerY - half).coerceIn(0f, (canvasH.value - size.value).coerceAtLeast(0f)).dp
            val placeModifier = Modifier
                .offset(x = offsetX, y = offsetY)
                .then(
                    if (onMove != null) {
                        Modifier.pointerInput(binding.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onMove(binding, dragAmount.x / canvasW.value, dragAmount.y / canvasH.value)
                            }
                        }
                    } else Modifier
                )

            if (binding.isStick && onStick != null && onMove == null) {
                JoystickControl(
                    binding = binding,
                    size = size,
                    selected = selectedId == binding.id,
                    modifier = placeModifier,
                    onStick = { x, y -> onStick(binding, x, y) }
                )
            } else {
                GameKeyButton(
                    binding = binding,
                    size = size,
                    selected = selectedId == binding.id,
                    modifier = placeModifier
                        .then(
                            if (onPress != null || onSelect != null) {
                                Modifier.clickable {
                                    onSelect?.invoke(binding)
                                    onPress?.invoke(binding)
                                }
                            } else Modifier
                        )
                )
            }
        }
    }
}

@Composable
private fun GameKeyButton(
    binding: GameKeyBinding,
    size: Dp,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = if (binding.shape == "square") RoundedCornerShape(size * 0.22f) else RoundedCornerShape(size / 2)
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
             else MaterialTheme.colorScheme.surface.copy(alpha = binding.alpha)
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.outlineVariant,
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = binding.label,
            color = fg,
            fontSize = if (size <= 34.dp) 10.sp else 13.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

/**
 * 模拟摇杆控件：圆形底盘 + 可拖动摇杆头。
 * 拖动时把相对圆心的偏移归一化到 -1..1 并通过 onStick 实时回传；松手自动回中。
 */
@Composable
private fun JoystickControl(
    binding: GameKeyBinding,
    size: Dp,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onStick: (Float, Float) -> Unit
) {
    // 摇杆头位置用归一化值 -1..1 保存，显示时按比例换算成 dp 偏移
    var knob by remember { mutableStateOf(Offset.Zero) }
    val baseColor = MaterialTheme.colorScheme.surface.copy(alpha = binding.alpha)
    val knobColor = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(baseColor)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                shape = CircleShape
            )
            .pointerInput(binding.id) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val maxPx = size.toPx() * 0.3f
                        val nx = knob.x + dragAmount.x / maxPx
                        val ny = knob.y + dragAmount.y / maxPx
                        val len = kotlin.math.sqrt(nx * nx + ny * ny)
                        val cx: Float
                        val cy: Float
                        if (len > 1f) {
                            cx = nx / len; cy = ny / len
                        } else {
                            cx = nx; cy = ny
                        }
                        knob = Offset(cx, cy)
                        onStick(cx, -cy) // 屏幕上滑(cy<0) → 轴向上(y>0)
                    },
                    onDragEnd = {
                        knob = Offset.Zero
                        onStick(0f, 0f)
                    },
                    onDragCancel = {
                        knob = Offset.Zero
                        onStick(0f, 0f)
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size * 0.5f)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        )
        Box(
            modifier = Modifier
                .size(size * 0.34f)
                .offset(x = size * 0.3f * knob.x, y = size * 0.3f * knob.y)
                .clip(CircleShape)
                .background(knobColor)
        )
    }
}
