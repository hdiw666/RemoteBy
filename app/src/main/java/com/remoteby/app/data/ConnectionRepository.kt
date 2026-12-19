package com.remoteby.app.data

import android.content.Context
import com.remoteby.app.util.AppLogger
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "remoteby")

/** 某台串流主机最近一次启动的游戏/应用，用于"快速打开"。 */
@kotlinx.serialization.Serializable
data class RecentStreamApp(
    val appId: Int,
    val appName: String,
    val usedAt: Long = System.currentTimeMillis()
)

data class AppSettings(
    val darkMode: Boolean? = null,   // null = 跟随系统
    val themeStyle: String = "md3",  // 界面风格：md3=默认 / fluid=流畅(小圆角高对比) / classic=经典安卓(低版本风格)
    val uiMode: String = "auto",      // 布局模式：auto=按屏宽自动 / phone=强制手机单栏 / tablet=强制平板侧栏多列
    val dynamicColor: Boolean = true,
    val manualTheme: String = "purple",    // 手动取色：purple/blue/teal/green/orange/pink/red/indigo
    val terminalFont: String = "meslo_nf", // 默认用内置 Meslo Nerd Font：p10k 的 powerline/图标可正常显示，不再是方框
                                           // 可选：system / jetbrains_nf / meslo_nf / noto_sans / ubuntu_mono
    val terminalScale: Int = 100,          // 终端字号比例（百分比）：50~200，无级滑块，实时生效
    val terminalWidth: Int = 100,          // 终端画面宽度占比（百分比）：60~100，100=铺满无留白
    val terminalRows: Int = 40,            // 终端显示行数：一次在屏上保留多少行，调大可完整显示 fastfetch 等多行输出（20~200）
    val sshSplitMode: String = "none",     // 多终端分屏：none / vertical(上下) / horizontal(左右)
    val sshSplitRatio: Float = 0.5f,       // 分屏分割比例 0.2~0.8，可拖动
    val sshTimeoutSec: Int = 15,           // SSH 连接超时（秒）：10/15/30/60
    val sshKeepAliveSec: Int = 30,         // SSH KeepAlive 心跳间隔（秒）：0=关闭 / 15/30/60/120
    val viewScaleMode: String = "fit",     // 远程画面缩放：fit(适应) / fill(填充裁切) / stretch(拉伸) / original(1:1原始)
    val vncKeyboardMode: String = "win",   // simple / win / linux / mac
    val vncQuality: Int = 1,               // 0=高清 1=均衡 2=流畅 3=省电
    val vncInputMode: String = "mouse",    // mouse / touchpad / click
    val vncPointerSpeed: Int = 100,        // VNC 相对指针速度（百分比）
    val vncLocalCursor: Boolean = false,   // VNC 始终显示本地光标（默认关：仅触摸板弹出时显示）
    val rdpInputMode: String = "absolute", // absolute / relative
    val rdpPointerSpeed: Int = 100,        // RDP 相对指针速度（百分比）
    val streamQuality: Int = 1,            // 串流默认画质：0=低 1=中 2=高
    val streamFps: Int = 0,                // 串流帧率上限：0=跟随画质 / 30/60/90/120
    val streamBitrateKbps: Int = 0,        // 串流码率上限(Kbps)：0=跟随画质 / 自定义
    val updateSource: String = "github",   // github / gitee
    val sshDebugLog: Boolean = false,      // SSH 诊断日志（疑难排查用）
    val developerMode: Boolean = false,    // 开发者模式：控制高级日志入口可见性
    val vncDebugLog: Boolean = false,      // VNC 会话日志浮层
    val rdpDebugLog: Boolean = false,      // RDP 会话日志浮层
    val streamDebugLog: Boolean = false,   // 串流会话日志浮层
    val gameKeyConfigJson: String = "",    // 串流游戏键位配置（JSON，空=默认 Xbox 预设）
    val gameKeysVisible: Boolean = true,   // 串流界面是否显示自定义游戏键位
    val streamFloatingBall: Boolean = true, // 串流悬浮球（键位显隐/断开）
    val physicalKeyboard: Boolean = false, // 实体键盘：串流时把物理按键映射为远端按键
    val physicalGamepad: Boolean = false,  // 实体手柄：串流时把 OTG/蓝牙手柄映射为虚拟手柄
    val physicalDebugOverlay: Boolean = false, // 实体输入自检浮层（串流画面显示实时事件）
    val mcpEnabled: Boolean = false,       // SSH MCP 服务开关
    val mcpPort: Int = 8080,               // SSH MCP 服务监听端口
    val mcpToken: String = ""              // SSH MCP 服务 Bearer Token（空则首次自动生成）
)

class ConnectionRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val profilesKey = stringPreferencesKey("profiles_json")
    private val recentStreamAppsKey = stringPreferencesKey("recent_stream_apps_json")
    private val lastVncKey = stringPreferencesKey("last_vnc_id")
    private val lastSshKey = stringPreferencesKey("last_ssh_id")
    private val darkModeKey = booleanPreferencesKey("dark_mode")
    private val themeStyleKey = stringPreferencesKey("theme_style")
    private val uiModeKey = stringPreferencesKey("ui_mode")
    private val dynamicColorKey = booleanPreferencesKey("dynamic_color")
    private val manualThemeKey = stringPreferencesKey("manual_theme")
    private val terminalFontKey = stringPreferencesKey("terminal_font")
    private val terminalScaleKey = intPreferencesKey("terminal_scale")
    private val terminalWidthKey = intPreferencesKey("terminal_width")
    private val terminalRowsKey = intPreferencesKey("terminal_rows")
    private val sshSplitModeKey = stringPreferencesKey("ssh_split_mode")
    private val sshSplitRatioKey = floatPreferencesKey("ssh_split_ratio")
    private val sshTimeoutKey = intPreferencesKey("ssh_timeout_sec")
    private val sshKeepAliveKey = intPreferencesKey("ssh_keepalive_sec")
    private val viewScaleModeKey = stringPreferencesKey("view_scale_mode")
    private val vncKeyboardModeKey = stringPreferencesKey("vnc_keyboard_mode")
    private val vncQualityKey = intPreferencesKey("vnc_quality")
    private val vncInputModeKey = stringPreferencesKey("vnc_input_mode")
    private val vncPointerSpeedKey = intPreferencesKey("vnc_pointer_speed")
    private val vncLocalCursorKey = booleanPreferencesKey("vnc_local_cursor")
    private val rdpInputModeKey = stringPreferencesKey("rdp_input_mode")
    private val rdpPointerSpeedKey = intPreferencesKey("rdp_pointer_speed")
    private val streamQualityKey = intPreferencesKey("stream_quality")
    private val streamFpsKey = intPreferencesKey("stream_fps")
    private val streamBitrateKey = intPreferencesKey("stream_bitrate_kbps")
    private val updateSourceKey = stringPreferencesKey("update_source")
    private val sshDebugLogKey = booleanPreferencesKey("ssh_debug_log")
    private val developerModeKey = booleanPreferencesKey("developer_mode")
    private val vncDebugLogKey = booleanPreferencesKey("vnc_debug_log")
    private val rdpDebugLogKey = booleanPreferencesKey("rdp_debug_log")
    private val streamDebugLogKey = booleanPreferencesKey("stream_debug_log")
    private val gameKeyConfigKey = stringPreferencesKey("game_key_config_json")
    private val gameKeysVisibleKey = booleanPreferencesKey("game_keys_visible")
    private val streamFloatingBallKey = booleanPreferencesKey("stream_floating_ball")
    private val physicalKeyboardKey = booleanPreferencesKey("physical_keyboard")
    private val physicalGamepadKey = booleanPreferencesKey("physical_gamepad")
    private val physicalDebugOverlayKey = booleanPreferencesKey("physical_debug_overlay")
    private val mcpEnabledKey = booleanPreferencesKey("mcp_enabled")
    private val mcpPortKey = intPreferencesKey("mcp_port")
    private val mcpTokenKey = stringPreferencesKey("mcp_token")
    // 字体默认值迁移标记：老版本用户默认值为 system（无 Nerd 字形，p10k 显示方框），升级后一次性迁到 meslo_nf。
    private val terminalFontMigratedKey = booleanPreferencesKey("terminal_font_migrated_v2")
    private val migrateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // 仅迁移一次：未迁移且当前仍是默认值 system（即用户从未主动选择）时切到 Meslo Nerd Font；
        // 已主动选过其它字体的用户不受影响。
        migrateScope.launch {
            runCatching {
                context.appDataStore.edit { prefs ->
                    if (prefs[terminalFontMigratedKey] != true) {
                        if (prefs[terminalFontKey] == null || prefs[terminalFontKey] == "system") {
                            prefs[terminalFontKey] = "meslo_nf"
                        }
                        prefs[terminalFontMigratedKey] = true
                    }
                }
            }.onFailure { t -> AppLogger.w("设置", "字体迁移失败: ${t.message}") }
        }
    }

    val connections: Flow<List<ConnectionProfile>> = context.appDataStore.data.map { prefs ->
        runCatching { json.decodeFromString<List<ConnectionProfile>>(prefs[profilesKey] ?: "[]") }
            .getOrDefault(emptyList())
            .sortedByDescending { it.createdAt }
    }

    val settings: Flow<AppSettings> = context.appDataStore.data.map { prefs ->
        AppSettings(
            darkMode = prefs[darkModeKey],
            themeStyle = prefs[themeStyleKey] ?: "md3",
            uiMode = prefs[uiModeKey] ?: "auto",
            dynamicColor = prefs[dynamicColorKey] ?: true,
            manualTheme = prefs[manualThemeKey] ?: "purple",
            terminalFont = prefs[terminalFontKey] ?: "meslo_nf",
            terminalScale = (prefs[terminalScaleKey] ?: 100).coerceIn(50, 200),
            terminalWidth = (prefs[terminalWidthKey] ?: 100).coerceIn(60, 100),
            terminalRows = (prefs[terminalRowsKey] ?: 40).coerceIn(20, 200),
            sshSplitMode = prefs[sshSplitModeKey] ?: "none",
            sshSplitRatio = (prefs[sshSplitRatioKey] ?: 0.5f).coerceIn(0.2f, 0.8f),
            sshTimeoutSec = (prefs[sshTimeoutKey] ?: 15).coerceIn(5, 120),
            sshKeepAliveSec = (prefs[sshKeepAliveKey] ?: 30).coerceIn(0, 300),
            viewScaleMode = prefs[viewScaleModeKey] ?: "fit",
            vncKeyboardMode = prefs[vncKeyboardModeKey] ?: "win",
            vncQuality = prefs[vncQualityKey] ?: 1,
            vncInputMode = prefs[vncInputModeKey] ?: "mouse",
            vncPointerSpeed = (prefs[vncPointerSpeedKey] ?: 100).coerceIn(25, 250),
            vncLocalCursor = prefs[vncLocalCursorKey] ?: false,
            rdpInputMode = prefs[rdpInputModeKey] ?: "absolute",
            rdpPointerSpeed = (prefs[rdpPointerSpeedKey] ?: 100).coerceIn(25, 250),
            streamQuality = (prefs[streamQualityKey] ?: 1).coerceIn(0, 2),
            streamFps = prefs[streamFpsKey] ?: 0,
            streamBitrateKbps = prefs[streamBitrateKey] ?: 0,
            updateSource = prefs[updateSourceKey] ?: "github",
            sshDebugLog = prefs[sshDebugLogKey] ?: false,
            developerMode = prefs[developerModeKey] ?: false,
            vncDebugLog = prefs[vncDebugLogKey] ?: false,
            rdpDebugLog = prefs[rdpDebugLogKey] ?: false,
            streamDebugLog = prefs[streamDebugLogKey] ?: false,
            gameKeyConfigJson = prefs[gameKeyConfigKey] ?: "",
            gameKeysVisible = prefs[gameKeysVisibleKey] ?: true,
            streamFloatingBall = prefs[streamFloatingBallKey] ?: true,
            physicalKeyboard = prefs[physicalKeyboardKey] ?: false,
            physicalGamepad = prefs[physicalGamepadKey] ?: false,
            physicalDebugOverlay = prefs[physicalDebugOverlayKey] ?: false,
            mcpEnabled = prefs[mcpEnabledKey] ?: false,
            mcpPort = (prefs[mcpPortKey] ?: 8080).coerceIn(1024, 65535),
            mcpToken = prefs[mcpTokenKey] ?: ""
        )
    }

    /** 每台串流主机最近打开的游戏：profileId -> RecentStreamApp。 */
    val recentStreamApps: Flow<Map<String, RecentStreamApp>> = context.appDataStore.data.map { prefs ->
        runCatching {
            json.decodeFromString<Map<String, RecentStreamApp>>(prefs[recentStreamAppsKey] ?: "{}")
        }.getOrDefault(emptyMap())
    }

    /** 记录某主机最近启动的游戏，供下次一键快速打开。 */
    suspend fun setRecentStreamApp(profileId: String, appId: Int, appName: String) {
        context.appDataStore.edit { prefs ->
            val current = runCatching {
                json.decodeFromString<MutableMap<String, RecentStreamApp>>(prefs[recentStreamAppsKey] ?: "{}")
            }.getOrDefault(mutableMapOf())
            current[profileId] = RecentStreamApp(appId, appName)
            prefs[recentStreamAppsKey] = json.encodeToString(current)
        }
    }

    suspend fun save(profile: ConnectionProfile) {
        AppLogger.i("连接", "保存连接 ${profile.type} ${profile.name} (${profile.host}:${profile.port})")
        context.appDataStore.edit { prefs ->
            val current = runCatching {
                json.decodeFromString<List<ConnectionProfile>>(prefs[profilesKey] ?: "[]")
            }.getOrDefault(emptyList())
            val updated = current.filterNot { it.id == profile.id } + profile
            prefs[profilesKey] = json.encodeToString(updated)
        }
    }

    suspend fun delete(id: String) {
        AppLogger.i("连接", "删除连接 id=$id")
        context.appDataStore.edit { prefs ->
            val current = runCatching {
                json.decodeFromString<List<ConnectionProfile>>(prefs[profilesKey] ?: "[]")
            }.getOrDefault(emptyList())
            prefs[profilesKey] = json.encodeToString(current.filterNot { it.id == id })
        }
    }

    suspend fun rememberLast(type: ConnectionType, id: String) {
        context.appDataStore.edit { prefs ->
            prefs[if (type == ConnectionType.VNC) lastVncKey else lastSshKey] = id
        }
    }

    suspend fun setDarkMode(value: Boolean?) {
        context.appDataStore.edit { prefs ->
            if (value == null) prefs.remove(darkModeKey) else prefs[darkModeKey] = value
        }
    }

    suspend fun setThemeStyle(style: String) {
        context.appDataStore.edit { prefs -> prefs[themeStyleKey] = style }
    }

    suspend fun setUiMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[uiModeKey] = mode }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[dynamicColorKey] = enabled }
    }

    suspend fun setManualTheme(id: String) {
        context.appDataStore.edit { prefs -> prefs[manualThemeKey] = id }
    }

    suspend fun setUpdateSource(source: String) {
        context.appDataStore.edit { prefs -> prefs[updateSourceKey] = source }
    }

    suspend fun setTerminalFont(id: String) {
        context.appDataStore.edit { prefs -> prefs[terminalFontKey] = id }
    }

    suspend fun setTerminalScale(percent: Int) {
        context.appDataStore.edit { prefs -> prefs[terminalScaleKey] = percent.coerceIn(50, 200) }
    }

    suspend fun setTerminalWidth(percent: Int) {
        context.appDataStore.edit { prefs -> prefs[terminalWidthKey] = percent.coerceIn(60, 100) }
    }

    suspend fun setTerminalRows(rows: Int) {
        context.appDataStore.edit { prefs -> prefs[terminalRowsKey] = rows.coerceIn(20, 200) }
    }

    suspend fun setSshSplitMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[sshSplitModeKey] = mode }
    }

    suspend fun setSshSplitRatio(ratio: Float) {
        context.appDataStore.edit { prefs -> prefs[sshSplitRatioKey] = ratio.coerceIn(0.2f, 0.8f) }
    }

    suspend fun setSshTimeout(sec: Int) {
        context.appDataStore.edit { prefs -> prefs[sshTimeoutKey] = sec.coerceIn(5, 120) }
    }

    suspend fun setSshKeepAlive(sec: Int) {
        context.appDataStore.edit { prefs -> prefs[sshKeepAliveKey] = sec.coerceIn(0, 300) }
    }

    suspend fun setViewScaleMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[viewScaleModeKey] = mode }
    }

    suspend fun setVncKeyboardMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[vncKeyboardModeKey] = mode }
    }

    suspend fun setVncQuality(quality: Int) {
        context.appDataStore.edit { prefs -> prefs[vncQualityKey] = quality }
    }

    suspend fun setVncInputMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[vncInputModeKey] = mode }
    }

    suspend fun setVncPointerSpeed(percent: Int) {
        context.appDataStore.edit { prefs -> prefs[vncPointerSpeedKey] = percent.coerceIn(25, 250) }
    }

    suspend fun setVncLocalCursor(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[vncLocalCursorKey] = enabled }
    }

    suspend fun setRdpInputMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[rdpInputModeKey] = mode }
    }

    suspend fun setRdpPointerSpeed(percent: Int) {
        context.appDataStore.edit { prefs -> prefs[rdpPointerSpeedKey] = percent.coerceIn(25, 250) }
    }

    suspend fun setStreamQuality(quality: Int) {
        context.appDataStore.edit { prefs -> prefs[streamQualityKey] = quality.coerceIn(0, 2) }
    }

    /** 帧率上限：0=跟随画质，否则取 30/60/90/120。 */
    suspend fun setStreamFps(fps: Int) {
        context.appDataStore.edit { prefs -> prefs[streamFpsKey] = fps }
    }

    /** 码率上限(Kbps)：0=跟随画质，否则为用户自定义值。 */
    suspend fun setStreamBitrate(kbps: Int) {
        context.appDataStore.edit { prefs -> prefs[streamBitrateKey] = kbps.coerceIn(0, 100000) }
    }

    suspend fun setSshDebugLog(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[sshDebugLogKey] = enabled }
    }

    suspend fun setDeveloperMode(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[developerModeKey] = enabled }
    }

    suspend fun setVncDebugLog(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[vncDebugLogKey] = enabled }
    }

    suspend fun setRdpDebugLog(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[rdpDebugLogKey] = enabled }
    }

    suspend fun setStreamDebugLog(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[streamDebugLogKey] = enabled }
    }

    suspend fun setGameKeyConfig(config: GameKeyConfig) {
        context.appDataStore.edit { prefs -> prefs[gameKeyConfigKey] = GameKeyPresets.encode(config) }
    }

    suspend fun setGameKeysVisible(visible: Boolean) {
        context.appDataStore.edit { prefs -> prefs[gameKeysVisibleKey] = visible }
    }

    suspend fun setStreamFloatingBall(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[streamFloatingBallKey] = enabled }
    }

    suspend fun setPhysicalKeyboard(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[physicalKeyboardKey] = enabled }
    }

    suspend fun setPhysicalGamepad(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[physicalGamepadKey] = enabled }
    }

    suspend fun setPhysicalDebugOverlay(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[physicalDebugOverlayKey] = enabled }
    }

    suspend fun setMcpEnabled(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[mcpEnabledKey] = enabled }
    }

    suspend fun setMcpPort(port: Int) {
        context.appDataStore.edit { prefs -> prefs[mcpPortKey] = port.coerceIn(1024, 65535) }
    }

    suspend fun setMcpToken(token: String) {
        context.appDataStore.edit { prefs -> prefs[mcpTokenKey] = token }
    }
}
