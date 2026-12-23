package com.anychat.app.nativeui

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.StoredAttachment
import java.io.File

private enum class LibraryFilter(val label: Int) {
    ALL(R.string.all_models), MEDIA(R.string.library_media), DOCUMENTS(R.string.library_documents), PROJECTS(R.string.projects);

    fun matches(file: StoredAttachment): Boolean {
        val media = file.mime.substringBefore('/') in setOf("image", "video", "audio")
        return when (this) {
            ALL -> true
            MEDIA -> media
            DOCUMENTS -> !media
            PROJECTS -> file.projectId != null
        }
    }
}

@Composable
internal fun FileLibraryScreen(model: ConversationViewModel, canAttach: Boolean, bottomSpace: Dp, onAttach: (String) -> Unit) {
    val source = remember(model) { model.fileLibrary() }
    val files by source.collectAsStateWithLifecycle(initialValue = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    val shown = remember(files, filter, query) {
        files.asSequence().filter { filter.matches(it) && it.name.contains(query.trim(), ignoreCase = true) }
            .distinctBy { it.path to it.name }.toList()
    }
    val context = LocalContext.current
    val failed = stringResource(R.string.open_file_failed)
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().imePadding()) {
        TextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.library_search)) },
            leadingIcon = { Icon(Icons.Default.Search, null) }, shape = CircleShape,
            colors = TextFieldDefaults.colors(focusedContainerColor = colors.surfaceContainerHighest, unfocusedContainerColor = colors.surfaceContainerHighest,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LibraryFilter.entries.forEach { option ->
                FilterChip(filter == option, onClick = { filter = option }, shape = CircleShape, label = { Text(stringResource(option.label)) })
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomSpace),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (shown.isEmpty()) item {
                Text(stringResource(if (query.isBlank() && filter == LibraryFilter.ALL) R.string.library_empty else R.string.no_results),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown, key = { it.id }) { file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AttachmentCard(file, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                    IconButton(onClick = { onAttach(file.id) }, enabled = canAttach) {
                        Icon(Icons.Default.Add, stringResource(R.string.library_attach_to_chat))
                    }
                    IconButton(onClick = {
                        runCatching {
                            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", File(file.path))
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = file.mime
                                putExtra(Intent.EXTRA_STREAM, uri)
                                clipData = ClipData.newRawUri(file.name, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }, null))
                        }.onFailure { Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() }
                    }) { Icon(Icons.Default.Share, stringResource(R.string.share_message)) }
                }
            }
        }
    }
}
