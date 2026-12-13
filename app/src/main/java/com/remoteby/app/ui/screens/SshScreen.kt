package com.remoteby.app.ui.screens

import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.remoteby.app.R
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.data.TunnelConfig
import com.remoteby.app.data.TunnelType
import kotlinx.coroutines.launch
import com.remoteby.app.ssh.SftpEntry
import com.remoteby.app.ssh.SshSessionStore
import com.remoteby.app.ssh.SshTunnelManager
import com.remoteby.app.ssh.SshState
import com.remoteby.app.ssh.SshViewModel
import com.remoteby.app.ui.components.ImeBridge
import com.remoteby.app.ui.components.rememberImeBridgeController
import com.remoteby.app.ui.theme.TerminalFonts

/**
 * 按“终端实际渲染宽度”与用户可调字号比例（百分比）计算终端列数。
 * 基准列数：手机竖屏 40、大屏 56、平板 80；比例 100 为原样，200 字号更大(列更少)，50 字号更小(列更多)。
 * 列数最终 clamp 到 12..200，保证字号在合理区间。
 */
private fun terminalColumnsFor(widthDp: Int, scalePercent: Int): Int {
    val base = when {
        widthDp >= 600 -> 80
        widthDp >= 440 -> 56
        else -> 40
    }
    val scaled = (base * 100f / scalePercent.coerceIn(50, 200)).roundToInt()
    return scaled.coerceIn(12, 200)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SshRoute(
    repository: ConnectionRepository,
    profileId: String,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()

    // 多会话标签容器：在稳定位置创建，跨重组保留所有会话
    val store = remember { SshSessionStore() }
    var showSessionPicker by remember { mutableStateOf(false) }

    val sshProfiles = connections.filter { it.type == com.remoteby.app.data.ConnectionType.SSH }

    // 首次进入：打开导航带入的连接。
    // connections 由 DataStore 异步加载，初始为空；必须把“查找到的 profile”作为 key，
    // 否则 profileId 不变时 effect 不会重跑，会话永远打不开（表现为“连接配置不存在”）。
    val initialProfile = connections.find { it.id == profileId }

    // 分屏窗格分配：顶部可选择每个窗格显示哪个会话；点击窗格决定输入焦点。
    var paneAId by remember { mutableStateOf<String?>(null) }
    var paneBId by remember { mutableStateOf<String?>(null) }
    var focusedPane by remember { mutableIntStateOf(1) } // 1=左/上窗格，2=右/下窗格
    var panePickerFor by remember { mutableIntStateOf(0) } // 0=无，1=窗格A，2=窗格B
    var everOpened by remember { mutableStateOf(false) }

    LaunchedEffect(initialProfile) {
        if (initialProfile != null && store.sessions.isEmpty()) {
            store.open(initialProfile)
            everOpened = true
        }
    }

    // 已打开过会话后，若最后一个标签被用户关闭，直接退出 SSH 界面回到主页。
    LaunchedEffect(store.sessions.size, everOpened) {
        if (everOpened && store.sessions.isEmpty()) onBack()
    }

    // 窗格所指会话被关闭时，自动改指派到仍存在的会话，避免分屏空白。
    val sessionIdsKey = store.sessions.joinToString(",") { it.id }
    LaunchedEffect(sessionIdsKey) {
        val ids = store.sessions.map { it.id }
        if (paneAId !in ids) paneAId = store.activeId ?: ids.getOrNull(0)
        if (paneBId !in ids || paneBId == paneAId) paneBId = ids.firstOrNull { it != paneAId }
    }

    // 整个页面真正离开时才断开所有会话（切换标签不触发）
    DisposableEffect(Unit) {
        onDispose { store.closeAll() }
    }

    if (store.sessions.isEmpty()) {
        if (everOpened) {
            // 最后一个标签已关闭，正在退出，显示中性空白避免闪现"配置不存在"。
            Box(Modifier.fillMaxSize())
        } else {
            Scaffold(topBar = { TopAppBar(title = { Text("SSH") }) }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    if (connections.isEmpty() || initialProfile != null) CircularProgressIndicator()
                    else Text(stringResource(R.string.status_profile_missing))
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 会话标签栏：可切换、关闭，末尾 + 新建
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surface),
            verticalAlignment = Alignment.CenterVertically
        ) {
            store.sessions.forEach { session ->
                val active = session.id == store.activeId
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .padding(end = 6.dp)
                        .background(
                            color = if (active) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(50) // 胶囊形
                        )
                        .clickable { store.activeId = session.id }
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        session.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.size(2.dp))
                    IconButton(onClick = { store.close(session.id) }, modifier = Modifier.size(24.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.ssh_close_session),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
            IconButton(onClick = { showSessionPicker = true }) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.ssh_new_session_icon))
            }
        }

        val active = store.get(store.activeId)
        val splitMode = settings.sshSplitMode
        val canSplit = splitMode != "none" && store.sessions.size >= 2
        if (canSplit) {
            // 分屏只分终端（不再给每个窗格套完整操作页/TopBar/TabRow）。
            // 顶部选择器决定每个窗格显示哪个会话；点击窗格决定输入焦点。
            val paneA = store.get(paneAId) ?: store.sessions[0]
            val paneB = store.get(paneBId) ?: store.sessions.firstOrNull { it.id != paneA.id } ?: paneA

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                }
                PaneSessionSelector(stringResource(R.string.ssh_pane_a), store.sessions, paneA.id) { id ->
                    val oldA = paneA.id
                    paneAId = id
                    if (paneBId == id) paneBId = oldA // 选到另一窗格的会话则互换，避免两窗格共用同一会话
                }
                PaneSessionSelector(stringResource(R.string.ssh_pane_b), store.sessions, paneB.id) { id ->
                    val oldB = paneB.id
                    paneBId = id
                    if (paneAId == id) paneAId = oldB
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onSettings) {
                    Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings))
                }
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = stringResource(R.string.action_disconnect))
                }
            }

            var ratio by remember(settings.sshSplitRatio) { mutableFloatStateOf(settings.sshSplitRatio) }
            var mainAxisPx by remember { mutableFloatStateOf(0f) }
            val dragAdjust: (Float) -> Unit = { deltaPx ->
                if (mainAxisPx > 0f) ratio = (ratio + deltaPx / mainAxisPx).coerceIn(0.2f, 0.8f)
            }
            val persistRatio: () -> Unit = { scope.launch { repository.setSshSplitRatio(ratio) }; Unit }
            if (splitMode == "horizontal") {
                val aFrac = ratio
                val bFrac = 1f - ratio
                Row(modifier = Modifier.weight(1f).fillMaxWidth().onSizeChanged { mainAxisPx = it.width.toFloat() }) {
                    Box(modifier = Modifier.weight(aFrac)) {
                        key(paneA.id) {
                            SessionHost(paneA, repository, settings, onBack, onSettings,
                                widthFraction = aFrac, terminalOnly = true,
                                focused = focusedPane == 1, onFocus = { focusedPane = 1 })
                        }
                    }
                    SplitDivider(horizontal = true, onDrag = dragAdjust, onDragEnd = persistRatio)
                    Box(modifier = Modifier.weight(bFrac)) {
                        key(paneB.id) {
                            SessionHost(paneB, repository, settings, onBack, onSettings,
                                widthFraction = bFrac, terminalOnly = true,
                                focused = focusedPane == 2, onFocus = { focusedPane = 2 })
                        }
                    }
                }
            } else { // vertical
                Column(modifier = Modifier.weight(1f).fillMaxWidth().onSizeChanged { mainAxisPx = it.height.toFloat() }) {
                    Box(modifier = Modifier.weight(ratio).fillMaxWidth()) {
                        key(paneA.id) {
                            SessionHost(paneA, repository, settings, onBack, onSettings,
                                widthFraction = 1f, terminalOnly = true,
                                focused = focusedPane == 1, onFocus = { focusedPane = 1 })
                        }
                    }
                    SplitDivider(horizontal = false, onDrag = dragAdjust, onDragEnd = persistRatio)
                    Box(modifier = Modifier.weight(1f - ratio).fillMaxWidth()) {
                        key(paneB.id) {
                            SessionHost(paneB, repository, settings, onBack, onSettings,
                                widthFraction = 1f, terminalOnly = true,
                                focused = focusedPane == 2, onFocus = { focusedPane = 2 })
                        }
                    }
                }
            }
        } else if (active != null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                key(active.id) {
                    SessionHost(
                        session = active,
                        repository = repository,
                        settings = settings,
                        onBack = onBack,
                        onSettings = onSettings
                    )
                }
            }
        }
    }

    if (showSessionPicker) {
        AlertDialog(
            onDismissRequest = { showSessionPicker = false },
            title = { Text(stringResource(R.string.ssh_new_session)) },
            text = {
                Column {
                    if (sshProfiles.isEmpty()) {
                        Text(stringResource(R.string.ssh_no_profile), style = MaterialTheme.typography.bodySmall)
                    } else {
                        sshProfiles.forEach { p ->
                            ListItem(
                                headlineContent = { Text(p.name) },
                                supportingContent = { Text("${p.username}@${p.host}:${p.port}") },
                                modifier = Modifier.clickable {
                                    store.openNew(p)
                                    showSessionPicker = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSessionPicker = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}

/** 分屏顶部窗格会话选择器：点开下拉列表选择该窗格显示哪个会话。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaneSessionSelector(
    label: String,
    sessions: List<SshSessionStore.Session>,
    selectedId: String?,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = sessions.find { it.id == selectedId }
    Box {
        androidx.compose.material3.AssistChip(
            onClick = { expanded = true },
            label = { Text("$label: ${selected?.displayName ?: "—"}") }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            sessions.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.displayName) },
                    onClick = { onSelect(s.id); expanded = false }
                )
            }
        }
    }
}

/** 分屏中间分隔条：可沿主轴拖动，松手后由调用方持久化比例。 */
@Composable
private fun SplitDivider(
    horizontal: Boolean,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    Box(
        modifier = Modifier
            .then(if (horizontal) Modifier.fillMaxHeight().width(8.dp) else Modifier.fillMaxWidth().height(8.dp))
            .background(color)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { onDragEnd() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(if (horizontal) dragAmount.x else dragAmount.y)
                    }
                )
            }
    )
}

/** 单个会话宿主：绑定隧道持久化、连接，并渲染 SshScreen（无顶层返回/断开栏，改由标签栏统一承担）。 */
@Composable
private fun SessionHost(
    session: SshSessionStore.Session,
    repository: ConnectionRepository,
    settings: AppSettings,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    widthFraction: Float = 1f,  // 窗格宽度占整屏比例：普通模式 1f，分屏模式为对应分割比例
    terminalOnly: Boolean = false, // 分屏时为 true：只渲染终端，不套 TopAppBar/TabRow
    focused: Boolean = true,       // 分屏时输入焦点是否在本窗格
    onFocus: () -> Unit = {}       // 点击窗格时取得输入焦点
) {
    val vm = session.vm
    val scope = rememberCoroutineScope()
    DisposableEffect(session.profile.id) {
        vm.onTunnelsChanged = { configs ->
            scope.launch { repository.save(session.profile.copy(tunnels = configs)) }
        }
        onDispose { vm.onTunnelsChanged = null }
    }
    // 列数按“终端实际渲染宽度”(所在窗格宽度 × 宽度占比) + 用户可调字号比例确定，传给 PTY/网格；
    // 渲染字号由同一列数与同一宽度反推，三者一致才不会折行错位。
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val paneWidthDp = screenWidthDp * widthFraction
    val effectiveWidthDp = paneWidthDp * (settings.terminalWidth / 100f)
    val termCols = terminalColumnsFor(effectiveWidthDp.roundToInt(), settings.terminalScale)
    LaunchedEffect(session.id) {
        if (vm.state.value == SshState.IDLE) vm.connect(session.profile, termCols)
    }
    // 用户在设置里改字号比例 / 宽度占比后，实时同步 PTY 与网格（已连接时无需重连）。
    LaunchedEffect(termCols) {
        if (vm.state.value != SshState.IDLE) vm.resizeTerminal(termCols)
    }

    if (terminalOnly) {
        // 分屏窗格：只有终端本体，无独立 TopAppBar/TabRow；焦点窗格带高亮边框，
        // 点击任意窗格即把输入焦点（隐藏 EditText）交给它，键盘只发往该会话。
        Column(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onFocus() }
        ) {
            TerminalTab(
                vm = vm,
                fontId = settings.terminalFont,
                debugLog = false, // 分屏窗格不显示诊断日志面板，避免挤占终端空间
                widthPercent = settings.terminalWidth,
                paneWidthDp = paneWidthDp
            )
        }
    } else {
        SshScreen(
            vm = vm, profile = session.profile, settings = settings,
            onBack = onBack, onSettings = onSettings,
            paneWidthDp = paneWidthDp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SshScreen(vm: SshViewModel, profile: ConnectionProfile, settings: AppSettings, onBack: () -> Unit, onSettings: () -> Unit = {}, paneWidthDp: Float? = null) {
    var tab by remember { mutableIntStateOf(0) }
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(profile.name, style = MaterialTheme.typography.titleMedium)
                        // 状态文案走字符串资源本地化；message 仅作连接失败/诊断详情补充
                        val stateLabel = stringResource(when (state) {
                            SshState.IDLE -> R.string.ssh_state_idle
                            SshState.CONNECTING -> R.string.ssh_state_connecting
                            SshState.CONNECTED -> R.string.ssh_state_connected
                            SshState.DISCONNECTED -> R.string.ssh_state_disconnected
                            SshState.ERROR -> R.string.ssh_state_error
                        })
                        Text(
                            stateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state == SshState.ERROR) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant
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
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text(stringResource(R.string.ssh_tab_terminal)) },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = null) }
                )
                Tab(
                    selected = tab == 1,
                    onClick = {
                        tab = 1
                        vm.refreshSftp()
                    },
                    text = { Text(stringResource(R.string.nav_sftp)) },
                    icon = { Icon(Icons.Default.Folder, contentDescription = null) }
                )
                Tab(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    text = { Text(stringResource(R.string.ssh_tab_tunnel)) },
                    icon = { Icon(Icons.Default.PowerSettingsNew, contentDescription = null) }
                )
            }

            val error by vm.error.collectAsStateWithLifecycle()
            error?.let { msg ->
                Text(
                    msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            // 诊断日志开关：仅 SSH 终端页开启时记录全链路日志
            vm.debugLogEnabled = settings.sshDebugLog && tab == 0

            when (tab) {
                0 -> TerminalTab(vm, settings.terminalFont, settings.sshDebugLog, settings.terminalWidth, paneWidthDp)
                1 -> SftpTab(vm)
                2 -> TunnelTab(vm)
            }
        }
    }

    // 注意：不在 dispose 时 disconnect —— 多会话标签切换时本页会被移出组合，
    // 若在此断开会导致后台会话掉线。连接生命周期改由 SshRoute / SshSessionStore 管理。
}

@Composable
private fun TerminalTab(vm: SshViewModel, fontId: String, debugLog: Boolean, widthPercent: Int = 100, paneWidthDp: Float? = null) {
    val lines by vm.lines.collectAsStateWithLifecycle()
    val ctrlActive by vm.ctrlActive.collectAsStateWithLifecycle()
    val altActive by vm.altActive.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val debugLines by vm.debugLog.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val terminalFontFamily = TerminalFonts.familyOf(fontId)

    // 终端比例关键：字号必须按“实际 PTY 列数”反推，让一行 N 个字符恰好横向铺满终端内容区宽度。
    // 列数由 SessionHost 按“屏宽×宽度占比”确定并写入 VM（与终端网格、PTY 完全一致），这里读取同一值，
    // 避免因列数与字号用了不同的目标宽度导致长行超出屏宽自动折行、p10k 色块错位。
    // 等宽 mono 字宽约为字号的 0.6 倍；内容区左右各 8dp 内边距；行高约 1.2 倍兼顾紧凑与可读。
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val paneW = paneWidthDp ?: screenWidthDp.toFloat()
    val effectiveWidthDp = paneW * (widthPercent / 100f)
    val actualCols by vm.termCols.collectAsStateWithLifecycle()
    val fontSp = ((effectiveWidthDp - 16f) / actualCols / 0.6f).coerceIn(6f, 40f)
    val lineSp = fontSp * 1.2f

    // 原生输入法桥接：比 Compose BasicTextField 对国产输入法兼容性更好
    val ime = rememberImeBridgeController()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            try {
                listState.animateScrollToItem(lines.lastIndex)
            } catch (_: Exception) {
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ===== 诊断日志面板：仅当高级设置开启 SSH 日志时显示 =====
        if (debugLog) {
            var logOpen by remember { mutableStateOf(true) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1B3A2B))
                    .clickable { logOpen = !logOpen }
                    .padding(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(
                            R.string.ssh_log_toggle,
                            stringResource(R.string.ssh_debug_log_panel),
                            state.name,
                            stringResource(if (logOpen) R.string.ssh_log_collapse else R.string.ssh_log_expand)
                        ),
                        color = Color(0xFF7CFC9A), fontSize = 10.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.clearLog() }) {
                        Text(stringResource(R.string.ssh_log_clear), color = Color(0xFF7CFC9A), fontSize = 10.sp)
                    }
                }
                if (logOpen) {
                    debugLines.takeLast(12).forEach { Text("· $it", color = Color(0xFFB7FFD0), fontSize = 9.sp) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { vm.sendText("echo REMOTEBY_TEST\r") }) {
                            Text(stringResource(R.string.ssh_send_test), color = Color(0xFFFFD27C), fontSize = 10.sp)
                        }
                        TextButton(onClick = { vm.sendKey("\r") }) {
                            Text(stringResource(R.string.ssh_send_enter), color = Color(0xFFFFD27C), fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        // 左右留白 = (窗格宽 - 终端内容宽)/2 + 8dp 内边距；宽度占比 100 时退化为左右 8dp（与原行为一致）。
        val sideMarginDp = (paneW - effectiveWidthDp) / 2f + 8f
        LazyColumn(
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = sideMarginDp.dp, end = 8.dp, top = 6.dp, bottom = 6.dp
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF121212))
                // 点击终端任意位置弹出系统键盘，无需可见输入框
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    ime.requestFocusAndShowKeyboard()
                }
        ) {
            items(lines) { line ->
                // 终端是定宽字符网格：每行恰好铺满屏宽，禁止软换行，否则 p10k 色块/表格会错位。
                Text(
                    text = line,
                    color = Color(0xFFE6E6E6),
                    fontFamily = terminalFontFamily,
                    fontSize = fontSp.sp,
                    lineHeight = lineSp.sp,
                    softWrap = false,
                    maxLines = 1
                )
            }
        }

        // Termux 风格虚拟键：Ctrl/Alt 为粘滞修饰键，激活后用手机键盘输入即组合发送
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScrollPadding(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TermuxKey("Esc", active = false) { vm.sendKey("\u001b") }
            TermuxKey("Ctrl", active = ctrlActive) { vm.toggleCtrl() }
            TermuxKey("Alt", active = altActive) { vm.toggleAlt() }
            TermuxKey("Tab", active = false) { vm.sendKey("\t") }
            TermuxKey("Enter", active = false) { vm.sendKey("\r") }
            TermuxKey("−", active = false) { vm.sendKey("-") }
            TermuxKey("/", active = false) { vm.sendKey("/") }
            TermuxKey("|", active = false) { vm.sendKey("|") }
            TermuxKey("~", active = false) { vm.sendKey("~") }
            TermuxKey("↑", active = false) { vm.sendKey("\u001b[A") }
            TermuxKey("↓", active = false) { vm.sendKey("\u001b[B") }
            TermuxKey("←", active = false) { vm.sendKey("\u001b[D") }
            TermuxKey("→", active = false) { vm.sendKey("\u001b[C") }
        }

        // 原生输入法桥接：拼音组合中不发送，选字上屏后整段发往终端；退格/回车/方向键映射为终端序列
        ImeBridge(
            controller = ime,
            onText = { text ->
                if ((ctrlActive || altActive) && text.length == 1) {
                    vm.sendKey(vm.inputWithModifiers(text))
                } else {
                    vm.sendText(text)
                }
            },
            onBackspace = { vm.sendKey("\u007f") },
            onEnter = { vm.sendKey("\r") },
            onSpecialKey = { keyCode ->
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { vm.sendKey("\u001b[A"); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { vm.sendKey("\u001b[B"); true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { vm.sendKey("\u001b[D"); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { vm.sendKey("\u001b[C"); true }
                    KeyEvent.KEYCODE_TAB -> { vm.sendKey("\t"); true }
                    else -> false
                }
            }
        )
    }
}

/** Termux 风格小按键，激活态高亮。 */
@Composable
private fun TermuxKey(label: String, active: Boolean, onClick: () -> Unit) {
    // 三端统一的虚拟按键组件
    com.remoteby.app.ui.components.VirtualKey(label = label, active = active, onClick = onClick)
}

@Composable
private fun Modifier.horizontalScrollPadding(): Modifier =
    this.padding(horizontal = 8.dp, vertical = 4.dp)
        .then(horizontalScroll(rememberScrollState()))

@Composable
private fun SftpTab(vm: SshViewModel) {
    val entries by vm.sftpEntries.collectAsStateWithLifecycle()
    val path by vm.currentPath.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingDownload by remember { mutableStateOf<SftpEntry?>(null) }
    var showMkdir by remember { mutableStateOf(false) }
    var newDir by remember { mutableStateOf("") }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val entry = pendingDownload
        if (uri != null && entry != null) {
            context.contentResolver.openOutputStream(uri)?.let { os -> vm.download(entry, os) }
        }
        pendingDownload = null
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin"
            context.contentResolver.openInputStream(uri)?.let { ins -> vm.upload(ins, name) }
        }
    }

    if (showMkdir) {
        AlertDialog(
            onDismissRequest = { showMkdir = false },
            title = { Text(stringResource(R.string.sftp_new_folder)) },
            text = {
                OutlinedTextField(
                    value = newDir,
                    onValueChange = { newDir = it },
                    label = { Text(stringResource(R.string.sftp_folder_name)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newDir.isNotBlank()) vm.mkdir(newDir.trim())
                    newDir = ""
                    showMkdir = false
                }) { Text(stringResource(R.string.action_create)) }
            },
            dismissButton = { TextButton(onClick = { showMkdir = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { vm.navigateUp() }) {
                Icon(Icons.Default.ArrowUpward, contentDescription = stringResource(R.string.sftp_parent))
            }
            Text(
                path,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1
            )
            IconButton(onClick = { vm.refreshSftp() }) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.sftp_refresh))
            }
            IconButton(onClick = { showMkdir = true }) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = stringResource(R.string.sftp_new_folder))
            }
            IconButton(onClick = { pickLauncher.launch("*/*") }) {
                Icon(Icons.Default.Upload, contentDescription = stringResource(R.string.sftp_upload))
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(entries, key = { it.path }) { entry ->
                ListItem(
                    headlineContent = { Text(entry.name) },
                    supportingContent = {
                        Text(
                            if (entry.isDirectory) stringResource(R.string.sftp_folder)
                            else "${formatSize(entry.size)} · ${entry.modified}"
                        )
                    },
                    leadingContent = {
                        Icon(
                            if (entry.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                            contentDescription = null
                        )
                    },
                    trailingContent = {
                        Row {
                            if (!entry.isDirectory) {
                                IconButton(onClick = {
                                    pendingDownload = entry
                                    saveLauncher.launch(entry.name)
                                }) {
                                    Icon(Icons.Default.Download, contentDescription = stringResource(R.string.sftp_download))
                                }
                            }
                            IconButton(onClick = { vm.delete(entry) }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete))
                            }
                        }
                    },
                    modifier = Modifier.clickable {
                        if (entry.isDirectory) vm.refreshSftp(entry.path)
                    }
                )
            }
        }
    }
}

