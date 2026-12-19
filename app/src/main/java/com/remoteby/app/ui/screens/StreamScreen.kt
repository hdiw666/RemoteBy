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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.draw.rotate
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
import com.remoteby.app.data.GameKeyConfig
import com.remoteby.app.data.GameKeyPresets
import com.remoteby.app.input.PhysicalInputManager
import com.remoteby.app.stream.SimpleVideoRenderer
import com.remoteby.app.stream.StreamManager
import com.remoteby.app.ui.components.GameKeyPad
import com.remoteby.app.ui.components.SessionLogOverlay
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
    val recentApps by repository.recentStreamApps.collectAsStateWithLifecycle(initialValue = emptyMap())
    val recentForThis = recentApps[profileId]
    val viewScaleMode = settings.viewScaleMode
    val gameKeyConfig = remember(settings.gameKeyConfigJson) { GameKeyPresets.parse(settings.gameKeyConfigJson) }
    var gameKeysVisible by remember(settings.gameKeysVisible) { mutableStateOf(settings.gameKeysVisible) }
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
    var quality by remember(settings.streamQuality) {
        mutableStateOf(StreamManager.Quality.entries.getOrNull(settings.streamQuality) ?: StreamManager.Quality.MEDIUM)
    }

    // 在 composable 上下文预取本地化文案，供非 composable lambda 使用
    val textNoHost = stringResource(R.string.stream_no_host)
    val textPairing = stringResource(R.string.stream_pairing)
    val textPairFailed = stringResource(R.string.stream_pair_failed)
    val textStage = stringResource(R.string.stream_stage)
    val textConnected = stringResource(R.string.stream_connected)
    val textFailed = stringResource(R.string.stream_failed)

    // 启动某个应用：记录为最近游戏，再进入串流
    fun launchApp(app: NvApp) {
        scope.launch { repository.setRecentStreamApp(profileId, app.appId, app.appName) }
        phase = Phase.STREAMING
        startStreamLoop(manager, scope, profile, app, quality, viewScaleMode,
            maxFps = settings.streamFps, maxBitrateKbps = settings.streamBitrateKbps,
            onStage = { statusText = textStage.format(it) },
            onConnected = { statusText = textConnected },
            onError = { msg ->
                error = msg
                AppLogger.e("STREAM", msg)
            },
            onTerminated = { code ->
                if (code != 0) error = textFailed.format(code.toString())
                phase = Phase.SELECT_APP
            }
        )
    }

    // 关闭页面时断开串流
    DisposableEffect(Unit) {
        onDispose { manager.stopStream() }
    }

    // 实体输入 sink：仅在串流阶段注册，配对/选应用阶段不吞按键
    val physicalSink = remember(manager) {
        object : PhysicalInputManager.Sink {
            override fun onKey(keyCode: Int, down: Boolean, evdev: Short?, modifier: Byte): Boolean =
                manager.sendPhysicalKey(down, evdev, modifier)
            override fun onPadButton(bit: Int, down: Boolean): Boolean = manager.setPadButton(bit, down)
            override fun onPadStick(stickIndex: Int, x: Float, y: Float): Boolean = manager.setPadStick(stickIndex, x, y)
            override fun onPadTrigger(left: Float, right: Float): Boolean = manager.setPadTrigger(left, right)
        }
    }
    DisposableEffect(phase) {
        if (phase == Phase.STREAMING) PhysicalInputManager.registerSink(physicalSink)
        onDispose { PhysicalInputManager.unregisterSink(physicalSink) }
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
                recent = recentForThis,
                onPick = { app -> launchApp(app) }
            )

            Phase.STREAMING -> StreamingView(
                manager = manager,
                status = statusText,
                gameKeyConfig = gameKeyConfig,
                keysVisible = gameKeysVisible,
                onSetKeysVisible = { visible ->
                    gameKeysVisible = visible
                    scope.launch { repository.setGameKeysVisible(visible) }
                },
                floatingBallEnabled = settings.streamFloatingBall,
                debugLog = settings.streamDebugLog,
                physicalDebug = settings.physicalDebugOverlay,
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
    recent: com.remoteby.app.data.RecentStreamApp?,
    onPick: (NvApp) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        // 最近游戏一键进入：优先用应用列表里 id 匹配的对象（含 HDR 能力），否则用缓存构造
        if (recent != null) {
            val matched = apps.firstOrNull { it.appId == recent.appId }
            androidx.compose.material3.ElevatedCard(
                onClick = { onPick(matched ?: NvApp(recent.appName, recent.appId, false)) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.stream_recent_label), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                        Text(recent.appName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null,
                        modifier = Modifier.size(18.dp).rotate(180f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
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
    gameKeyConfig: GameKeyConfig,
    keysVisible: Boolean,
    onSetKeysVisible: (Boolean) -> Unit,
    floatingBallEnabled: Boolean,
    debugLog: Boolean = false,
    physicalDebug: Boolean = false,
    onDisconnect: () -> Unit
) {
    var ballExpanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(physicalDebug) {
        if (physicalDebug) PhysicalInputManager.refreshDevices(context)
    }

    // Surface 写入全局持有者，供已启动的解码器读取
    DisposableEffect(Unit) {
        onDispose { StreamSurfaceHolder.current = null }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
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
                    // 触摸转鼠标：单指拖动=相对移动，点击=左键
                    setOnTouchListener { _, ev ->
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_MOVE -> {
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

        // 状态提示：半透明浮层，不占用底部键位空间
        if (status.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(status, color = Color(0xFFDDDDDD), style = MaterialTheme.typography.labelSmall)
            }
        }

        SessionLogOverlay(
            enabled = debugLog,
            tagPrefix = "STREAM",
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
        )

        if (physicalDebug) {
            PhysicalInputOverlay(modifier = Modifier.align(Alignment.TopCenter).padding(10.dp))
        }

        // 自定义游戏键位：显隐由悬浮球控制
        if (keysVisible) {
            GameKeyPad(
                bindings = gameKeyConfig.bindings,
                compact = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .size(width = 320.dp, height = 190.dp),
                onPress = { manager.sendGameKey(it) },
                onStick = { binding, x, y ->
                    if (binding.isWasdStick) manager.sendWasdStick(x, y)
                    else manager.sendStick(binding.stickIndex, x, y)
                }
            )
        }

        if (floatingBallEnabled) {
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                if (ballExpanded) {
                    Column(
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        TextButton(onClick = { onSetKeysVisible(!keysVisible) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (keysVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (keysVisible) stringResource(R.string.stream_hide_keys) else stringResource(R.string.stream_show_keys))
                            }
                        }
                        TextButton(onClick = onDisconnect) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.stream_disconnect), color = Color(0xFFFF8A80))
                            }
                        }
                        TextButton(onClick = { ballExpanded = false }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.stream_collapse))
                            }
                        }
                    }
                } else {
                    FloatingActionButton(
                        onClick = { ballExpanded = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = stringResource(R.string.stream_menu))
                    }
                }
            }
        } else {
            // 关闭悬浮球时仍保留断开入口，避免无法退出串流
            TextButton(
                onClick = onDisconnect,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            ) {
                Text(stringResource(R.string.stream_disconnect), color = Color(0xFFFF8A80))
            }
        }
    }
}

