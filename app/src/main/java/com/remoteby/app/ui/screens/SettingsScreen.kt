package com.remoteby.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.BuildConfig
import com.remoteby.app.R
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.ui.theme.TerminalFonts
import com.remoteby.app.util.LocaleManager
import com.remoteby.app.util.UpdateChecker
import com.remoteby.app.util.UpdateResult
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    repository: ConnectionRepository,
    onBack: () -> Unit
) {
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showThemeDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    var showKeyboardDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }

    // 自动更新检测
    var checking by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    fun checkUpdate() {
        if (checking) return
        checking = true
        scope.launch {
            val result = UpdateChecker.check(BuildConfig.VERSION_NAME)
            updateResult = result
            checking = false
            if (result is UpdateResult.Available) showUpdateDialog = true
        }
    }

    // 每次重组读取当前语言（语言切换会触发 Activity 重建）
    val currentLanguage = LocaleManager.getLanguage(context)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 外观
            item { SectionLabel(stringResource(R.string.settings_section_appearance)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_dark_mode)) },
                    supportingContent = { Text(darkModeLabel(settings.darkMode)) },
                    leadingContent = { Icon(Icons.Default.DarkMode, contentDescription = null) },
                    modifier = Modifier.clickable { showThemeDialog = true }
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_dynamic_color)) },
                    supportingContent = { Text(stringResource(R.string.settings_dynamic_color_desc)) },
                    leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
                    trailingContent = {
                        Switch(
                            checked = settings.dynamicColor,
                            onCheckedChange = { scope.launch { repository.setDynamicColor(it) } }
                        )
                    }
                )
            }

            // 终端
            item { SectionLabel(stringResource(R.string.settings_section_terminal)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_terminal_font)) },
                    supportingContent = { Text(terminalFontLabel(settings.terminalFont)) },
                    leadingContent = { Icon(Icons.Default.TextFields, contentDescription = null) },
                    modifier = Modifier.clickable { showFontDialog = true }
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_keyboard_mode)) },
                    supportingContent = { Text(keyboardModeLabel(settings.vncKeyboardMode)) },
                    leadingContent = { Icon(Icons.Default.Keyboard, contentDescription = null) },
                    modifier = Modifier.clickable { showKeyboardDialog = true }
                )
            }

            // 远程桌面
            item { SectionLabel(stringResource(R.string.settings_section_vnc)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_quality)) },
                    supportingContent = { Text(qualityLabel(settings.vncQuality)) },
                    leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                    modifier = Modifier.clickable { showQualityDialog = true }
                )
            }

            // 通用
            item { SectionLabel(stringResource(R.string.settings_section_general)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_language)) },
                    supportingContent = { Text(languageLabel(currentLanguage)) },
                    leadingContent = { Icon(Icons.Default.Language, contentDescription = null) },
                    modifier = Modifier.clickable { showLanguageDialog = true }
                )
            }

            // 关于
            item { SectionLabel(stringResource(R.string.settings_section_about)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_about_title, BuildConfig.VERSION_NAME)) },
                    supportingContent = { Text(stringResource(R.string.settings_about_desc)) },
                    leadingContent = { Icon(Icons.Default.Info, contentDescription = null) }
                )
            }
            item {
                val updateSummary = when (val r = updateResult) {
                    null -> stringResource(R.string.settings_check_update)
                    is UpdateResult.Available -> stringResource(R.string.update_found, r.version)
                    is UpdateResult.UpToDate -> stringResource(R.string.update_up_to_date)
                    is UpdateResult.Failed -> stringResource(R.string.update_check_failed, r.reason)
                }
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_check_update)) },
                    supportingContent = { Text(updateSummary) },
                    leadingContent = { Icon(Icons.Default.SystemUpdate, contentDescription = null) },
                    trailingContent = {
                        if (checking) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    },
                    modifier = Modifier.clickable { checkUpdate() }
                )
            }
            item {
                val githubUrl = "https://github.com/hdiw666/RemoteBy"
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_github)) },
                    supportingContent = { Text(stringResource(R.string.settings_github_desc)) },
                    leadingContent = { Icon(Icons.Default.Code, contentDescription = null) },
                    modifier = Modifier.clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(githubUrl)))
                        }
                    }
                )
            }
        }
    }

    if (showThemeDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_dark_mode),
            options = listOf<Boolean?>(null, false, true).map {
                it to darkModeLabel(it)
            },
            selected = settings.darkMode,
            onSelect = { scope.launch { repository.setDarkMode(it) } },
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showFontDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_terminal_font),
            options = listOf(
                TerminalFonts.SYSTEM to stringResource(R.string.settings_font_system),
                TerminalFonts.JETBRAINS to "JetBrains Mono Nerd Font",
                TerminalFonts.MESLO to "Meslo Nerd Font (p10k)",
                TerminalFonts.NOTO to "Noto Sans",
                TerminalFonts.UBUNTU to "Ubuntu Sans Mono"
            ),
            selected = settings.terminalFont,
            onSelect = { scope.launch { repository.setTerminalFont(it) } },
            onDismiss = { showFontDialog = false }
        )
    }

    if (showKeyboardDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_keyboard_mode),
            options = listOf(
                "simple" to stringResource(R.string.settings_keyboard_simple),
                "win" to "Windows",
                "linux" to "Linux",
                "mac" to "macOS"
            ),
            selected = settings.vncKeyboardMode,
            onSelect = { scope.launch { repository.setVncKeyboardMode(it) } },
            onDismiss = { showKeyboardDialog = false }
        )
    }

    if (showQualityDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_quality),
            options = listOf(
                0 to stringResource(R.string.settings_quality_high),
                1 to stringResource(R.string.settings_quality_balanced),
                2 to stringResource(R.string.settings_quality_smooth),
                3 to stringResource(R.string.settings_quality_battery)
            ),
            selected = settings.vncQuality,
            onSelect = { scope.launch { repository.setVncQuality(it) } },
            onDismiss = { showQualityDialog = false }
        )
    }

    if (showLanguageDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_language),
            options = listOf(
                LocaleManager.SYSTEM to stringResource(R.string.settings_lang_follow),
                LocaleManager.ZH to stringResource(R.string.settings_lang_zh),
                LocaleManager.EN to stringResource(R.string.settings_lang_en)
            ),
            selected = currentLanguage,
            onSelect = { lang ->
                LocaleManager.saveLanguage(context, lang)
                // 重建 Activity 以应用新语言；结束当前页回到首页后整体刷新
                (context as? Activity)?.recreate()
            },
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showUpdateDialog && updateResult is UpdateResult.Available) {
        val result = updateResult as UpdateResult.Available
        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            title = { Text(stringResource(R.string.update_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.update_current_version, BuildConfig.VERSION_NAME))
                    Text(stringResource(R.string.update_latest_version, result.version))
                    if (result.notes.isNotBlank()) {
                        Text(
                            result.notes.take(800),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.url)))
                    }
                    showUpdateDialog = false
                }) { Text(stringResource(R.string.update_go_download)) }
            },
            dismissButton = {
                TextButton(onClick = { showUpdateDialog = false }) {
                    Text(stringResource(R.string.update_remind_later))
                }
            }
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

