package com.anychat.app.nativeui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.agent.AgentQuestionCard

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceConversation(model: ConversationViewModel, speech: SpeechOutput, turns: List<Turn>, profile: AssistantProfile?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val draft by model.draft.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val provider by model.provider.collectAsStateWithLifecycle()
    val live by model.live.collectAsStateWithLifecycle()
    val attachments by model.stagedAttachments.collectAsStateWithLifecycle()
    val selected by model.conversationId.collectAsStateWithLifecycle()
    val importing by model.importingAttachments.collectAsStateWithLifecycle()
    val tts by model.voiceProviders.output.collectAsStateWithLifecycle()
    val autoSpeech by model.voiceProviders.autoSpeech.collectAsStateWithLifecycle()
    val question by model.agentQuestion.collectAsStateWithLifecycle()
    val draftFiles = attachments.filter { it.draftKey == (selected ?: "new") }
    val recordingScope = rememberCoroutineScope()
    var continuous by rememberSaveable { mutableStateOf(true) }
    val latestAnswer = rememberUpdatedState(turns.firstOrNull { it.role == "assistant" && !it.imageRequest })
    val busyState = rememberUpdatedState(busy)
    val continuousState = rememberUpdatedState(continuous)
    val handleSpoken = rememberUpdatedState<(String) -> Unit> { spoken ->
        val combined = listOf(model.draft.value, spoken).filter(String::isNotBlank).joinToString(" ")
        model.updateDraft(combined)
        if (continuousState.value && !busyState.value && combined.isNotBlank()) {
            speech.stop()
            previousAnswer = latestAnswer.value?.id
            if (model.send(combined, false, "")) {
                pendingSpeech = true
                model.updateDraft("")
            }
        }
    }
    val input = remember(context, model, recordingScope) { NativeSpeechInput(context, recordingScope, model.voiceProviders) { spoken ->
        handleSpoken.value(spoken)
    } }
    var permissionDenied by remember { mutableStateOf(false) }
    var pendingSpeech by remember { mutableStateOf(false) }
    var previousAnswer by remember { mutableStateOf<Long?>(null) }
    var playbackFailed by remember { mutableStateOf(false) }
    val latest = turns.firstOrNull { it.role == "assistant" && !it.imageRequest }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) { speech.stop(); input.start(locale.toLanguageTag()) }
    }
    DisposableEffect(input, lifecycle, speech) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { input.cancel(); speech.stop() }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); input.cancel(); speech.stop() }
    }
    LaunchedEffect(busy, latest?.id, latest?.status, pendingSpeech, speech.available, tts) {
        val turn = latest
        if (!busy && pendingSpeech && turn != null && turn.id != previousAnswer && turn.status != "streaming") {
            if (turn.status != "complete" || turn.content.isBlank()) pendingSpeech = false
            else if (tts != null || speech.available != null) {
                pendingSpeech = false
                 playbackFailed = !speech.speak(turn.id, turn.content, locale, profile?.speechVoice)
            }
        }
    }
    val status = when {
        permissionDenied -> R.string.voice_permission_denied
        input.status == VoiceInputStatus.FAILED -> R.string.voice_recognition_failed
        input.status == VoiceInputStatus.LISTENING -> R.string.voice_listening
        input.status == VoiceInputStatus.PROCESSING -> R.string.voice_transcribing
        busy -> R.string.generating
        speech.playing != null -> R.string.voice_speaking
        else -> R.string.voice_ready
    }
    val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    LaunchedEffect(busy, input.status, speech.playing, continuous, pendingSpeech, provider?.id, micGranted) {
        if (!continuous || busy || pendingSpeech || provider == null || !micGranted) return@LaunchedEffect
        if (input.status != VoiceInputStatus.IDLE || speech.playing != null) return@LaunchedEffect
        kotlinx.coroutines.delay(550)
        if (!busy && input.status == VoiceInputStatus.IDLE && speech.playing == null && pendingSpeech.not()) {
            speech.stop()
            input.start(locale.toLanguageTag())
        }
    }
    val listening = input.status == VoiceInputStatus.LISTENING
    val processing = input.status == VoiceInputStatus.PROCESSING
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                TopAppBar(title = { Text(stringResource(R.string.voice_conversation)) }, navigationIcon = {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                })
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                     AnyChatMark(72.dp, profile = profile, working = busy, lively = true, typedCharacters = draft.length)
                    Text(provider?.model.orEmpty(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(status), style = MaterialTheme.typography.titleLarge,
                        color = if (permissionDenied || input.status == VoiceInputStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    FilterChip(selected = continuous, onClick = { continuous = !continuous },
                        label = { Text(stringResource(R.string.voice_continuous)) })
                    Box(Modifier.size(114.dp), contentAlignment = Alignment.Center) {
                        if (listening) CircularProgressIndicator(progress = { input.volume }, modifier = Modifier.fillMaxSize(),
                            strokeWidth = 5.dp, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
                        if (busy || processing) LoadingIndicator(Modifier.size(108.dp))
                        Surface(onClick = {
                            if (listening) input.stop()
                            else if (processing) input.cancel()
                            else {
                                permissionDenied = false; playbackFailed = false; speech.stop()
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) input.start(locale.toLanguageTag())
                                else permission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }, enabled = !busy && provider != null, color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = CircleShape, modifier = Modifier.size(82.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                if (listening || processing) Icon(Icons.Default.Close, stringResource(R.string.stop), Modifier.size(32.dp))
                                else Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_input), Modifier.size(32.dp))
                            }
                        }
                    }
                     if (input.partial.isNotBlank()) Text(input.partial, style = MaterialTheme.typography.bodyLarge)
                     question?.let { active -> key(active.id) { AgentQuestionCard(active) { model.answerAgentQuestion(active.id, it) } } }
                    AttachmentStrip(draftFiles, onRemove = model::removeAttachment)
                    OutlinedTextField(draft, model::updateDraft, label = { Text(stringResource(R.string.voice_transcript)) },
                        minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        if (busy) model.stop()
                        else {
                            speech.stop(); input.cancel(); playbackFailed = false
                            previousAnswer = latest?.id
                             if (model.send(draft, false, "")) { pendingSpeech = autoSpeech != AutoSpeech.NEVER; model.updateDraft("") }
                        }
                    }, enabled = busy || (provider?.model?.isNotBlank() == true && !importing && !listening && !processing && (draft.isNotBlank() || draftFiles.isNotEmpty())),
                        modifier = Modifier.fillMaxWidth()) {
                        Icon(if (busy) Icons.Default.Close else Icons.Default.Send, null)
                        Spacer(Modifier.width(8.dp)); Text(stringResource(if (busy) R.string.stop else R.string.voice_send))
                    }
                    val answer = live?.takeIf { busy }?.text ?: latest?.content.orEmpty()
                    if (answer.isNotBlank()) Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(answer, style = MaterialTheme.typography.bodyMedium, maxLines = 14)
                            if (!busy && latest != null) FilledTonalButton(onClick = {
                                 if (speech.playing == latest.id) speech.stop() else playbackFailed = !speech.speak(latest.id, answer, locale, profile?.speechVoice)
                            }) {
                                Icon(if (speech.playing == latest.id) Icons.Default.Close else Icons.Default.PlayArrow, null, Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp)); Text(stringResource(if (speech.playing == latest.id) R.string.stop_speaking else R.string.speak_message))
                            }
                        }
                    }
                     if (playbackFailed || speech.networkFailed) Text(stringResource(R.string.speech_unavailable), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
