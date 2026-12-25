package com.anychat.app.nativeui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.AppLanguage
import com.anychat.app.nativeui.data.AppLanguages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

internal enum class ProviderPreset(val label: String, val url: String, val format: ProviderFormat) {
    OPENAI("OpenAI", "https://api.openai.com/v1", ProviderFormat.OPENAI),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", ProviderFormat.ANTHROPIC),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", ProviderFormat.GEMINI),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", ProviderFormat.OPENAI),
    CUSTOM("", "", ProviderFormat.OPENAI);

    fun draft() = ProviderConfig(name = label, baseUrl = url, model = "", format = format.name)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SetupScreen(
    model: ConversationViewModel, step: SetupStep, steps: List<SetupStep>, onStep: (SetupStep) -> Unit,
    draft: SetupDraft, onDraft: (SetupDraft) -> Unit, onConfigure: (ProviderPreset) -> Unit,
    onPickModel: () -> Unit, onRestore: () -> Unit, onFinish: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val provider by model.provider.collectAsStateWithLifecycle()
    val configuredProviders by model.providers.collectAsStateWithLifecycle()
    val notifications by model.responseNotifications.collectAsStateWithLifecycle()
    val mediaPermissions = remember {
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    fun mediaGranted() = mediaPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var hasMicrophone by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var hasMediaAccess by remember { mutableStateOf(mediaGranted()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasMicrophone = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        hasMediaAccess = mediaGranted()
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasMicrophone = it }
    val mediaRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { hasMediaAccess = mediaGranted() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), model::setResponseNotifications)
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val page = steps.indexOf(step).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = page) { steps.size }
    val haptic = workspaceHaptic()
    val currentSteps by rememberUpdatedState(steps)
    val selectedStep by rememberUpdatedState(step)
    val stepChanged by rememberUpdatedState(onStep)
    LaunchedEffect(page, steps) {
        if (page != pager.settledPage) pager.animateScrollToPage(page)
    }
    LaunchedEffect(pager) {
        var dragFrom: SetupStep? = null
        pager.interactionSource.interactions.collect { event ->
            when (event) {
                is DragInteraction.Start -> dragFrom = selectedStep
                is DragInteraction.Cancel -> dragFrom = null
                is DragInteraction.Stop -> {
                    val origin = dragFrom
                    dragFrom = null
                    launch {
                        snapshotFlow { !pager.isScrollInProgress }.first { it }
                        val destination = currentSteps.getOrNull(pager.settledPage)
                        if (origin != null && selectedStep == origin && destination != null && destination != origin) {
                            haptic(HapticFeedbackType.SegmentTick)
                            stepChanged(destination)
                        }
                    }
                }
                else -> Unit
            }
        }
    }
    fun go(index: Int) {
        if (index !in steps.indices || pager.isScrollInProgress) return
        haptic(HapticFeedbackType.SegmentTick)
        onStep(steps[index])
    }
    val progress by animateFloatAsState((page + 1f) / steps.size, spring(stiffness = 420f), label = "Setup completion")
    Box(Modifier.fillMaxSize()) {
        SetupBackdrop { (pager.currentPage + pager.currentPageOffsetFraction) / (steps.size - 1).coerceAtLeast(1) }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (step != SetupStep.DONE) TextButton(onClick = {
                    val providerPage = steps.indexOf(SetupStep.PROVIDER)
                    if (providerPage > page && configuredProviders.isEmpty()) go(providerPage) else onFinish(false)
                }, enabled = !pager.isScrollInProgress) { Text(stringResource(R.string.setup_skip)) }
            }
            HorizontalPager(
                state = pager, modifier = Modifier.weight(1f), userScrollEnabled = page > 0,
                key = { index -> steps[index].name },
            ) { index ->
                val destination = steps[index]
                Column(
                    Modifier.fillMaxSize().graphicsLayer {
                        val offset = (pager.currentPage + pager.currentPageOffsetFraction - index).coerceIn(-1f, 1f)
                        alpha = 1f - .34f * offset.absoluteValue
                        translationX = size.width * offset * .06f
                    }.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (destination == SetupStep.WELCOME || destination == SetupStep.DONE) {
                        AnyChatMark(if (destination == SetupStep.WELCOME) 120.dp else 88.dp, Modifier.align(Alignment.CenterHorizontally),
                            profile = draft.profile("setup-preview"), lively = true)
                    }
                    Text(stringResource(destination.title), style = MaterialTheme.typography.headlineLarge)
                    when (destination) {
                        SetupStep.WELCOME -> SetupParagraph(R.string.setup_welcome_detail)
                        SetupStep.ABOUT -> {
                            SetupParagraph(R.string.setup_about_detail)
                            OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.backup_migration)) }
                        }
                        SetupStep.GOALS -> {
                            SetupParagraph(R.string.setup_goals_detail)
                            SetupGoal.entries.forEach { choice -> SetupOption(choice.label, draft.hasGoal(choice)) { onDraft(draft.toggle(choice)) } }
                        }
                        SetupStep.EXPERIENCE -> {
                            SetupParagraph(R.string.setup_experience_detail)
                            SetupExperience.entries.forEach { choice -> SetupOption(choice.label, draft.hasExperience(choice)) { onDraft(draft.toggle(choice)) } }
                        }
                        SetupStep.PLACES -> {
                            SetupParagraph(R.string.setup_places_detail)
                            SetupPlace.entries.forEach { choice -> SetupOption(choice.label, draft.hasPlace(choice)) { onDraft(draft.toggle(choice)) } }
                        }
                        SetupStep.MODE -> Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SetupPreset.entries.forEach { choice ->
                                SetupOption(choice.title, draft.preset == choice, choice.caption, single = true,
                                    recommended = draft.recommendation == choice) { onDraft(draft.copy(chosen = choice)) }
                            }
                        }
                        SetupStep.AGENTS -> {
                            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                ProfileBadgeTone.entries.forEachIndexed { index, tone ->
                                    val shape = ProfileBadgeShape.entries[index % ProfileBadgeShape.entries.size]
                                    AnyChatMark(62.dp, profile = draft.copy(tone = tone, shape = shape).profile("preview-$index"), lively = true)
                                }
                            }
                            SetupParagraph(R.string.setup_agents_detail)
                        }
                        SetupStep.ABILITIES -> {
                            SetupParagraph(R.string.setup_abilities_detail)
                            SetupInfo(R.string.file_library, R.string.setup_ability_files)
                            SetupInfo(R.string.profile_memory, R.string.setup_ability_memory)
                            SetupInfo(R.string.tasks, R.string.setup_ability_tasks)
                        }
                        SetupStep.PROVIDER -> {
                            SetupParagraph(if (configuredProviders.isEmpty()) R.string.setup_provider_detail else R.string.setup_provider_ready)
                            if (configuredProviders.isNotEmpty()) FilledTonalButton(onClick = onPickModel, modifier = Modifier.fillMaxWidth()) {
                                Text(provider?.model?.takeIf { it.isNotBlank() } ?: stringResource(R.string.select_model))
                            }
                            ProviderPreset.entries.forEach { template ->
                                OutlinedButton(onClick = { onConfigure(template) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(template.label.ifBlank { stringResource(R.string.setup_provider_custom) })
                                }
                            }
                        }
                        SetupStep.ASSISTANT -> {
                            SetupParagraph(R.string.setup_assistant_detail)
                            FilledTonalButton(onClick = { runCatching { roleRequest.launch(assistantRoleIntent(context)) } }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.system_assistant))
                            }
                        }
                        SetupStep.PERMISSIONS -> {
                            SetupParagraph(R.string.setup_permissions_detail)
                            FilledTonalButton(onClick = {
                                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else model.setResponseNotifications(true)
                            }, enabled = !notifications, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.response_notifications)) }
                            if (draft.wantsMicrophone) {
                                SetupParagraph(R.string.setup_microphone_detail)
                                FilledTonalButton(onClick = { microphone.launch(Manifest.permission.RECORD_AUDIO) }, enabled = !hasMicrophone,
                                    modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.voice_input)) }
                            }
                            SetupParagraph(R.string.setup_media_detail)
                            FilledTonalButton(onClick = { mediaRequest.launch(mediaPermissions) }, enabled = !hasMediaAccess,
                                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.setup_media_permission)) }
                        }
                        SetupStep.FIRST_PROFILE -> SetupProfile(draft, onDraft)
                        SetupStep.DONE -> {
                            SetupParagraph(R.string.setup_done_detail)
                            SetupInfo(draft.preset.title, draft.preset.caption)
                        }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (page > 0) FilledTonalIconButton(onClick = { go(page - 1) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        } else if (step == SetupStep.WELCOME) SetupLanguageButton()
                        Button(onClick = { if (page == steps.lastIndex) onFinish(true) else go(page + 1) },
                            enabled = !pager.isScrollInProgress, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text(stringResource(when {
                                page == steps.lastIndex -> R.string.setup_finish
                                step == SetupStep.WELCOME -> R.string.setup_start
                                else -> R.string.setup_next
                            }))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupLanguageButton() {
    val activity = LocalActivity.current as? MainActivity ?: return
    val context = LocalContext.current
    val language = AppLanguages.selected(context)
    val label = stringResource(R.string.app_language)
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilledTonalButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            AppLanguage.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.nativeName ?: stringResource(R.string.theme_system)) },
                    trailingIcon = if (option == language) ({ Icon(Icons.Default.Check, null) }) else null,
                    onClick = { expanded = false; activity.selectLanguage(option) })
            }
        }
    }
}

