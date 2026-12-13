package com.remoteby.app.ui.screens

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.remoteby.app.R
import com.remoteby.app.util.FrameCapture
import com.remoteby.app.data.AppSettings
import com.remoteby.app.ui.components.ImeBridge
import com.remoteby.app.ui.components.Responsive
import com.remoteby.app.ui.components.SessionLogOverlay
import com.remoteby.app.ui.components.TouchpadArea
import com.remoteby.app.ui.components.rememberImeBridgeController
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.rdp.RdpState
import com.remoteby.app.rdp.RdpSurfaceView
import com.remoteby.app.rdp.RdpViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RdpRoute(
    repository: ConnectionRepository,
    profileId: String,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val vm: RdpViewModel = viewModel()
    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val profile = connections.find { it.id == profileId }

    if (profile != null) {
        LaunchedEffect(profile.id) { vm.connect(profile) }
        RdpScreen(
            vm = vm, profile = profile,
            repository = repository,
            viewScaleMode = settings.viewScaleMode,
            inputMode = settings.rdpInputMode,
            pointerSpeed = settings.rdpPointerSpeed,
            debugLog = settings.rdpDebugLog,
            onBack = onBack, onSettings = onSettings
        )
    } else {
        Scaffold(topBar = { TopAppBar(title = { Text("RDP") }) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.status_profile_missing))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RdpScreen(
    vm: RdpViewModel,
    profile: ConnectionProfile,
    repository: ConnectionRepository,
    viewScaleMode: String = "fit",
    inputMode: String = "absolute",
    pointerSpeed: Int = 100,
    debugLog: Boolean = false,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val frameW by vm.frameW.collectAsStateWithLifecycle()
    val frameH by vm.frameH.collectAsStateWithLifecycle()
    val frameTick by vm.frameTick.collectAsStateWithLifecycle()
    val remoteClipboard by vm.remoteClipboard.collectAsStateWithLifecycle()

    val surfaceRef = remember { mutableStateOf<RdpSurfaceView?>(null) }
    var keyboardExpanded by remember { mutableStateOf(true) }
    var showMouseMenu by remember { mutableStateOf(false) }
    var showShortcutMenu by remember { mutableStateOf(false) }
    var keyboardLayout by remember { mutableStateOf("simple") }
    var trackpadEnabled by remember { mutableStateOf(false) }
    // 独立触摸板虚拟指针坐标（进入时用画面中心初始化）
    var padPointer by remember { mutableStateOf(0 to 0) }
    // 小触摸板悬浮在画面右侧，比例固定不随横竖屏拉伸；顶部手柄可拖动位置
    val padWidth = 152.dp
    val padHeight = 108.dp
    // 原生输入法桥接：比 Compose BasicTextField 对国产输入法兼容性更好
    val ime = rememberImeBridgeController()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(frameW, frameH) {
        if (frameW > 0 && frameH > 0 && padPointer == (0 to 0)) {
            padPointer = frameW / 2 to frameH / 2
        }
    }

    // 高级功能：远端剪贴板 → 本地；屏幕常亮
    LaunchedEffect(remoteClipboard) {
        if (remoteClipboard.isNotEmpty()) {
            clipboard.setText(AnnotatedString(remoteClipboard))
        }
    }
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(profile.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            message.ifBlank { stringResource(R.string.status_disconnected) },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings))
                    }
                    IconButton(onClick = { vm.disconnect(); onBack() }) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = stringResource(R.string.action_disconnect))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
                AndroidView(
                    factory = { ctx ->
                        RdpSurfaceView(ctx).apply {
                            setFrameSource(vm.frameSource)
                            setScaleMode(viewScaleMode)
                            setPointerInputMode(inputMode)
                            setPointerSpeed(pointerSpeed)
                            setOnPointerListener { x, y, mask -> vm.sendPointer(x, y, mask) }
                            surfaceRef.value = this
                        }
                    },
                    update = {
                        it.setFrameSource(vm.frameSource)
                        it.setScaleMode(viewScaleMode)
                        it.setPointerInputMode(inputMode)
                        it.setPointerSpeed(pointerSpeed)
                    },
                    modifier = Modifier.fillMaxSize()
                )
                SessionLogOverlay(
                    enabled = debugLog,
                    tagPrefix = "RDP",
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                )

                if (state != RdpState.CONNECTED) {
                    Surface(color = Color.Black.copy(alpha = 0.7f), modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (state == RdpState.CONNECTING) CircularProgressIndicator()
                            Text(
                                message.ifBlank { stringResource(R.string.status_not_connected_yet) },
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                    }
                }

                // 小触摸板悬浮在画面右侧，绘制在提示层之上：既可见也可拖动
                if (trackpadEnabled) {
                    com.remoteby.app.ui.components.MiniTouchpad(
                        width = padWidth,
                        height = padHeight,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                        onMove = { dx, dy ->
                            val scale = (surfaceRef.value?.getDisplayScale() ?: 1f).coerceAtLeast(0.1f)
                            val (px, py) = padPointer
                            val nx = (px + dx / scale).toInt().coerceIn(0, (frameW - 1).coerceAtLeast(0))
                            val ny = (py + dy / scale).toInt().coerceIn(0, (frameH - 1).coerceAtLeast(0))
                            padPointer = nx to ny
                            vm.movePointer(nx, ny)
                        },
                        onLeftClick = { vm.mouseClick(1) },
                        onRightClick = { vm.mouseClick(4) },
                        onScroll = { dy ->
                            val button = if (dy < 0) 8 else 16
                            val times = (kotlin.math.abs(dy) / 12f).toInt().coerceIn(1, 4)
                            repeat(times) { vm.mouseClick(button) }
                        },
                        onClose = { trackpadEnabled = false }
                    )
                }
            }

            // 控制栏：折叠/键盘/鼠标菜单/快捷键菜单/独立触摸板（与 VNC 对齐）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = { keyboardExpanded = !keyboardExpanded }) {
                    Icon(
                        if (keyboardExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = stringResource(if (keyboardExpanded) R.string.kb_fold else R.string.kb_expand)
                    )
                }
                IconButton(onClick = { ime.requestFocusAndShowKeyboard() }) {
                    Icon(Icons.Default.Keyboard, contentDescription = stringResource(R.string.kb_popup))
                }
                IconButton(onClick = {
                    clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let { vm.sendCutText(it) }
                }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = stringResource(R.string.paste_to_remote))
                }
                IconButton(onClick = {
                    val name = FrameCapture.savePixels(
                        context,
                        vm.getFramePixels(),
                        vm.getFrameWidth(),
                        vm.getFrameHeight()
                    )
                    android.widget.Toast.makeText(
                        context,
                        if (name != null) context.getString(R.string.screenshot_saved, name) else context.getString(R.string.screenshot_failed),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = stringResource(R.string.screenshot))
                }
                androidx.compose.material3.FilterChip(
                    selected = showMouseMenu,
                    onClick = { showMouseMenu = !showMouseMenu; if (showMouseMenu) showShortcutMenu = false },
                    label = { Text(stringResource(R.string.remote_mouse)) }
                )
                androidx.compose.material3.FilterChip(
                    selected = showShortcutMenu,
                    onClick = { showShortcutMenu = !showShortcutMenu; if (showShortcutMenu) showMouseMenu = false },
                    label = { Text(stringResource(R.string.remote_shortcuts)) }
                )
                androidx.compose.material3.FilterChip(
                    selected = trackpadEnabled,
                    onClick = { trackpadEnabled = !trackpadEnabled },
                    label = { Text(stringResource(R.string.remote_trackpad)) }
                )
                // 输入模式切换与弹出键盘按钮同栏（与 VNC 对齐）
                Text(stringResource(R.string.remote_input_label), style = MaterialTheme.typography.labelSmall)
                listOf(
                    "absolute" to stringResource(R.string.mode_tap_short),
                    "relative" to stringResource(R.string.mode_swipe_short)
                ).forEach { (id, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = inputMode == id,
                        onClick = {
                            if (inputMode != id) scope.launch { repository.setRdpInputMode(id) }
                        },
                        label = { Text(label) }
                    )
                }
            }

            // 鼠标菜单（与 VNC 一致）
            if (showMouseMenu) {
                RdpMouseMenu(vm = vm)
            }

            // 快捷键菜单（组合键）
            if (showShortcutMenu) {
                RdpShortcutMenu(vm = vm)
            }

            if (keyboardExpanded) {
                RdpKeyBar(vm = vm, layout = keyboardLayout, onLayoutChange = { keyboardLayout = it })
            }

            // 原生输入法桥接：拼音组合中不发送，选字上屏后整段发往远端；退格/回车/方向键映射为远端按键
            ImeBridge(
                controller = ime,
                onText = { text -> vm.sendText(text) },
                onBackspace = { rdpTapKey(KeyEvent.KEYCODE_DEL, vm) },
                onEnter = { rdpTapKey(KeyEvent.KEYCODE_ENTER, vm) },
                onSpecialKey = { keyCode ->
                    val mapped = when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> KeyEvent.KEYCODE_DPAD_UP
                        KeyEvent.KEYCODE_DPAD_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                        KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
                        KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
                        KeyEvent.KEYCODE_TAB -> KeyEvent.KEYCODE_TAB
                        else -> null
                    }
                    if (mapped != null) { rdpTapKey(mapped, vm); true } else false
                }
            )
        }
    }

    LaunchedEffect(frameW, frameH) {
        if (frameW > 0 && frameH > 0) surfaceRef.value?.render()
    }
    LaunchedEffect(frameTick) {
        if (frameTick > 0) surfaceRef.value?.render()
    }
    DisposableEffect(Unit) { onDispose { vm.disconnect() } }
}

