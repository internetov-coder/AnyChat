package com.anychat.app.nativeui.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.AnyChatMark
import com.anychat.app.nativeui.ConversationViewModel
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.RichMarkdown
import com.anychat.app.nativeui.data.AccentPreference
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.nativePalette

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LiveAssistantChat(
    model: ConversationViewModel,
    activation: Int,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val context = LocalContext.current
    val phoneControlActive = remember(activation) { PhoneAccessibilityService.isEnabled(context) }
    LaunchedEffect(activation) {
        model.openChat(null)
        if (phoneControlActive) model.toggleAgent(true)
    }
    val turns by model.turns.collectAsStateWithLifecycle()
    val selected by model.conversationId.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val provider by model.provider.collectAsStateWithLifecycle()
    val messages = remember(turns, selected) { turns.filter { it.conversationId == selected } }
    val list = rememberLazyListState()
    LaunchedEffect(messages.firstOrNull()?.id) { if (messages.isNotEmpty()) list.scrollToItem(0) }
    MaterialExpressiveTheme(
        colorScheme = nativePalette(AccentPreference.VIOLET, dark = true),
        motionScheme = MotionScheme.expressive(),
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
            Surface(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.78f).imePadding(),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AnyChatMark(34.dp)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                            Text(provider?.model?.takeIf { it.isNotBlank() } ?: stringResource(R.string.select_model),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = onOpenApp) { Icon(Icons.Default.ArrowForward, stringResource(R.string.assist_open_chat)) }
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                    }
                    HorizontalDivider()
                    if (messages.isEmpty() && !busy) {
                        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            AnyChatMark(56.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(stringResource(R.string.chat_input_hint), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(),
                        state = list,
                        reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(messages, key = { it.id }) { turn ->
                            LiveMessage(turn, model, busy)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            draft, model::updateDraft, modifier = Modifier.weight(1f),
                            placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                            maxLines = 4, shape = RoundedCornerShape(24.dp),
                        )
                        FilledIconButton(
                            onClick = {
                                if (busy) model.stop()
                                else if (model.send(draft, false, "")) model.updateDraft("")
                            },
                            enabled = busy || draft.isNotBlank(),
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(if (busy) Icons.Default.Close else Icons.Default.Send,
                                stringResource(if (busy) R.string.stop else R.string.send))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LiveMessage(turn: Turn, model: ConversationViewModel, busy: Boolean) {
    if (turn.role != "user" && turn.role != "assistant") return
    val streaming = turn.status == "streaming" && busy
    val live = if (streaming) model.live.collectAsStateWithLifecycle().value?.takeIf { it.id == turn.id } else null
    val text = if (streaming) live?.text ?: turn.content else turn.content
    val reasoning = if (streaming) live?.reasoning ?: turn.reasoning else turn.reasoning
    if (turn.role == "user") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp), color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 300.dp)) {
                Text(turn.content, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnyChatMark(26.dp, working = streaming)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (reasoning.isNotBlank()) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Text(stringResource(R.string.show_reasoning), Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (text.isNotBlank()) RichMarkdown(text, streaming)
            if (streaming && text.isBlank() && reasoning.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoadingIndicator(Modifier.size(22.dp))
                    Text(stringResource(R.string.generating), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (turn.status == "failed") Text(
                stringResource(when (turn.error?.substringBefore('|')) {
                    "429" -> R.string.rate_limited
                    "503", "529" -> R.string.server_busy
                    "network" -> R.string.network_failed
                    else -> R.string.request_failed
                }),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
