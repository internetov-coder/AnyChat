package com.anychat.app.nativeui.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.lerp as lerpFloat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anychat.app.nativeui.AnyChatMark
import com.anychat.app.nativeui.AutoSpeech
import com.anychat.app.nativeui.AttachmentCard
import com.anychat.app.nativeui.AttachmentStrip
import com.anychat.app.nativeui.ConversationViewModel
import com.anychat.app.nativeui.ImageResult
import com.anychat.app.nativeui.NativeSpeechInput
import com.anychat.app.nativeui.R
import com.anychat.app.nativeui.RichMarkdown
import com.anychat.app.nativeui.SpeechOutput
import com.anychat.app.nativeui.VideoResult
import com.anychat.app.nativeui.VoiceInputStatus
import com.anychat.app.nativeui.agent.AgentMcpFormCard
import com.anychat.app.nativeui.agent.AgentQuestionCard
import com.anychat.app.nativeui.agent.AgentStep
import com.anychat.app.nativeui.agent.AgentTimeline
import com.anychat.app.nativeui.agent.ToolApprovalDialog
import com.anychat.app.nativeui.data.AccentPreference
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.nativePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LiveAssistantChat(
    model: ConversationViewModel,
    activation: Int,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    onBackHandler: ((() -> Boolean)?) -> Unit,
) {
    val context = LocalContext.current
    val invocation = remember(activation) { AssistantInvocationStore.load(context) }
    MaterialExpressiveTheme(
        colorScheme = nativePalette(AccentPreference.VIOLET, dark = true),
        motionScheme = MotionScheme.expressive(),
        shapes = androidx.compose.material3.Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
    ) {
        AssistantOverlayContent(model, activation, invocation, onDismiss, onOpenApp, onBackHandler)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AssistantOverlayContent(
    model: ConversationViewModel,
    activation: Int,
    invocation: AssistantInvocation,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    onBackHandler: ((() -> Boolean)?) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val compact = invocation.layout == AssistantLayout.COMPACT
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val activeProfileId by model.activeProfileId.collectAsStateWithLifecycle()
    val profile = profiles.firstOrNull { it.id == activeProfileId }
    val agentName = profile?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.markdown_assistant)
    val turns by model.turns.collectAsStateWithLifecycle()
    val selected by model.conversationId.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val autoSpeech by model.voiceProviders.autoSpeech.collectAsStateWithLifecycle()
    val live by model.live.collectAsStateWithLifecycle()
    val provider by model.provider.collectAsStateWithLifecycle()
    val approvals by model.toolApproval.collectAsStateWithLifecycle()
    val question by model.agentQuestion.collectAsStateWithLifecycle()
    val mcpForm by model.agentMcpForm.collectAsStateWithLifecycle()
    val queued by model.queuedMessages.collectAsStateWithLifecycle()
    val staged by model.stagedAttachments.collectAsStateWithLifecycle()
    val attached by model.conversationAttachments.collectAsStateWithLifecycle()
    val importing by model.importingAttachments.collectAsStateWithLifecycle()
    val steps by model.agentSteps.collectAsStateWithLifecycle()
    val filesByTurn = remember(attached) { attached.groupBy { it.turnId } }
    val tracesByTurn = remember(steps, selected) {
        steps.filter { it.conversationId == selected }.groupBy { it.turnId to it.variantIndex }
    }
    val messages = remember(turns, selected) { turns.filter { it.conversationId == selected } }
    val draftFiles = remember(staged, selected) { staged.filter { it.draftKey == (selected ?: "new") } }
    val pendingQueue = remember(queued, selected) { queued.filter { it.chatId == selected } }

    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val sheet = rememberAssistantSheetState(activation)
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val speechScope = rememberCoroutineScope()
    val speech = remember(context, model) { SpeechOutput(context, speechScope, model.voiceProviders) }
    DisposableEffect(speech) { onDispose { speech.close() } }
    val dictation = remember(context, model) {
        NativeSpeechInput(context, speechScope, model.voiceProviders) { spoken ->
            val current = model.draft.value
            model.updateDraft(listOf(current, spoken).filter { it.isNotBlank() }.joinToString(" "))
        }
    }
    DisposableEffect(dictation) { onDispose { dictation.cancel() } }
    val microphoneDenied = stringResource(R.string.overlay_microphone_denied)
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) dictation.start(locale.toLanguageTag())
        else Toast.makeText(context, microphoneDenied, Toast.LENGTH_SHORT).show()
    }
    val startDictation = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            keyboard?.hide()
            focusManager.clearFocus()
            dictation.start(locale.toLanguageTag())
        } else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    var attachMenu by remember(activation) { mutableStateOf(false) }
    var appFilesOpen by remember(activation) { mutableStateOf(false) }
    var composerHeight by remember { mutableFloatStateOf(with(density) { 64.dp.toPx() }) }
    var capturing by remember(activation) { mutableStateOf(false) }
    var glowProgress by remember(activation) { mutableFloatStateOf(0f) }
    var closing by remember(activation) { mutableStateOf(false) }
    var pendingAutoSpeech by remember(activation) { mutableStateOf(false) }
    val latestAssistant = messages.firstOrNull { it.role == "assistant" && it.status == "complete" && it.content.isNotBlank() }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.addAttachments(uris)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.addAttachments(uris)
    }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) scope.launch {
            val file = saveCaptureBitmap(context, bitmap, "camera")
            if (file != null) model.addAttachments(listOf(Uri.fromFile(file)))
        }
    }
    val captureScreenshot: () -> Unit = {
        if (!capturing) {
            capturing = true
            attachMenu = false
            keyboard?.hide()
            focusManager.clearFocus()
            scope.launch {
                try {
                    val service = PhoneAccessibilityService.currentService()
                    if (service == null || !PhoneAccessibilityService.isEnabled(context)) {
                        val fallback = AssistantScreenContext.screenshotJpeg()
                        if (fallback != null) {
                            val file = saveCaptureBytes(context, fallback, "screenshot")
                            if (file != null) model.addAttachments(listOf(Uri.fromFile(file)))
                            return@launch
                        }
                        Toast.makeText(context, R.string.overlay_screenshot_no_phone_control, Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    delay(200)
                    val bytes = service.captureJpeg() ?: AssistantScreenContext.screenshotJpeg()
                    if (bytes == null || bytes.isEmpty()) {
                        Toast.makeText(context, resources.getString(R.string.overlay_screenshot_failed, "unsupported"), Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val file = saveCaptureBytes(context, bytes, "screenshot")
                    if (file != null) model.addAttachments(listOf(Uri.fromFile(file)))
                } catch (failure: Exception) {
                    Toast.makeText(context, resources.getString(R.string.overlay_screenshot_failed, failure.message.orEmpty()), Toast.LENGTH_SHORT).show()
                } finally {
                    capturing = false
                }
            }
        }
    }

    val dismiss: () -> Unit = {
        keyboard?.hide()
        focusManager.clearFocus()
        dictation.cancel()
        scope.launch { sheet.hide() }
    }
    val currentDismiss by rememberUpdatedState(dismiss)
    val fastSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val rootView = LocalView.current
    val imeVisible = {
        ViewCompat.getRootWindowInsets(rootView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }
    val hideKeyboard = {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    DisposableEffect(attachMenu, appFilesOpen, invocation) {
        onBackHandler {
            when {
                imeVisible() -> { hideKeyboard(); true }
                appFilesOpen -> { appFilesOpen = false; true }
                attachMenu -> { attachMenu = false; true }
                sheet.target == AssistantSheetValue.Full -> {
                    scope.launch { runCatching { sheet.settleAt(AssistantSheetValue.Half, fastSpec) } }
                    true
                }
                compact && sheet.target == AssistantSheetValue.Half -> {
                    scope.launch { runCatching { sheet.settleAt(AssistantSheetValue.Compact, fastSpec) } }
                    true
                }
                else -> { currentDismiss(); true }
            }
        }
        onDispose { onBackHandler(null) }
    }

    LaunchedEffect(activation) {
        model.openChat(null)
        model.toggleAgent(true)
        model.setAssistantScreenNote(AssistantScreenContext.openedOverNote(context))
        snapshotFlow { windowInfo.isWindowFocused && sheet.isPlaced }.first { it }
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(sheet) {
        snapshotFlow { sheet.value }.first { it != AssistantSheetValue.Hidden }
        snapshotFlow { sheet.target }.first { it == AssistantSheetValue.Hidden }
        closing = true
    }
    LaunchedEffect(invocation.glow, invocation.glowSeconds, activation) {
        if (invocation.glow == AssistantGlow.OFF) {
            glowProgress = 0f
        } else {
            glowProgress = 1f
            val frames = (invocation.glowSeconds * 30f).roundToInt().coerceAtLeast(1)
            repeat(frames) { step ->
                if (closing) return@LaunchedEffect
                glowProgress = 1f - (step + 1) / frames.toFloat()
                delay(33)
            }
            glowProgress = 0f
        }
    }
    LaunchedEffect(selected) {
        if (messages.isNotEmpty() && sheet.target == AssistantSheetValue.Compact) {
            runCatching { sheet.settleAt(AssistantSheetValue.Half, fastSpec) }
        }
    }
    LaunchedEffect(busy) {
        if (busy) pendingAutoSpeech = true
    }
    LaunchedEffect(busy, latestAssistant?.id, autoSpeech) {
        val answer = latestAssistant
        if (!busy && pendingAutoSpeech && answer != null && autoSpeech != AutoSpeech.ALWAYS) {
            pendingAutoSpeech = false
            speech.speak(answer.id, answer.content, voice = profile?.speechVoice)
        }
    }
    LaunchedEffect(busy, autoSpeech, selected, activation) {
        if (!busy || autoSpeech != AutoSpeech.ALWAYS) return@LaunchedEffect
        var live = model.live.value
        while (live == null && model.busy.value) { delay(40); live = model.live.value }
        val target = live ?: return@LaunchedEffect
        pendingAutoSpeech = false
        val stream = speech.startStream(target.id, profile?.speechVoice) ?: return@LaunchedEffect
        try {
            var last = ""
            while (model.busy.value) {
                val currentLive = model.live.value
                if (currentLive != null && currentLive.id == target.id && currentLive.text != last) {
                    stream.push(currentLive.text)
                    last = currentLive.text
                }
                delay(70)
            }
            val finalText = model.turns.value.firstOrNull { it.id == target.id }?.content?.takeIf { it.isNotBlank() } ?: last
            stream.finish(finalText)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            stream.cancel()
            throw cancelled
        } catch (_: Exception) {
            stream.cancel()
        }
    }

    val composerDp = with(density) { composerHeight.toDp() }
    val navigationDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val compactHeight = if (compact) composerDp + navigationDp + if (invocation.showOrb) ORB_ZONE else BARE_ZONE else null

    Box(Modifier.fillMaxSize()) {
        AssistantSheet(
            state = sheet,
            compactContentHeight = compactHeight,
            onDismissRequest = dismiss,
            onDismissed = onDismiss,
        ) { chrome, drag ->
            AssistantHeader(
                agentName = agentName,
                onOpenInApp = {
                    keyboard?.hide()
                    focusManager.clearFocus()
                    onOpenApp()
                },
                modifier = drag.collapsing(chrome),
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (messages.isEmpty() && !busy) {
                    AssistantIntro(chrome, restsAtBottom = compact && invocation.showOrb, profile = profile,
                        modifier = Modifier.fillMaxSize())
                } else {
                    val messageAlpha = if (compact) chrome() else 1f
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = messageAlpha },
                        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(messages, key = { it.id }) { turn ->
                            AssistantMessage(
                                turn = turn,
                                live = if (turn.status == "streaming") live?.takeIf { it.id == turn.id } else null,
                                busy = busy,
                                latest = turn.id == messages.firstOrNull()?.id,
                                profile = profile,
                                attachments = filesByTurn[turn.id].orEmpty(),
                                steps = tracesByTurn[turn.id to turn.variantIndex].orEmpty(),
                                model = model,
                                speech = speech,
                            )
                        }
                    }
                    LaunchedEffect(messages.firstOrNull()?.id) {
                        if (messages.isNotEmpty()) runCatching { listState.scrollToItem(0) }
                    }
                }
            }
            question?.let { asked ->
                AssistantQuestionPanel(asked) { model.answerAgentQuestion(asked.id, it) }
            }
            mcpForm?.let { form ->
                androidx.compose.runtime.key(form.id) {
                    AgentMcpFormCard(form) { model.answerAgentMcpForm(form.id, it) }
                }
            }
            approvals?.let { request ->
                androidx.compose.runtime.key(request.id) {
                    AssistantApprovalPanel(request) { model.approveTool(request.id, it) }
                }
            }
            val composerModifier = Modifier
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .onSizeChanged { composerHeight = it.height.toFloat() }
                .composerMargins(chrome)
            AssistantComposer(
                draft = draft,
                onDraft = model::updateDraft,
                busy = busy,
                providerModel = provider?.model.orEmpty(),
                attachments = draftFiles,
                importing = importing,
                queued = pendingQueue,
                dictation = dictation,
                startDictation = startDictation,
                focusRequester = focusRequester,
                onAttach = { attachMenu = !attachMenu },
                onRemoveAttachment = model::removeAttachment,
                onRemoveQueued = model::removeQueuedMessage,
                onResumeQueued = model::resumeQueuedMessages,
                onSend = {
                    if (busy) {
                        model.stop()
                    } else if (model.send(draft, false, "")) {
                        model.updateDraft("")
                        if (compact && sheet.target == AssistantSheetValue.Compact) {
                            scope.launch { runCatching { sheet.settleAt(AssistantSheetValue.Half, fastSpec) } }
                        }
                    }
                },
                onQueue = if (busy && draft.isNotBlank() && pendingQueue.size < 8) ({ model.queueMessage(draft) }) else null,
                modifier = composerModifier,
            )
        }

        if (glowProgress > 0f && invocation.glow != AssistantGlow.OFF) {
            AssistantEdgeGlow(invocation, glowProgress)
        }
        if (attachMenu) {
            AttachPanel(
                context = context,
                onDismiss = { attachMenu = false },
                onPhotos = { attachMenu = false; photoPicker.launch(arrayOf("image/*")) },
                onCamera = { attachMenu = false; runCatching { cameraPicker.launch(null) } },
                onFiles = { attachMenu = false; filePicker.launch(arrayOf("*/*")) },
                onScreenshot = captureScreenshot,
                onAppFiles = { attachMenu = false; appFilesOpen = true },
            )
        }
        if (appFilesOpen) {
            AppFilesPanel(model = model, onDismiss = { appFilesOpen = false })
        }
    }
}

@Composable
private fun AssistantApprovalPanel(approval: com.anychat.app.nativeui.agent.ToolApproval, onDecision: (Boolean) -> Unit) {
    val root = approval.tool == "run_root_shell" || approval.title.startsWith("ROOT")
    Surface(
        color = if (root) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.tool_approval), style = MaterialTheme.typography.titleMedium,
                color = if (root) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)
            Text(approval.title, style = MaterialTheme.typography.labelLarge,
                color = if (root) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary)
            val body = approval.preview?.takeIf { it.isNotBlank() } ?: approval.arguments.takeIf { it.isNotBlank() }
            body?.let {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Text(it.take(6000), Modifier.fillMaxWidth().padding(10.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { onDecision(false) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cancel))
                }
                androidx.compose.material3.Button(onClick = { onDecision(true) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.approve_tool))
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.AssistantHeader(agentName: String, onOpenInApp: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
    ) {
        Text(agentName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = onOpenInApp) {
            Icon(painterResource(R.drawable.ic_open_in_new), stringResource(R.string.overlay_open_in_app))
        }
    }
}

@Composable
private fun AssistantIntro(chrome: () -> Float, restsAtBottom: Boolean, profile: AssistantProfile?, modifier: Modifier = Modifier) {
    val c = chrome()
    val hour = remember { LocalTime.now().hour }
    val greeting = stringResource(when (hour) {
        in 5..11 -> R.string.assistant_greeting_morning
        in 12..17 -> R.string.assistant_greeting_day
        in 18..22 -> R.string.assistant_greeting_evening
        else -> R.string.assistant_greeting_night
    })
    Box(modifier, contentAlignment = if (restsAtBottom) Alignment.BottomCenter else Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(bottom = if (restsAtBottom) 12.dp else 0.dp),
        ) {
            val avatarSize = if (restsAtBottom) lerp(56.dp, 64.dp, c) else 64.dp
            AnyChatMark(
                avatarSize,
                profile = profile,
                modifier = Modifier.graphicsLayer {
                    val scale = lerpFloat(56f / 64f, 1f, if (restsAtBottom) c else 1f)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    alpha = if (restsAtBottom) 1f else c
                },
            )
            if (!restsAtBottom || c > 0.02f) {
                Spacer(Modifier.height(20.dp))
                Text(
                    greeting,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp).graphicsLayer { alpha = if (restsAtBottom) c else 1f },
                )
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    turn: Turn,
    live: com.anychat.app.nativeui.LiveTurn?,
    busy: Boolean,
    latest: Boolean,
    profile: AssistantProfile?,
    attachments: List<StoredAttachment>,
    steps: List<AgentStep>,
    model: ConversationViewModel,
    speech: SpeechOutput,
) {
    if (turn.role == "compaction") {
        val streaming = turn.status == "streaming" && busy
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (streaming) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(if (streaming) R.string.chat_compacting else R.string.chat_compacted_title),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                if (turn.content.isNotBlank()) RichMarkdown(turn.content, false)
            }
        }
        return
    }
    if (turn.role != "user" && turn.role != "assistant") return
    val context = LocalContext.current
    if (turn.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 6.dp, bottomStart = 24.dp),
                modifier = Modifier.widthIn(max = 330.dp),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AttachmentStrip(attachments)
                    if (turn.content.isNotBlank()) SelectionContainer {
                        Text(turn.content, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        return
    }
    val streaming = turn.status == "streaming" && busy
    val text = if (turn.status == "streaming") live?.text ?: turn.content else turn.content
    val reasoning = if (turn.status == "streaming") live?.reasoning ?: turn.reasoning else turn.reasoning
    var reasoningOpen by remember(turn.id) { mutableStateOf(false) }
    val copy = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AnyChat", text))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnyChatMark(26.dp, profile = profile, working = streaming)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (reasoning.isNotBlank()) {
                Surface(
                    onClick = { reasoningOpen = !reasoningOpen },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (streaming) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(if (reasoningOpen) R.string.hide_reasoning else R.string.show_reasoning),
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (reasoningOpen) 180f else 0f))
                        }
                        AnimatedVisibility(reasoningOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                            Column(Modifier.padding(top = 8.dp)) { RichMarkdown(reasoning, streaming) }
                        }
                    }
                }
            }
            AgentTimeline(steps, streaming)
            AttachmentStrip(attachments)
            if (text.isNotBlank()) RichMarkdown(text, streaming)
            turn.imagePath?.let { path -> ImageResult(path, model, onEdit = { model.stageGeneratedImage(path) }, onUse = { model.stageGeneratedImage(path) }, enabled = !busy) }
            turn.videoPath?.let { path -> VideoResult(path, model) }
            if (streaming && text.isBlank() && reasoning.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.generating), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (turn.status == "stopped") {
                Text(stringResource(R.string.message_stopped), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (turn.status == "failed") {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(when (turn.error?.substringBefore('|')) {
                            "429" -> R.string.rate_limited
                            "503", "529" -> R.string.server_busy
                            "network" -> R.string.network_failed
                            else -> R.string.request_failed
                        }),
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            if (!busy && turn.status != "streaming" && (text.isNotBlank() || turn.imagePath != null || turn.videoPath != null)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    if (text.isNotBlank()) {
                        IconButton(onClick = {
                            if (speech.playing == turn.id) speech.stop()
                            else speech.speak(turn.id, text, voice = profile?.speechVoice)
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(if (speech.playing == turn.id) Icons.Default.Close else Icons.Default.PlayArrow,
                                stringResource(if (speech.playing == turn.id) R.string.stop_speaking else R.string.assistant_speak_message),
                                Modifier.size(18.dp))
                        }
                        IconButton(onClick = copy, modifier = Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.assistant_copy_message), Modifier.size(17.dp))
                        }
                        IconButton(onClick = { model.retry(turn.id) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.assistant_retry), Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantQuestionPanel(question: com.anychat.app.nativeui.agent.AgentQuestion, onAnswer: (Int?) -> Unit) {
    androidx.compose.runtime.key(question.id) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
            AgentQuestionCard(question, onAnswer)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AssistantComposer(
    draft: String,
    onDraft: (String) -> Unit,
    busy: Boolean,
    providerModel: String,
    attachments: List<StoredAttachment>,
    importing: Boolean,
    queued: List<com.anychat.app.nativeui.data.SavedQueuedMessage>,
    dictation: NativeSpeechInput,
    startDictation: () -> Unit,
    focusRequester: androidx.compose.ui.focus.FocusRequester,
    onAttach: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onResumeQueued: () -> Unit,
    onSend: () -> Unit,
    onQueue: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val listening = dictation.status == VoiceInputStatus.LISTENING
    val transcribing = dictation.status == VoiceInputStatus.PROCESSING
    val hasContent = draft.isNotBlank() || attachments.isNotEmpty()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        color = colors.surfaceContainerHighest,
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
            if (listening || transcribing || dictation.status == VoiceInputStatus.FAILED) {
                Text(
                    stringResource(when {
                        listening -> R.string.voice_listening
                        transcribing -> R.string.voice_transcribing
                        else -> R.string.voice_recognition_failed
                    }),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dictation.status == VoiceInputStatus.FAILED) colors.error else colors.primary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
            if (listening) {
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { dictation.volume },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                )
            }
            AttachmentStrip(attachments, onRemove = onRemoveAttachment)
            if (queued.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.queued_messages), style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (!busy) TextButton(onClick = onResumeQueued) { Text(stringResource(R.string.queue_resume)) }
                    }
                    Column(Modifier.heightIn(max = 72.dp).verticalScroll(rememberScrollState())) {
                        queued.forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                IconButton(onClick = { onRemoveQueued(item.id) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, stringResource(R.string.assistant_queue_remove), Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
            if (importing) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                IconButton(
                    onClick = { if (listening || transcribing) dictation.cancel() else onAttach() },
                    modifier = Modifier.size(48.dp),
                ) {
                    if (listening || transcribing) Icon(Icons.Default.Close, stringResource(R.string.cancel))
                    else Icon(painterResource(R.drawable.ic_attachment), stringResource(R.string.composer_tools))
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraft,
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    maxLines = 5,
                    readOnly = listening || transcribing,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                    decorationBox = { input ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) {
                                Text(
                                    dictation.partial.takeIf { listening && it.isNotBlank() } ?: stringResource(R.string.chat_input_hint),
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            input()
                        }
                    },
                )
                if (busy && onQueue != null) {
                    IconButton(onClick = onQueue, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_send_up), stringResource(R.string.queue_message))
                    }
                }
                FilledIconButton(
                    onClick = {
                        when {
                            listening -> dictation.stop()
                            transcribing -> Unit
                            busy -> onSend()
                            hasContent -> onSend()
                            else -> startDictation()
                        }
                    },
                    enabled = !transcribing,
                    modifier = Modifier.size(48.dp),
                ) {
                    when {
                        listening -> Icon(Icons.Default.Check, stringResource(R.string.stop))
                        busy -> Icon(painterResource(R.drawable.ic_stop_reply), stringResource(R.string.stop))
                        hasContent -> Icon(painterResource(R.drawable.ic_send_up), stringResource(R.string.send))
                        else -> Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_input))
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachPanel(
    context: Context,
    onDismiss: () -> Unit,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onScreenshot: () -> Unit,
    onAppFiles: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                AssistantSheetHandle(Modifier.align(Alignment.CenterHorizontally))
                Text(stringResource(R.string.assistant_attach_title), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 8.dp, bottom = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AttachTile(R.drawable.ic_photo, stringResource(R.string.assistant_attach_photos), onPhotos, Modifier.weight(1f))
                    AttachTile(R.drawable.ic_camera, stringResource(R.string.assistant_attach_camera), onCamera, Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AttachTile(R.drawable.ic_attachment, stringResource(R.string.assistant_attach_files), onFiles, Modifier.weight(1f))
                    AttachTile(R.drawable.ic_screenshot, stringResource(R.string.assistant_attach_screenshot), onScreenshot, Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    onClick = onAppFiles,
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.size(40.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_folder_outline), null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(22.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.assistant_attach_app_files), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.assistant_attach_app_files_hint), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachTile(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                }
            }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AppFilesPanel(model: ConversationViewModel, onDismiss: () -> Unit) {
    val files by remember(model) { model.fileLibrary() }.collectAsState(initial = emptyList())
    var selected by remember { mutableStateOf(emptySet<String>()) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.72f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp)) {
                AssistantSheetHandle(Modifier.align(Alignment.CenterHorizontally))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.assistant_attach_app_files), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (selected.isNotEmpty()) {
                        TextButton(onClick = {
                            model.stageLibraryFiles(selected)
                            onDismiss()
                        }) { Text(stringResource(R.string.assistant_app_files_attach, selected.size)) }
                    }
                }
                Text(stringResource(R.string.assistant_attach_app_files_hint), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                if (files.isEmpty()) {
                    Text(stringResource(R.string.assistant_attach_app_files_empty), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp))
                } else LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(files, key = { it.id }) { file ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(
                                checked = file.id in selected,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + file.id else selected - file.id
                                },
                            )
                            AttachmentCard(file, modifier = Modifier.weight(1f), onLongClick = {
                                selected = if (file.id in selected) selected - file.id else selected + file.id
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantEdgeGlow(invocation: AssistantInvocation, progress: Float) {
    val colors = MaterialTheme.colorScheme
    val grid = invocation.glowGrid
    val thickness = invocation.glowThickness
    Canvas(Modifier.fillMaxSize()) {
        val alpha = (progress * 0.85f).coerceIn(0f, 1f)
        val stroke = 6.dp.toPx() * thickness
        val brush = if (invocation.glow == AssistantGlow.RAINBOW) {
            Brush.sweepGradient(listOf(Color(0xFFFF5252), Color(0xFFFFD740), Color(0xFF69F0AE), Color(0xFF40C4FF), Color(0xFFB388FF), Color(0xFFFF5252)))
        } else Brush.linearGradient(listOf(colors.primary, colors.tertiary, colors.primary))
        drawRoundRect(
            brush = brush,
            topLeft = Offset(stroke / 2, stroke / 2),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(28.dp.toPx()),
            alpha = alpha,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (grid) {
            val step = 18.dp.toPx()
            var y = step / 2
            while (y < size.height) {
                var x = step / 2
                while (x < size.width) {
                    drawCircle(colors.primary, radius = 1.6.dp.toPx(), center = Offset(x, y), alpha = alpha * 0.35f)
                    x += step
                }
                y += step
            }
        }
    }
}

private fun saveCaptureBitmap(context: Context, bitmap: Bitmap, prefix: String): File? {
    val directory = File(context.cacheDir, "assistant-capture").apply { mkdirs() }
    val file = File(directory, "$prefix-${System.currentTimeMillis()}.jpg")
    return runCatching {
        file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
        if (file.length() > 0) file else null
    }.getOrNull()
}

private fun saveCaptureBytes(context: Context, bytes: ByteArray, prefix: String): File? {
    val directory = File(context.cacheDir, "assistant-capture").apply { mkdirs() }
    val file = File(directory, "$prefix-${System.currentTimeMillis()}.jpg")
    return runCatching {
        file.writeBytes(bytes)
        if (file.length() > 0) file else null
    }.getOrNull()
}

private fun Modifier.composerMargins(chrome: () -> Float): Modifier = layout { measurable, constraints ->
    val card = chrome()
    val side = lerp(COMPACT_SIDE_MARGIN, CARD_SIDE_MARGIN, card).roundToPx()
    val top = CARD_VERTICAL_MARGIN.roundToPx()
    val bottom = lerp(COMPACT_BOTTOM_MARGIN, CARD_VERTICAL_MARGIN, card).roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = -2 * side, vertical = -(top + bottom)))
    layout(placeable.width + 2 * side, placeable.height + top + bottom) { placeable.place(side, top) }
}

private val ORB_ZONE: Dp = 92.dp
private val BARE_ZONE: Dp = 8.dp
private val COMPACT_SIDE_MARGIN = 20.dp
private val COMPACT_BOTTOM_MARGIN = 20.dp
private val CARD_SIDE_MARGIN = 8.dp
private val CARD_VERTICAL_MARGIN = 4.dp
private val DEFAULT_COMPOSER_HEIGHT = 64.dp