private fun formatSize(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "${size / 1024} KB"
    else -> "${size / 1024 / 1024} MB"
}

/** SSH 隧道管理：列出/新增/启停/删除本地、远程、动态 SOCKS 转发。 */
@Composable
private fun TunnelTab(vm: SshViewModel) {
    val tunnels by vm.tunnels.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var showAdd by remember { mutableStateOf(false) }

    if (showAdd) {
        AddTunnelDialog(
            onDismiss = { showAdd = false },
            onAdd = { cfg -> vm.addTunnel(cfg); showAdd = false }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(if (state == SshState.CONNECTED) R.string.tunnel_running else R.string.tunnel_need_connect),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = { showAdd = true }) { Text(stringResource(R.string.tunnel_add)) }
        }

        if (tunnels.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.tunnel_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(tunnels, key = { it.config.id }) { item ->
                    val typeLabel = stringResource(when (item.config.type) {
                        TunnelType.LOCAL -> R.string.tunnel_type_local
                        TunnelType.REMOTE -> R.string.tunnel_type_remote
                        TunnelType.DYNAMIC -> R.string.tunnel_type_dynamic
                    })
                    val boundPort = item.boundPort.ifZero(item.config.listenPort)
                    val detail = when (item.config.type) {
                        TunnelType.DYNAMIC -> "127.0.0.1:$boundPort → SOCKS"
                        TunnelType.LOCAL -> "127.0.0.1:$boundPort → ${item.config.targetHost}:${item.config.targetPort}"
                        TunnelType.REMOTE -> ":$boundPort → ${item.config.targetHost}:${item.config.targetPort}"
                    }
                    ListItem(
                        headlineContent = { Text(item.config.name.ifBlank { typeLabel }) },
                        supportingContent = {
                            Column {
                                Text(detail, style = MaterialTheme.typography.bodySmall)
                                if (item.error != null) {
                                    Text("${stringResource(R.string.tunnel_state_failed)}: ${item.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                } else if (item.active) {
                                    Text(stringResource(R.string.tunnel_state_running), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        leadingContent = {
                            Icon(
                                Icons.Default.PowerSettingsNew,
                                contentDescription = null,
                                tint = if (item.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(
                                    checked = item.config.enabled,
                                    onCheckedChange = { vm.setTunnelEnabled(item.config.id, it) }
                                )
                                IconButton(onClick = { vm.removeTunnel(item.config.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.tunnel_delete))
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AddTunnelDialog(onDismiss: () -> Unit, onAdd: (TunnelConfig) -> Unit) {
    var type by remember { mutableStateOf(TunnelType.LOCAL) }
    var listenPort by remember { mutableStateOf("1080") }
    var targetHost by remember { mutableStateOf("127.0.0.1") }
    var targetPort by remember { mutableStateOf("80") }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tunnel_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TunnelType.LOCAL, TunnelType.REMOTE, TunnelType.DYNAMIC).forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(stringResource(when (t) {
                                TunnelType.LOCAL -> R.string.tunnel_local
                                TunnelType.REMOTE -> R.string.tunnel_full
                                TunnelType.DYNAMIC -> R.string.tunnel_type_dynamic
                            })) }
                        )
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.tunnel_name)) }, singleLine = true)
                OutlinedTextField(
                    value = listenPort, onValueChange = { listenPort = it },
                    label = { Text(stringResource(if (type == TunnelType.REMOTE) R.string.tunnel_listen_port_remote else R.string.tunnel_listen_port_local)) }, singleLine = true
                )
                if (type != TunnelType.DYNAMIC) {
                    OutlinedTextField(value = targetHost, onValueChange = { targetHost = it }, label = { Text(stringResource(R.string.tunnel_target_host)) }, singleLine = true)
                    OutlinedTextField(value = targetPort, onValueChange = { targetPort = it }, label = { Text(stringResource(R.string.tunnel_target_port)) }, singleLine = true)
                }
                Text(
                    stringResource(when (type) {
                        TunnelType.LOCAL -> R.string.tunnel_desc_local
                        TunnelType.REMOTE -> R.string.tunnel_desc_remote
                        TunnelType.DYNAMIC -> R.string.tunnel_desc_dynamic
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val lp = listenPort.toIntOrNull() ?: 0
                val tp = targetPort.toIntOrNull() ?: 0
                if (lp in 1..65535 && (type == TunnelType.DYNAMIC || tp in 1..65535)) {
                    onAdd(TunnelConfig(
                        type = type,
                        listenPort = lp,
                        targetHost = targetHost.ifBlank { "127.0.0.1" },
                        targetPort = tp,
                        name = name.trim()
                    ))
                }
            }) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

private fun Int.ifZero(fallback: Int): Int = if (this == 0) fallback else this
