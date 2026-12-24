package com.anychat.app.nativeui

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.BackupSection
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember

private data class SettingDestination(val route: String, val title: Int, val description: Int, val icon: ImageVector)

internal fun assistantRoleIntent(context: Context): Intent {
    val role = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java)?.let { manager ->
        if (manager.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !manager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            manager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
        } else null
    } else null
    return role ?: Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
}

@Composable
internal fun SettingsHub(bottomSpace: Dp, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val items = listOf(
        SettingDestination("providers", R.string.provider_settings, R.string.settings_providers_summary, Icons.Default.Settings),
        SettingDestination("chat_settings", R.string.chat_settings, R.string.chat_settings_summary, Icons.Default.Notifications),
        SettingDestination("voice_settings", R.string.voice_settings, R.string.voice_provider_detail, Icons.Default.PlayArrow),
        SettingDestination("appearance", R.string.appearance, R.string.settings_appearance_summary, Icons.Default.FavoriteBorder),
        SettingDestination("agent", R.string.agent_tools, R.string.settings_agent_summary, Icons.Default.Settings),
        SettingDestination("usage", R.string.usage_title, R.string.usage_settings_summary, Icons.Default.Info),
        SettingDestination("backup", R.string.backup_migration, R.string.settings_backup_summary, Icons.Default.List),
        SettingDestination("about", R.string.anychat_about, R.string.anychat_about_summary, Icons.Default.Info),
        SettingDestination("setup", R.string.setup_retake, R.string.setup_retake_detail, Icons.Default.Star),
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomSpace),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            Surface(onClick = { onOpen(item.route) }, color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(44.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(item.icon, null) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(item.title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(item.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        listOf("profiles" to R.string.assistant_profiles, "projects" to R.string.projects, "tasks" to R.string.tasks).forEach { (route, label) ->
            ListItem(headlineContent = { Text(stringResource(label)) }, modifier = Modifier.fillMaxWidth(),
                trailingContent = { IconButton(onClick = { onOpen(route) }) { Icon(Icons.Default.ArrowForward, stringResource(label)) } })
        }
        TextButton(onClick = {
            runCatching { roleRequest.launch(assistantRoleIntent(context)) }
        }) { Text(stringResource(R.string.system_assistant)) }
    }
}

@Composable
internal fun BackupMigrationScreen(model: ConversationViewModel, onPreview: (() -> Unit)?) {
    val state by model.legacyImport.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val exporting by model.backupExport.collectAsStateWithLifecycle()
    val preview by model.backupPreview.collectAsStateWithLifecycle()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri -> uri?.let(model::exportWorkspaceBackup) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(model::importLegacyBackup) }
    val importing = state.state == ImportState.LOADING
    val writing = exporting == ImportState.LOADING
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_export_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.backup_export_description), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { exportLauncher.launch("AnyChat-workspace.anychat.gz") }, enabled = !busy && !importing && !writing, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.backup_export_title))
                }
                if (writing) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(stringResource(R.string.backup_export_progress)) }
                if (exporting == ImportState.SUCCESS) Text(stringResource(R.string.backup_export_success), color = MaterialTheme.colorScheme.primary)
                if (exporting == ImportState.FAILED) Text(stringResource(R.string.save_failed), color = MaterialTheme.colorScheme.error)
            }
        }
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.restore_legacy_backup), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.restore_legacy_description), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { launcher.launch(arrayOf("*/*")) }, enabled = !busy && !importing && !writing, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.restore_legacy_backup))
                }
                if (importing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.restore_legacy_progress), style = MaterialTheme.typography.bodySmall)
                }
                val message = when (state.state) {
                    ImportState.SUCCESS -> stringResource(R.string.restore_legacy_success, state.result?.conversations ?: 0)
                    ImportState.DUPLICATE -> stringResource(R.string.import_duplicate)
                    ImportState.FAILED -> stringResource(R.string.import_failed)
                    else -> null
                }
                if (message != null) Text(message, color = if (state.state == ImportState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                if ((state.result?.missingAttachments ?: 0) > 0) Text(stringResource(R.string.restore_missing_attachments, state.result!!.missingAttachments),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (onPreview != null) FilledTonalButton(onClick = onPreview, enabled = !importing && !busy && !writing, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.imported_history))
        }
    }
    preview?.let { backup ->
        val available = remember(backup.digest) { backup.counts.filterValues { it > 0 }.keys.toSet() }
        var choices by remember(backup.digest) { mutableStateOf(available) }
        AlertDialog(onDismissRequest = model::dismissBackupPreview, title = { Text(stringResource(R.string.backup_preview_title)) },
            text = { Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.backup_preview_detail), style = MaterialTheme.typography.bodyMedium)
                BackupSection.entries.forEach { section ->
                    val count = backup.counts[section] ?: 0
                    if (count > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = section in choices, onCheckedChange = { checked -> choices = if (checked) choices + section else choices - section })
                        val title = stringResource(when (section) {
                            BackupSection.CHATS -> R.string.history_chats
                            BackupSection.PROJECTS -> R.string.projects
                            BackupSection.PROFILES -> R.string.assistant_profiles
                            BackupSection.SKILLS -> R.string.backup_section_skills
                            BackupSection.USAGE -> R.string.usage_title
                        })
                        Text(stringResource(R.string.backup_preview_count, title, count))
                    }
                }
            } },
            confirmButton = { Button(onClick = { model.restorePreviewedBackup(if (choices == available) BackupSection.entries.toSet() else choices) }, enabled = choices.isNotEmpty() && !busy && !importing && !writing) {
                Text(stringResource(R.string.backup_import_selected))
            } },
            dismissButton = { TextButton(onClick = model::dismissBackupPreview) { Text(stringResource(R.string.cancel)) } })
    }
}
