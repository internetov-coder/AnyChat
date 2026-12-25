package com.anychat.app.nativeui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import kotlinx.coroutines.Dispatchers
import com.anychat.app.nativeui.network.PhotoOptions
import com.anychat.app.nativeui.network.encodePhotoOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PrivateChatScreen(
    model: PrivateChatViewModel, provider: ProviderConfig?, speech: SpeechOutput,
    headerStyle: ChatHeaderStyle, contextDisplay: ChatContextDisplay, onBack: () -> Unit, onPickModel: (Boolean) -> Unit,
    onConfigure: () -> Unit, onEffort: (String) -> Unit, onSelectImageModel: () -> Unit,
    imageQuality: String, imageAspect: String, imageResolution: String,
    onImageQuality: (String) -> Unit, onImageAspect: (String) -> Unit, onImageResolution: (String) -> Unit,
    showTokenUsage: Boolean,
) {
    val entries by model.entries.collectAsStateWithLifecycle()
    val live by model.live.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val files by model.files.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val importing by model.importing.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var imageMode by rememberSaveable { mutableStateOf(false) }
    var freshImage by remember { mutableStateOf(false) }
    var imageSize by rememberSaveable { mutableStateOf("") }
    val locale = LocalConfiguration.current.locales[0]
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.addAttachments(it) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if (response.resultCode == Activity.RESULT_OK) {
            response.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                model.updateDraft(listOf(model.draft.value, spoken).filter(String::isNotBlank).joinToString(" "))
            }
        }
    }
    val unavailable = stringResource(R.string.voice_recognition_failed)
    val scope = rememberCoroutineScope()
    LaunchedEffect(provider?.wireFormat) { if (provider?.wireFormat?.supportsImageGeneration != true) imageMode = false }
    val noticeText = notice?.let { stringResource(when (it) {
        WorkspaceNotice.ATTACHMENT_FAILED -> R.string.attachment_failed
        WorkspaceNotice.ATTACHMENT_TOO_LARGE -> R.string.attachment_too_large
        WorkspaceNotice.IMAGE_MODE_ATTACHMENT_ERROR -> R.string.image_edit_only_images
        WorkspaceNotice.IMAGE_SAVED -> R.string.image_saved
        else -> R.string.save_failed
    }) }
    LaunchedEffect(noticeText) { noticeText?.let { snackbar.showSnackbar(it); model.dismissNotice() } }
    val latest = entries.lastOrNull() as? PrivateAssistant
    val previousImage = entries.asReversed().firstNotNullOfOrNull { entry -> (entry as? PrivateAssistant)?.answer?.takeIf { it.status == "complete" }?.image }
    val textBytes = remember(entries) { entries.sumOf { entry -> when (entry) {
        is PrivateUser -> if (entry.imageRequest) 0L else entry.text.toByteArray(Charsets.UTF_8).size.toLong()
        is PrivateAssistant -> entry.answer.content.toByteArray(Charsets.UTF_8).size.toLong()
    } } }
    val contextValue = provider?.let { selected ->
        val answer = (if (busy) live else latest?.answer)?.takeIf { it.source == contextSource(selected) }
        val actual = answer?.let { value -> value.usage.input?.let { safeTokenSum(it, value.usage.output ?: 0) } }
        val draftCount = remember(draft) { estimatedTokens(draft.toByteArray(Charsets.UTF_8).size.toLong()) }
        val estimated = estimatedTokens(textBytes)
        val retained = minOf(estimated, estimatedTokens(contextByteBudget(selected.contextLimit, null)))
        ContextMeterValue(safeTokenSum(actual ?: retained, draftCount), selected.contextLimit, actual == null || draftCount > 0,
            answer?.contextTrimmed == true || actual == null && estimated > retained)
    }
    Column(Modifier.fillMaxSize()) {
        ConversationHeader(
            style = headerStyle, contextDisplay = contextDisplay, chat = null, modelLabel = displayedChatModel(provider, imageMode),
            contextEstimate = contextValue.takeIf { !imageMode && contextDisplay != ChatContextDisplay.MENU },
            live = null, draft = draft, privateChat = true, canSwitchModel = !busy && !importing,
            onBack = onBack, onPickModel = { onPickModel(imageMode) }, onTogglePrivate = onBack.takeIf { entries.isEmpty() },
            onRename = null, onAppearance = null, menuItems = null, privateToggleEnabled = !busy,
        )
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_private_chat), null, Modifier.size(22.dp))
                Text(stringResource(R.string.private_chat_notice), style = MaterialTheme.typography.bodySmall)
            }
        }
        Box(Modifier.weight(1f)) {
            if (entries.isEmpty()) Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                AnyChatMark(68.dp)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.private_chat), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.private_chat_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val state = rememberLazyListState()
                LaunchedEffect(entries.lastOrNull()?.id) { if (state.firstVisibleItemIndex <= 1) state.scrollToItem(0) }
                LazyColumn(Modifier.fillMaxSize(), state = state, reverseLayout = true, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(entries.asReversed(), key = { it.id }) { entry ->
                        when (entry) {
                            is PrivateUser -> PrivateUserBubble(entry, busy) { model.editUser(entry.id, it, provider) }
                            is PrivateAssistant -> PrivateAnswerBubble(entry, if (entry.id == latest?.id) live else null, busy, entry.id == latest?.id,
                                model, speech, onRetry = { model.retry(entry.id, provider) }, onImage = { path, edit -> imageMode = edit; model.stageImage(path) },
                                showTokenUsage = showTokenUsage)
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        Composer(draft, model::updateDraft, busy, imageMode, { imageMode = it }, imageSize, { imageSize = it }, provider,
            null, onConfigure, files, importing,
            onAttach = { picker.launch(if (imageMode) arrayOf("image/*") else arrayOf("*/*")) },
            onRemoveAttachment = model::removeAttachment, onVoice = {
                runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                }) }.onFailure { scope.launch { snackbar.showSnackbar(unavailable) } }
             }, agentEnabled = false, onAgent = {}, onEffort = onEffort, onSend = { if (busy) model.stop() else if (model.send(provider, imageMode,
                 encodePhotoOptions(PhotoOptions(imageSize, imageQuality, imageAspect, imageResolution)), freshImage)) freshImage = false },
             agentAvailable = false, onSelectImageModel = onSelectImageModel, freshImage = freshImage,
             onPasteAttachments = if (!busy && !importing) model::addAttachments else null,
             autoImageReference = previousImage != null && !freshImage && files.isEmpty(), onFreshImage = { freshImage = !freshImage },
             imageQuality = imageQuality, onImageQuality = onImageQuality, imageAspect = imageAspect, onImageAspect = onImageAspect,
             imageResolution = imageResolution, onImageResolution = onImageResolution)
    }
}

