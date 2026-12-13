package com.remoteby.app.ui.screens

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.remoteby.app.R
import com.remoteby.app.util.L10n
import com.remoteby.app.data.GameKeyBinding
import com.remoteby.app.data.GameKeyConfig
import com.remoteby.app.data.GameKeyPresets
import com.remoteby.app.ui.components.GameKeyPad
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 串流游戏键位编辑器（参考开源手柄映射工具的可视化交互）：
 * - 预设快速套用；
 * - 可视化画布拖拽摆放每个键位；
 * - 点击键位选中后改名称、录制物理按键、调尺寸/形状/透明度、删除；
 * - 新增自定义键位、方案另存；
 * - 实时预览。
 */
@Composable
fun GameKeyConfigDialog(
    initial: GameKeyConfig,
    onSave: (GameKeyConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(GameKeyPresets.withPositions(initial)) }
    var selectedId by remember { mutableStateOf<String?>(draft.bindings.firstOrNull()?.id) }
    var schemeName by remember { mutableStateOf(initial.schemeName) }
    // 子面板：null=主界面 / "keys"=按键选择 / "capture"=录制按键
    var panel by remember { mutableStateOf<String?>(null) }

    val selected = selectedId?.let { id -> draft.bindings.firstOrNull { it.id == id } }

    // ===== 按键选择面板 =====
    if (panel == "keys" && selected != null) {
        AlertDialog(
            onDismissRequest = { panel = null },
            title = { Text(stringResource(R.string.gk_select_key_title, selected.label)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                    items(GameKeyPresets.keyOptions(), key = { it.label }) { option ->
                        val isCurrent = option.keyCode == selected.keyCode &&
                            option.modifier == selected.modifier &&
                            option.mouseButton == selected.mouseButton
                        TextButton(
                            onClick = {
                                updateBinding(draft, selected.id) { b ->
                                    b.copy(
                                        keyCode = option.keyCode,
                                        modifier = option.modifier,
                                        mouseButton = option.mouseButton,
                                    )
                                }.let { draft = it }
                                panel = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    option.label,
                                    modifier = Modifier.weight(1f),
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface
                                )
                                if (isCurrent) Icon(Icons.Default.Check, contentDescription = null)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { panel = null }) { Text(stringResource(R.string.action_done)) } }
        )
        return
    }

    // ===== 录制按键面板：捕获物理键盘按键 =====
    if (panel == "capture" && selected != null) {
        CaptureKeyDialog(
            label = selected.label,
            onCaptured = { option ->
                updateBinding(draft, selected.id) { b ->
                    b.copy(
                        keyCode = option.keyCode,
                        modifier = option.modifier,
                        mouseButton = null,
                    )
                }.let { draft = it }
                panel = null
            },
            onDismiss = { panel = null }
        )
        return
    }

    // ===== 主编辑界面 =====
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_game_keys)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.gk_preset), style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GameKeyPresets.ids.forEach { id ->
                        FilterChip(
                            selected = draft.presetId == id,
                            onClick = {
                                draft = GameKeyPresets.preset(id)
                                schemeName = ""
                                selectedId = draft.bindings.firstOrNull()?.id
                            },
                            label = { Text(GameKeyPresets.label(id)) }
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.gk_canvas_hint), style = MaterialTheme.typography.labelLarge)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                ) {
                    GameKeyPad(
                        bindings = draft.bindings,
                        compact = true,
                        selectedId = selectedId,
                        modifier = Modifier.fillMaxWidth().height(210.dp),
                        onSelect = { selectedId = it.id },
                        onMove = { binding, dx, dy ->
                            draft = updateBinding(draft, binding.id) { b ->
                                b.copy(
                                    x = (b.x + dx).coerceIn(0.05f, 0.95f),
                                    y = (b.y + dy).coerceIn(0.05f, 0.95f),
                                )
                            }
                        }
                    )
                }

                Spacer(Modifier.height(8.dp))
                if (selected != null) {
                    Text(stringResource(R.string.gk_edit_key, selected.label), style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = selected.label,
                            onValueChange = { value -> draft = updateBinding(draft, selected.id) { it.copy(label = value) } },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(R.string.gk_display_name)) }
                        )
                        IconButton(onClick = { draft = draft.copy(bindings = draft.bindings.filterNot { it.id == selected.id }); selectedId = null }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.gk_delete_key), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selected.isStick) {
                            // 摇杆：切换左/右模拟轴，而非按键映射
                            FilterChip(
                                selected = selected.stickIndex == 0,
                                onClick = { draft = updateBinding(draft, selected.id) { it.copy(stickIndex = 0, label = L10n.pick("左摇杆", "Left stick")) } },
                                label = { Text(stringResource(R.string.gk_left_stick_lxly)) }
                            )
                            FilterChip(
                                selected = selected.stickIndex == 1,
                                onClick = { draft = updateBinding(draft, selected.id) { it.copy(stickIndex = 1, label = L10n.pick("右摇杆", "Right stick")) } },
                                label = { Text(stringResource(R.string.gk_right_stick_rxry)) }
                            )
                        } else {
                            Button(onClick = { panel = "keys" }) {
                                Text(stringResource(R.string.gk_mapping, GameKeyPresets.describe(selected)))
                            }
                            TextButton(onClick = { panel = "capture" }) {
                                Icon(Icons.Default.Keyboard, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(stringResource(R.string.gk_capture))
                            }
                            FilterChip(
                                selected = selected.shape == "square",
                                onClick = {
                                    draft = updateBinding(draft, selected.id) {
                                        it.copy(shape = if (it.shape == "square") "round" else "square")
                                    }
                                },
                                label = { Text(if (selected.shape == "square") stringResource(R.string.gk_shape_square) else stringResource(R.string.gk_shape_round)) }
                            )
                        }
                    }
                    Text(stringResource(R.string.gk_size, (selected.size * 100).roundToInt()), style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = selected.size,
                        onValueChange = { v -> draft = updateBinding(draft, selected.id) { it.copy(size = v) } },
                        valueRange = 0.6f..1.8f,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(stringResource(R.string.gk_alpha, (selected.alpha * 100).roundToInt()), style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = selected.alpha,
                        onValueChange = { v -> draft = updateBinding(draft, selected.id) { it.copy(alpha = v) } },
                        valueRange = 0.3f..1f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = {
                        val id = "k_${UUID.randomUUID().toString().take(8)}"
                        val b = GameKeyBinding(id = id, label = L10n.pick("新键", "New key"), x = 0.5f, y = 0.5f)
                        // 保持当前预设标签页，新键位追加到末尾（绘制在最上层）并自动选中
                        draft = draft.copy(bindings = draft.bindings + b)
                        selectedId = id
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.gk_add_key))
                    }
                    TextButton(onClick = {
                        val id = "s_${UUID.randomUUID().toString().take(8)}"
                        // 当前在 PC 游戏标签页时，新增摇杆自动用 WASD 键盘模式，与预设一致
                        val wasd = draft.presetId == GameKeyPresets.PC
                        val b = GameKeyBinding(
                            id = id, label = if (wasd) L10n.pick("左摇杆(WASD)", "Left stick (WASD)") else L10n.pick("左摇杆", "Left stick"),
                            kind = if (wasd) "stick_wasd" else "stick", stickIndex = 0,
                            x = 0.22f, y = 0.62f, size = 1.6f
                        )
                        draft = draft.copy(bindings = draft.bindings + b)
                        selectedId = id
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.gk_add_stick))
                    }
                }

                OutlinedTextField(
                    value = schemeName,
                    onValueChange = { schemeName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.gk_scheme_name)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val finalDraft = draft.copy(
                    schemeName = schemeName,
                    presetId = if (schemeName.isNotBlank()) GameKeyPresets.CUSTOM else draft.presetId
                )
                onSave(finalDraft)
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/** 用 id 定位并替换某个绑定，同时把方案标记为自定义。 */
private fun updateBinding(
    config: GameKeyConfig,
    id: String,
    transform: (GameKeyBinding) -> GameKeyBinding
): GameKeyConfig = config.copy(
    presetId = GameKeyPresets.CUSTOM,
    bindings = config.bindings.map { if (it.id == id) transform(it) else it }
)

/** 录制物理键盘按键：用原生可聚焦 View 捕获 KeyEvent，避免 Compose 焦点 API 版本差异。 */
@Composable
private fun CaptureKeyDialog(
    label: String,
    onCaptured: (GameKeyPresets.KeyOption) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var captured by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gk_capture_title, label)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.gk_capture_hint), style = MaterialTheme.typography.bodyMedium)
                if (captured.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.gk_captured, captured), color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.gk_capture_mouse_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                AndroidView(
                    factory = { ctx ->
                        View(ctx).apply {
                            isFocusable = true
                            isFocusableInTouchMode = true
                            alpha = 0.01f
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setOnKeyListener { _, keyCode, event ->
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    val option = GameKeyPresets.androidKeyToOption(keyCode)
                                    if (option != null) {
                                        captured = option.label
                                        onCaptured(option)
                                        true
                                    } else false
                                } else false
                            }
                            post { requestFocus() }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done)) } }
    )
}