@Composable
private fun RdpKey(label: String, keycode: Int, vm: RdpViewModel) {
    // 与 SSH / VNC 共用统一风格的虚拟按键
    com.remoteby.app.ui.components.VirtualKey(label = label) { rdpTapKey(keycode, vm) }
}

private fun rdpTapKey(keycode: Int, vm: RdpViewModel) {
    vm.sendKey(keycode, true)
    vm.sendKey(keycode, false)
}

/** 组合键：按住修饰键 -> 目标键 -> 释放修饰键 */
private fun rdpCombo(modifier: Int, key: Int, vm: RdpViewModel) {
    vm.sendKey(modifier, true)
    vm.sendKey(key, true)
    vm.sendKey(key, false)
    vm.sendKey(modifier, false)
}

/** 布局切换 + 虚拟键盘（对齐 VNC 的简洁/完整与多修饰键体验） */
@Composable
private fun RdpKeyBar(vm: RdpViewModel, layout: String, onLayoutChange: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(stringResource(R.string.remote_layout_label), style = MaterialTheme.typography.labelSmall)
            listOf("simple" to stringResource(R.string.layout_simple), "full" to stringResource(R.string.layout_full)).forEach { (id, label) ->
                androidx.compose.material3.FilterChip(
                    selected = layout == id,
                    onClick = { if (layout != id) onLayoutChange(id) },
                    label = { Text(label) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RdpKey("Esc", KeyEvent.KEYCODE_ESCAPE, vm)
            RdpKey("Tab", KeyEvent.KEYCODE_TAB, vm)
            RdpKey("Enter", KeyEvent.KEYCODE_ENTER, vm)
            RdpKey("⌫", KeyEvent.KEYCODE_DEL, vm)
            RdpKey("←", KeyEvent.KEYCODE_DPAD_LEFT, vm)
            RdpKey("↑", KeyEvent.KEYCODE_DPAD_UP, vm)
            RdpKey("↓", KeyEvent.KEYCODE_DPAD_DOWN, vm)
            RdpKey("→", KeyEvent.KEYCODE_DPAD_RIGHT, vm)
            RdpKey("Ctrl", KeyEvent.KEYCODE_CTRL_LEFT, vm)
            RdpKey("Alt", KeyEvent.KEYCODE_ALT_LEFT, vm)
            RdpKey("Shift", KeyEvent.KEYCODE_SHIFT_LEFT, vm)
            RdpKey("Win", KeyEvent.KEYCODE_META_LEFT, vm)
        }

        if (layout == "full") {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RdpKey("Del", KeyEvent.KEYCODE_DEL, vm)
                RdpKey("Home", KeyEvent.KEYCODE_MOVE_HOME, vm)
                RdpKey("End", KeyEvent.KEYCODE_MOVE_END, vm)
                RdpKey("PgUp", KeyEvent.KEYCODE_PAGE_UP, vm)
                RdpKey("PgDn", KeyEvent.KEYCODE_PAGE_DOWN, vm)
                RdpKey("Space", KeyEvent.KEYCODE_SPACE, vm)
                RdpKey("A", KeyEvent.KEYCODE_A, vm)
                RdpKey("Z", KeyEvent.KEYCODE_Z, vm)
                RdpKey("X", KeyEvent.KEYCODE_X, vm)
                RdpKey("C", KeyEvent.KEYCODE_C, vm)
                RdpKey("V", KeyEvent.KEYCODE_V, vm)
            }
        }
    }
}

