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

data class AppSettings(
    val darkMode: Boolean? = null,   // null = 跟随系统
    val dynamicColor: Boolean = true,
    val manualTheme: String = "purple",    // 手动取色：purple/blue/teal/green/orange/pink/red/indigo
    val terminalFont: String = "meslo_nf", // 默认用内置 Meslo Nerd Font：p10k 的 powerline/图标可正常显示，不再是方框
                                           // 可选：system / jetbrains_nf / meslo_nf / noto_sans / ubuntu_mono
    val terminalScale: Int = 100,          // 终端字号比例（百分比）：50~200，无级滑块，实时生效
    val terminalWidth: Int = 100,          // 终端画面宽度占比（百分比）：60~100，100=铺满无留白
    val sshSplitMode: String = "none",     // 多终端分屏：none / vertical(上下) / horizontal(左右)
    val sshSplitRatio: Float = 0.5f,       // 分屏分割比例 0.2~0.8，可拖动
    val viewScaleMode: String = "fit",     // 远程画面缩放：fit(适应) / fill(填充裁切) / stretch(拉伸) / original(1:1原始)
    val vncKeyboardMode: String = "win",   // simple / win / linux / mac
    val vncQuality: Int = 1,               // 0=高清 1=均衡 2=流畅 3=省电
    val vncInputMode: String = "mouse",    // mouse / touchpad / click
    val updateSource: String = "github",   // github / gitee
    val sshDebugLog: Boolean = false       // SSH 诊断日志（疑难排查用）
)

class ConnectionRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val profilesKey = stringPreferencesKey("profiles_json")
    private val lastVncKey = stringPreferencesKey("last_vnc_id")
    private val lastSshKey = stringPreferencesKey("last_ssh_id")
    private val darkModeKey = booleanPreferencesKey("dark_mode")
    private val dynamicColorKey = booleanPreferencesKey("dynamic_color")
    private val manualThemeKey = stringPreferencesKey("manual_theme")
    private val terminalFontKey = stringPreferencesKey("terminal_font")
    private val terminalScaleKey = intPreferencesKey("terminal_scale")
    private val terminalWidthKey = intPreferencesKey("terminal_width")
    private val sshSplitModeKey = stringPreferencesKey("ssh_split_mode")
    private val sshSplitRatioKey = floatPreferencesKey("ssh_split_ratio")
    private val viewScaleModeKey = stringPreferencesKey("view_scale_mode")
    private val vncKeyboardModeKey = stringPreferencesKey("vnc_keyboard_mode")
    private val vncQualityKey = intPreferencesKey("vnc_quality")
    private val vncInputModeKey = stringPreferencesKey("vnc_input_mode")
    private val updateSourceKey = stringPreferencesKey("update_source")
    private val sshDebugLogKey = booleanPreferencesKey("ssh_debug_log")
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
            dynamicColor = prefs[dynamicColorKey] ?: true,
            manualTheme = prefs[manualThemeKey] ?: "purple",
            terminalFont = prefs[terminalFontKey] ?: "meslo_nf",
            terminalScale = (prefs[terminalScaleKey] ?: 100).coerceIn(50, 200),
            terminalWidth = (prefs[terminalWidthKey] ?: 100).coerceIn(60, 100),
            sshSplitMode = prefs[sshSplitModeKey] ?: "none",
            sshSplitRatio = (prefs[sshSplitRatioKey] ?: 0.5f).coerceIn(0.2f, 0.8f),
            viewScaleMode = prefs[viewScaleModeKey] ?: "fit",
            vncKeyboardMode = prefs[vncKeyboardModeKey] ?: "win",
            vncQuality = prefs[vncQualityKey] ?: 1,
            vncInputMode = prefs[vncInputModeKey] ?: "mouse",
            updateSource = prefs[updateSourceKey] ?: "github",
            sshDebugLog = prefs[sshDebugLogKey] ?: false
        )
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

    suspend fun setSshSplitMode(mode: String) {
        context.appDataStore.edit { prefs -> prefs[sshSplitModeKey] = mode }
    }

    suspend fun setSshSplitRatio(ratio: Float) {
        context.appDataStore.edit { prefs -> prefs[sshSplitRatioKey] = ratio.coerceIn(0.2f, 0.8f) }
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

    suspend fun setSshDebugLog(enabled: Boolean) {
        context.appDataStore.edit { prefs -> prefs[sshDebugLogKey] = enabled }
    }
}
