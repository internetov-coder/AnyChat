package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ChatProject

@Composable
internal fun ProjectManager(projects: List<ChatProject>, model: ConversationViewModel) {
    var editing by remember { mutableStateOf<ChatProject?>(null) }
    var deleting by remember { mutableStateOf<ChatProject?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilledTonalButton(onClick = { editing = ChatProject(name = "") }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.create_project))
            }
        }
        items(projects, key = { it.id }) { project ->
            Card(onClick = { editing = project }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium)
                    if (project.instructions.isNotBlank()) Text(project.instructions, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { project ->
        var name by rememberSaveable(project.id) { mutableStateOf(project.name) }
        var instructions by rememberSaveable(project.id) { mutableStateOf(project.instructions) }
        val documents by remember(project.id) { model.projectDocuments(project.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
        val importing by model.importingAttachments.collectAsStateWithLifecycle()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            model.addAttachments(uris, project.id)
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(if (project.name.isBlank()) R.string.create_project else R.string.edit_project)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.project_name)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(instructions, { instructions = it }, label = { Text(stringResource(R.string.project_instructions)) },
                        minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth())
                    if (project.name.isNotBlank()) {
                        Text(stringResource(R.string.project_documents), style = MaterialTheme.typography.titleSmall)
                        AttachmentStrip(documents, onRemove = model::removeAttachment)
                        FilledTonalButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.add_document))
                        }
                        if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { deleting = project; editing = null }, enabled = !importing) {
                            Text(stringResource(R.string.delete_project), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { model.saveProject(project.copy(name = name, instructions = instructions)); editing = null }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.save))
            } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { project ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_project_title)) }, text = { Text(project.name) },
            confirmButton = { TextButton(onClick = { model.removeProject(project.id); deleting = null }) { Text(stringResource(R.string.delete_project)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun ProfileManager(profiles: List<AssistantProfile>, active: String?, model: ConversationViewModel, enabled: Boolean) {
    var editing by remember { mutableStateOf<AssistantProfile?>(null) }
    var deleting by remember { mutableStateOf<AssistantProfile?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            FilledTonalButton(onClick = { editing = AssistantProfile(name = "") }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.new_profile))
            }
        }
        item {
            Surface(onClick = { model.chooseProfile(null) }, enabled = enabled,
                color = if (active == null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.large) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AnyChatMark(34.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.default_profile), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    RadioButton(selected = active == null, onClick = null)
                }
            }
        }
        items(profiles, key = { it.id }) { profile ->
            Card(colors = CardDefaults.cardColors(containerColor = if (profile.id == active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = profile.id == active, onClick = { model.chooseProfile(profile.id) }, enabled = enabled)
                    Column(Modifier.weight(1f)) {
                        Text(profile.name, style = MaterialTheme.typography.titleMedium)
                        if (profile.instructions.isNotBlank()) Text(profile.instructions, style = MaterialTheme.typography.bodySmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { editing = profile }) { Icon(Icons.Default.Edit, stringResource(R.string.edit_profile)) }
                }
            }
        }
    }
    editing?.let { profile ->
        var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
        var instructions by rememberSaveable(profile.id) { mutableStateOf(profile.instructions) }
        var memory by rememberSaveable(profile.id) { mutableStateOf(profile.memory) }
        var memoryEnabled by rememberSaveable(profile.id) { mutableStateOf(profile.memoryEnabled) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(if (profile.name.isBlank()) R.string.new_profile else R.string.edit_profile)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.profile_name)) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(instructions, { instructions = it }, label = { Text(stringResource(R.string.profile_instructions)) },
                        modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.profile_memory_enabled), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(memoryEnabled, { memoryEnabled = it })
                    }
                    OutlinedTextField(memory, { memory = it }, label = { Text(stringResource(R.string.profile_memory)) },
                        supportingText = { Text(stringResource(R.string.profile_memory_hint)) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6)
                    if (profile.name.isNotBlank()) TextButton(onClick = { deleting = profile; editing = null }) {
                        Text(stringResource(R.string.delete_profile), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                model.saveProfile(profile.copy(name = name, instructions = instructions, memory = memory, memoryEnabled = memoryEnabled))
                editing = null
            }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { profile ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_profile_title)) }, text = { Text(profile.name) },
            confirmButton = { TextButton(onClick = { model.removeProfile(profile.id); deleting = null }) { Text(stringResource(R.string.delete_profile)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
