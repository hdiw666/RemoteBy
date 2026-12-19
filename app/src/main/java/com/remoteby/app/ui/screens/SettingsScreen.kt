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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.BuildConfig
import com.remoteby.app.R
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.data.GameKeyPresets
import com.remoteby.app.input.PhysicalInputManager
import com.remoteby.app.mcp.McpForegroundService
import com.remoteby.app.mcp.McpRuntime
import com.remoteby.app.util.L10n
import com.remoteby.app.ui.components.Responsive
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
    // 快捷设置：从功能会话页进入（onHome==null 且 section 为具体功能）时，
    // 只显示该功能的设置，隐藏其它功能子栏与通用/高级板块。
    val lockedIndex = features.indexOf(initialSection).takeIf { it >= 0 && onHome == null }
    val effectiveBoards = if (lockedIndex != null) listOf("features") else boards
    val effectiveBoardLabels = if (lockedIndex != null) listOf(boardLabels[1]) else boardLabels
    val effectiveFeatures = if (lockedIndex != null) listOf(initialSection) else features
    val effectiveFeatureLabels = if (lockedIndex != null) listOf(featureLabels[lockedIndex]) else featureLabels

    // 导航传入的 section：功能名直接定位到「功能设置」板块对应子栏；否则定位到对应板块。
    val initialBoardIndex = when (initialSection) {
        "features" -> 1
        "advanced" -> 2
        in features -> 1
        else -> 0
    }.let { if (lockedIndex != null) 0 else it }
    val initialFeatureIndex = features.indexOf(initialSection).takeIf { it >= 0 } ?: 0
    // 顶层板块 Pager：左右拖动切换；TabRow 点击跳转。beyondBoundsPageCount 预建相邻页提升手感。
    val boardPager = rememberPagerState(initialPage = initialBoardIndex, pageCount = { effectiveBoards.size })
    // 功能设置板块内的二级 Pager：左右拖动先切子栏，拖到两端再由父 Pager 切板块。
    val featurePager = rememberPagerState(initialPage = if (lockedIndex != null) 0 else initialFeatureIndex, pageCount = { effectiveFeatures.size })
    val boardIndex = boardPager.currentPage
    val featureIndex = featurePager.currentPage
    val selectedBoard = boards.getOrNull(boardIndex) ?: "general"
    val selectedFeature = features.getOrNull(featureIndex) ?: "ssh"

    var showThemeDialog by remember { mutableStateOf(false) }
    var showStyleDialog by remember { mutableStateOf(false) }
    var showManualColorDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    var showScaleDialog by remember { mutableStateOf(false) }
    var showWidthDialog by remember { mutableStateOf(false) }
    var showRowsDialog by remember { mutableStateOf(false) }
    var showSplitDialog by remember { mutableStateOf(false) }
    var showSplitRatioDialog by remember { mutableStateOf(false) }
    var showSshTimeoutDialog by remember { mutableStateOf(false) }
    var showSshKeepAliveDialog by remember { mutableStateOf(false) }
    var showViewScaleDialog by remember { mutableStateOf(false) }
    var showVncInputModeDialog by remember { mutableStateOf(false) }
    var showVncPointerSpeedDialog by remember { mutableStateOf(false) }
    var showRdpInputModeDialog by remember { mutableStateOf(false) }
    var showRdpPointerSpeedDialog by remember { mutableStateOf(false) }
    var showStreamQualityDialog by remember { mutableStateOf(false) }
    var showStreamFpsDialog by remember { mutableStateOf(false) }
    var showStreamBitrateDialog by remember { mutableStateOf(false) }
    var showGameKeysDialog by remember { mutableStateOf(false) }
    var showKeyboardDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showUpdateSourceDialog by remember { mutableStateOf(false) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showClearLogConfirm by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showUiModeDialog by remember { mutableStateOf(false) }
    var showPhysicalInputDialog by remember { mutableStateOf(false) }
    var showMcpDialog by remember { mutableStateOf(false) }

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

    val wide = Responsive.isWideScreen(settings.uiMode)
    // 宽屏且从主菜单进入时，页面切换用左侧常驻 rail；否则沿用底部导航/返回箭头
    val showRail = wide && onHome != null
    Row(modifier = Modifier.fillMaxSize()) {
        if (showRail) {
            NavigationRail(
                header = {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 12.dp).size(28.dp)
                    )
                }
            ) {
                NavigationRailItem(
                    selected = false,
                    onClick = onHome!!,
                    icon = { Icon(Icons.Default.Link, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_connections)) }
                )
                NavigationRailItem(
                    selected = true,
                    onClick = {},
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) }
                )
            }
        }
        Scaffold(
            modifier = Modifier.weight(1f),
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_title)) },
                    navigationIcon = {
                        if (onHome == null) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (onHome != null && !wide) {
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .widthIn(max = 840.dp)
        ) {
            // 顶层板块标签：点击跳转；左右拖动由下方 HorizontalPager 处理。
            // 快捷设置（从功能会话进入）只保留当前功能，去掉无意义的单标签页。
            if (lockedIndex == null) {
                TabRow(selectedTabIndex = boardIndex) {
                    effectiveBoards.forEachIndexed { index, key ->
                        Tab(
                            selected = boardIndex == index,
                            onClick = { scope.launch { boardPager.animateScrollToPage(index) } },
                            text = { Text(effectiveBoardLabels[index]) }
                        )
                    }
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
                // 锁定模式下 effectiveBoards 只有一项，映射回原始板块索引复用同一套渲染代码。
                when (boards.indexOf(effectiveBoards.getOrNull(boardPage)).let { if (it >= 0) it else boardPage }) {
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
                                headlineContent = { Text(stringResource(R.string.settings_theme_style)) },
                                supportingContent = { Text(themeStyleLabel(settings.themeStyle)) },
                                leadingContent = { Icon(Icons.Default.Palette, contentDescription = null) },
                                modifier = Modifier.clickable { showStyleDialog = true }
                            )
                        }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_ui_mode)) },
                                supportingContent = { Text(uiModeLabel(settings.uiMode)) },
                                leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                                modifier = Modifier.clickable { showUiModeDialog = true }
                            )
                        }
                        // 动态取色/手动配色仅 MD3 风格下有自适应意义；流畅/经典为固定配色
                        if (settings.themeStyle == com.remoteby.app.ui.theme.ThemeStyles.MD3) {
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
                        // 快捷设置只显示当前功能，隐藏单标签页，把空间留给设置项。
                        if (lockedIndex == null) {
                            TabRow(selectedTabIndex = featureIndex) {
                                effectiveFeatures.forEachIndexed { index, key ->
                                    Tab(
                                        selected = featureIndex == index,
                                        onClick = { scope.launch { featurePager.animateScrollToPage(index) } },
                                        text = { Text(effectiveFeatureLabels[index]) }
                                    )
                                }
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
                            // 锁定模式下 effectiveFeatures 只有一项，映射回原始功能索引复用渲染代码。
                            when (features.indexOf(effectiveFeatures.getOrNull(featurePage)).let { if (it >= 0) it else featurePage }) {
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
                                            headlineContent = { Text(stringResource(R.string.settings_terminal_rows)) },
                                            supportingContent = { Text(stringResource(R.string.settings_terminal_rows_value, settings.terminalRows)) },
                                            leadingContent = { Icon(Icons.Default.TextFields, contentDescription = null) },
                                            modifier = Modifier.clickable { showRowsDialog = true }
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
                                            headlineContent = { Text(stringResource(R.string.settings_split_ratio)) },
                                            supportingContent = { Text(stringResource(R.string.settings_split_ratio_value, (settings.sshSplitRatio * 100).toInt())) },
                                            leadingContent = { Icon(Icons.Default.Link, contentDescription = null) },
                                            modifier = Modifier.clickable { showSplitRatioDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_mcp)) },
                                            supportingContent = { Text(stringResource(R.string.settings_mcp_desc)) },
                                            leadingContent = { Icon(Icons.Default.Code, contentDescription = null) },
                                            modifier = Modifier.clickable { showMcpDialog = true }
                                        )
                                    }
                                    item { SectionLabel(stringResource(R.string.section_advanced)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_ssh_timeout)) },
                                            supportingContent = { Text(stringResource(R.string.settings_ssh_timeout_value, settings.sshTimeoutSec)) },
                                            leadingContent = { Icon(Icons.Default.Build, contentDescription = null) },
                                            modifier = Modifier.clickable { showSshTimeoutDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_ssh_keepalive)) },
                                            supportingContent = { Text(if (settings.sshKeepAliveSec == 0) stringResource(R.string.action_off) else stringResource(R.string.settings_ssh_keepalive_value, settings.sshKeepAliveSec)) },
                                            leadingContent = { Icon(Icons.Default.Build, contentDescription = null) },
                                            modifier = Modifier.clickable { showSshKeepAliveDialog = true }
                                        )
                                    }
                                    if (settings.developerMode) {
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
                                    item { SectionLabel(stringResource(R.string.section_advanced)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_input_mode)) },
                                            supportingContent = { Text(vncInputModeLabel(settings.vncInputMode)) },
                                            leadingContent = { Icon(Icons.Default.Mouse, contentDescription = null) },
                                            modifier = Modifier.clickable { showVncInputModeDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_pointer_speed)) },
                                            supportingContent = { Text("${settings.vncPointerSpeed}%") },
                                            leadingContent = { Icon(Icons.Default.Mouse, contentDescription = null) },
                                            modifier = Modifier.clickable { showVncPointerSpeedDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_always_cursor)) },
                                            supportingContent = { Text(stringResource(R.string.settings_always_cursor_desc)) },
                                            leadingContent = { Icon(Icons.Default.Mouse, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.vncLocalCursor,
                                                    onCheckedChange = { scope.launch { repository.setVncLocalCursor(it) } }
                                                )
                                            }
                                        )
                                    }
                                    if (settings.developerMode) {
                                        item {
                                            ListItem(
                                                headlineContent = { Text(stringResource(R.string.settings_vnc_log)) },
                                                supportingContent = { Text(stringResource(R.string.settings_log_overlay_desc)) },
                                                leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                                trailingContent = {
                                                    Switch(
                                                        checked = settings.vncDebugLog,
                                                        onCheckedChange = { scope.launch { repository.setVncDebugLog(it) } }
                                                    )
                                                }
                                            )
                                        }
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
                                    item { SectionLabel(stringResource(R.string.section_advanced)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_input_mode)) },
                                            supportingContent = { Text(rdpInputModeLabel(settings.rdpInputMode)) },
                                            leadingContent = { Icon(Icons.Default.Mouse, contentDescription = null) },
                                            modifier = Modifier.clickable { showRdpInputModeDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_pointer_speed)) },
                                            supportingContent = { Text("${settings.rdpPointerSpeed}%") },
                                            leadingContent = { Icon(Icons.Default.Mouse, contentDescription = null) },
                                            modifier = Modifier.clickable { showRdpPointerSpeedDialog = true }
                                        )
                                    }
                                    if (settings.developerMode) {
                                        item {
                                            ListItem(
                                                headlineContent = { Text(stringResource(R.string.settings_rdp_log)) },
                                                supportingContent = { Text(stringResource(R.string.settings_log_overlay_desc)) },
                                                leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                                trailingContent = {
                                                    Switch(
                                                        checked = settings.rdpDebugLog,
                                                        onCheckedChange = { scope.launch { repository.setRdpDebugLog(it) } }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }

                                // 串流栏
                                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                    item { SectionLabel(stringResource(R.string.section_stream)) }
                                    item {
                                        val keyConfig = GameKeyPresets.parse(settings.gameKeyConfigJson)
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_game_keys)) },
                                            supportingContent = { Text(stringResource(R.string.settings_game_keys_desc, GameKeyPresets.label(keyConfig.presetId))) },
                                            leadingContent = { Icon(Icons.Default.SportsEsports, contentDescription = null) },
                                            modifier = Modifier.clickable { showGameKeysDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_stream_keys)) },
                                            supportingContent = { Text(stringResource(R.string.settings_stream_keys_desc)) },
                                            leadingContent = { Icon(Icons.Default.SportsEsports, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.gameKeysVisible,
                                                    onCheckedChange = { scope.launch { repository.setGameKeysVisible(it) } }
                                                )
                                            }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_stream_fab)) },
                                            supportingContent = { Text(stringResource(R.string.settings_stream_fab_desc)) },
                                            leadingContent = { Icon(Icons.Default.Settings, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.streamFloatingBall,
                                                    onCheckedChange = { scope.launch { repository.setStreamFloatingBall(it) } }
                                                )
                                            }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_physical_input)) },
                                            supportingContent = { Text(stringResource(R.string.settings_physical_input_desc)) },
                                            leadingContent = { Icon(Icons.Default.Usb, contentDescription = null) },
                                            modifier = Modifier.clickable { showPhysicalInputDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_physical_keyboard)) },
                                            supportingContent = { Text(stringResource(R.string.settings_physical_keyboard_desc)) },
                                            leadingContent = { Icon(Icons.Default.Keyboard, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.physicalKeyboard,
                                                    onCheckedChange = { scope.launch { repository.setPhysicalKeyboard(it) } }
                                                )
                                            }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_physical_gamepad)) },
                                            supportingContent = { Text(stringResource(R.string.settings_physical_gamepad_desc)) },
                                            leadingContent = { Icon(Icons.Default.SportsEsports, contentDescription = null) },
                                            trailingContent = {
                                                Switch(
                                                    checked = settings.physicalGamepad,
                                                    onCheckedChange = { scope.launch { repository.setPhysicalGamepad(it) } }
                                                )
                                            }
                                        )
                                    }
                                    item { SectionLabel(stringResource(R.string.section_advanced)) }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_stream_quality)) },
                                            supportingContent = { Text(streamQualityLabel(settings.streamQuality)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showStreamQualityDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_stream_fps_cap)) },
                                            supportingContent = { Text(if (settings.streamFps == 0) stringResource(R.string.follow_quality) else stringResource(R.string.settings_stream_fps_value, settings.streamFps)) },
                                            leadingContent = { Icon(Icons.Default.Build, contentDescription = null) },
                                            modifier = Modifier.clickable { showStreamFpsDialog = true }
                                        )
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_stream_bitrate_cap)) },
                                            supportingContent = { Text(if (settings.streamBitrateKbps == 0) stringResource(R.string.follow_quality) else stringResource(R.string.settings_stream_bitrate_value, settings.streamBitrateKbps)) },
                                            leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                                            modifier = Modifier.clickable { showStreamBitrateDialog = true }
                                        )
                                    }
                                    if (settings.developerMode) {
                                        item {
                                            ListItem(
                                                headlineContent = { Text(stringResource(R.string.settings_stream_log)) },
                                                supportingContent = { Text(stringResource(R.string.settings_stream_log_desc)) },
                                                leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                                trailingContent = {
                                                    Switch(
                                                        checked = settings.streamDebugLog,
                                                        onCheckedChange = { scope.launch { repository.setStreamDebugLog(it) } }
                                                    )
                                                }
                                            )
                                        }
                                        item {
                                            ListItem(
                                                headlineContent = { Text(stringResource(R.string.settings_physical_overlay)) },
                                                supportingContent = { Text(stringResource(R.string.settings_physical_overlay_desc)) },
                                                leadingContent = { Icon(Icons.Default.Article, contentDescription = null) },
                                                trailingContent = {
                                                    Switch(
                                                        checked = settings.physicalDebugOverlay,
                                                        onCheckedChange = { scope.launch { repository.setPhysicalDebugOverlay(it) } }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                    item {
                                        ListItem(
                                            headlineContent = { Text(stringResource(R.string.settings_view_scale)) },
                                            supportingContent = { Text(viewScaleModeLabel(settings.viewScaleMode)) },
                                            leadingContent = { Icon(Icons.Default.Image, contentDescription = null) },
                                            modifier = Modifier.clickable { showViewScaleDialog = true }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // ===== 高级板块：日志 + 关于/更新/开源 =====
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_developer)) },
                                supportingContent = { Text(stringResource(R.string.settings_developer_desc)) },
                                leadingContent = { Icon(Icons.Default.Build, contentDescription = null) },
                                trailingContent = {
                                    Switch(
                                        checked = settings.developerMode,
                                        onCheckedChange = { scope.launch { repository.setDeveloperMode(it) } }
                                    )
                                }
                            )
                        }
                        if (settings.developerMode) {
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
                        } else {
                            item {
                                ListItem(
                                    headlineContent = { Text(stringResource(R.string.settings_logs_hidden)) },
                                    supportingContent = { Text(stringResource(R.string.settings_logs_hidden_desc)) },
                                    leadingContent = { Icon(Icons.Default.Article, contentDescription = null) }
                                )
                            }
                        }
                        item { SectionLabel(stringResource(R.string.settings_section_about)) }
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_about_title, BuildConfig.VERSION_NAME)) },
                                supportingContent = { Text(stringResource(R.string.settings_about_desc)) },
                                leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                                modifier = Modifier.clickable { showAboutDialog = true }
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
        } // Scaffold content
    } // Row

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

    if (showStyleDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_theme_style),
            options = listOf(
                com.remoteby.app.ui.theme.ThemeStyles.MD3 to stringResource(R.string.theme_md3_full),
                com.remoteby.app.ui.theme.ThemeStyles.FLUID to stringResource(R.string.theme_fluid_full),
                com.remoteby.app.ui.theme.ThemeStyles.CLASSIC to stringResource(R.string.theme_classic_full)
            ),
            selected = settings.themeStyle,
            onSelect = { scope.launch { repository.setThemeStyle(it) } },
            onDismiss = { showStyleDialog = false },
            footer = stringResource(R.string.theme_footer)
        )
    }

    if (showAboutDialog) {
        AboutDialog(
            version = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            onDismiss = { showAboutDialog = false }
        )
    }

    if (showUiModeDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_ui_mode),
            options = com.remoteby.app.ui.components.Responsive.modes.map { it to uiModeLabel(it) },
            selected = settings.uiMode,
            onSelect = { scope.launch { repository.setUiMode(it) } },
            onDismiss = { showUiModeDialog = false },
            footer = stringResource(R.string.settings_ui_mode_footer)
        )
    }

    if (showPhysicalInputDialog) {
        PhysicalInputDialog(
            onDismiss = { showPhysicalInputDialog = false },
            keyboardEnabled = settings.physicalKeyboard,
            gamepadEnabled = settings.physicalGamepad,
            onToggleKeyboard = { scope.launch { repository.setPhysicalKeyboard(it) } },
            onToggleGamepad = { scope.launch { repository.setPhysicalGamepad(it) } }
        )
    }

    if (showMcpDialog) {
        McpDialog(
            onDismiss = { showMcpDialog = false },
            settings = settings,
            repository = repository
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

    if (showRowsDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_terminal_rows),
            options = listOf(20, 30, 40, 60, 80, 120, 200).map {
                it to stringResource(R.string.settings_terminal_rows_value, it)
            },
            selected = settings.terminalRows,
            onSelect = { scope.launch { repository.setTerminalRows(it) } },
            onDismiss = { showRowsDialog = false },
            footer = stringResource(R.string.settings_terminal_rows_hint)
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

    if (showSplitRatioDialog) {
        SliderDialog(
            title = stringResource(R.string.settings_split_ratio),
            hint = stringResource(R.string.settings_split_ratio_hint),
            value = settings.sshSplitRatio,
            valueRange = 0.2f..0.8f,
            valueLabel = { "${(it * 100).toInt()}%" },
            onValueChange = { scope.launch { repository.setSshSplitRatio(it) } },
            onDismiss = { showSplitRatioDialog = false }
        )
    }

    if (showSshTimeoutDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_ssh_timeout),
            options = listOf(10, 15, 30, 60).map { it to stringResource(R.string.seconds, it) },
            selected = settings.sshTimeoutSec,
            onSelect = { scope.launch { repository.setSshTimeout(it) } },
            onDismiss = { showSshTimeoutDialog = false }
        )
    }

    if (showSshKeepAliveDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_ssh_keepalive),
            options = listOf(0, 15, 30, 60, 120).map { it to if (it == 0) stringResource(R.string.action_off) else stringResource(R.string.seconds, it) },
            selected = settings.sshKeepAliveSec,
            onSelect = { scope.launch { repository.setSshKeepAlive(it) } },
            onDismiss = { showSshKeepAliveDialog = false },
            footer = stringResource(R.string.ssh_keepalive_footer)
        )
    }

    if (showVncInputModeDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_vnc_input_mode),
            options = listOf(
                "mouse" to stringResource(R.string.vnc_mode_mouse),
                "touchpad" to stringResource(R.string.vnc_mode_touchpad),
                "click" to stringResource(R.string.vnc_mode_click_viewonly)
            ),
            selected = settings.vncInputMode,
            onSelect = { scope.launch { repository.setVncInputMode(it) } },
            onDismiss = { showVncInputModeDialog = false }
        )
    }

    if (showVncPointerSpeedDialog) {
        SliderDialog(
            title = stringResource(R.string.settings_vnc_pointer_speed),
            hint = stringResource(R.string.vnc_pointer_speed_hint),
            value = settings.vncPointerSpeed.toFloat(),
            valueRange = 25f..250f,
            valueLabel = { "${it.toInt()}%" },
            onValueChange = { scope.launch { repository.setVncPointerSpeed(it.toInt()) } },
            onDismiss = { showVncPointerSpeedDialog = false }
        )
    }

    if (showRdpInputModeDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_rdp_input_mode),
            options = listOf(
                "absolute" to stringResource(R.string.rdp_mode_absolute),
                "relative" to stringResource(R.string.rdp_mode_relative)
            ),
            selected = settings.rdpInputMode,
            onSelect = { scope.launch { repository.setRdpInputMode(it) } },
            onDismiss = { showRdpInputModeDialog = false }
        )
    }

    if (showRdpPointerSpeedDialog) {
        SliderDialog(
            title = stringResource(R.string.settings_rdp_pointer_speed),
            hint = stringResource(R.string.rdp_pointer_speed_hint),
            value = settings.rdpPointerSpeed.toFloat(),
            valueRange = 25f..250f,
            valueLabel = { "${it.toInt()}%" },
            onValueChange = { scope.launch { repository.setRdpPointerSpeed(it.toInt()) } },
            onDismiss = { showRdpPointerSpeedDialog = false }
        )
    }

    if (showStreamQualityDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_stream_quality_title),
            options = listOf(
                0 to stringResource(R.string.stream_q_low),
                1 to stringResource(R.string.stream_q_medium),
                2 to stringResource(R.string.stream_q_high)
            ),
            selected = settings.streamQuality,
            onSelect = { scope.launch { repository.setStreamQuality(it) } },
            onDismiss = { showStreamQualityDialog = false }
        )
    }

    if (showStreamFpsDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_stream_fps_title),
            options = listOf(0, 30, 60, 90, 120).map { fps ->
                fps to if (fps == 0) stringResource(R.string.follow_quality) else stringResource(R.string.fps_value, fps)
            },
            selected = settings.streamFps,
            onSelect = { scope.launch { repository.setStreamFps(it) } },
            onDismiss = { showStreamFpsDialog = false },
            footer = stringResource(R.string.stream_fps_footer)
        )
    }

    if (showStreamBitrateDialog) {
        SingleChoiceDialog(
            title = stringResource(R.string.settings_stream_bitrate_title),
            options = listOf(0, 2000, 4000, 8000, 15000, 30000).map { kbps ->
                kbps to if (kbps == 0) stringResource(R.string.follow_quality) else stringResource(R.string.kbps_value, kbps)
            },
            selected = settings.streamBitrateKbps,
            onSelect = { scope.launch { repository.setStreamBitrate(it) } },
            onDismiss = { showStreamBitrateDialog = false },
            footer = stringResource(R.string.stream_bitrate_footer)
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

    if (showGameKeysDialog) {
        GameKeyConfigDialog(
            initial = GameKeyPresets.parse(settings.gameKeyConfigJson),
            onSave = { config ->
                scope.launch {
                    repository.setGameKeyConfig(config)
                    showGameKeysDialog = false
                }
            },
            onDismiss = { showGameKeysDialog = false }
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

/**
 * 实体输入自检对话框：列出系统识别到的手柄/键盘，并实时回显按键/轴事件。
 * 没有设备时也能通过"注入测试"验证映射链路是否打通。
 */
@Composable
private fun PhysicalInputDialog(
    onDismiss: () -> Unit,
    keyboardEnabled: Boolean,
    gamepadEnabled: Boolean,
    onToggleKeyboard: (Boolean) -> Unit,
    onToggleGamepad: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val devices by PhysicalInputManager.devices.collectAsStateWithLifecycle(initialValue = emptyList())
    val echoes by PhysicalInputManager.echoes.collectAsStateWithLifecycle(initialValue = emptyList())
    androidx.compose.runtime.LaunchedEffect(Unit) { PhysicalInputManager.refreshDevices(context) }
    val recent = remember(echoes) { echoes.takeLast(8).asReversed() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.physical_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.physical_dialog_intro), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = keyboardEnabled, onCheckedChange = onToggleKeyboard)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.settings_physical_keyboard), style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = gamepadEnabled, onCheckedChange = onToggleGamepad)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.settings_physical_gamepad), style = MaterialTheme.typography.bodyMedium)
                }

                Text(stringResource(R.string.physical_dialog_devices, devices.size), style = MaterialTheme.typography.labelLarge)
                if (devices.isEmpty()) {
                    Text(stringResource(R.string.physical_dialog_no_device), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                } else {
                    devices.forEach { d ->
                        val tags = buildList {
                            if (d.gamepad) add(stringResource(R.string.physical_tag_pad))
                            if (d.keyboard) add(stringResource(R.string.physical_tag_keyboard))
                        }.joinToString("/")
                        Text("• ${d.name} [$tags]", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Text(stringResource(R.string.physical_dialog_events), style = MaterialTheme.typography.labelLarge)
                if (recent.isEmpty()) {
                    Text(stringResource(R.string.physical_dialog_no_event), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    recent.forEach { e ->
                        Text("${e.source} · ${e.name} · ${e.detail}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                PhysicalInputManager.refreshDevices(context)
                PhysicalInputManager.injectTest()
            }) { Text(stringResource(R.string.physical_dialog_test)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

/** 获取局域网 IPv4 地址（用于展示 MCP 访问地址）。 */
private fun localIpAddress(): String {
    try {
        val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val ni = interfaces.nextElement()
            if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
            val addrs = ni.inetAddresses
            while (addrs.hasMoreElements()) {
                val a = addrs.nextElement()
                if (!a.isLoopbackAddress && a is java.net.Inet4Address && a.isSiteLocalAddress) {
                    return a.hostAddress ?: ""
                }
            }
        }
    } catch (_: Exception) {}
    return "127.0.0.1"
}

/**
 * SSH MCP 服务控制面板：启停服务、端口/令牌配置、访问地址与客户端配置复制、
 * 活动会话管理。令牌首次进入时自动生成并持久化。
 */
@Composable
private fun McpDialog(
    onDismiss: () -> Unit,
    settings: AppSettings,
    repository: ConnectionRepository
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var token by remember { mutableStateOf(settings.mcpToken) }
    var portText by remember { mutableStateOf(settings.mcpPort.toString()) }
    var toast by remember { mutableStateOf("") }

    val running by McpRuntime.running.collectAsStateWithLifecycle()
    val sessionsVersion = remember { mutableStateOf(0) }
    val sessions = remember(sessionsVersion.value) { McpRuntime.sessionInfos() }
    val ip = remember { localIpAddress() }
    val url = "http://$ip:${portText.toIntOrNull() ?: settings.mcpPort}"

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (token.isBlank()) {
            val t = java.util.UUID.randomUUID().toString().replace("-", "") +
                java.util.UUID.randomUUID().toString().take(8)
            repository.setMcpToken(t)
            token = t
        }
        McpRuntime.commandTimeoutSec = settings.sshTimeoutSec
        McpRuntime.keepAliveSec = settings.sshKeepAliveSec
    }

    fun copy(text: String, label: String) {
        clipboard.setText(AnnotatedString(text))
        toast = label
    }

    val config = stringResource(R.string.mcp_config_template)
        .replace("HOSTPORT", "$ip:${portText.toIntOrNull() ?: settings.mcpPort}")
        .replace("TOKEN_PLACEHOLDER", token)
    val copiedLabel = stringResource(R.string.mcp_copied)
    val copyUrlLabel = stringResource(R.string.mcp_copy_url)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mcp_dialog_title)) },
        text = {
            androidx.compose.foundation.rememberScrollState().let { scroll ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 状态
                    Text(
                        text = stringResource(if (running) R.string.mcp_status_running else R.string.mcp_status_stopped),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 开关
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = settings.mcpEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { repository.setMcpEnabled(enabled) }
                            }
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.mcp_enable), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(stringResource(R.string.mcp_enable_desc), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)

                    // 端口
                    androidx.compose.material3.OutlinedTextField(
                        value = portText,
                        onValueChange = { v ->
                            portText = v.filter { it.isDigit() }.take(5)
                            v.toIntOrNull()?.let { scope.launch { repository.setMcpPort(it) } }
                        },
                        label = { Text(stringResource(R.string.mcp_port)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 访问地址
                    Text(stringResource(R.string.mcp_server_url), style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(url, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { copy(url, copiedLabel) }) {
                            Text(copyUrlLabel)
                        }
                    }

                    // 令牌
                    Text(stringResource(R.string.mcp_token), style = MaterialTheme.typography.labelLarge)
                    Text(token, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.mcp_token_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row {
                        TextButton(onClick = { copy(token, copiedLabel) }) {
                            Text(stringResource(R.string.mcp_copy_token))
                        }
                        TextButton(onClick = {
                            val t = java.util.UUID.randomUUID().toString().replace("-", "") +
                                java.util.UUID.randomUUID().toString().take(8)
                            scope.launch { repository.setMcpToken(t) }
                            token = t
                        }) {
                            Text(stringResource(R.string.mcp_regenerate_token))
                        }
                    }

                    // 客户端配置
                    Text(stringResource(R.string.mcp_client_config), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.mcp_client_config_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(config, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    TextButton(onClick = { copy(config, copiedLabel) }) {
                        Text(copyUrlLabel)
                    }

                    // 工具列表
                    Text(stringResource(R.string.mcp_tools_title), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.mcp_tools_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)

                    // 活动会话
                    Text(stringResource(R.string.mcp_sessions_title), style = MaterialTheme.typography.labelLarge)
                    if (sessions.isEmpty()) {
                        Text(stringResource(R.string.mcp_sessions_empty), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        sessions.forEach { s ->
                            Text("• ${s.name} (${s.username}@${s.host}:${s.port}) [${s.id}]",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            McpRuntime.disconnectAllSessions()
                            sessionsVersion.value++
                        }) { Text(stringResource(R.string.mcp_disconnect_all)) }
                    }

                    // 安全提示
                    Text(stringResource(R.string.mcp_security_note), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)

                    if (toast.isNotBlank()) {
                        Text(toast, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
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
private fun themeStyleLabel(style: String): String = when (style) {
    com.remoteby.app.ui.theme.ThemeStyles.FLUID -> stringResource(R.string.theme_fluid_short)
    com.remoteby.app.ui.theme.ThemeStyles.CLASSIC -> stringResource(R.string.theme_classic_short)
    else -> stringResource(R.string.theme_md3_short)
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

private fun vncInputModeLabel(mode: String): String = when (mode) {
    "touchpad" -> L10n.pick("画板滑动（画面即触摸板）", "Swipe canvas (screen as touchpad)")
    "click" -> L10n.pick("点击（指针由触摸板控制）", "Tap (pointer controlled by touchpad)")
    else -> L10n.pick("鼠标（点哪按哪）", "Mouse (tap to click)")
}

private fun rdpInputModeLabel(mode: String): String = when (mode) {
    "relative" -> L10n.pick("画板滑动（画面即触摸板）", "Swipe canvas (screen as touchpad)")
    else -> L10n.pick("点按（点哪按哪）", "Tap (tap to click)")
}

private fun streamQualityLabel(value: Int): String = when (value) {
    0 -> L10n.pick("低（720P/30）", "Low (720P/30)")
    2 -> L10n.pick("高（1080P/60 高码率）", "High (1080P/60 high bitrate)")
    else -> L10n.pick("中（1080P/60）", "Medium (1080P/60)")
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

@Composable
private fun uiModeLabel(mode: String): String = when (mode) {
    com.remoteby.app.ui.components.Responsive.MODE_PHONE -> stringResource(R.string.settings_ui_mode_phone)
    com.remoteby.app.ui.components.Responsive.MODE_TABLET -> stringResource(R.string.settings_ui_mode_tablet)
    else -> stringResource(R.string.settings_ui_mode_auto)
}

private fun updateSourceLabel(id: String): String = when (id) {
    "gitee" -> "Gitee"
    else -> "GitHub"
}

/** 关于弹窗：点击「关于」条目后展示当前版本的软件详细说明（内容随版本更新）。 */
@Composable
private fun AboutDialog(
    version: String,
    versionCode: Int,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_dialog_title)) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                item {
                    Text(
                        stringResource(R.string.about_dialog_version, version, versionCode),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.about_dialog_intro), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                }
                item { AboutSection(stringResource(R.string.about_dialog_section_vnc), stringResource(R.string.about_dialog_vnc)) }
                item { AboutSection(stringResource(R.string.about_dialog_section_rdp), stringResource(R.string.about_dialog_rdp)) }
                item { AboutSection(stringResource(R.string.about_dialog_section_ssh), stringResource(R.string.about_dialog_ssh)) }
                item { AboutSection(stringResource(R.string.about_dialog_section_stream), stringResource(R.string.about_dialog_stream)) }
                item { AboutSection(stringResource(R.string.about_dialog_section_features), stringResource(R.string.about_dialog_features)) }
                item {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.about_dialog_license), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.about_dialog_ai), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
private fun AboutSection(title: String, body: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(2.dp))
        Text(body, style = MaterialTheme.typography.bodySmall)
    }
}