/** 通用单选对话框。options 为 值 -> 显示文本。 */
@Composable
private fun <T> SingleChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelect(value)
                                onDismiss()
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected == value,
                            onClick = {
                                onSelect(value)
                                onDismiss()
                            }
                        )
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
private fun darkModeLabel(value: Boolean?): String = when (value) {
    null -> stringResource(R.string.settings_dark_follow)
    false -> stringResource(R.string.settings_dark_light)
    true -> stringResource(R.string.settings_dark_dark)
}

private fun terminalFontLabel(id: String): String = when (id) {
    TerminalFonts.JETBRAINS -> "JetBrains Mono Nerd Font"
    TerminalFonts.MESLO -> "Meslo Nerd Font (p10k)"
    TerminalFonts.NOTO -> "Noto Sans"
    TerminalFonts.UBUNTU -> "Ubuntu Sans Mono"
    else -> "System monospace"
}

@Composable
private fun keyboardModeLabel(mode: String): String = when (mode) {
    "win" -> "Windows"
    "linux" -> "Linux"
    "mac" -> "macOS"
    else -> stringResource(R.string.settings_keyboard_simple)
}

@Composable
private fun qualityLabel(value: Int): String = when (value) {
    0 -> stringResource(R.string.settings_quality_high)
    1 -> stringResource(R.string.settings_quality_balanced)
    2 -> stringResource(R.string.settings_quality_smooth)
    3 -> stringResource(R.string.settings_quality_battery)
    else -> stringResource(R.string.settings_quality_balanced)
}

@Composable
private fun languageLabel(lang: String): String = when (lang) {
    LocaleManager.ZH -> stringResource(R.string.settings_lang_zh)
    LocaleManager.EN -> stringResource(R.string.settings_lang_en)
    else -> stringResource(R.string.settings_lang_follow)
}
