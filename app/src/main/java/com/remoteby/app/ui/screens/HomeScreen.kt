package com.remoteby.app.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.R
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.data.ConnectionType
import com.remoteby.app.vnc.VncDiscovery
import com.remoteby.app.ui.components.Responsive
import com.remoteby.app.ui.theme.SshTeal
import com.remoteby.app.ui.theme.VncBlue
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repository: ConnectionRepository,
    onOpenVnc: (String) -> Unit,
    onOpenSsh: (String) -> Unit,
    onOpenRdp: (String) -> Unit,
    onOpenStream: (String) -> Unit,
    onSettings: () -> Unit
) {
    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = com.remoteby.app.data.AppSettings())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ConnectionProfile?>(null) }
    // 分类标签：0=全部 1=VNC 2=SSH 3=RDP 4=串流，滑动切换与 Tab 联动
    val pagerState = rememberPagerState(pageCount = { 5 })
    val filter = pagerState.currentPage

    // 附近 VNC 设备发现（mDNS）
    val discovered by VncDiscovery.servers.collectAsStateWithLifecycle()
    val discovering by VncDiscovery.isRunning.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        onDispose { VncDiscovery.stop() }
    }

    val vncList = connections.filter { it.type == ConnectionType.VNC }
    val sshList = connections.filter { it.type == ConnectionType.SSH }
    val rdpList = connections.filter { it.type == ConnectionType.RDP }
    val streamList = connections.filter { it.type == ConnectionType.STREAM }

    val wide = Responsive.isWideScreen(settings.uiMode)
    Row(modifier = Modifier.fillMaxSize()) {
        // 平板 / 大屏横屏：底部导航改为左侧常驻 rail，横向空间留给连接卡片
        if (wide) {
            NavigationRail(
                header = {
                    Icon(
                        Icons.Default.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 12.dp).size(28.dp)
                    )
                }
            ) {
                NavigationRailItem(
                    selected = true,
                    onClick = {},
                    icon = { Icon(Icons.Default.Link, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_connections)) }
                )
                NavigationRailItem(
                    selected = false,
                    onClick = onSettings,
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) }
                )
            }
        }
        Scaffold(
            modifier = Modifier.weight(1f),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            "RemoteBy",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    },
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { editing = null; showEditor = true },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_add)) }
                )
            },
            bottomBar = {
                if (!wide) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = true,
                            onClick = {},
                            icon = { Icon(Icons.Default.Link, contentDescription = null) },
                            label = { Text(stringResource(R.string.nav_connections)) }
                        )
                        NavigationBarItem(
                            selected = false,
                            onClick = onSettings,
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
        ) {
            // 分类标签页：点击切换 + 左右滑动切换
            val tabs = listOf(
                stringResource(R.string.filter_all),
                stringResource(R.string.filter_vnc),
                stringResource(R.string.filter_ssh),
                stringResource(R.string.filter_rdp),
                stringResource(R.string.filter_stream)
            )
            TabRow(selectedTabIndex = filter) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = filter == index,
                        onClick = { scope.launch { pagerState.animateScrollToPage(index) } },
                        text = { Text(title) }
                    )
                }
            }

            // beyondBoundsPageCount 预建相邻页，避免快速滑动时空白页导致 fling 计算异常；
            // 用较硬的 snap 动画，防止惯性把目标页"滑过头"到相反方向（SSH/RDP 间尤为明显）。
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    snapAnimationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            ) { page ->
                if (wide) {
                    // 平板 / 大屏横屏：自适应网格，卡片多列铺开，标题与发现卡跨满整行
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 320.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        gridItems(
                            page = page, discoveryRunning = discovering, discovered = discovered,
                            vncList = vncList, sshList = sshList, rdpList = rdpList, streamList = streamList,
                            onToggleDiscovery = { if (discovering) VncDiscovery.stop() else VncDiscovery.start(context) },
                            onAddDiscovered = { srv ->
                                val existing = vncList.find { it.host == srv.host && it.port == srv.port }
                                if (existing != null) {
                                    onOpenVnc(existing.id)
                                } else {
                                    val id = java.util.UUID.randomUUID().toString()
                                    scope.launch {
                                        repository.save(
                                            ConnectionProfile.vnc(name = srv.name, host = srv.host, port = srv.port).copy(id = id)
                                        )
                                        onOpenVnc(id)
                                    }
                                }
                            },
                            onOpenVnc = onOpenVnc, onOpenSsh = onOpenSsh, onOpenRdp = onOpenRdp, onOpenStream = onOpenStream,
                            onEdit = { editing = it; showEditor = true },
                            onDelete = { scope.launch { repository.delete(it.id) } }
                        )
                    }
                } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 附近设备发现（mDNS）：全部 / VNC 页显示
                    if (page == 0 || page == 1) item {
                        DiscoveryCard(
                            running = discovering,
                            servers = discovered,
                            onToggle = {
                                if (discovering) VncDiscovery.stop() else VncDiscovery.start(context)
                            },
                            onAdd = { srv ->
                                val existing = vncList.find { it.host == srv.host && it.port == srv.port }
                                if (existing != null) {
                                    onOpenVnc(existing.id)
                                } else {
                                    val id = java.util.UUID.randomUUID().toString()
                                    scope.launch {
                                        repository.save(
                                            ConnectionProfile.vnc(
                                                name = srv.name,
                                                host = srv.host,
                                                port = srv.port
                                            ).copy(id = id)
                                        )
                                        onOpenVnc(id)
                                    }
                                }
                            }
                        )
                    }

                    // VNC
                    if (page == 0 || page == 1) {
                        item { SectionHeader(stringResource(R.string.section_vnc), Icons.Default.Computer, VncBlue) }
                        if (vncList.isEmpty()) item { EmptyHint(stringResource(R.string.vnc_list_empty)) }
                        items(vncList, key = { it.id }) { profile ->
                            ConnectionCard(profile, { onOpenVnc(profile.id) },
                                { editing = profile; showEditor = true },
                                { scope.launch { repository.delete(profile.id) } })
                        }
                    }

                    // SSH
                    if (page == 0 || page == 2) {
                        item { SectionHeader(stringResource(R.string.section_ssh), Icons.Default.Terminal, SshTeal) }
                        if (sshList.isEmpty()) item { EmptyHint(stringResource(R.string.ssh_list_empty)) }
                        items(sshList, key = { it.id }) { profile ->
                            ConnectionCard(profile, { onOpenSsh(profile.id) },
                                { editing = profile; showEditor = true },
                                { scope.launch { repository.delete(profile.id) } })
                        }
                    }

                    // RDP
                    if (page == 0 || page == 3) {
                        item { SectionHeader(stringResource(R.string.section_rdp), Icons.Default.DesktopWindows, androidx.compose.ui.graphics.Color(0xFF7B1FA2)) }
                        if (rdpList.isEmpty()) item { EmptyHint(stringResource(R.string.rdp_list_empty)) }
                        items(rdpList, key = { it.id }) { profile ->
                            ConnectionCard(profile, { onOpenRdp(profile.id) },
                                { editing = profile; showEditor = true },
                                { scope.launch { repository.delete(profile.id) } })
                        }
                    }

                    // 串流 (Moonlight/Sunshine)
                    if (page == 0 || page == 4) {
                        item { SectionHeader(stringResource(R.string.section_stream), Icons.Default.PlayArrow, androidx.compose.ui.graphics.Color(0xFFEF6C00)) }
                        if (streamList.isEmpty()) item { EmptyHint(stringResource(R.string.stream_list_empty)) }
                        items(streamList, key = { it.id }) { profile ->
                            ConnectionCard(profile, { onOpenStream(profile.id) },
                                { editing = profile; showEditor = true },
                                { scope.launch { repository.delete(profile.id) } })
                        }
                    }
                }
                } // else 窄屏 LazyColumn
            }
        }
        } // Scaffold content
    } // Row

    if (showEditor) {
        ConnectionEditorDialog(
            initial = editing,
            sshProfiles = sshList,
            onDismiss = { showEditor = false },
            onSave = { profile ->
                scope.launch {
                    repository.save(profile)
                    showEditor = false
                }
            }
        )
    }
}

