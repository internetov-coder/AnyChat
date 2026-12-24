package com.anychat.app.nativeui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.agent.FileRevision
import java.text.DateFormat
import java.util.Date

internal enum class DiffKind { SAME, ADDED, REMOVED }

internal data class DiffLine(val kind: DiffKind, val text: String)

internal fun lineDiff(before: String?, after: String?, limit: Int = 400): List<DiffLine> {
    if (before == after) return before.orEmpty().lines().take(limit).map { DiffLine(DiffKind.SAME, it) }
    if (before == null) return after.orEmpty().lines().take(limit).map { DiffLine(DiffKind.ADDED, it) }
    if (after == null) return before.lines().take(limit).map { DiffLine(DiffKind.REMOVED, it) }
    val old = before.lines().take(limit)
    val new = after.lines().take(limit)
    if (old.size * new.size > 160_000) {
        return lineDiff(null, before, limit) + lineDiff(after, null, limit)
    }
    val table = Array(old.size + 1) { IntArray(new.size + 1) }
    for (i in old.indices.reversed()) for (j in new.indices.reversed()) {
        table[i][j] = if (old[i] == new[j]) table[i + 1][j + 1] + 1
        else maxOf(table[i + 1][j], table[i][j + 1])
    }
    val result = ArrayList<DiffLine>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i] == new[j] -> { result += DiffLine(DiffKind.SAME, old[i]); i++; j++ }
            table[i + 1][j] >= table[i][j + 1] -> { result += DiffLine(DiffKind.REMOVED, old[i]); i++ }
            else -> { result += DiffLine(DiffKind.ADDED, new[j]); j++ }
        }
    }
    while (i < old.size) result += DiffLine(DiffKind.REMOVED, old[i++])
    while (j < new.size) result += DiffLine(DiffKind.ADDED, new[j++])
    return result
}

@Composable
internal fun FileRevisionsScreen(model: ConversationViewModel, bottomSpace: Dp, onBack: () -> Unit) {
    val revisions by model.fileRevisions.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf<String?>(null) }
    val time = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.file_revisions), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.file_revisions_count, revisions.size), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (revisions.isEmpty()) {
            Text(stringResource(R.string.file_revisions_empty), Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomSpace),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(revisions, key = { it.id }) { revision ->
                RevisionCard(revision, time.format(Date(revision.createdAt))) { confirming = revision.id }
            }
        }
    }
    confirming?.let { id ->
        AlertDialog(onDismissRequest = { confirming = null }, title = { Text(stringResource(R.string.file_revert_title)) },
            text = { Text(stringResource(R.string.file_revert_detail)) },
            confirmButton = { TextButton(onClick = { confirming = null; model.revertFileRevision(id) }) { Text(stringResource(R.string.file_revert_action)) } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun RevisionCard(revision: FileRevision, formattedTime: String, onRevert: () -> Unit) {
    var expanded by rememberSaveable(revision.id) { mutableStateOf(false) }
    val lines = remember(revision.id, revision.before, revision.after) { lineDiff(revision.before, revision.after) }
    val added = remember(lines) { lines.count { it.kind == DiffKind.ADDED } }
    val removed = remember(lines) { lines.count { it.kind == DiffKind.REMOVED } }
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(revision.path, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(formattedTime, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AssistChip(onClick = { expanded = !expanded }, label = { Text(if (expanded) stringResource(R.string.file_diff_hide) else stringResource(R.string.file_diff_show)) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (expanded) 180f else 0f)) })
            }
            Text(when {
                revision.before == null -> stringResource(R.string.file_revision_created)
                revision.after == null -> stringResource(R.string.file_revision_deleted)
                else -> stringResource(R.string.file_revision_changed, added, removed)
            }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (expanded) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
                            lines.forEach { line ->
                                val color = when (line.kind) {
                                    DiffKind.ADDED -> MaterialTheme.colorScheme.primary
                                    DiffKind.REMOVED -> MaterialTheme.colorScheme.error
                                    DiffKind.SAME -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val prefix = when (line.kind) { DiffKind.ADDED -> "+ "; DiffKind.REMOVED -> "- "; DiffKind.SAME -> "  " }
                                Text(prefix + line.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRevert) { Text(stringResource(R.string.file_revert_action)) }
            }
        }
    }
}
