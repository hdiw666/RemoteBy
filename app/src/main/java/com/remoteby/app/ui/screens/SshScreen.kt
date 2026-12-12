package com.remoteby.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.remoteby.app.ssh.SshTunnelManager
import com.remoteby.app.ssh.SshState
import com.remoteby.app.ssh.SshViewModel
import com.remoteby.app.ui.theme.TerminalFonts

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
    val profile = connections.find { it.id == profileId }

    // 与 VNC 同理：ViewModel 在稳定位置创建，避免异步加载导致组合树结构变化而闪退。
    val vm: SshViewModel = viewModel()
    val scope = rememberCoroutineScope()

    if (profile != null) {
        // 隧道配置变更时持久化回连接配置
        DisposableEffect(profile.id) {
            vm.onTunnelsChanged = { configs ->
                scope.launch { repository.save(profile.copy(tunnels = configs)) }
            }
            onDispose { vm.onTunnelsChanged = null }
        }
        LaunchedEffect(profile.id) {
            vm.connect(profile)
        }
        SshScreen(vm = vm, profile = profile, settings = settings, onBack = onBack, onSettings = onSettings)
    } else {
        Scaffold(topBar = { TopAppBar(title = { Text("SSH") }) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (connections.isEmpty()) {
                    CircularProgressIndicator()
                } else {
                    Text(stringResource(R.string.status_profile_missing))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SshScreen(vm: SshViewModel, profile: ConnectionProfile, settings: AppSettings, onBack: () -> Unit, onSettings: () -> Unit = {}) {
    var tab by remember { mutableIntStateOf(0) }
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(profile.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            message.ifBlank { state.name },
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

            when (tab) {
                0 -> TerminalTab(vm, settings.terminalFont)
                1 -> SftpTab(vm)
                2 -> TunnelTab(vm)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { vm.disconnect() }
    }
}

@Composable
private fun TerminalTab(vm: SshViewModel, fontId: String) {
    val lines by vm.lines.collectAsStateWithLifecycle()
    val ctrlActive by vm.ctrlActive.collectAsStateWithLifecycle()
    val altActive by vm.altActive.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val terminalFontFamily = TerminalFonts.familyOf(fontId)

    // 隐藏输入框：桥接系统软键盘到本地终端。SSH 在本地跑终端，点击终端区域即可弹出键盘。
    var inputValue by remember { mutableStateOf(TextFieldValue("")) }
    // 上一次已提交文本，用于计算增量；不清空，退格才能生效。
    var lastCommitted by remember { mutableStateOf("") }
    val textFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            try {
                listState.animateScrollToItem(lines.lastIndex)
            } catch (_: Exception) {
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF121212))
                .padding(horizontal = 8.dp, vertical = 6.dp)
                // 点击终端任意位置弹出系统键盘，无需可见输入框
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    textFocusRequester.requestFocus()
                    keyboardController?.show()
                }
        ) {
            items(lines) { line ->
                Text(
                    text = line,
                    color = Color(0xFFE6E6E6),
                    fontFamily = terminalFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 15.sp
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

        // 隐藏输入框：完全透明、无边框，接收系统软键盘事件并即时发往本地终端。
        BasicTextField(
            value = inputValue,
            onValueChange = { newValue ->
                val newText = newValue.text
                if (newValue.composition != null) {
                    // 组合中（如拼音未上屏）：只更新，不发往终端，避免拼音字母被误发。
                    inputValue = newValue
                } else {
                    // 组合结束：相对上次稳定文本计算增量。
                    when {
                        newText.length > lastCommitted.length -> {
                            val added = newText.substring(lastCommitted.length)
                            if (added.isNotEmpty()) {
                                if ((ctrlActive || altActive) && added.length == 1) {
                                    vm.sendKey(vm.inputWithModifiers(added))
                                } else {
                                    vm.sendText(added)
                                }
                            }
                        }
                        newText.length < lastCommitted.length -> {
                            // 退格：终端按删除字符数发送 DEL(0x7f)
                            repeat(lastCommitted.length - newText.length) { vm.sendKey("\u007f") }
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
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(
                onSend = { vm.sendKey("\r") },
                onDone = { vm.sendKey("\r") },
                onGo = { vm.sendKey("\r") }
            )
        )
    }
}

/** Termux 风格小按键，激活态高亮。 */
@Composable
private fun TermuxKey(label: String, active: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.AssistChip(
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
            containerColor = if (active)
                MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            labelColor = if (active)
                MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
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
                if (state == SshState.CONNECTED) "隧道随 SSH 连接运行" else "请先连接 SSH 再启用隧道",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = { showAdd = true }) { Text("新增") }
        }

        if (tunnels.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无隧道，点击「新增」添加端口转发", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(tunnels, key = { it.config.id }) { item ->
                    val typeLabel = when (item.config.type) {
                        TunnelType.LOCAL -> "本地转发"
                        TunnelType.REMOTE -> "远程转发"
                        TunnelType.DYNAMIC -> "动态 SOCKS"
                    }
                    val detail = when (item.config.type) {
                        TunnelType.DYNAMIC -> "127.0.0.1:${item.boundPort.ifZero(item.config.listenPort)} → SOCKS 代理"
                        TunnelType.LOCAL -> "127.0.0.1:${item.boundPort.ifZero(item.config.listenPort)} → ${item.config.targetHost}:${item.config.targetPort}"
                        TunnelType.REMOTE -> "远端 :${item.boundPort.ifZero(item.config.listenPort)} → ${item.config.targetHost}:${item.config.targetPort}"
                    }
                    ListItem(
                        headlineContent = { Text(item.config.name.ifBlank { typeLabel }) },
                        supportingContent = {
                            Column {
                                Text(detail, style = MaterialTheme.typography.bodySmall)
                                if (item.error != null) {
                                    Text("失败: ${item.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                } else if (item.active) {
                                    Text("运行中", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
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
                                    Icon(Icons.Default.Delete, contentDescription = "删除隧道")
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
        title = { Text("新增 SSH 隧道") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TunnelType.LOCAL, TunnelType.REMOTE, TunnelType.DYNAMIC).forEach { t ->
                        androidx.compose.material3.FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(when (t) {
                                TunnelType.LOCAL -> "本地"
                                TunnelType.REMOTE -> "远程"
                                TunnelType.DYNAMIC -> "SOCKS"
                            }) }
                        )
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称（可选）") }, singleLine = true)
                OutlinedTextField(
                    value = listenPort, onValueChange = { listenPort = it },
                    label = { Text(if (type == TunnelType.REMOTE) "远端监听端口" else "本地监听端口") }, singleLine = true
                )
                if (type != TunnelType.DYNAMIC) {
                    OutlinedTextField(value = targetHost, onValueChange = { targetHost = it }, label = { Text("目标主机") }, singleLine = true)
                    OutlinedTextField(value = targetPort, onValueChange = { targetPort = it }, label = { Text("目标端口") }, singleLine = true)
                }
                Text(
                    when (type) {
                        TunnelType.LOCAL -> "访问手机本地端口即经 SSH 服务器访问目标主机"
                        TunnelType.REMOTE -> "访问 SSH 服务器端口即反向访问手机侧目标"
                        TunnelType.DYNAMIC -> "手机本地端口作为 SOCKS5 代理，流量经 SSH 服务器转发"
                    },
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
            }) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun Int.ifZero(fallback: Int): Int = if (this == 0) fallback else this