/**
 * 实体输入自检浮层：显示已识别设备与最近按键/轴事件。
 * 无设备用户可据此确认"系统是否识别到外设"；有设备后按键即在此回显，
 * 一眼判断是没识别到设备，还是映射没打通。
 */
@Composable
private fun PhysicalInputOverlay(modifier: Modifier = Modifier) {
    val devices by PhysicalInputManager.devices.collectAsStateWithLifecycle(initialValue = emptyList())
    val echoes by PhysicalInputManager.echoes.collectAsStateWithLifecycle(initialValue = emptyList())
    val recent = remember(echoes) { echoes.takeLast(6).asReversed() }
    Column(
        modifier = modifier
            .background(Color(0xCC000000), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .widthIn(max = 260.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            stringResource(R.string.physical_overlay_title, devices.size),
            color = Color(0xFF9E9E9E), style = MaterialTheme.typography.labelSmall
        )
        if (devices.isEmpty()) {
            Text(stringResource(R.string.physical_overlay_no_device), color = Color(0xFFFFCC80), style = MaterialTheme.typography.labelSmall)
        } else {
            devices.forEach { d ->
                val tags = buildList {
                    if (d.gamepad) add(stringResource(R.string.physical_tag_pad))
                    if (d.keyboard) add(stringResource(R.string.physical_tag_keyboard))
                }.joinToString("/")
                Text("• ${d.name} [$tags]", color = Color(0xFFDDDDDD), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            recent.forEach { e ->
                val color = when (e.source) {
                    "PAD" -> Color(0xFF80D8FF)
                    "KEY" -> Color(0xFFB9F6CA)
                    else -> Color(0xFFFFF59D)
                }
                Text(
                    "${e.source} ${e.name} ${e.detail}",
                    color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1
                )
            }
        }
    }
}

private var lastX = 0f
private var lastY = 0f

/** 在后台启动串流，回调切回主线程更新 UI。 */
private fun startStreamLoop(
    manager: StreamManager,
    scope: CoroutineScope,
    profile: ConnectionProfile,
    app: NvApp,
    quality: StreamManager.Quality,
    scaleMode: String,
    maxFps: Int = 0,
    maxBitrateKbps: Int = 0,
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
                maxFps = maxFps,
                maxBitrateKbps = maxBitrateKbps,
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
