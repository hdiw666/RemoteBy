package com.remoteby.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.remoteby.app.ui.theme.ManualThemes
import com.remoteby.app.ui.theme.TerminalFonts
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.LocaleManager
import com.remoteby.app.util.UpdateChecker
import com.remoteby.app.util.UpdateResult
import com.remoteby.app.util.UpdateSource
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    repository: ConnectionRepository,
    onBack: () -> Unit,
    onHome: (() -> Unit)? = null,  // 从主菜单进入时提供，用于底部导航切换回连接页
    initialSection: String = "general"
) {
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // 三大板块：通用 / 功能设置 / 高级。功能设置板块内再分 SSH / VNC / RDP / 串流。
    val boards = listOf("general", "features", "advanced")
    val boardLabels = listOf(
        stringResource(R.string.settings_tab_general),
        stringResource(R.string.settings_board_features),
        stringResource(R.string.settings_board_advanced)
    )
    val features = listOf("ssh", "vnc", "rdp", "stream")
    val featureLabels = listOf(
        stringResource(R.string.settings_tab_ssh),
        stringResource(R.string.settings_tab_vnc),
        stringResource(R.string.settings_tab_rdp),
        stringResource(R.string.settings_tab_stream)
    )
    // 导航传入的 section：功能名直接定位到「功能设置」板块对应子栏；否则定位到对应板块。
    val initialBoardIndex = when (initialSection) {
        "features" -> 1
        "advanced" -> 2
        in features -> 1
        else -> 0
    }
    val initialFeatureIndex = features.indexOf(initialSection).takeIf { it >= 0 } ?: 0
    // 顶层板块 Pager：左右拖动切换；TabRow 点击跳转。beyondBoundsPageCount 预建相邻页提升手感。
    val boardPager = rememberPagerState(initialPage = initialBoardIndex, pageCount = { boards.size })
    // 功能设置板块内的二级 Pager：左右拖动先切子栏，拖到两端再由父 Pager 切板块。
    val featurePager = rememberPagerState(initialPage = initialFeatureIndex, pageCount = { features.size })
    val boardIndex = boardPager.currentPage
    val featureIndex = featurePager.currentPage
    val selectedBoard = boards.getOrNull(boardIndex) ?: "general"
    val selectedFeature = features.getOrNull(featureIndex) ?: "ssh"

    var showThemeDialog by remember { mutableStateOf(false) }
    var showManualColorDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    var showScaleDialog by remember { mutableStateOf(false) }
    var showWidthDialog by remember { mutableStateOf(false) }
    var showSplitDialog by remember { mutableStateOf(false) }
    var showViewScaleDialog by remember { mutableStateOf(false) }
    var showKeyboardDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showUpdateSourceDialog by remember { mutableStateOf(false) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showClearLogConfirm by remember { mutableStateOf(false) }

    // 自动更新检测
    var checking by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateResult?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    fun checkUpdate() {
        if (checking) return
        checking = true
        scope.launch {
            val result = UpdateChecker.check(BuildConfig.VERSION_NAME, settings.updateSource)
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
                // 从主菜单进入时不显示返回箭头（用底部导航切换页面）
                navigationIcon = {
                    if (onHome == null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                        }
                    }
                }
            )
        },
        // 从主菜单进入时显示底部页面切换按钮
        bottomBar = {
            if (onHome != null) {
                NavigationBar {
                    NavigationBarItem(
                        selected = false,
                        onClick = onHome,
                        icon = { Icon(Icons.Default.Link, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_connections)) }
                    )
                    NavigationBarItem(
                        selected = true,
                        onClick = {},
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text(stringResource(R.string.nav_settings)) }
                    )
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // 顶层板块标签：点击跳转；左右拖动由下方 HorizontalPager 处理。
            TabRow(selectedTabIndex = boardIndex) {
                boards.forEachIndexed { index, key ->
                    Tab(
                        selected = boardIndex == index,
                        onClick = { scope.launch { boardPager.animateScrollToPage(index) } },
                        text = { Text(boardLabels[index]) }
                    )
                }
            }
            // 板块 Pager：与连接页一样可左右拖动切换。
            // 与主页一致：用无弹性 spring 防止惯性把目标页"滑过头"到相反方向。
            HorizontalPager(
                state = boardPager,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = boardPager,
                    snapAnimationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            ) { boardPage ->
                when (boardPage) {
                    // ===== 通用板块：外观 + 语言 =====
                    0 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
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
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_manual_color)) },
                                supportingContent = { Text(manualThemeLabel(settings.manualTheme)) },
                                leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
                                modifier = Modifier.clickable { showManualColorDialog = true }
                            )
                        }
                        item { SectionLabel(stringResource(R.string.settings_section_general)) }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_language)) },
                                supportingContent = { Text(languageLabel(currentLanguage)) },
                                leadingContent = { Icon(Icons.Default.Language, contentDescription = null) },
                                modifier = Modifier.clickable { showLanguageDialog = true }
                            )
                        }
                    }

                    // ===== 功能设置板块：二级标签 + 二级 Pager =====
                    1 -> Column(modifier = Modifier.fillMaxSize()) {
                        TabRow(selectedTabIndex = featureIndex) {
                            features.forEachIndexed { index, key ->
                                Tab(
                                    selected = featureIndex == index,
                                    onClick = { scope.launch { featurePager.animateScrollToPage(index) } },
                                    text = { Text(featureLabels[index]) }
                                )
                            }
                        }
                        // 二级功能 Pager：先左右划切子栏，划到最左/最右端再继续划会切换上层板块。
                        // 与主页/板块 Pager 一致使用无弹性 spring，防止惯性滑过头、方向颠倒。
                        HorizontalPager(
                            state = featurePager,
                            modifier = Modifier.fillMaxSize(),
                            beyondViewportPageCount = 1,
                            flingBehavior = PagerDefaults.flingBehavior(
                                state = featurePager,
                                snapAnimationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        ) { featurePage ->
                            when (featurePage) {
                                // SSH 栏
                                0 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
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
                                            headlineContent = { Text(stringResource(R.string.settings_terminal_scale)) },
                                            supportingContent = { Text(terminalScaleLabel(settings.terminalScale)) },
                                            leadingContent = { Icon(Icons.Default.TextFields, contentDescription = null) },
                                            modifier = Modifier.clickable { showScaleDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_terminal_width)) },
                                            supportingContent = { Text("${settings.terminalWidth}%") },
                                            leadingContent = { Icon(Icons.Default.TextFields, contentDescription = null) },
                                            modifier = Modifier.clickable { showWidthDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_ssh_split_mode)) },
                                            supportingContent = { Text(sshSplitModeLabel(settings.sshSplitMode)) },
                                            leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                                            modifier = Modifier.clickable { showSplitDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_ssh_debug_log)) },
                                            supportingContent = { Text(stringResource(R.string.settings_ssh_debug_log_desc)) },
                                            leadingContent = { Icon(Icons.Default.Build, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.sshDebugLog,
                                                    onCheckedChange = { scope.launch { repository.setSshDebugLog(it) } }
                                                )
                                            }
                                        )
                                    }
                                }

                                // VNC 栏
                                1 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    item { SectionLabel(stringResource(R.string.settings_section_vnc)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_keyboard_mode)) },
                                            supportingContent = { Text(keyboardModeLabel(settings.vncKeyboardMode)) },
                                            leadingContent = { Icon(Icons.Default.Keyboard, contentDescription = null) },
                                            modifier = Modifier.clickable { showKeyboardDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_view_scale)) },
                                            supportingContent = { Text(viewScaleModeLabel(settings.viewScaleMode)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showViewScaleDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_quality)) },
                                            supportingContent = { Text(qualityLabel(settings.vncQuality)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showQualityDialog = true }
                                        )
                                    }
                                }

                                // RDP 栏
                                2 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    item { SectionLabel(stringResource(R.string.settings_tab_rdp)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_view_scale)) },
                                            supportingContent = { Text(viewScaleModeLabel(settings.viewScaleMode)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showViewScaleDialog = true }
                                        )
                                    }
                                }

                                // 串流栏
                                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    item { SectionLabel(stringResource(R.string.section_stream)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_view_scale)) },
                                            supportingContent = { Text(viewScaleModeLabel(settings.viewScaleMode)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showViewScaleDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_ssh_debug_log)) },
                                            supportingContent = { Text(stringResource(R.string.log_view_desc)) },
                                            leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                            modifier = Modifier.clickable { showLogDialog = true }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // ===== 高级板块：日志 + 关于/更新/开源 =====
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { SectionLabel(stringResource(R.string.log_section)) }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.log_view)) },
                                supportingContent = { Text(stringResource(R.string.log_view_desc)) },
                                leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                modifier = Modifier.clickable { showLogDialog = true }
                            )
                        }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.log_export)) },
                                supportingContent = { Text(stringResource(R.string.log_export_desc)) },
                                leadingContent = { Icon(Icons.Default.Share, contentDescription = null) },
                                modifier = Modifier.clickable {
                                    val intent = AppLogger.buildShareIntent(context)
                                    if (intent != null) {
                                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.log_export)))
                                    } else {
                                        android.widget.Toast.makeText(context, context.getString(R.string.log_no_logs), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.log_clear)) },
                                supportingContent = { Text(stringResource(R.string.log_clear_desc)) },
                                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null) },
                                modifier = Modifier.clickable { showClearLogConfirm = true }
                            )
                        }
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
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_update_source)) },
                                supportingContent = { Text(updateSourceLabel(settings.updateSource)) },
                                leadingContent = { Icon(Icons.Default.SystemUpdate, contentDescription = null) },
                                modifier = Modifier.clickable { showUpdateSourceDialog = true }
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
                        item {
                            val giteeUrl = "https://gitee.com/hdiw666/RemoteBy"
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_gitee)) },
                                supportingContent = { Text(stringResource(R.string.settings_gitee_desc)) },
                                leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                                modifier = Modifier.clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(giteeUrl)))
                                    }
                                }
                            )
                        }
                    }
                }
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

    if (showManualColorDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_manual_color),
            options = ManualThemes.ids.map { it to manualThemeLabel(it) },
            selected = settings.manualTheme,
            onSelect = { scope.launch { repository.setManualTheme(it) } },
            onDismiss = { showManualColorDialog = false }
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

    if (showScaleDialog) {
        SliderDialog(
            title = stringResource(R.string.settings_terminal_scale),
            hint = stringResource(R.string.settings_terminal_scale_hint),
            value = settings.terminalScale.toFloat(),
            valueRange = 50f..200f,
            valueLabel = { terminalScaleLabel(it.toInt()) },
            onValueChange = { scope.launch { repository.setTerminalScale(it.toInt()) } },
            onDismiss = { showScaleDialog = false }
        )
    }

    if (showWidthDialog) {
        SliderDialog(
            title = stringResource(R.string.settings_terminal_width),
            hint = stringResource(R.string.settings_terminal_width_hint),
            value = settings.terminalWidth.toFloat(),
            valueRange = 60f..100f,
            valueLabel = { "$it%" },
            onValueChange = { scope.launch { repository.setTerminalWidth(it.toInt()) } },
            onDismiss = { showWidthDialog = false }
        )
    }

    if (showSplitDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_ssh_split_mode),
            options = listOf(
                "none" to stringResource(R.string.settings_ssh_split_none),
                "vertical" to stringResource(R.string.settings_ssh_split_vertical),
                "horizontal" to stringResource(R.string.settings_ssh_split_horizontal)
            ),
            selected = settings.sshSplitMode,
            onSelect = { scope.launch { repository.setSshSplitMode(it) } },
            onDismiss = { showSplitDialog = false },
            footer = stringResource(R.string.settings_ssh_split_hint)
        )
    }

    if (showViewScaleDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_view_scale),
            options = listOf(
                "fit" to stringResource(R.string.settings_view_scale_fit),
                "fill" to stringResource(R.string.settings_view_scale_fill),
                "stretch" to stringResource(R.string.settings_view_scale_stretch),
                "original" to stringResource(R.string.settings_view_scale_original)
            ),
            selected = settings.viewScaleMode,
            onSelect = { scope.launch { repository.setViewScaleMode(it) } },
            onDismiss = { showViewScaleDialog = false },
            footer = stringResource(R.string.settings_view_scale_hint)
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

    if (showUpdateSourceDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_update_source),
            options = UpdateSource.entries.map { it.id to it.label },
            selected = settings.updateSource,
            onSelect = { scope.launch { repository.setUpdateSource(it) } },
            onDismiss = { showUpdateSourceDialog = false }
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

    // 日志查看对话框
    if (showLogDialog) {
        LogViewerDialog(
            onDismiss = { showLogDialog = false },
            onExport = {
                val intent = AppLogger.buildShareIntent(context)
                if (intent != null) context.startActivity(Intent.createChooser(intent, context.getString(R.string.log_export)))
            },
            onClear = { showClearLogConfirm = true }
        )
    }

    // 清空日志确认
    if (showClearLogConfirm) {
        AlertDialog(
            onDismissRequest = { showClearLogConfirm = false },
            title = { Text(stringResource(R.string.log_clear)) },
            text = { Text(stringResource(R.string.log_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    AppLogger.clear()
                    showClearLogConfirm = false
                    android.widget.Toast.makeText(context, context.getString(R.string.log_cleared), android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.ssh_log_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun LogViewerDialog(
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onClear: () -> Unit
) {
    val logs by AppLogger.logs.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_viewer_title, logs.size)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
            ) {
                if (logs.isEmpty()) {
                    item { Text(stringResource(R.string.log_no_logs), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(logs.size) { i ->
                        Text(
                            logs[logs.size - 1 - i],
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onClear) { Text(stringResource(R.string.ssh_log_clear)) }
                TextButton(onClick = onExport) { Text(stringResource(R.string.log_export_action)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.log_close)) }
            }
        }
    )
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

/** 通用无级滑块对话框：拖动即时回调，实时生效。 */
@Composable
private fun SliderDialog(
    title: String,
    hint: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: @Composable (Float) -> String,
    onValueChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    var current by remember(value) { mutableStateOf(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    valueLabel(current),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Slider(
                    value = current,
                    valueRange = valueRange,
                    onValueChange = { v ->
                        current = v
                        onValueChange(v)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(valueLabel(valueRange.start), style = MaterialTheme.typography.labelSmall)
                    Text(valueLabel(valueRange.endInclusive), style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

/** 通用单选对话框。options 为 值 -> 显示文本。 */
@Composable
private fun <T> SingleChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    footer: String? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (footer != null) {
                    Text(
                        footer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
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

@Composable
private fun terminalScaleLabel(percent: Int): String =
    if (percent == 100) stringResource(R.string.settings_scale_100) else "$percent%"

@Composable
private fun sshSplitModeLabel(mode: String): String = when (mode) {
    "vertical" -> stringResource(R.string.settings_ssh_split_vertical)
    "horizontal" -> stringResource(R.string.settings_ssh_split_horizontal)
    else -> stringResource(R.string.settings_ssh_split_none)
}

@Composable
private fun viewScaleModeLabel(mode: String): String = when (mode) {
    "fill" -> stringResource(R.string.settings_view_scale_fill)
    "stretch" -> stringResource(R.string.settings_view_scale_stretch)
    "original" -> stringResource(R.string.settings_view_scale_original)
    else -> stringResource(R.string.settings_view_scale_fit)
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

@Composable
private fun manualThemeLabel(id: String): String = when (id) {
    ManualThemes.BLUE -> stringResource(R.string.theme_blue)
    ManualThemes.TEAL -> stringResource(R.string.theme_teal)
    ManualThemes.GREEN -> stringResource(R.string.theme_green)
    ManualThemes.ORANGE -> stringResource(R.string.theme_orange)
    ManualThemes.PINK -> stringResource(R.string.theme_pink)
    ManualThemes.RED -> stringResource(R.string.theme_red)
    ManualThemes.INDIGO -> stringResource(R.string.theme_indigo)
    else -> stringResource(R.string.theme_purple)
}

private fun updateSourceLabel(id: String): String = when (id) {
    "gitee" -> "Gitee"
    else -> "GitHub"
}
