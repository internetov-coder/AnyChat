package com.anychat.app.nativeui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProviderConfig

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantQuickSheet(
    provider: ProviderConfig?, profile: AssistantProfile?, draft: String, busy: Boolean, canSend: Boolean,
    onDraft: (String) -> Unit, onDismiss: () -> Unit, onOpenChat: () -> Unit, onSend: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AnyChatMark(44.dp, profile = profile, working = busy)
                Column(Modifier.weight(1f)) {
                    Text(profile?.name ?: stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(provider?.model?.takeIf { it.isNotBlank() } ?: stringResource(R.string.no_provider),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalIconButton(onClick = onOpenChat) { Icon(Icons.Default.ArrowForward, stringResource(R.string.assist_open_chat)) }
            }
            if (!busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft, onDraft, placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                    modifier = Modifier.weight(1f), maxLines = 4, shape = CircleShape)
                FilledIconButton(onClick = onSend, enabled = canSend && draft.isNotBlank() && provider?.model?.isNotBlank() == true) {
                    Icon(painterResource(R.drawable.ic_send_up), stringResource(R.string.send))
                }
            } else Text(stringResource(R.string.generating), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
