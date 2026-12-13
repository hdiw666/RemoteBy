package com.remoteby.app.ui.screens

import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.input.MouseButtonPacket
import com.limelight.nvstream.jni.MoonBridge
import com.remoteby.app.R
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.stream.SimpleVideoRenderer
import com.remoteby.app.stream.StreamManager
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.L10n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Moonlight/Sunshine 串流页面。
 * 阶段：加载主机信息 → 未配对则 PIN 配对 → 已配对选应用/画质 → 串流画面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StreamRoute(
    profileId: String,
    repository: com.remoteby.app.data.ConnectionRepository,
    onBack: () -> Unit,
    onSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { StreamManager(context) }

    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = com.remoteby.app.data.AppSettings())
    val viewScaleMode = settings.viewScaleMode
    val profile = remember(profileId, connections) { connections.find { it.id == profileId } }
    if (profile == null) {
        Centered {
            Text(stringResource(R.string.status_profile_missing))
        }
        return
    }

    var phase by remember { mutableStateOf(Phase.LOADING) }
    var hostInfo by remember { mutableStateOf<StreamManager.HostInfo?>(null) }
    var apps by remember { mutableStateOf<List<NvApp>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var statusText by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var quality by remember { mutableStateOf(StreamManager.Quality.MEDIUM) }

    // 在 composable 上下文预取本地化文案，供非 composable lambda 使用
    val textNoHost = stringResource(R.string.stream_no_host)
    val textPairing = stringResource(R.string.stream_pairing)
    val textPairFailed = stringResource(R.string.stream_pair_failed)
    val textStage = stringResource(R.string.stream_stage)
    val textConnected = stringResource(R.string.stream_connected)
    val textFailed = stringResource(R.string.stream_failed)

    // 关闭页面时断开串流
    DisposableEffect(Unit) {
        onDispose { manager.stopStream() }
    }

    // 加载主机信息
    LaunchedEffect(Unit) {
        try {
            val info = manager.fetchHostInfo(profile.host, profile.port)
            hostInfo = info
            if (info.paired) {
                apps = manager.getApps(profile.host, profile.port)
                phase = Phase.SELECT_APP
            } else {
                phase = Phase.PAIRING
            }
        } catch (t: Throwable) {
            AppLogger.e("STREAM", "加载主机信息失败", t)
            error = t.message ?: textNoHost
            phase = Phase.ERROR
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings))
                    }
                }
            )
        }
    ) { padding ->
        when (phase) {
            Phase.LOADING -> Centered {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.stream_connecting))
            }

            Phase.ERROR -> Centered {
                Text(stringResource(R.string.stream_failed, error ?: ""), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onBack) { Text(stringResource(R.string.action_cancel)) }
            }

            Phase.PAIRING -> PairingView(
                hostName = hostInfo?.name ?: profile.host,
                pin = pin,
                onPinChange = { pin = it },
                busy = { statusText },
                onPair = {
                    scope.launch {
                        statusText = textPairing
                        val ok = manager.pair(profile.host, profile.port, pin.trim())
                        if (ok) {
                            apps = manager.getApps(profile.host, profile.port)
                            phase = Phase.SELECT_APP
                        } else {
                            error = textPairFailed.format(pin)
                            statusText = ""
                        }
                    }
                }
            )

            Phase.SELECT_APP -> AppSelector(
                apps = apps,
                quality = quality,
                onQualityChange = { quality = it },
                onPick = { app ->
                    phase = Phase.STREAMING
                    startStreamLoop(manager, scope, profile, app, quality, viewScaleMode,
                        onStage = { statusText = textStage.format(it) },
                        onConnected = { statusText = textConnected },
                        onError = { msg ->
                            error = msg
                            AppLogger.e("STREAM", msg)
                        },
                        onTerminated = { code ->
                            if (code != 0) {
                                error = textFailed.format(code.toString())
                            }
                            phase = Phase.SELECT_APP
                        }
                    )
                }
            )

            Phase.STREAMING -> StreamingView(
                manager = manager,
                status = statusText,
                onDisconnect = {
                    manager.stopStream()
                    phase = Phase.SELECT_APP
                }
            )
        }
    }
}

private enum class Phase { LOADING, PAIRING, SELECT_APP, STREAMING, ERROR }

@Composable
private fun Centered(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content
    )
}

@Composable
private fun PairingView(
    hostName: String,
    pin: String,
    onPinChange: (String) -> Unit,
    busy: () -> String,
    onPair: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(R.string.stream_pairing_title, hostName), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.stream_pairing_hint), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = pin,
            onValueChange = { if (it.length <= 8) onPinChange(it) },
            label = { Text(stringResource(R.string.stream_pin_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        Button(onClick = onPair, enabled = pin.length >= 4, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.stream_pair))
        }
        if (busy().isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(busy())
            }
        }
    }
}

@Composable
private fun AppSelector(
    apps: List<NvApp>,
    quality: StreamManager.Quality,
    onQualityChange: (StreamManager.Quality) -> Unit,
    onPick: (NvApp) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.stream_quality), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = quality == StreamManager.Quality.LOW,
                onClick = { onQualityChange(StreamManager.Quality.LOW) },
                label = { Text(stringResource(R.string.stream_quality_low)) })
            FilterChip(selected = quality == StreamManager.Quality.MEDIUM,
                onClick = { onQualityChange(StreamManager.Quality.MEDIUM) },
                label = { Text(stringResource(R.string.stream_quality_medium)) })
            FilterChip(selected = quality == StreamManager.Quality.HIGH,
                onClick = { onQualityChange(StreamManager.Quality.HIGH) },
                label = { Text(stringResource(R.string.stream_quality_high)) })
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.stream_apps_title), style = MaterialTheme.typography.labelLarge)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 桌面入口（appId = -1? Sunshine 桌面为 appId 特殊值，这里用列表里名为 Desktop 的项，或提供第一个）
            item {
                androidx.compose.material3.OutlinedButton(
                    onClick = { onPick(NvApp("Desktop", 0, false)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.stream_desktop), modifier = Modifier.padding(8.dp))
                }
            }
            items(apps) { app ->
                androidx.compose.material3.OutlinedButton(
                    onClick = { onPick(app) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(app.appName, modifier = Modifier.padding(8.dp))
                }
            }
        }
    }
}

