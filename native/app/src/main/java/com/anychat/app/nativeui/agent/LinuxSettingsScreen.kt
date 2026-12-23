package com.anychat.app.nativeui.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.ConversationViewModel
import com.anychat.app.nativeui.R

@Composable
internal fun LinuxSettingsScreen(model: ConversationViewModel) {
    val config by model.agentPreferences.collectAsStateWithLifecycle()
    val state by model.linuxState.collectAsStateWithLifecycle()
    val progress by model.linuxProgress.collectAsStateWithLifecycle()
    val busy = state.working || progress.stage.isNotBlank()
    var confirmation by remember { mutableStateOf<String?>(null) }
    var rootWarning by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.inspectLinux() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.linux_environment), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(config.linuxDistro == "alpine", { model.configureLinux(distro = "alpine") }, enabled = !busy, label = { Text("Alpine") })
                    FilterChip(config.linuxDistro == "debian", { model.configureLinux(distro = "debian") }, enabled = !busy, label = { Text("Debian") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(config.linuxBackend == "proot", { model.configureLinux(backend = "proot") }, enabled = !busy, label = { Text("PRoot") })
                    FilterChip(config.linuxBackend == "chroot", { model.configureLinux(backend = "chroot") }, enabled = !busy, label = { Text("Chroot") })
                }
                Text(stringResource(if (state.installed) R.string.linux_installed else R.string.linux_not_installed),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.size?.let { Text(stringResource(R.string.linux_size, it / (1024 * 1024)), style = MaterialTheme.typography.labelMedium) }
                if (busy) {
                    val total = progress.total
                    if (total != null && total > 0) LinearProgressIndicator(progress = { (progress.bytes.toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(when (progress.stage) {
                        "download" -> R.string.linux_downloading
                        "extract" -> R.string.linux_extracting
                        else -> R.string.linux_working
                    }), style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { if (state.installed) confirmation = "reinstall" else model.linuxAction("install") }, enabled = !busy) {
                        Text(stringResource(if (state.installed) R.string.linux_reinstall else R.string.linux_install))
                    }
                    if (state.installed) OutlinedButton(onClick = { confirmation = "remove" }, enabled = !busy) { Text(stringResource(R.string.linux_remove)) }
                }
                if (state.output.isNotBlank()) Text(state.output.take(1800), style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.linux_shell_access), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.linux_shell_enabled), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.linux_confirm_commands), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(config.shellEnabled, { model.configureLinux(shell = it) }, enabled = !busy)
                }
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("ROOT · Android", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.root_shell_description), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(config.rootShellEnabled, { if (it) rootWarning = true else model.configureLinux(rootShell = false) }, enabled = !busy)
                    }
                }
            }
        }
    }
    confirmation?.let { action ->
        AlertDialog(onDismissRequest = { confirmation = null },
            title = { Text(stringResource(if (action == "remove") R.string.linux_remove else R.string.linux_reinstall)) },
            text = { Text(stringResource(R.string.linux_remove_warning)) },
            confirmButton = { TextButton(onClick = { confirmation = null; model.linuxAction(action) }) { Text(stringResource(R.string.approve_tool)) } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (rootWarning) AlertDialog(onDismissRequest = { rootWarning = false },
        title = { Text("ROOT · Android") }, text = { Text(stringResource(R.string.root_shell_warning)) },
        confirmButton = { Button(onClick = { rootWarning = false; model.configureLinux(rootShell = true) }) { Text(stringResource(R.string.approve_tool)) } },
        dismissButton = { TextButton(onClick = { rootWarning = false }) { Text(stringResource(R.string.cancel)) } })
}
