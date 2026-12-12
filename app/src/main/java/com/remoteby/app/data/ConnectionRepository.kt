package com.remoteby.app.data

import android.content.Context
import com.remoteby.app.util.AppLogger
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "remoteby")

data class AppSettings(
    val darkMode: Boolean? = null,   // null = 跟随系统
    val dynamicColor: Boolean = true,
    val manualTheme: String = "purple",    // 手动取色：purple/blue/teal/green/orange/pink/red/indigo
    val terminalFont: String = "system",   // system / jetbrains_nf / meslo_nf / noto_sans / ubuntu_mono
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
    private val vncKeyboardModeKey = stringPreferencesKey("vnc_keyboard_mode")
    private val vncQualityKey = intPreferencesKey("vnc_quality")
    private val vncInputModeKey = stringPreferencesKey("vnc_input_mode")
    private val updateSourceKey = stringPreferencesKey("update_source")
    private val sshDebugLogKey = booleanPreferencesKey("ssh_debug_log")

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
            terminalFont = prefs[terminalFontKey] ?: "system",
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
