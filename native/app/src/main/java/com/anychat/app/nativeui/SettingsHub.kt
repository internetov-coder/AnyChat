package com.anychat.app.nativeui

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.anychat.app.nativeui.data.BackupSection
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember

private data class SettingDestination(
    val route: String, val title: Int, val icon: ImageVector, val description: Int? = null, val topics: List<Int> = emptyList(),
)

private data class SettingsGroup(val title: Int, val entries: List<SettingDestination>)
private data class SettingsMatch(val destination: SettingDestination, val title: Int, val path: Int, val score: Int)

private val settingsGroups = listOf(
    SettingsGroup(R.string.settings_group_workspace, listOf(
        SettingDestination("providers", R.string.provider_settings, Icons.Default.Settings, R.string.settings_providers_summary,
            listOf(R.string.select_model, R.string.api_key, R.string.add_provider)),
        SettingDestination("profiles", R.string.assistant_profiles, Icons.Default.Person, R.string.settings_profiles_summary,
            listOf(R.string.profile_memory, R.string.profile_default_new_chat, R.string.profile_model_settings)),
        SettingDestination("projects", R.string.projects, Icons.Default.List),
    )),
    SettingsGroup(R.string.settings_group_experience, listOf(
        SettingDestination("setup", R.string.setup_retake, Icons.Default.Star, R.string.setup_retake_detail, listOf(R.string.setup_mode_title)),
        SettingDestination("appearance", R.string.appearance, Icons.Default.FavoriteBorder, R.string.settings_appearance_summary,
            listOf(R.string.theme, R.string.accent_color, R.string.dynamic_colors, R.string.app_language, R.string.appearance_haptics)),
        SettingDestination("chat_settings", R.string.chat_settings, Icons.Default.Notifications, R.string.chat_settings_summary,
            listOf(R.string.chat_header_style, R.string.chat_context_display, R.string.response_notifications, R.string.swipe_start, R.string.swipe_end, R.string.trash_auto_empty)),
        SettingDestination("floating", R.string.settings_overlay, Icons.Default.Star, R.string.settings_overlay_summary,
            listOf(R.string.overlay_panel, R.string.floating_hint)),
        SettingDestination("voice_settings", R.string.voice_settings, Icons.Default.PlayArrow, R.string.voice_provider_detail,
            listOf(R.string.voice_input, R.string.voice_preview, R.string.voice_auto_title)),
    )),
    SettingsGroup(R.string.agent_tools, listOf(
        SettingDestination("agent", R.string.agent_tools, Icons.Default.Build, R.string.settings_agent_summary,
            listOf(R.string.search_provider, R.string.skills, R.string.mcp_servers, R.string.workspace_select)),
        SettingDestination("assistant", R.string.assistant_settings_title, Icons.Default.Settings, R.string.setup_assistant_detail,
            listOf(R.string.assistant_settings_layout, R.string.assistant_settings_glow_title, R.string.assistant_settings_lock_title)),
        SettingDestination("tasks", R.string.tasks, Icons.Default.DateRange),
        SettingDestination("system_assistant", R.string.system_assistant, Icons.Default.Phone, R.string.setup_assistant_detail),
    )),
    SettingsGroup(R.string.settings_group_data, listOf(
        SettingDestination("usage", R.string.usage_title, Icons.Default.Info, R.string.usage_settings_summary),
        SettingDestination("backup", R.string.backup_migration, Icons.Default.List, R.string.settings_backup_summary,
            listOf(R.string.backup_export_title, R.string.restore_legacy_backup)),
        SettingDestination("about", R.string.anychat_about, Icons.Default.Info, R.string.anychat_about_summary),
    )),
)

internal fun openAssistantRole(context: Context): Boolean {
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= 29) {
            val manager = context.getSystemService(RoleManager::class.java)
            if (manager?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true && !manager.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                runCatching { manager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT) }.getOrNull()?.let(::add)
            }
        }
        add(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (intent in candidates) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
    }
    return false
}

@Composable
internal fun SettingsHub(bottomSpace: Dp, query: String, onQuery: (String) -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    var pendingOverlay by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (pendingOverlay && FloatingAssistant.allowed(context)) {
            pendingOverlay = false
            FloatingAssistant.show(context)
        }
    }
    val listState = rememberLazyListState()
    val searching = query.isNotBlank()
    LaunchedEffect(searching) { if (searching) listState.scrollToItem(0) }
    val matches = remember(query, resources, configuration) {
        val words = query.lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        if (words.isEmpty()) emptyList() else settingsGroups.flatMap { group ->
            group.entries.flatMap { entry ->
                val destination = resources.getString(entry.title).lowercase()
                val description = entry.description?.let { resources.getString(it) }.orEmpty().lowercase()
                val section = resources.getString(group.title).lowercase()
                (listOf(entry.title) + entry.topics).mapNotNull { title ->
                    val label = resources.getString(title).lowercase()
                    val isPage = title == entry.title
                    val haystack = if (isPage) "$label $description $section" else "$label $destination"
                    if (words.all(haystack::contains) && (isPage || words.any(label::contains))) {
                        SettingsMatch(entry, title, if (isPage) group.title else entry.title, if (words.all(label::contains)) 0 else 1)
                    } else null
                }
            }
        }.sortedBy { it.score }
    }
    fun open(route: String) {
        focus.clearFocus()
        keyboard?.hide()
        if (route == "system_assistant") openAssistantRole(context)
        else if (route == "floating") {
            if (FloatingAssistant.allowed(context)) FloatingAssistant.show(context)
            else {
                pendingOverlay = true
                runCatching { overlayPermission.launch(FloatingAssistant.permissionIntent(context)) }
            }
        }
        else onOpen(route)
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, { onQuery(it.take(100)) }, placeholder = { Text(stringResource(R.string.settings_search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, stringResource(R.string.settings_search_clear)) } }) else null,
            singleLine = true, shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomSpace),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (searching) {
                if (matches.isEmpty()) item { Text(stringResource(R.string.no_results), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                itemsIndexed(matches, key = { _, match -> "${match.destination.route}:${match.title}" }) { index, match ->
                    SettingsRow(match.destination, match.title, match.path, index, matches.lastIndex) { open(match.destination.route) }
                }
            } else settingsGroups.forEach { group ->
                item(key = "group:${group.title}") {
                    Text(stringResource(group.title), Modifier.padding(start = 12.dp, top = 14.dp, bottom = 5.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                itemsIndexed(group.entries, key = { _, entry -> entry.route }) { index, entry ->
                    SettingsRow(entry, entry.title, entry.description, index, group.entries.lastIndex) { open(entry.route) }
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(entry: SettingDestination, title: Int, summary: Int?, index: Int, last: Int, onClick: () -> Unit) {
    val top = if (index == 0) 25.dp else 7.dp
    val bottom = if (index == last) 25.dp else 7.dp
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(top, top, bottom, bottom), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(entry.icon, null, Modifier.size(21.dp)) }
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                summary?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
