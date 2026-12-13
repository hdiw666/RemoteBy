package com.remoteby.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.remoteby.app.R
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionType

@Composable
fun ConnectionEditorDialog(
    initial: ConnectionProfile?,
    sshProfiles: List<ConnectionProfile> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (ConnectionProfile) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: ConnectionType.VNC) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember {
        mutableStateOf((initial?.port ?: if (type == ConnectionType.VNC) 5900 else 22).toString())
    }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: "") }
    var useKey by remember { mutableStateOf(initial?.usePrivateKey ?: false) }
    var keyContent by remember { mutableStateOf(initial?.privateKeyContent ?: "") }
    var viaSshId by remember { mutableStateOf(initial?.viaSshId ?: "") }

    fun buildProfile(): ConnectionProfile {
        val p = when (type) {
            ConnectionType.VNC -> ConnectionProfile.vnc(
                name = name.ifBlank { host },
                host = host,
                port = port.toIntOrNull() ?: 5900,
                password = password,
                viaSshId = viaSshId
            )

            ConnectionType.SSH -> ConnectionProfile.ssh(
                name = name.ifBlank { host },
                host = host,
                port = port.toIntOrNull() ?: 22,
                username = username,
                password = password,
                privateKey = if (useKey) keyContent else ""
            )

            ConnectionType.RDP -> ConnectionProfile.rdp(
                name = name.ifBlank { host },
                host = host,
                port = port.toIntOrNull() ?: 3389,
                username = username,
                password = password
            )

            ConnectionType.STREAM -> ConnectionProfile.stream(
                name = name.ifBlank { host },
                host = host,
                port = port.toIntOrNull() ?: 47989
            )
        }
        return if (initial != null) p.copy(id = initial.id, createdAt = initial.createdAt) else p
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.editor_new else R.string.editor_edit)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.editor_type), style = MaterialTheme.typography.labelLarge)
                Row {
                    FilterChip(
                        selected = type == ConnectionType.VNC,
                        onClick = {
                            type = ConnectionType.VNC
                            if (port == "22") port = "5900"
                        },
                        label = { Text("VNC") }
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    FilterChip(
                        selected = type == ConnectionType.SSH,
                        onClick = {
                            type = ConnectionType.SSH
                            if (port == "5900" || port == "3389") port = "22"
                        },
                        label = { Text("SSH") }
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    FilterChip(
                        selected = type == ConnectionType.RDP,
                        onClick = {
                            type = ConnectionType.RDP
                            if (port == "5900" || port == "22") port = "3389"
                        },
                        label = { Text("RDP") }
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    FilterChip(
                        selected = type == ConnectionType.STREAM,
                        onClick = {
                            type = ConnectionType.STREAM
                            if (port == "5900" || port == "22" || port == "3389") port = "47989"
                        },
                        label = { Text(stringResource(R.string.editor_type_stream)) }
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.hint_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text(stringResource(R.string.hint_host)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text(stringResource(R.string.hint_port)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.45f)
                    )
                }

                if (type == ConnectionType.SSH || type == ConnectionType.RDP) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.hint_username)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (type == ConnectionType.STREAM) {
                    Text(
                        stringResource(R.string.editor_stream_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = {
                            Text(stringResource(when (type) {
                                ConnectionType.VNC -> R.string.editor_vnc_password
                                ConnectionType.RDP -> R.string.editor_rdp_password
                                else -> R.string.editor_ssh_password
                            }))
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (type == ConnectionType.VNC) {
                    var tunnelExpanded by remember { mutableStateOf(false) }
                    Text(stringResource(R.string.editor_via_ssh), style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.layout.Box {
                        OutlinedTextField(
                            value = sshProfiles.find { it.id == viaSshId }?.name
                                ?: stringResource(R.string.editor_via_ssh_none),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.editor_via_ssh)) },
                            trailingIcon = {
                                IconButton(onClick = { tunnelExpanded = true }) {
                                    androidx.compose.material3.Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = null
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        androidx.compose.material3.DropdownMenu(
                            expanded = tunnelExpanded,
                            onDismissRequest = { tunnelExpanded = false },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(stringResource(R.string.editor_via_ssh_none)) },
                                onClick = { viaSshId = ""; tunnelExpanded = false }
                            )
                            sshProfiles.forEach { sp ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("${sp.name} (${sp.username}@${sp.host})") },
                                    onClick = { viaSshId = sp.id; tunnelExpanded = false }
                                )
                            }
                        }
                    }
                }

                if (type == ConnectionType.SSH) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.editor_use_key), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.weight(1f))
                        Switch(checked = useKey, onCheckedChange = { useKey = it })
                    }
                    if (useKey) {
                        OutlinedTextField(
                            value = keyContent,
                            onValueChange = { keyContent = it },
                            label = { Text(stringResource(R.string.editor_key_content)) },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(buildProfile()) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