@Composable
private fun PrivateUserBubble(entry: PrivateUser, busy: Boolean, onEdit: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp), modifier = Modifier.widthIn(max = 310.dp)) {
            Column(Modifier.padding(10.dp)) {
                AttachmentStrip(entry.files)
                if (entry.text.isNotBlank()) SelectionContainer { Text(entry.text, style = MaterialTheme.typography.bodyLarge) }
            }
        }
        IconButton(onClick = { editing = true }, enabled = !busy, modifier = Modifier.size(38.dp)) { Icon(Icons.Default.Edit, stringResource(R.string.edit_message), Modifier.size(18.dp)) }
    }
    if (editing) {
        var value by remember(entry.id) { mutableStateOf(entry.text) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(R.string.edit_message)) },
            text = { Column { Text(stringResource(R.string.private_edit_hint)); OutlinedTextField(value, { value = it }, minLines = 3, maxLines = 7) } },
            confirmButton = { Button(onClick = { editing = false; onEdit(value) }, enabled = value.isNotBlank() || (!entry.imageRequest && entry.files.isNotEmpty())) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrivateAnswerBubble(entry: PrivateAssistant, live: PrivateAnswer?, busy: Boolean, latest: Boolean, model: PrivateChatViewModel,
                                speech: SpeechOutput, onRetry: () -> Unit, onImage: (String, Boolean) -> Unit, showTokenUsage: Boolean) {
    val answer = live ?: entry.answer
    val streaming = busy && latest && answer.status == "streaming"
    var expanded by rememberSaveable(entry.selected) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            AnyChatMark(26.dp); Text(answer.model?.ifBlank { "AnyChat" } ?: "AnyChat", style = MaterialTheme.typography.labelLarge)
        }
        if (answer.reasoning.isNotBlank()) Surface(onClick = { expanded = !expanded }, shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (streaming) LoadingIndicator(Modifier.size(22.dp))
                    Text(stringResource(if (expanded) R.string.hide_reasoning else R.string.show_reasoning), style = MaterialTheme.typography.labelLarge)
                }
                if (expanded) RichMarkdown(answer.reasoning, streaming)
            }
        }
        if (answer.content.isNotBlank()) RichMarkdown(answer.content, streaming)
        answer.image?.let { PrivateImageCard(it, model, enabled = !busy, onImage = { edit -> onImage(it, edit) }) }
        if (streaming && answer.content.isBlank() && answer.reasoning.isBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LoadingIndicator(Modifier.size(32.dp)); Text(stringResource(R.string.generating))
        }
        if (answer.status == "failed") Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                val code = answer.error?.substringBefore('|')
                Text(stringResource(when (code) { "429" -> R.string.rate_limited; "503", "529" -> R.string.server_busy; "network" -> R.string.network_failed; else -> R.string.request_failed }))
                answer.error?.substringAfter('|', "")?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (answer.status == "stopped") Text(stringResource(R.string.message_stopped), style = MaterialTheme.typography.labelMedium)
        val usage = answer.usage
        if (showTokenUsage && listOf(usage.input, usage.output, usage.reasoning, usage.cached).any { it != null && it > 0 }) Text(
            stringResource(R.string.usage_summary, usage.input ?: 0, usage.output ?: 0, usage.reasoning ?: 0, usage.cached ?: 0),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!busy) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (answer.content.isNotBlank()) IconButton(onClick = { if (speech.playing == -entry.id) speech.stop() else speech.speak(-entry.id, answer.content) }) {
                Icon(if (speech.playing == -entry.id) Icons.Default.Close else Icons.Default.PlayArrow, stringResource(R.string.speak_message))
            }
            if (latest && entry.answers.size > 1) {
                IconButton(onClick = { model.switchVariant(entry.id, -1) }, enabled = entry.selected > 0) { Icon(Icons.Default.ArrowBack, stringResource(R.string.previous_variant)) }
                Text("${entry.selected + 1}/${entry.answers.size}", style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = { model.switchVariant(entry.id, 1) }, enabled = entry.selected < entry.answers.lastIndex) { Icon(Icons.Default.ArrowForward, stringResource(R.string.next_variant)) }
            }
            if (latest) IconButton(onClick = onRetry) { Icon(Icons.Default.Refresh, stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun PrivateImageCard(path: String, model: PrivateChatViewModel, enabled: Boolean, onImage: (Boolean) -> Unit) {
    val fullscreenLabel = stringResource(R.string.open_fullscreen)
    val mime = remember(path) { imageMime(path) }
    var fullscreen by rememberSaveable(path) { mutableStateOf(false) }
    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { decodeScaledBitmap(path, 1200) }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri -> uri?.let { model.saveImage(path, it) } }
    Card(Modifier.fillMaxWidth()) {
        bitmap?.let { image -> Image(image.asImageBitmap(), stringResource(R.string.image_result),
            Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1))
                .clickable(onClickLabel = fullscreenLabel) { fullscreen = true }, contentScale = ContentScale.Fit) }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp)) {
            TextButton(onClick = { saver.launch("AnyChat-${File(path).name}") }) { Text(stringResource(R.string.save_image)) }
            TextButton(onClick = { onImage(true) }, enabled = enabled) { Text(stringResource(R.string.image_edit)) }
            TextButton(onClick = { onImage(false) }, enabled = enabled) { Text(stringResource(R.string.image_use_in_chat)) }
        }
    }
    if (fullscreen) FullscreenImageDialog(path, { fullscreen = false },
        onSave = { saver.launch("AnyChat-${File(path).name}") })
}
