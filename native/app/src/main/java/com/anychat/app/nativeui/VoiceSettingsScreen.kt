package com.anychat.app.nativeui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ProviderFormat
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
        var format by rememberSaveable(direction) { mutableStateOf(endpoint?.format ?: ProviderFormat.OPENAI) }
        var url by rememberSaveable(direction) { mutableStateOf(endpoint?.url.orEmpty()) }
        var model by rememberSaveable(direction) { mutableStateOf(endpoint?.model.orEmpty()) }
        var voice by rememberSaveable(direction) { mutableStateOf(endpoint?.voice ?: "alloy") }
        var key by remember(direction) { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!saving) editing = null }, title = { Text(stringResource(R.string.voice_configure)) },
            text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Format", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(ProviderFormat.OPENAI, ProviderFormat.GEMINI, ProviderFormat.ELEVENLABS, ProviderFormat.DEEPSEEK).forEach { option ->
                        FilterChip(selected = format == option, onClick = {
                            val previous = format
                            format = option
                            if (url.isBlank() || url == VoiceEndpoint.defaultUrl(previous)) url = VoiceEndpoint.defaultUrl(option)
                            val oldModel = if (direction == VoiceDirection.INPUT) VoiceEndpoint.defaultTranscriptionModel(previous) else VoiceEndpoint.defaultSpeechModel(previous)
                            if (model.isBlank() || model == oldModel) model = if (direction == VoiceDirection.INPUT) VoiceEndpoint.defaultTranscriptionModel(option) else VoiceEndpoint.defaultSpeechModel(option)
                            if (voice.isBlank() || voice == VoiceEndpoint.defaultVoice(previous)) voice = VoiceEndpoint.defaultVoice(option)
                        }, label = { Text(when (option) {
                            ProviderFormat.OPENAI, ProviderFormat.RESPONSES -> "OpenAI"
                            ProviderFormat.GEMINI -> "Gemini"
                            ProviderFormat.ELEVENLABS -> "ElevenLabs"
                            ProviderFormat.DEEPSEEK -> "DeepSeek"
                            ProviderFormat.ANTHROPIC -> "Anthropic"
                        }) })
                    }
                }
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text(stringResource(R.string.voice_base_url)) })
                OutlinedTextField(model, { model = it }, singleLine = true, label = { Text(stringResource(R.string.voice_model_id)) })
                if (direction == VoiceDirection.OUTPUT) OutlinedTextField(voice, { voice = it }, singleLine = true, label = { Text(stringResource(R.string.voice_voice_id)) })
                OutlinedTextField(key, { key = it }, visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    label = { Text(stringResource(R.string.voice_api_key)) })
                if (failed) Text(stringResource(R.string.save_failed), color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton(enabled = !saving && VoiceEndpoint.valid(url, model), onClick = {
                saving = true
                scope.launch {
                    try { providers.save(direction, url, model, voice, key, format); speech.stop(); editing = null }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { failed = true }
                    finally { saving = false }
                }
            }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(enabled = !saving, onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } })
    }
}
