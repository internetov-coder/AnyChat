package com.anychat.app.nativeui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VoiceSettingsScreen(providers: VoiceProviders, speech: SpeechOutput) {
    val input by providers.input.collectAsStateWithLifecycle()
    val output by providers.output.collectAsStateWithLifecycle()
    val autoSpeech by providers.autoSpeech.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<VoiceDirection?>(null) }
    val scope = rememberCoroutineScope()
    val preview = stringResource(R.string.voice_preview_text)
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.voice_provider_detail), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.voice_auto_title), style = MaterialTheme.typography.titleMedium)
        AutoSpeech.entries.forEach { option ->
            TextButton(onClick = { providers.setAutoSpeech(option) }) {
                RadioButton(selected = option == autoSpeech, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(option.label))
            }
        }
        VoiceDirection.entries.forEach { direction ->
            val endpoint = if (direction == VoiceDirection.INPUT) input else output
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(if (direction == VoiceDirection.INPUT) R.string.voice_input else R.string.speak_message), style = MaterialTheme.typography.titleMedium)
                    Text(endpoint?.let { "${it.model} · ${it.format.name}" } ?: stringResource(R.string.voice_use_android), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { editing = direction }) { Text(stringResource(R.string.voice_configure)) }
                        if (endpoint != null) TextButton(onClick = { speech.stop(); providers.clear(direction) }) { Text(stringResource(R.string.voice_use_android)) }
                    }
                }
            }
        }
        if (speech.networkFailed) Text(stringResource(R.string.speech_unavailable), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { if (speech.playing == -1L) speech.stop() else speech.speak(-1L, preview) }) {
            Text(stringResource(if (speech.playing == -1L) R.string.stop_speaking else R.string.voice_preview))
        }
    }
    editing?.let { direction ->
        val endpoint = if (direction == VoiceDirection.INPUT) input else output
        var format by rememberSaveable(direction) { mutableStateOf(endpoint?.format ?: VoiceApiFormat.OPENAI) }
        var url by rememberSaveable(direction) { mutableStateOf(endpoint?.url.orEmpty()) }
        var model by rememberSaveable(direction) { mutableStateOf(endpoint?.model.orEmpty()) }
        var voice by rememberSaveable(direction) { mutableStateOf(endpoint?.voice ?: "alloy") }
        var key by remember(direction) { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var voices by remember(direction) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var loadingVoices by remember { mutableStateOf(false) }
        var language by rememberSaveable(direction) { mutableStateOf(endpoint?.language.orEmpty()) }
        var speed by rememberSaveable(direction) { mutableStateOf(endpoint?.speed?.toString().orEmpty()) }
        var responseFormat by rememberSaveable(direction) { mutableStateOf(endpoint?.responseFormat ?: "mp3") }
        AlertDialog(onDismissRequest = { if (!saving) editing = null }, title = { Text(stringResource(R.string.voice_configure)) },
            text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Format", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    VoiceApiFormat.entries.forEach { option ->
                        FilterChip(selected = format == option, onClick = {
                            val previous = format
                            format = option
                            if (url.isBlank() || url == VoiceEndpoint.defaultUrl(previous)) url = VoiceEndpoint.defaultUrl(option)
                            val oldModel = if (direction == VoiceDirection.INPUT) VoiceEndpoint.defaultTranscriptionModel(previous) else VoiceEndpoint.defaultSpeechModel(previous)
                            if (model.isBlank() || model == oldModel) model = if (direction == VoiceDirection.INPUT) VoiceEndpoint.defaultTranscriptionModel(option) else VoiceEndpoint.defaultSpeechModel(option)
                            if (voice.isBlank() || voice == VoiceEndpoint.defaultVoice(previous)) voice = VoiceEndpoint.defaultVoice(option)
                        }, label = { Text(when (option) {
                            VoiceApiFormat.OPENAI -> "OpenAI"
                            VoiceApiFormat.GEMINI -> "Gemini"
                            VoiceApiFormat.ELEVENLABS -> "ElevenLabs"
                            VoiceApiFormat.DEEPSEEK -> "DeepSeek"
                        }) })
                    }
                }
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text(stringResource(R.string.voice_base_url)) })
                OutlinedTextField(model, { model = it }, singleLine = true, label = { Text(stringResource(R.string.voice_model_id)) })
                if (direction == VoiceDirection.OUTPUT) {
                    OutlinedTextField(voice, { voice = it }, singleLine = true, label = { Text(stringResource(R.string.voice_voice_id)) })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.voice_pick_voice), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        TextButton(enabled = !loadingVoices && VoiceEndpoint.valid(url, model), onClick = {
                            loadingVoices = true
                            scope.launch {
                                voices = providers.listVoices(url, model, format, key)
                                loadingVoices = false
                            }
                        }) { Text(if (loadingVoices) "…" else stringResource(R.string.voice_load_voices)) }
                    }
                    if (voices.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            voices.take(40).forEach { (id, label) ->
                                FilterChip(selected = voice == id, onClick = { voice = id }, label = { Text(label, maxLines = 1) })
                            }
                        }
                    } else {
                        Text(builtInVoiceHint(format), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(language, { language = it.take(20) }, singleLine = true, label = { Text("Language") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(speed, { speed = it.take(5) }, singleLine = true, label = { Text("Speed") }, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("mp3", "wav", "opus", "aac", "flac").forEach { option ->
                            FilterChip(selected = responseFormat == option, onClick = { responseFormat = option }, label = { Text(option) })
                        }
                    }
                }
                OutlinedTextField(key, { key = it }, visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    label = { Text(stringResource(R.string.voice_api_key)) })
                if (failed) Text(stringResource(R.string.save_failed), color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(enabled = !saving && VoiceEndpoint.valid(url, model), onClick = {
                saving = true
                scope.launch {
                    try {
                        providers.save(direction, url, model, voice, key, format, language, speed.toFloatOrNull(), responseFormat)
                        speech.stop(); editing = null
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { failed = true }
                    finally { saving = false }
                }
            }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(enabled = !saving, onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}


private fun builtInVoiceHint(format: VoiceApiFormat): String = when (format) {
    VoiceApiFormat.GEMINI -> "Kore, Puck, Charon, Aoede, Fenrir, Leda, Orus, Zephyr…"
    VoiceApiFormat.DEEPSEEK -> "stella, tide"
    VoiceApiFormat.ELEVENLABS -> "Tap load voices or enter a voice id"
    VoiceApiFormat.OPENAI -> "alloy, ash, ballad, coral, echo, fable, nova, onyx, sage, shimmer…"
}
