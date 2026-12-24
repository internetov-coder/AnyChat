package com.anychat.app.nativeui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle

internal enum class HistorySwipe(val label: Int) {
    NONE(R.string.swipe_none), ARCHIVE(R.string.swipe_archive), TRASH(R.string.history_move_to_trash);
}

internal enum class ChatHeaderStyle(@param:StringRes val label: Int) {
    COMPACT(R.string.chat_header_compact), CLASSIC(R.string.chat_header_classic),
}

internal enum class ChatContextDisplay(@param:StringRes val label: Int) {
    NUMBERS(R.string.chat_context_numbers), RING(R.string.chat_context_ring), MENU(R.string.chat_context_menu),
}

@Composable
internal fun ChatSettingsScreen(model: ConversationViewModel) {
    val enabled by model.responseNotifications.collectAsStateWithLifecycle()
    val startSwipe by model.startSwipe.collectAsStateWithLifecycle()
    val endSwipe by model.endSwipe.collectAsStateWithLifecycle()
    val autoEmpty by model.autoEmptyTrash.collectAsStateWithLifecycle()
    val headerStyle by model.chatHeaderStyle.collectAsStateWithLifecycle()
    val contextDisplay by model.chatContextDisplay.collectAsStateWithLifecycle()
    val showTokenUsage by model.showTokenUsage.collectAsStateWithLifecycle()
    val autoTitle by model.autoTitle.collectAsStateWithLifecycle()
    val blockScreenshots by model.blockScreenshots.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var systemAllowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        systemAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (systemAllowed) permissionDenied = false
    }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setResponseNotifications(granted)
        systemAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        permissionDenied = !granted
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                ChatPreference(R.string.chat_header_style, headerStyle, ChatHeaderStyle.entries, { it.label }, model::setChatHeaderStyle)
                ChatPreference(R.string.chat_context_display, contextDisplay, ChatContextDisplay.entries, { it.label }, model::setChatContextDisplay)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChatSwitch(R.string.show_token_usage, R.string.show_token_usage_desc, showTokenUsage, model::setShowTokenUsage)
                ChatSwitch(R.string.auto_title, R.string.auto_title_desc, autoTitle, model::setAutoTitle)
                ChatSwitch(R.string.block_screenshots, R.string.block_screenshots_desc, blockScreenshots, model::setBlockScreenshots)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                ChatPreference(R.string.swipe_start, startSwipe, HistorySwipe.entries, { it.label }) { model.setHistorySwipe(true, it) }
                ChatPreference(R.string.swipe_end, endSwipe, HistorySwipe.entries, { it.label }) { model.setHistorySwipe(false, it) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.trash_auto_empty), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.trash_auto_empty_detail), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = autoEmpty, onCheckedChange = model::setAutoEmptyTrash)
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.response_notifications), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.response_notifications_description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = enabled, onCheckedChange = { checked ->
                        if (!checked) { model.setResponseNotifications(false); permissionDenied = false }
                        else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            model.setResponseNotifications(true)
                            systemAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
                            permissionDenied = !systemAllowed
                        }
                    })
                }
                if (permissionDenied || enabled && !systemAllowed) {
                    Text(stringResource(R.string.response_notification_permission), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val intent = if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        runCatching { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.response_notification_system_settings)) }
                }
            }
        }
    }
}

@Composable
private fun <T> ChatPreference(@StringRes label: Int, value: T, options: List<T>, optionLabel: (T) -> Int, onChange: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Box {
            TextButton(onClick = { expanded = true }) { Text(stringResource(optionLabel(value))) }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(stringResource(optionLabel(option))) }, onClick = { expanded = false; onChange(option) })
                }
            }
        }
    }
}


@Composable
private fun ChatSwitch(title: Int, detail: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