/** 鼠标菜单（与 VNC 一致，掩码 1=左 2=中 4=右 8=滚轮上 16=滚轮下） */
@Composable
private fun RdpMouseMenu(vm: RdpViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(stringResource(R.string.remote_mouse_hint), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.mouse_left)) { vm.mouseClick(1) }
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.mouse_middle)) { vm.mouseClick(2) }
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.mouse_right)) { vm.mouseClick(4) }
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.wheel_up)) { vm.mouseClick(8) }
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.wheel_down)) { vm.mouseClick(16) }
            com.remoteby.app.ui.components.VirtualKey(stringResource(R.string.mouse_double)) { vm.mouseClick(1); vm.mouseClick(1) }
        }
    }
}

/** 快捷键菜单：集中放置常用组合键 */
@Composable
private fun RdpShortcutMenu(vm: RdpViewModel) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(stringResource(R.string.remote_combo_keys), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            com.remoteby.app.ui.components.VirtualKey("Ctrl+C") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_C, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+V") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_V, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+X") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_X, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+A") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_A, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+Z") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_Z, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+S") { rdpCombo(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_S, vm) }
            com.remoteby.app.ui.components.VirtualKey("Alt+Tab") { rdpCombo(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_TAB, vm) }
            com.remoteby.app.ui.components.VirtualKey("Ctrl+Alt+Del") {
                vm.sendKey(KeyEvent.KEYCODE_CTRL_LEFT, true); vm.sendKey(KeyEvent.KEYCODE_ALT_LEFT, true)
                rdpTapKey(KeyEvent.KEYCODE_DEL, vm)
                vm.sendKey(KeyEvent.KEYCODE_ALT_LEFT, false); vm.sendKey(KeyEvent.KEYCODE_CTRL_LEFT, false)
            }
            com.remoteby.app.ui.components.VirtualKey("Win+R") { rdpCombo(KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_R, vm) }
        }
    }
}
