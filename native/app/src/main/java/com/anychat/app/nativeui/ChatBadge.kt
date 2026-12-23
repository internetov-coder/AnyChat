package com.anychat.app.nativeui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.anychat.app.nativeui.data.Conversation

internal data class ChatBadge(val icon: Int, val shape: Int, val tone: Int) {
    fun encode(): String = "$icon:$shape:$tone"

    companion object {
        fun resolve(id: String, stored: String?): ChatBadge {
            val parts = stored?.split(':', limit = 4)
            val values = parts?.takeIf { it.size == 3 }?.mapNotNull { it.toIntOrNull() }
            if (values?.size == 3 && values[0] in 0..6 && values[1] in 0..4 && values[2] in 0..5) {
                return ChatBadge(values[0], values[1], values[2])
            }
            val seed = id.hashCode().toUInt()
            return ChatBadge(((seed / 12u) % 4u).toInt(), ((seed / 4u) % 3u).toInt(), (seed % 6u).toInt())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatBadgeEditor(chat: Conversation, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    val original = remember(chat.id, chat.badge) { ChatBadge.resolve(chat.id, chat.badge) }
    var icon by rememberSaveable(chat.id) { mutableIntStateOf(original.icon) }
    var shape by rememberSaveable(chat.id) { mutableIntStateOf(original.shape) }
    var tone by rememberSaveable(chat.id) { mutableIntStateOf(original.tone) }
    val look = ChatBadge(icon, shape, tone)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ConversationBadge(chat, 56.dp, look)
                Column {
                    Text(stringResource(R.string.chat_badge_title), style = MaterialTheme.typography.titleLarge)
                    Text(chat.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            BadgeOptions(chat, R.string.chat_badge_icon, 7, icon, { icon = it }) { look.copy(icon = it) }
            BadgeOptions(chat, R.string.chat_badge_shape, 5, shape, { shape = it }) { look.copy(shape = it) }
            BadgeOptions(chat, R.string.chat_badge_color, 6, tone, { tone = it }) { look.copy(tone = it) }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onSave(null) }, enabled = chat.badge != null) { Text(stringResource(R.string.chat_badge_reset)) }
                Button(onClick = { onSave(look.encode()) }, enabled = look != original) { Text(stringResource(R.string.save)) }
            }
        }
    }
}

@Composable
private fun BadgeOptions(chat: Conversation, label: Int, count: Int, selection: Int, onSelect: (Int) -> Unit, look: (Int) -> ChatBadge) {
    val title = stringResource(label)
    Text(title, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(count) { index ->
            val option = look(index)
            val description = stringResource(R.string.chat_badge_option, title, index + 1)
            FilledTonalIconToggleButton(checked = selection == index, onCheckedChange = { onSelect(index) },
                modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
                ConversationBadge(chat, 30.dp, option)
            }
        }
    }
}