/** 宽屏网格布局用的条目集合：标题/发现卡跨满整行，连接卡片按自适应列排布。 */
private fun androidx.compose.foundation.lazy.grid.LazyGridScope.gridItems(
    page: Int,
    discoveryRunning: Boolean,
    discovered: List<VncDiscovery.DiscoveredServer>,
    vncList: List<ConnectionProfile>,
    sshList: List<ConnectionProfile>,
    rdpList: List<ConnectionProfile>,
    streamList: List<ConnectionProfile>,
    onToggleDiscovery: () -> Unit,
    onAddDiscovered: (VncDiscovery.DiscoveredServer) -> Unit,
    onOpenVnc: (String) -> Unit,
    onOpenSsh: (String) -> Unit,
    onOpenRdp: (String) -> Unit,
    onOpenStream: (String) -> Unit,
    onEdit: (ConnectionProfile) -> Unit,
    onDelete: (ConnectionProfile) -> Unit
) {
    if (page == 0 || page == 1) item(span = { GridItemSpan(maxLineSpan) }) {
        DiscoveryCard(
            running = discoveryRunning,
            servers = discovered,
            onToggle = onToggleDiscovery,
            onAdd = onAddDiscovered
        )
    }
    if (page == 0 || page == 1) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.section_vnc), Icons.Default.Computer, VncBlue) }
        if (vncList.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyHint(stringResource(R.string.vnc_list_empty)) }
        items(vncList, key = { it.id }) { profile ->
            ConnectionCard(profile, { onOpenVnc(profile.id) }, { onEdit(profile) }, { onDelete(profile) })
        }
    }
    if (page == 0 || page == 2) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.section_ssh), Icons.Default.Terminal, SshTeal) }
        if (sshList.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyHint(stringResource(R.string.ssh_list_empty)) }
        items(sshList, key = { it.id }) { profile ->
            ConnectionCard(profile, { onOpenSsh(profile.id) }, { onEdit(profile) }, { onDelete(profile) })
        }
    }
    if (page == 0 || page == 3) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.section_rdp), Icons.Default.DesktopWindows, androidx.compose.ui.graphics.Color(0xFF7B1FA2)) }
        if (rdpList.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyHint(stringResource(R.string.rdp_list_empty)) }
        items(rdpList, key = { it.id }) { profile ->
            ConnectionCard(profile, { onOpenRdp(profile.id) }, { onEdit(profile) }, { onDelete(profile) })
        }
    }
    if (page == 0 || page == 4) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.section_stream), Icons.Default.PlayArrow, androidx.compose.ui.graphics.Color(0xFFEF6C00)) }
        if (streamList.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyHint(stringResource(R.string.stream_list_empty)) }
        items(streamList, key = { it.id }) { profile ->
            ConnectionCard(profile, { onOpenStream(profile.id) }, { onEdit(profile) }, { onDelete(profile) })
        }
    }
}

