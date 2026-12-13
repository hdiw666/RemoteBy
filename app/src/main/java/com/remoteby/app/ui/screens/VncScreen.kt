package com.remoteby.app.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import kotlinx.coroutines.launch
import kotlin.math.abs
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
import com.remoteby.app.util.FrameCapture
import com.remoteby.app.R
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.ui.components.ImeBridge
import com.remoteby.app.ui.components.Responsive
import com.remoteby.app.ui.components.SessionLogOverlay
import com.remoteby.app.ui.components.TouchpadArea
import com.remoteby.app.ui.components.rememberImeBridgeController
import com.remoteby.app.vnc.RfbClient
import com.remoteby.app.vnc.VncInputMode
import com.remoteby.app.vnc.VncState
import com.remoteby.app.vnc.VncGlView
import com.remoteby.app.vnc.VncViewModel

private fun parseVncInputMode(value: String): VncInputMode = when (value) {
    "touchpad" -> VncInputMode.TOUCHPAD
    // 旧的 “trackpad”（独立大触摸板）模式已废弃：归一化为“画面即触摸板”，
    // 避免历史设置残留导致画面仅查看却无独立区域可操作。
    "trackpad" -> VncInputMode.TOUCHPAD
    "click" -> VncInputMode.CLICK
    else -> VncInputMode.MOUSE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VncRoute(
    repository: ConnectionRepository,
    profileId: String,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val profile = connections.find { it.id == profileId }

    // ViewModel 必须在稳定的组合位置创建，不能放在条件 return 之后。
    // DataStore 异步加载时 profile 会先为 null 再变为非 null，
    // 若 VM 的创建位置在两次组合间发生变化，会触发 Compose 运行时异常导致闪退。
    val vm: VncViewModel = viewModel()

    if (profile != null) {
        val sshProfile = profile.viaSshId.takeIf { it.isNotBlank() }
            ?.let { id -> connections.find { it.id == id && it.type == com.remoteby.app.data.ConnectionType.SSH } }
        LaunchedEffect(profile.id, settings.vncQuality, profile.viaSshId) {
            vm.connect(profile, settings.vncQuality, sshProfile)
        }
        VncScreen(
            vm = vm,
            profile = profile,
            keyboardMode = settings.vncKeyboardMode,
            inputMode = settings.vncInputMode,
            pointerSpeed = settings.vncPointerSpeed,
            debugLog = settings.vncDebugLog,
            viewScaleMode = settings.viewScaleMode,
            alwaysShowCursor = settings.vncLocalCursor,
            repository = repository,
            onBack = onBack,
            onSettings = onSettings
        )
    } else {
        Scaffold(topBar = { TopAppBar(title = { Text("VNC") }) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (connections.isEmpty()) {
                    androidx.compose.material3.CircularProgressIndicator()
                } else {
                    Text(stringResource(R.string.status_profile_missing))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VncScreen(
    vm: VncViewModel,
    profile: ConnectionProfile,
    keyboardMode: String,
    inputMode: String,
    pointerSpeed: Int = 100,
    debugLog: Boolean = false,
    viewScaleMode: String = "fit",
    alwaysShowCursor: Boolean = false,
    repository: ConnectionRepository,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    // 小触摸板悬浮在画面右侧，比例固定不随横竖屏拉伸；顶部手柄可拖动位置
    val padWidth = 152.dp
    val padHeight = 108.dp
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val frameW by vm.frameW.collectAsStateWithLifecycle()
    val frameH by vm.frameH.collectAsStateWithLifecycle()
    val frameTick by vm.frameTick.collectAsStateWithLifecycle()
    val remoteClipboard by vm.remoteClipboard.collectAsStateWithLifecycle()

    val glRef = remember { mutableStateOf<VncGlView?>(null) }
    var keyboardExpanded by remember { mutableStateOf(true) }
    var showShortcutMenu by remember { mutableStateOf(false) }
    var showMouseMenu by remember { mutableStateOf(false) }
    // 紧凑触摸板浮窗：默认收起，从键盘栏开关展开，避免常驻大块占用画面
    var showMiniTouchpad by remember { mutableStateOf(false) }
    // 原生输入法桥接：比 Compose BasicTextField 对国产输入法兼容性更好
    val ime = rememberImeBridgeController()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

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
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx ->
                        VncGlView(ctx).apply {
                            // 每帧动态获取 engine，解决异步连接注入时机导致的黑屏
                            setEngineProvider { vm.getEngine() }
                            setInputMode(parseVncInputMode(inputMode))
                            setPointerSpeed(pointerSpeed)
                            setScaleMode(viewScaleMode)
                            setOnPointerListener { x, y, mask -> vm.sendPointer(x, y, mask) }
                            glRef.value = this
                        }
                    },
                    update = { view ->
                        view.setInputMode(parseVncInputMode(inputMode))
                        view.setPointerSpeed(pointerSpeed)
                        view.setScaleMode(viewScaleMode)
                        view.setLocalCursorVisible(showMiniTouchpad || alwaysShowCursor)
                    },
                    modifier = Modifier.fillMaxSize()
                )

                SessionLogOverlay(
                    enabled = debugLog,
                    tagPrefix = "VNC",
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                )

                if (state != VncState.CONNECTED) {
                    Surface(color = Color.Black.copy(alpha = 0.7f), modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (state == VncState.CONNECTING) {
                                CircularProgressIndicator()
                            }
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
                if (showMiniTouchpad) {
                    com.remoteby.app.ui.components.MiniTouchpad(
                        width = padWidth,
                        height = padHeight,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                        onMove = { dx, dy -> glRef.value?.movePointerRelative(dx, dy) },
                        onLeftClick = { vm.mouseClick(1) },
                        onRightClick = { vm.mouseClick(4) },
                        onScroll = { dy ->
                            // 双指上滑 dy<0 = 滚轮上(8)，下滑 dy>0 = 滚轮下(16)
                            val button = if (dy < 0) 8 else 16
                            val times = (abs(dy) / 12f).toInt().coerceIn(1, 4)
                            repeat(times) { vm.mouseClick(button) }
                        },
                        onClose = { showMiniTouchpad = false }
                    )
                }
            }

            // ===== 虚拟键盘工具条：折叠 + 模式切换 + 鼠标/快捷键菜单 =====
            Column(modifier = Modifier.fillMaxWidth()) {
                // 控制栏：折叠、鼠标菜单、快捷键菜单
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
                        val view = glRef.value
                        if (view != null) {
                            FrameCapture.captureSurface(context, view) { name ->
                                android.widget.Toast.makeText(
                                    context,
                                    if (name != null) context.getString(R.string.screenshot_saved, name) else context.getString(R.string.screenshot_failed),
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = stringResource(R.string.screenshot))
                    }
                    FilterChip(
                        selected = showMouseMenu,
                        onClick = { showMouseMenu = !showMouseMenu; if (showMouseMenu) showShortcutMenu = false },
                        leadingIcon = { Icon(Icons.Default.Mouse, contentDescription = null) },
                        label = { Text(stringResource(R.string.remote_mouse)) }
                    )
                    FilterChip(
                        selected = showShortcutMenu,
                        onClick = { showShortcutMenu = !showShortcutMenu; if (showShortcutMenu) showMouseMenu = false },
                        label = { Text(stringResource(R.string.remote_shortcuts)) }
                    )
                    // 紧凑触摸板开关：展开一个可收起的小触摸板浮窗，不常驻占画面
                    FilterChip(
                        selected = showMiniTouchpad,
                        onClick = { showMiniTouchpad = !showMiniTouchpad },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Mouse,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.remote_trackpad)) }
                    )
                    // 输入模式切换与弹出键盘按钮同栏：鼠标 / 画板滑动 / 点击
                    Text(stringResource(R.string.remote_input_label), style = MaterialTheme.typography.labelSmall)
                    listOf(
                        "mouse" to stringResource(R.string.remote_mouse),
                        "touchpad" to stringResource(R.string.remote_touchpad),
                        "click" to stringResource(R.string.remote_click)
                    ).forEach { (id, label) ->
                        FilterChip(
                            selected = inputMode == id,
                            onClick = {
                                if (inputMode != id) {
                                    scope.launch { repository.setVncInputMode(id) }
                                }
                            },
                            label = { Text(label) }
                        )
                    }
                }

                // 鼠标菜单（VNC Viewer 风格）
                if (showMouseMenu) {
                    VncMouseMenu(vm = vm)
                }

                // 快捷键菜单（组合键集中放置）
                if (showShortcutMenu) {
                    VncShortcutMenu(vm = vm, keyboardMode = keyboardMode)
                }

                // 键盘区（可折叠）
                if (keyboardExpanded) {
                    VncKeyBar(vm = vm, keyboardMode = keyboardMode, onModeChange = { mode ->
                        scope.launch { repository.setVncKeyboardMode(mode) }
                    })
                }

                // 原生输入法桥接：拼音组合中不发送，选字上屏后整段发往远端；退格/回车映射为远端按键
                ImeBridge(
                    controller = ime,
                    onText = { text -> vm.sendText(text) },
                    onBackspace = { tapKey(RfbClient.KEY_BACKSPACE, vm) },
                    onEnter = { tapKey(RfbClient.KEY_RETURN, vm) }
                )
            }
        }
    }

    LaunchedEffect(frameW, frameH) {
        if (frameW > 0 && frameH > 0) glRef.value?.setFrameSize(frameW, frameH)
    }

    LaunchedEffect(frameTick) {
        if (frameTick > 0) glRef.value?.notifyFrameUpdated()
    }

    LaunchedEffect(inputMode) {
        glRef.value?.setInputMode(parseVncInputMode(inputMode))
    }

    // 弹出触摸板浮层时显示本地光标；开启"始终显示"后任何模式都可见
    LaunchedEffect(showMiniTouchpad, alwaysShowCursor) {
        glRef.value?.setLocalCursorVisible(showMiniTouchpad || alwaysShowCursor)
    }

    DisposableEffect(Unit) {
        onDispose { vm.disconnect() }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit) {
    // 与 SSH / RDP 共用统一风格的虚拟按键
    com.remoteby.app.ui.components.VirtualKey(label = label, onClick = onClick)
}

private fun tapKey(keysym: Int, vm: VncViewModel) {
    vm.sendKey(keysym, true)
    vm.sendKey(keysym, false)
}

/** 组合键：按住修饰键 -> 目标键 -> 释放修饰键。 */
private fun comboKey(modifier: Int, key: Int, vm: VncViewModel) {
    vm.sendKey(modifier, true)
    vm.sendKey(key, true)
    vm.sendKey(key, false)
    vm.sendKey(modifier, false)
}

/**
 * VNC 虚拟键盘。
 * - simple：单排常用键（方向/Enter/Esc/Tab/退格）
 * - win/linux/mac：完整布局，顶部可切换模式，按 OS 显示不同修饰键（Win/Ctrl/Alt 或 Command/Option）
 * 组合快捷键不放在键盘区，统一在「快捷键」菜单中。
 */
@Composable
private fun VncKeyBar(
    vm: VncViewModel,
    keyboardMode: String,
    onModeChange: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // 模式切换：简洁 / Win / Linux / Mac
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.remote_layout_label), style = MaterialTheme.typography.labelSmall)
            listOf("simple" to stringResource(R.string.layout_simple), "win" to stringResource(R.string.layout_win), "linux" to stringResource(R.string.layout_linux), "mac" to stringResource(R.string.layout_mac)).forEach { (id, label) ->
                FilterChip(
                    selected = keyboardMode == id,
                    onClick = { if (keyboardMode != id) onModeChange(id) },
                    label = { Text(label) }
                )
            }
        }

        // 完整布局压缩为两排（每排可横向滑动），减少横屏下的垂直占用。
        // 排1：常用控制键 + 编辑键；排2：F 键 + 当前 OS 的修饰键 + Space。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyButton("←") { tapKey(RfbClient.KEY_LEFT, vm) }
            KeyButton("↑") { tapKey(RfbClient.KEY_UP, vm) }
            KeyButton("↓") { tapKey(RfbClient.KEY_DOWN, vm) }
            KeyButton("→") { tapKey(RfbClient.KEY_RIGHT, vm) }
            KeyButton("Enter") { tapKey(RfbClient.KEY_RETURN, vm) }
            KeyButton("Esc") { tapKey(RfbClient.KEY_ESCAPE, vm) }
            KeyButton("Tab") { tapKey(RfbClient.KEY_TAB, vm) }
            KeyButton("⌫") { tapKey(RfbClient.KEY_BACKSPACE, vm) }
            if (keyboardMode == "simple") {
                KeyButton("Space") { tapKey(RfbClient.KEY_SPACE, vm) }
            } else {
                KeyButton("Del") { tapKey(RfbClient.KEY_DELETE, vm) }
                KeyButton("Ins") { tapKey(RfbClient.KEY_INSERT, vm) }
                KeyButton("Home") { tapKey(RfbClient.KEY_HOME, vm) }
                KeyButton("End") { tapKey(RfbClient.KEY_END, vm) }
                KeyButton("PgUp") { tapKey(RfbClient.KEY_PAGE_UP, vm) }
                KeyButton("PgDn") { tapKey(RfbClient.KEY_PAGE_DOWN, vm) }
            }
        }

        if (keyboardMode != "simple") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RfbClient.KEY_F1.forEachIndexed { i, keysym ->
                    KeyButton("F${i + 1}") { tapKey(keysym, vm) }
                }
                when (keyboardMode) {
                    "mac" -> {
                        KeyButton("⌘") { tapKey(RfbClient.KEY_SUPER, vm) }
                        KeyButton("⌥") { tapKey(RfbClient.KEY_ALT, vm) }
                        KeyButton("Ctrl") { tapKey(RfbClient.KEY_CONTROL, vm) }
                        KeyButton("Shift") { tapKey(RfbClient.KEY_SHIFT, vm) }
                        KeyButton("Caps") { tapKey(0xff14, vm) }
                    }
                    "linux" -> {
                        KeyButton("Ctrl") { tapKey(RfbClient.KEY_CONTROL, vm) }
                        KeyButton("Alt") { tapKey(RfbClient.KEY_ALT, vm) }
                        KeyButton("Shift") { tapKey(RfbClient.KEY_SHIFT, vm) }
                        KeyButton("Super") { tapKey(RfbClient.KEY_SUPER, vm) }
                        KeyButton("Menu") { tapKey(0xff67, vm) }
                    }
                    else -> {
                        KeyButton("Ctrl") { tapKey(RfbClient.KEY_CONTROL, vm) }
                        KeyButton("Alt") { tapKey(RfbClient.KEY_ALT, vm) }
                        KeyButton("Shift") { tapKey(RfbClient.KEY_SHIFT, vm) }
                        KeyButton("⊞ Win") { tapKey(RfbClient.KEY_SUPER, vm) }
                        KeyButton("Menu") { tapKey(0xff67, vm) }
                        KeyButton("PrtSc") { tapKey(0xff61, vm) }
                    }
                }
                KeyButton("Space") { tapKey(RfbClient.KEY_SPACE, vm) }
            }
        }
    }
}

