package com.remoteby.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.R
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.data.ConnectionType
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
    onSettings: () -> Unit
) {
    val connections by repository.connections.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ConnectionProfile?>(null) }

    val vncList = connections.filter { it.type == ConnectionType.VNC }
    val sshList = connections.filter { it.type == ConnectionType.SSH }
    val rdpList = connections.filter { it.type == ConnectionType.RDP }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "RemoteBy",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings))
                    }
                }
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
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                SectionHeader(stringResource(R.string.section_vnc), Icons.Default.Computer, VncBlue)
            }
            if (vncList.isEmpty()) {
                item { EmptyHint(stringResource(R.string.vnc_list_empty)) }
            }
            items(vncList, key = { it.id }) { profile ->
                ConnectionCard(
                    profile = profile,
                    onClick = { onOpenVnc(profile.id) },
                    onEdit = { editing = profile; showEditor = true },
                    onDelete = { scope.launch { repository.delete(profile.id) } }
                )
            }

            item {
                SectionHeader(stringResource(R.string.section_ssh), Icons.Default.Terminal, SshTeal)
            }
            if (sshList.isEmpty()) {
                item { EmptyHint(stringResource(R.string.ssh_list_empty)) }
            }
            items(sshList, key = { it.id }) { profile ->
                ConnectionCard(
                    profile = profile,
                    onClick = { onOpenSsh(profile.id) },
                    onEdit = { editing = profile; showEditor = true },
                    onDelete = { scope.launch { repository.delete(profile.id) } }
                )
            }

            item {
                SectionHeader("远程桌面 (RDP)", Icons.Default.DesktopWindows, androidx.compose.ui.graphics.Color(0xFF7B1FA2))
            }
            if (rdpList.isEmpty()) {
                item { EmptyHint("暂无 RDP 连接，点击 + 添加") }
            }
            items(rdpList, key = { it.id }) { profile ->
                ConnectionCard(
                    profile = profile,
                    onClick = { onOpenRdp(profile.id) },
                    onEdit = { editing = profile; showEditor = true },
                    onDelete = { scope.launch { repository.delete(profile.id) } }
                )
            }
        }
    }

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
