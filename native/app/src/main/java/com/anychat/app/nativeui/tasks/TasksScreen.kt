package com.anychat.app.nativeui.tasks

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.ConversationViewModel
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.RichMarkdown
import com.anychat.app.nativeui.data.ProviderConfig
import java.text.DateFormat
import java.util.Date

@Composable
internal fun TasksScreen(model: ConversationViewModel) {
    val tasks by model.tasks.collectAsStateWithLifecycle()
    val providers by model.providers.collectAsStateWithLifecycle()
    val current by model.provider.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var reminder by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ScheduledTask?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            FilledTonalButton(onClick = { creating = true }, enabled = providers.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.new_task))
            }
            if (providers.isEmpty()) Text(stringResource(R.string.task_no_provider), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { reminder = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.reminder_new)) }
        }
        items(tasks, key = { it.id }) { task ->
            var expanded by rememberSaveable(task.id) { mutableStateOf(false) }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                     Text((if (task.isReminder) stringResource(R.string.reminder_label) else task.model) + " · " + stringResource(statusLabel(task.status)), style = MaterialTheme.typography.labelMedium,
                        color = if (task.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(task.lastRun ?: task.scheduledAt)),
                        style = MaterialTheme.typography.labelSmall)
                    Text(task.prompt, style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) 20 else 2, overflow = TextOverflow.Ellipsis)
                    if (task.status == "running") LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (task.error.isNotBlank()) Text(task.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (task.result.isNotBlank()) {
                        TextButton(onClick = { expanded = !expanded }) { Text(stringResource(if (expanded) R.string.collapse_text else R.string.task_result)) }
                        if (expanded) RichMarkdown(task.result, false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                         TextButton(onClick = { model.runTask(task.id) }, enabled = task.status != "running") { Text(stringResource(R.string.task_run_now)) }
                        TextButton(onClick = { model.cancelTask(task.id) }, enabled = task.status != "cancelled") { Text(stringResource(R.string.task_cancel)) }
                        TextButton(onClick = { deleting = task }) { Text(stringResource(R.string.task_delete), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    if (creating) TaskEditor(providers, current, onDismiss = { creating = false }) { task ->
        if (task.notify && Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        model.scheduleTask(task)
        creating = false
    }
    if (reminder) ReminderEditor(onDismiss = { reminder = false }) { task ->
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        model.scheduleTask(task)
        reminder = false
    }
    deleting?.let { task ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.task_cancel_title)) }, text = { Text(task.title) },
            confirmButton = { TextButton(onClick = { model.deleteTask(task.id); deleting = null }) { Text(stringResource(R.string.task_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun ReminderEditor(onDismiss: () -> Unit, onSave: (ScheduledTask) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var details by rememberSaveable { mutableStateOf("") }
    var delay by rememberSaveable { mutableStateOf("15") }
    val minutes = delay.toLongOrNull()?.takeIf { it in 1..525_600 }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.reminder_new)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(title, { title = it.take(100) }, singleLine = true, label = { Text(stringResource(R.string.task_title)) })
            OutlinedTextField(details, { details = it.take(800) }, label = { Text(stringResource(R.string.reminder_details)) })
            OutlinedTextField(delay, { delay = it.take(6) }, singleLine = true, label = { Text(stringResource(R.string.task_delay_minutes)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        } }, confirmButton = { Button(enabled = title.isNotBlank() && minutes != null, onClick = {
            if (minutes != null) onSave(ScheduledTask(title = title.trim(), prompt = details.trim(), providerId = "", model = "",
                scheduledAt = System.currentTimeMillis() + minutes * 60_000))
        }) { Text(stringResource(R.string.task_schedule)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun TaskEditor(providers: List<ProviderConfig>, current: ProviderConfig?, onDismiss: () -> Unit, onSave: (ScheduledTask) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var prompt by rememberSaveable { mutableStateOf("") }
    var providerId by rememberSaveable { mutableStateOf(current?.id ?: providers.firstOrNull()?.id.orEmpty()) }
    val provider = providers.firstOrNull { it.id == providerId }
    var model by rememberSaveable(providerId) { mutableStateOf(provider?.model.orEmpty()) }
    var delay by rememberSaveable { mutableStateOf("15") }
    var repeat by rememberSaveable { mutableStateOf("0") }
    var notify by rememberSaveable { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val delayMinutes = delay.toLongOrNull()
    val repeatMinutes = repeat.toIntOrNull()
    val valid = prompt.isNotBlank() && provider != null && model.isNotBlank() &&
        delayMinutes != null && delayMinutes in 0L..525600L && repeatMinutes != null && (repeatMinutes == 0 || repeatMinutes in 15..525600)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.new_task)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(100) }, label = { Text(stringResource(R.string.task_title)) }, singleLine = true)
                OutlinedTextField(prompt, { prompt = it.take(32_000) }, label = { Text(stringResource(R.string.task_prompt)) }, minLines = 3, maxLines = 7)
                Box {
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(provider?.name ?: stringResource(R.string.task_provider))
                    }
                    DropdownMenu(menu, { menu = false }) {
                        providers.forEach { item ->
                            DropdownMenuItem(text = { Text(item.name) }, onClick = { providerId = item.id; menu = false })
                        }
                    }
                }
                OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.model_id)) }, singleLine = true)
                val numberOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(delay, { delay = it.take(6) }, label = { Text(stringResource(R.string.task_delay_minutes)) },
                    keyboardOptions = numberOptions, singleLine = true)
                OutlinedTextField(repeat, { repeat = it.take(6) }, label = { Text(stringResource(R.string.task_repeat_minutes)) },
                    supportingText = { Text(stringResource(R.string.task_repeat_hint)) }, keyboardOptions = numberOptions, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.task_notifications), Modifier.weight(1f))
                    Switch(notify, { notify = it })
                }
            }
        },
        confirmButton = { Button(onClick = {
            if (valid) onSave(ScheduledTask(title = title.ifBlank { prompt.take(60) }, prompt = prompt,
                providerId = providerId, model = model.trim(), scheduledAt = System.currentTimeMillis() + delayMinutes!! * 60_000,
                repeatMinutes = repeatMinutes!!, notify = notify))
        }, enabled = valid) { Text(stringResource(R.string.task_schedule)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

private fun statusLabel(status: String): Int = when (status) {
    "running" -> R.string.task_status_running
    "complete" -> R.string.task_status_complete
    "failed" -> R.string.task_status_failed
    "cancelled" -> R.string.task_status_cancelled
    else -> R.string.task_status_scheduled
}
