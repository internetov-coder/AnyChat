package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.ChatFolder

@Composable
internal fun ChatFoldersScreen(folders: List<ChatFolder>, onSave: (String?, String) -> Unit, onDelete: (String) -> Unit) {
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            FilledTonalButton(onClick = { editor = "" }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.folder_new))
            }
        }
        items(folders, key = { it.id }) { folder ->
            ListItem(
                headlineContent = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                leadingContent = { Icon(painterResource(R.drawable.ic_folder_outline), null) },
                trailingContent = { Row {
                    IconButton(onClick = { editor = folder.id }) { Icon(Icons.Default.Edit, stringResource(R.string.folder_rename)) }
                    IconButton(onClick = { removing = folder.id }) { Icon(Icons.Default.Delete, stringResource(R.string.folder_delete)) }
                } },
            )
        }
    }
    editor?.let { id ->
        val folder = folders.firstOrNull { it.id == id }
        if (id.isEmpty() || folder != null) {
            var name by rememberSaveable(id) { mutableStateOf(folder?.name.orEmpty()) }
            AlertDialog(onDismissRequest = { editor = null },
                title = { Text(stringResource(if (folder == null) R.string.folder_new else R.string.folder_rename)) },
                text = { OutlinedTextField(name, { name = it.take(80) }, singleLine = true, label = { Text(stringResource(R.string.folder_name)) }) },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(folder?.id, name); editor = null }) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onClick = { editor = null }) { Text(stringResource(R.string.cancel)) } })
        }
    }
    removing?.let { id ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(stringResource(R.string.folder_delete)) },
            text = { Text(stringResource(R.string.folder_delete_detail)) },
            confirmButton = { TextButton(onClick = { onDelete(id); removing = null }) { Text(stringResource(R.string.folder_delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun FolderDestinationDialog(folders: List<ChatFolder>, onDismiss: () -> Unit, onMove: (String?) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.folder_move)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                item { TextButton(onClick = { onMove(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.folder_none)) } }
                items(folders, key = { it.id }) { folder ->
                    TextButton(onClick = { onMove(folder.id) }, modifier = Modifier.fillMaxWidth()) { Text(folder.name) }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}