@Composable
private fun SetupBackdrop(progress: () -> Float) {
    val scheme = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val travel = progress().coerceIn(0f, 1f)
        val center = Offset(size.width * (.12f + .72f * travel), size.height * (.19f + .12f * travel))
        drawRect(Brush.radialGradient(listOf(scheme.primaryContainer.copy(alpha = .77f), Color.Transparent), center = center,
            radius = size.maxDimension * .55f))
        val second = Offset(size.width * (.95f - travel * .78f), size.height * .83f)
        drawRect(Brush.radialGradient(listOf(scheme.tertiaryContainer.copy(alpha = .56f), Color.Transparent), center = second,
            radius = size.maxDimension * .48f))
    }
}

@Composable
private fun SetupParagraph(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SetupOption(title: Int, selected: Boolean, caption: Int? = null, single: Boolean = false, recommended: Boolean = false, onClick: () -> Unit) {
    val haptic = workspaceHaptic()
    val select = { haptic(HapticFeedbackType.SegmentTick); onClick() }
    val action = if (single) Modifier.selectable(selected, role = Role.RadioButton, onClick = select)
        else Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { select() })
    Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().then(action).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (single) RadioButton(selected, onClick = null) else Checkbox(selected, onCheckedChange = null)
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                caption?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                if (recommended) Text(stringResource(R.string.setup_recommended), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SetupInfo(title: Int, detail: Int) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SetupProfile(draft: SetupDraft, onDraft: (SetupDraft) -> Unit) {
    AnyChatMark(104.dp, Modifier.align(Alignment.CenterHorizontally), profile = draft.profile("setup-preview"), lively = true)
    SetupParagraph(R.string.setup_first_profile_detail)
    OutlinedTextField(draft.profileName, { onDraft(draft.copy(profileName = it.take(80))) },
        label = { Text(stringResource(R.string.profile_name)) }, placeholder = { Text("Pebble") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ProfileBadgeShape.entries.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { shape ->
                    val selected = draft.shape == shape
                    Surface(onClick = { onDraft(draft.copy(shape = shape)) }, shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.size(46.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            AnyChatMark(32.dp, profile = draft.copy(shape = shape).profile("pick-${shape.name}"))
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProfileBadgeTone.entries.forEach { tone ->
                FilterChip(draft.tone == tone, { onDraft(draft.copy(tone = tone)) }, label = { Text(stringResource(tone.label)) })
            }
        }
    }
}