/** 快捷键菜单：集中放置常用组合键，按 OS 布局区分。 */
@Composable
private fun VncShortcutMenu(vm: VncViewModel, keyboardMode: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(stringResource(R.string.remote_combo_keys), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyButton("Ctrl+C") { comboKey(RfbClient.KEY_CONTROL, 'c'.code, vm) }
            KeyButton("Ctrl+V") { comboKey(RfbClient.KEY_CONTROL, 'v'.code, vm) }
            KeyButton("Ctrl+X") { comboKey(RfbClient.KEY_CONTROL, 'x'.code, vm) }
            KeyButton("Ctrl+A") { comboKey(RfbClient.KEY_CONTROL, 'a'.code, vm) }
            KeyButton("Ctrl+Z") { comboKey(RfbClient.KEY_CONTROL, 'z'.code, vm) }
            KeyButton("Ctrl+S") { comboKey(RfbClient.KEY_CONTROL, 's'.code, vm) }
            when (keyboardMode) {
                "mac" -> {
                    KeyButton("⌘+C") { comboKey(RfbClient.KEY_SUPER, 'c'.code, vm) }
                    KeyButton("⌘+V") { comboKey(RfbClient.KEY_SUPER, 'v'.code, vm) }
                    KeyButton("⌘+Tab") { comboKey(RfbClient.KEY_SUPER, RfbClient.KEY_TAB, vm) }
                    KeyButton("⌥+⇧+E") {
                        vm.sendKey(RfbClient.KEY_ALT, true); vm.sendKey(RfbClient.KEY_SHIFT, true)
                        tapKey('e'.code, vm)
                        vm.sendKey(RfbClient.KEY_SHIFT, false); vm.sendKey(RfbClient.KEY_ALT, false)
                    }
                }
                "linux" -> {
                    KeyButton("Alt+Tab") { comboKey(RfbClient.KEY_ALT, RfbClient.KEY_TAB, vm) }
                    KeyButton("Ctrl+Alt+T") {
                        vm.sendKey(RfbClient.KEY_CONTROL, true); vm.sendKey(RfbClient.KEY_ALT, true)
                        tapKey('t'.code, vm)
                        vm.sendKey(RfbClient.KEY_ALT, false); vm.sendKey(RfbClient.KEY_CONTROL, false)
                    }
                    KeyButton("Alt+F2") { comboKey(RfbClient.KEY_ALT, RfbClient.KEY_F1[1], vm) }
                }
                else -> {
                    KeyButton("Alt+Tab") { comboKey(RfbClient.KEY_ALT, RfbClient.KEY_TAB, vm) }
                    KeyButton("Win+R") { comboKey(RfbClient.KEY_SUPER, 'r'.code, vm) }
                    KeyButton("Ctrl+Alt+Del") {
                        vm.sendKey(RfbClient.KEY_CONTROL, true); vm.sendKey(RfbClient.KEY_ALT, true)
                        tapKey(RfbClient.KEY_DELETE, vm)
                        vm.sendKey(RfbClient.KEY_ALT, false); vm.sendKey(RfbClient.KEY_CONTROL, false)
                    }
                }
            }
        }
    }
}

/**
 * VNC Viewer 风格鼠标菜单：左键/中键/右键/滚轮/拖动。
 * 先在画面上触摸确定坐标，再用这些按钮在当前位置发送鼠标事件。
 */
@Composable
private fun VncMouseMenu(vm: VncViewModel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(stringResource(R.string.remote_mouse_hint), style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyButton(stringResource(R.string.mouse_left)) { vm.mouseClick(1) }
            KeyButton(stringResource(R.string.mouse_middle)) { vm.mouseClick(2) }
            KeyButton(stringResource(R.string.mouse_right)) { vm.mouseClick(4) }
            KeyButton(stringResource(R.string.wheel_up)) { vm.mouseClick(8) }
            KeyButton(stringResource(R.string.wheel_down)) { vm.mouseClick(16) }
            KeyButton(stringResource(R.string.mouse_double)) { vm.mouseClick(1); vm.mouseClick(1) }
        }
    }
}