@Composable
private fun StreamingView(
    manager: StreamManager,
    status: String,
    onDisconnect: () -> Unit
) {
    // Surface 写入全局持有者，供已启动的解码器读取
    DisposableEffect(Unit) {
        onDispose { StreamSurfaceHolder.current = null }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : android.view.SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                                StreamSurfaceHolder.current = holder.surface
                            }
                            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {
                                StreamSurfaceHolder.current = holder.surface
                            }
                            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                                StreamSurfaceHolder.current = null
                            }
                        })
                        // 触摸转鼠标：单指拖动=相对移动，点击=左键，长按=右键
                        setOnTouchListener { _, ev ->
                            when (ev.actionMasked) {
                                MotionEvent.ACTION_MOVE -> {
                                    // 用相对位移（以画面中心为基准的增量）
                                    val dx = ev.getX(0) - lastX
                                    val dy = ev.getY(0) - lastY
                                    lastX = ev.getX(0); lastY = ev.getY(0)
                                    manager.sendMouseMove(dx.toInt().toShort(), dy.toInt().toShort())
                                }
                                MotionEvent.ACTION_DOWN -> {
                                    lastX = ev.x; lastY = ev.y
                                }
                                MotionEvent.ACTION_UP -> {
                                    manager.sendMouseButton(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT)
                                    manager.sendMouseButton(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_LEFT)
                                }
                            }
                            true
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        // 底部虚拟键 + 状态
        VirtualKeys(manager = manager, status = status, onDisconnect = onDisconnect)
    }
}

private var lastX = 0f
private var lastY = 0f

@Composable
private fun VirtualKeys(manager: StreamManager, status: String, onDisconnect: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF1E1E1E)).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (status.isNotBlank()) {
            Text(status, color = Color(0xFFAAAAAA), style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterHorizontally))
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VirtualKey("Esc") { manager.sendKey(1, 3, 0) }          // VK_ESCAPE=1, DOWN=3
            VirtualKey("Tab") { manager.sendKey(15, 3, 0) }          // VK_TAB=15
            VirtualKey("Enter") { manager.sendKey(28, 3, 0) }        // VK_RETURN=28
            VirtualKey("←") { manager.sendKey(203, 3, 16) }          // left, extended
            VirtualKey("↑") { manager.sendKey(200, 3, 16) }
            VirtualKey("↓") { manager.sendKey(208, 3, 16) }
            VirtualKey("→") { manager.sendKey(205, 3, 16) }
            VirtualKey("L") { manager.sendMouseButton(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_LEFT); manager.sendMouseButton(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_LEFT) }
            VirtualKey("R") { manager.sendMouseButton(MouseButtonPacket.PRESS_EVENT, MouseButtonPacket.BUTTON_RIGHT); manager.sendMouseButton(MouseButtonPacket.RELEASE_EVENT, MouseButtonPacket.BUTTON_RIGHT) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDisconnect) { Text(stringResource(R.string.stream_disconnect), color = Color(0xFFFF8A80)) }
        }
    }
}

@Composable
private fun VirtualKey(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .border(1.dp, Color(0xFF555555), RoundedCornerShape(6.dp))
            .height(36.dp)
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

/** 在后台启动串流，回调切回主线程更新 UI。 */
private fun startStreamLoop(
    manager: StreamManager,
    scope: CoroutineScope,
    profile: ConnectionProfile,
    app: NvApp,
    quality: StreamManager.Quality,
    scaleMode: String,
    onStage: (String) -> Unit,
    onConnected: () -> Unit,
    onError: (String) -> Unit,
    onTerminated: (Int) -> Unit
) {
    scope.launch {
        try {
            manager.startStream(
                host = profile.host,
                port = profile.port,
                app = app,
                quality = quality,
                scaleMode = scaleMode,
                surfaceProvider = object : SimpleVideoRenderer.SurfaceProvider {
                    // 注意：真正的 surface provider 在 StreamingView 里；这里用一个可更新的持有者
                    override fun getSurface(): Surface? = StreamSurfaceHolder.current
                },
                listener = object : StreamManager.StreamListener {
                    override fun onStage(stage: String) { scope.launch(Dispatchers.Main) { onStage(stage) } }
                    override fun onConnected() { scope.launch(Dispatchers.Main) { onConnected() } }
                    override fun onError(message: String) { scope.launch(Dispatchers.Main) { onError(message) } }
                    override fun onTerminated(errorCode: Int) { scope.launch(Dispatchers.Main) { onTerminated(errorCode) } }
                    override fun onMessage(message: String) { AppLogger.i("STREAM", message) }
                }
            )
        } catch (t: Throwable) {
            withContext(Dispatchers.Main) { onError(t.message ?: L10n.pick("串流失败", "Streaming failed")) }
        }
    }
}

/** Surface 全局持有者，连接串流画面与解码器。 */
object StreamSurfaceHolder {
    @Volatile
    var current: Surface? = null
}
