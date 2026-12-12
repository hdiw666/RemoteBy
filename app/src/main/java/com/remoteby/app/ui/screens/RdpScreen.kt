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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.rdp.RdpState
import com.remoteby.app.rdp.RdpSurfaceView
import com.remoteby.app.rdp.RdpViewModel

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
    val profile = connections.find { it.id == profileId }

    if (profile != null) {
        LaunchedEffect(profile.id) { vm.connect(profile) }
        RdpScreen(vm = vm, profile = profile, onBack = onBack, onSettings = onSettings)
    } else {
        Scaffold(topBar = { TopAppBar(title = { Text("RDP") }) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("连接配置不存在")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RdpScreen(
    vm: RdpViewModel,
    profile: ConnectionProfile,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val frameW by vm.frameW.collectAsStateWithLifecycle()
    val frameH by vm.frameH.collectAsStateWithLifecycle()
    val frameTick by vm.frameTick.collectAsStateWithLifecycle()

    val surfaceRef = remember { mutableStateOf<RdpSurfaceView?>(null) }
    var keyboardExpanded by remember { mutableStateOf(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(profile.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            message.ifBlank { "未连接" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                    IconButton(onClick = { vm.disconnect(); onBack() }) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = "断开")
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
                            setOnPointerListener { x, y, mask -> vm.sendPointer(x, y, mask) }
                            surfaceRef.value = this
                        }
                    },
                    update = { it.setFrameSource(vm.frameSource) },
                    modifier = Modifier.fillMaxSize()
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
                                message.ifBlank { "尚未连接" },
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp)
                            )
                        }
                    }
                }
            }

            if (keyboardExpanded) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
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
            }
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
    FilledTonalButton(
        onClick = { vm.sendKey(keycode, true); vm.sendKey(keycode, false) },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)
    ) { Text(label) }
}
