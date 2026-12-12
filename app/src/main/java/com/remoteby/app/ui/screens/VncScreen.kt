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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.remoteby.app.R
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.vnc.RfbClient
import com.remoteby.app.vnc.VncInputMode
import com.remoteby.app.vnc.VncState
import com.remoteby.app.vnc.VncGlView
import com.remoteby.app.vnc.VncViewModel

private fun parseVncInputMode(value: String): VncInputMode = when (value) {
    "touchpad" -> VncInputMode.TOUCHPAD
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
    repository: ConnectionRepository,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val frameW by vm.frameW.collectAsStateWithLifecycle()
    val frameH by vm.frameH.collectAsStateWithLifecycle()
    val frameTick by vm.frameTick.collectAsStateWithLifecycle()

    val glRef = remember { mutableStateOf<VncGlView?>(null) }
    var inputValue by remember { mutableStateOf(TextFieldValue("")) }
    var keyboardExpanded by remember { mutableStateOf(true) }
    var showShortcutMenu by remember { mutableStateOf(false) }
    var showMouseMenu by remember { mutableStateOf(false) }
    // 隐藏输入框：负责接收系统软键盘输入并即时发往远端
    val textFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    // 上一次已提交（非组合中）的文本，用于计算本次增量；不清空，退格才能生效
    var lastCommitted by remember { mutableStateOf("") }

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
                            setOnPointerListener { x, y, mask -> vm.sendPointer(x, y, mask) }
                            glRef.value = this
                        }
                    },
                    update = { view -> view.setInputMode(parseVncInputMode(inputMode)) },
                    modifier = Modifier.fillMaxSize()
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
                            contentDescription = if (keyboardExpanded) "折叠键盘" else "展开键盘"
                        )
                    }
                    IconButton(onClick = {
                        // 折叠状态下也可用：请求隐藏输入框焦点并主动弹出系统软键盘
                        textFocusRequester.requestFocus()
                        keyboardController?.show()
                    }) {
                        Icon(Icons.Default.Keyboard, contentDescription = "弹出输入法键盘")
                    }
                    FilterChip(
                        selected = showMouseMenu,
                        onClick = { showMouseMenu = !showMouseMenu; if (showMouseMenu) showShortcutMenu = false },
                        leadingIcon = { Icon(Icons.Default.Mouse, contentDescription = null) },
                        label = { Text("鼠标") }
                    )
                    FilterChip(
                        selected = showShortcutMenu,
                        onClick = { showShortcutMenu = !showShortcutMenu; if (showShortcutMenu) showMouseMenu = false },
                        label = { Text("快捷键") }
                    )
                }

                // 输入模式切换：鼠标 / 触摸板 / 点击
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("输入:", style = MaterialTheme.typography.labelSmall)
                    listOf(
                        "mouse" to "鼠标",
                        "touchpad" to "触摸板",
                        "click" to "点击"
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

                // 隐藏输入框：完全透明、无边框，仅用于接收系统软键盘输入并即时发往远端。
                // 点击上方「键盘」按钮时请求焦点并弹出软键盘，折叠状态下同样可用。
                BasicTextField(
                    value = inputValue,
                    onValueChange = { newValue ->
                        val newText = newValue.text
                        if (newValue.composition != null) {
                            // 输入法正在组合（如拼音 "nihao" 尚未上屏）：
                            // 只更新框内容，不发往远端，否则拼音字母会被误发且打断输入法。
                            inputValue = newValue
                        } else {
                            // 组合已结束（字符上屏，或英文直接输入）：计算相对上次稳定文本的增量。
                            when {
                                newText.length > lastCommitted.length -> {
                                    // 新增字符：发送增量部分（中文上屏后一次发送整段）
                                    val added = newText.substring(lastCommitted.length)
                                    if (added.isNotEmpty()) vm.sendText(added)
                                }
                                newText.length < lastCommitted.length -> {
                                    // 退格删除：把被删掉的字符数映射为同等数量的 BackSpace
                                    repeat(lastCommitted.length - newText.length) {
                                        tapKey(RfbClient.KEY_BACKSPACE, vm)
                                    }
                                }
                            }
                            lastCommitted = newText
                            inputValue = newValue
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .size(1.dp)
                        .alpha(0f)
                        .focusRequester(textFocusRequester),
                    // 该 Compose 版本无 ImeAction.Enter；用 Send 保证输入法回调 onSend，
                    // 行为上映射为远端回车键（KEY_RETURN），键帽显示为"发送/回车"图标。
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onSend = { tapKey(RfbClient.KEY_RETURN, vm) },
                        onDone = { tapKey(RfbClient.KEY_RETURN, vm) },
                        onGo = { tapKey(RfbClient.KEY_RETURN, vm) }
                    )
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

    DisposableEffect(Unit) {
        onDispose { vm.disconnect() }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit) {
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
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
            Text("布局:", style = MaterialTheme.typography.labelSmall)
            listOf("simple" to "简洁", "win" to "Win", "linux" to "Linux", "mac" to "Mac").forEach { (id, label) ->
                FilterChip(
                    selected = keyboardMode == id,
                    onClick = { if (keyboardMode != id) onModeChange(id) },
                    label = { Text(label) }
                )
            }
        }

        // 主键盘行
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
            }
        }

        if (keyboardMode != "simple") {
            // 编辑键区 + F 键
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KeyButton("Del") { tapKey(RfbClient.KEY_DELETE, vm) }
                KeyButton("Ins") { tapKey(RfbClient.KEY_INSERT, vm) }
                KeyButton("Home") { tapKey(RfbClient.KEY_HOME, vm) }
                KeyButton("End") { tapKey(RfbClient.KEY_END, vm) }
                KeyButton("PgUp") { tapKey(RfbClient.KEY_PAGE_UP, vm) }
                KeyButton("PgDn") { tapKey(RfbClient.KEY_PAGE_DOWN, vm) }
                RfbClient.KEY_F1.forEachIndexed { i, keysym ->
                    KeyButton("F${i + 1}") { tapKey(keysym, vm) }
                }
            }

            // OS 特定修饰键行（组合快捷键移入菜单，这里只放单键）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (keyboardMode) {
                    "mac" -> {
                        // Mac: Command( Super ) / Option( Alt ) / Control / Shift
                        KeyButton("⌘ Command") { tapKey(RfbClient.KEY_SUPER, vm) }
                        KeyButton("⌥ Option") { tapKey(RfbClient.KEY_ALT, vm) }
                        KeyButton("Ctrl") { tapKey(RfbClient.KEY_CONTROL, vm) }
                        KeyButton("Shift") { tapKey(RfbClient.KEY_SHIFT, vm) }
                        KeyButton("⇧ Caps") { tapKey(0xff14, vm) } // CapsLock
                        KeyButton("Eject") { tapKey(0xffec, vm) }
                    }
                    "linux" -> {
                        KeyButton("Ctrl") { tapKey(RfbClient.KEY_CONTROL, vm) }
                        KeyButton("Alt") { tapKey(RfbClient.KEY_ALT, vm) }
                        KeyButton("Shift") { tapKey(RfbClient.KEY_SHIFT, vm) }
                        KeyButton("Super") { tapKey(RfbClient.KEY_SUPER, vm) }
                        KeyButton("Menu") { tapKey(0xff67, vm) } // 应用键
                        KeyButton("PrtSc") { tapKey(0xff61, vm) }
                    }
                    else -> { // win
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
        Text("组合快捷键", style = MaterialTheme.typography.labelMedium)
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
        Text("鼠标（点击画面定位后使用）", style = MaterialTheme.typography.labelMedium)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyButton("左键") { vm.mouseClick(1) }
            KeyButton("中键") { vm.mouseClick(2) }
            KeyButton("右键") { vm.mouseClick(4) }
            KeyButton("滚轮↑") { vm.mouseClick(8) }
            KeyButton("滚轮↓") { vm.mouseClick(16) }
            KeyButton("双击") { vm.mouseClick(1); vm.mouseClick(1) }
        }
    }
}
