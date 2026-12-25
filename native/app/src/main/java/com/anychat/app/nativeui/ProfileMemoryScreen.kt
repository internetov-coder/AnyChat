package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProfileMemoryEntry
import com.anychat.app.nativeui.data.MemoryRecall

@Composable
internal fun ProfileMemoryScreen(profile: AssistantProfile, model: ConversationViewModel, onBack: () -> Unit) {
    val memories by remember(profile.id) { model.profileMemories(profile.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val embeddingModels by model.embeddingModels.collectAsStateWithLifecycle()
    val embedding = embeddingModels[profile.id]
    var configuringEmbeddings by rememberSaveable(profile.id) { mutableStateOf(false) }
    var search by rememberSaveable(profile.id) { mutableStateOf("") }
    var editing by remember { mutableStateOf<ProfileMemoryEntry?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ProfileMemoryEntry?>(null) }
    val filtered = remember(memories, search) { memories.filter { it.title.contains(search, true) || it.content.contains(search, true) }.sortedByDescending { it.pinned } }
    val pinnedCount = remember(memories) { memories.count { it.pinned } }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, stringResource(R.string.back)) }
            Text(profile.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            FilledTonalIconButton(onClick = { creating = true }, enabled = memories.size < 256) { Icon(Icons.Default.Add, stringResource(R.string.memory_add)) }
        }
        Text(stringResource(if (profile.memoryEnabled) R.string.memory_active_hint else R.string.memory_disabled_hint),
             style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!profile.memoryEnabled) FilledTonalButton(onClick = { model.saveProfile(profile.copy(memoryEnabled = true)) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.profile_memory_enabled))
        }
        TextButton(onClick = { configuringEmbeddings = true }) { Text(embedding ?: stringResource(R.string.memory_semantic)) }
        OutlinedTextField(search, { search = it }, label = { Text(stringResource(R.string.memory_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (filtered.isEmpty()) item { Text(stringResource(if (search.isBlank()) R.string.memory_empty else R.string.no_results), Modifier.padding(12.dp)) }
            items(filtered, key = { it.id }) { entry ->
                Card(onClick = { editing = entry }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                         Text(entry.title, style = MaterialTheme.typography.titleMedium)
                         if (entry.pinned) Text(stringResource(R.string.memory_pinned), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(entry.content, style = MaterialTheme.typography.bodyMedium, maxLines = 5)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { editing = entry }) { Text(stringResource(R.string.memory_edit)) }
                            TextButton(onClick = { deleting = entry }) { Text(stringResource(R.string.memory_delete), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    if (configuringEmbeddings) {
        var id by rememberSaveable(profile.id) { mutableStateOf(embedding.orEmpty()) }
        AlertDialog(onDismissRequest = { configuringEmbeddings = false }, title = { Text(stringResource(R.string.memory_semantic)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.memory_semantic_detail))
                OutlinedTextField(id, { id = it.take(200) }, singleLine = true, label = { Text(stringResource(R.string.voice_model_id)) })
            } }, confirmButton = { TextButton(onClick = { model.setEmbeddingModel(profile.id, id); configuringEmbeddings = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { configuringEmbeddings = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (creating || editing != null) {
        val previous = editing
        var title by rememberSaveable(previous?.id) { mutableStateOf(previous?.title.orEmpty()) }
        var content by rememberSaveable(previous?.id) { mutableStateOf(previous?.content.orEmpty()) }
        var pinned by rememberSaveable(previous?.id) { mutableStateOf(previous?.pinned == true) }
        fun close() { creating = false; editing = null }
        AlertDialog(onDismissRequest = { close() }, title = { Text(stringResource(if (creating) R.string.memory_add else R.string.memory_edit)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text(stringResource(R.string.memory_title)) }, singleLine = true)
                     OutlinedTextField(content, { content = it.take(4000) }, label = { Text(stringResource(R.string.memory_content)) }, minLines = 4, maxLines = 10)
                     Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                         Column(Modifier.weight(1f)) {
                             Text(stringResource(R.string.memory_pinned))
                             Text(stringResource(R.string.memory_pin_detail), style = MaterialTheme.typography.bodySmall)
                         }
                         Switch(pinned, { pinned = it }, enabled = pinned || previous?.pinned == true || pinnedCount < MemoryRecall.PIN_LIMIT)
                     }
                }
             }, confirmButton = { Button(onClick = { model.saveProfileMemory(profile.id, title, content, previous, pinned); close() }, enabled = title.isNotBlank() && content.isNotBlank()) {
                Text(stringResource(R.string.save))
            } }, dismissButton = { TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { entry ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.memory_delete)) }, text = { Text(entry.title) },
            confirmButton = { TextButton(onClick = { model.deleteProfileMemory(entry); deleting = null }) { Text(stringResource(R.string.memory_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
