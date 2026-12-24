package com.anychat.app.nativeui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat

internal enum class SetupPreset(val title: Int, val caption: Int, val agentEnabled: Boolean) {
    CHAT(R.string.setup_chat_mode, R.string.setup_chat_detail, false),
    ASSISTANT(R.string.setup_agent_mode, R.string.setup_agent_detail, true),
}

internal enum class ProviderPreset(val label: String, val url: String, val format: ProviderFormat) {
    OPENAI("OpenAI", "https://api.openai.com/v1", ProviderFormat.OPENAI),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", ProviderFormat.ANTHROPIC),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", ProviderFormat.GEMINI),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", ProviderFormat.OPENAI),
    CUSTOM("", "", ProviderFormat.OPENAI);

    fun draft() = ProviderConfig(name = label, baseUrl = url, model = "", format = format.name)
}

@Composable
internal fun SetupScreen(hasProvider: Boolean, model: ConversationViewModel, stage: Int, onStage: (Int) -> Unit,
    preset: SetupPreset, onPreset: (SetupPreset) -> Unit, onConfigure: (ProviderPreset) -> Unit, onFinish: (SetupPreset) -> Unit) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) model.setResponseNotifications(true)
    }
    Scaffold(bottomBar = {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = { if (stage == 0) onFinish(preset) else onStage(stage - 1) }) {
                Text(stringResource(if (stage == 0) R.string.setup_skip else R.string.back))
            }
            Button(onClick = { if (stage == 3) onFinish(preset) else onStage(stage + 1) }, Modifier.weight(1f)) {
                Text(stringResource(if (stage == 3) R.string.setup_finish else R.string.setup_next))
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).statusBarsPadding()) {
            LinearProgressIndicator(progress = { (stage + 1) / 4f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp))
            AnimatedContent(stage, Modifier.weight(1f), label = "First run", transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                (fadeIn(tween(190)) + slideInHorizontally(tween(280)) { it * direction / 4 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(220)) { -it * direction / 6 })
            }) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (page == 0) AnyChatMark(128.dp, Modifier.align(Alignment.CenterHorizontally), lively = true)
                    Text(stringResource(when (page) {
                        0 -> R.string.setup_welcome
                        1 -> R.string.setup_mode_title
                        2 -> R.string.setup_provider_title
                        else -> R.string.setup_permissions_title
                    }), style = MaterialTheme.typography.headlineLarge)
                    when (page) {
                        0 -> Text(stringResource(R.string.setup_welcome_detail), style = MaterialTheme.typography.bodyLarge)
                        1 -> SetupPreset.entries.forEach { option ->
                            Surface(onClick = { onPreset(option) }, shape = MaterialTheme.shapes.extraLarge,
                                color = if (preset == option) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    RadioButton(preset == option, onClick = null)
                                    Column {
                                        Text(stringResource(option.title), style = MaterialTheme.typography.titleMedium)
                                        Text(stringResource(option.caption), style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        }
                        2 -> {
                            Text(stringResource(if (hasProvider) R.string.setup_provider_ready else R.string.setup_provider_detail), style = MaterialTheme.typography.bodyLarge)
                            ProviderPreset.entries.forEach { provider ->
                                FilledTonalButton(onClick = { onConfigure(provider) }, Modifier.fillMaxWidth()) {
                                    Text(provider.label.ifBlank { stringResource(R.string.setup_provider_custom) })
                                }
                            }
                        }
                        else -> {
                            Text(stringResource(R.string.setup_permissions_detail), style = MaterialTheme.typography.bodyLarge)
                            FilledTonalButton(onClick = {
                                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else model.setResponseNotifications(true)
                            }) { Text(stringResource(R.string.response_notifications)) }
                        }
                    }
                }
            }
        }
    }
}