@Composable
private fun SectionHeader(title: String, icon: ImageVector, tint: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp)
        )
    }
}

@Composable
private fun DiscoveryCard(
    running: Boolean,
    servers: List<VncDiscovery.DiscoveredServer>,
    onToggle: () -> Unit,
    onAdd: (VncDiscovery.DiscoveredServer) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = VncBlue,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    stringResource(R.string.discovery_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 8.dp).weight(1f)
                )
                FilledTonalButton(onClick = onToggle) {
                    Icon(
                        if (running) Icons.Default.Refresh else Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        stringResource(if (running) R.string.discovery_stop else R.string.discovery_start),
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
            if (running && servers.isEmpty()) {
                Text(
                    stringResource(R.string.discovery_searching),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
            servers.forEach { srv ->
                ListItem(
                    headlineContent = { Text(srv.name) },
                    supportingContent = { Text("${srv.host}:${srv.port}") },
                    leadingContent = {
                        Icon(Icons.Default.Computer, contentDescription = null, tint = VncBlue)
                    },
                    trailingContent = {
                        FilledTonalButton(onClick = { onAdd(srv) }) {
                            Text(stringResource(R.string.discovery_add))
                        }
                    },
                    modifier = Modifier.clickable { onAdd(srv) }
                )
            }
            if (!running && servers.isNotEmpty()) {
                Text(
                    stringResource(R.string.discovery_tip),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun ConnectionCard(
    profile: ConnectionProfile,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val tint = when (profile.type) {
        ConnectionType.VNC -> VncBlue
        ConnectionType.RDP -> androidx.compose.ui.graphics.Color(0xFF7B1FA2)
        ConnectionType.STREAM -> androidx.compose.ui.graphics.Color(0xFFEF6C00)
        else -> SshTeal
    }
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        ListItem(
            headlineContent = {
                Text(profile.name, style = MaterialTheme.typography.titleMedium)
            },
            supportingContent = {
                Text("${profile.host}:${profile.port}", style = MaterialTheme.typography.bodyMedium)
            },
            leadingContent = {
                Icon(
                    when (profile.type) {
                        ConnectionType.VNC -> Icons.Default.Computer
                        ConnectionType.RDP -> Icons.Default.DesktopWindows
                        ConnectionType.STREAM -> Icons.Default.PlayArrow
                        else -> Icons.Default.Terminal
                    },
                    contentDescription = null,
                    tint = tint
                )
            },
            trailingContent = {
                androidx.compose.foundation.layout.Row {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.cd_edit))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cd_delete))
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                }
            }
        )
    }
}
