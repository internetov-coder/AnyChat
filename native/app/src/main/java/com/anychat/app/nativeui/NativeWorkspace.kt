package com.anychat.app.nativeui

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.VideoView
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anychat.app.nativeui.data.Appearance
import com.anychat.app.nativeui.agent.AgentSettingsScreen
import com.anychat.app.nativeui.agent.AgentStep
import com.anychat.app.nativeui.agent.AgentTimeline
import com.anychat.app.nativeui.agent.AgentMcpFormCard
import com.anychat.app.nativeui.agent.AgentQuestionCard
import com.anychat.app.nativeui.assistant.AssistantSettingsScreen
import com.anychat.app.nativeui.agent.Skill
import com.anychat.app.nativeui.agent.SkillMarkdown
import com.anychat.app.nativeui.agent.AnswerSources
import com.anychat.app.nativeui.agent.suggestedReplies
import com.anychat.app.nativeui.agent.ToolApprovalDialog
import com.anychat.app.nativeui.tasks.TasksScreen
import com.anychat.app.nativeui.data.Conversation
import com.anychat.app.nativeui.data.SavedQueuedMessage
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.network.PhotoOptions
import com.anychat.app.nativeui.network.encodePhotoOptions
import com.anychat.app.nativeui.network.isGrokImageModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal enum class HistorySection(val label: Int) {
    CHATS(R.string.history_chats), ARCHIVE(R.string.history_archive), TRASH(R.string.history_trash);

    fun contains(chat: Conversation): Boolean = when (this) {
        CHATS -> chat.trashedAt == null && !chat.archived
        ARCHIVE -> chat.trashedAt == null && chat.archived
        TRASH -> chat.trashedAt != null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NativeWorkspace(appearanceModel: PreviewViewModel, appearance: Appearance, model: ConversationViewModel, onHistory: () -> Unit) {
    val privateModel: PrivateChatViewModel = viewModel()
    val privateBusy by privateModel.busy.collectAsStateWithLifecycle()
    val privateImporting by privateModel.importing.collectAsStateWithLifecycle()
    val privateEntries by privateModel.entries.collectAsStateWithLifecycle()
    val privateDraft by privateModel.draft.collectAsStateWithLifecycle()
    val privateFiles by privateModel.files.collectAsStateWithLifecycle()
    val providers by model.providers.collectAsStateWithLifecycle()
    val providerListReady by model.providerListReady.collectAsStateWithLifecycle()
    val setupFinished by appearanceModel.setupFinished.collectAsStateWithLifecycle()
    val provider by model.provider.collectAsStateWithLifecycle()
    val conversations by model.conversations.collectAsStateWithLifecycle()
    val projects by model.projects.collectAsStateWithLifecycle()
    val folders by model.folders.collectAsStateWithLifecycle()
    val folderFilter by model.folderFilter.collectAsStateWithLifecycle()
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val headerStyle by model.chatHeaderStyle.collectAsStateWithLifecycle()
    val contextDisplay by model.chatContextDisplay.collectAsStateWithLifecycle()
    val showTokenUsage by model.showTokenUsage.collectAsStateWithLifecycle()
    val defaultProfileId by model.defaultProfileId.collectAsStateWithLifecycle()
    val projectFilter by model.projectFilter.collectAsStateWithLifecycle()
    val profileId by model.activeProfileId.collectAsStateWithLifecycle()
    val historySearch by model.search.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val autoSpeech by model.voiceProviders.autoSpeech.collectAsStateWithLifecycle()
    var dictatedDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var voiceBaseline by rememberSaveable { mutableStateOf<Long?>(null) }
    var requestedPlayback by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val appLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val speechScope = rememberCoroutineScope()
    val speech = remember(context, model, speechScope) { SpeechOutput(context, speechScope, model.voiceProviders) }
    DisposableEffect(speech) { onDispose { speech.close() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { requestedPlayback = false; speech.stop() }
    val incomingShare by appearanceModel.incomingShare.collectAsStateWithLifecycle()
    val navigationRequest by appearanceModel.navigationRequest.collectAsStateWithLifecycle()
    val dictation = remember(context, model, speechScope) { NativeSpeechInput(context, speechScope, model.voiceProviders) { spoken ->
        val combined = listOf(model.draft.value, spoken).filter { it.isNotBlank() }.joinToString(" ")
        dictatedDraft = combined
        model.updateDraft(combined)
    } }
    DisposableEffect(dictation) { onDispose { dictation.cancel() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { dictation.cancel() }
    val microphoneDenied = stringResource(R.string.voice_permission_denied)
    var pendingDictation by remember { mutableStateOf(false) }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (pendingDictation) {
            if (allowed) dictation.start(appLocale.toLanguageTag())
            else Toast.makeText(context, microphoneDenied, Toast.LENGTH_SHORT).show()
        }
        pendingDictation = false
    }

    var historySection by rememberSaveable { mutableStateOf(HistorySection.CHATS) }
    var markedChats by remember { mutableStateOf(emptySet<String>()) }
    val historyListState = rememberLazyListState()
    val selected by model.conversationId.collectAsStateWithLifecycle()
    LaunchedEffect(selected) { dictation.cancel(); pendingDictation = false }
    val agentEnabled by model.agentEnabled.collectAsStateWithLifecycle()
    val skills by model.skills.collectAsStateWithLifecycle()
    val approval by model.toolApproval.collectAsStateWithLifecycle()
    val agentQuestion by model.agentQuestion.collectAsStateWithLifecycle()
    val agentMcpForm by model.agentMcpForm.collectAsStateWithLifecycle()
    val queuedMessages by model.queuedMessages.collectAsStateWithLifecycle()
    var editingQueuedId by rememberSaveable { mutableStateOf<String?>(null) }
    val agentSteps by model.agentSteps.collectAsStateWithLifecycle()
    val tracesByTurn = remember(agentSteps, selected) { agentSteps.filter { it.conversationId == selected }.groupBy { it.turnId to it.variantIndex } }
    val loadedTurns by model.turns.collectAsStateWithLifecycle()
    val staged by model.stagedAttachments.collectAsStateWithLifecycle()
    val attached by model.conversationAttachments.collectAsStateWithLifecycle()
    val importing by model.importingAttachments.collectAsStateWithLifecycle()
    val draftFiles = staged.filter { it.draftKey == (selected ?: "new") }
    val filesByTurn = remember(attached) { attached.groupBy { it.turnId } }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.addAttachments(uris)
    }
    val turns = remember(loadedTurns, selected) { loadedTurns.filter { it.conversationId == selected } }
    val busy by model.busy.collectAsStateWithLifecycle()
    val activeChats by model.activeChatIds.collectAsStateWithLifecycle()
    val latestSpeechTurn = turns.firstOrNull { it.role == "assistant" && !it.imageRequest }
    LaunchedEffect(busy, latestSpeechTurn?.id, latestSpeechTurn?.status, requestedPlayback, speech.available, autoSpeech) {
        val answer = latestSpeechTurn
        if (!busy && requestedPlayback && answer != null && answer.id != voiceBaseline && answer.status != "streaming") {
            if (autoSpeech == AutoSpeech.NEVER || answer.status != "complete" || answer.content.isBlank()) requestedPlayback = false
            else if (autoSpeech == AutoSpeech.ALWAYS) requestedPlayback = false
            else if (speech.available != null || model.voiceProviders.output.value != null) {
                requestedPlayback = false
                speech.speak(answer.id, answer.content, voice = profiles.firstOrNull { it.id == profileId }?.speechVoice)
            }
        }
    }
    LaunchedEffect(busy, autoSpeech, selected) {
        if (!busy || autoSpeech != AutoSpeech.ALWAYS) return@LaunchedEffect
        var live = model.live.value
        while (live == null && model.busy.value) { kotlinx.coroutines.delay(40); live = model.live.value }
        val target = live ?: return@LaunchedEffect
        val stream = speech.startStream(target.id, profiles.firstOrNull { it.id == profileId }?.speechVoice) ?: return@LaunchedEffect
        try {
            var last = ""
            while (model.busy.value) {
                val currentLive = model.live.value
                if (currentLive != null && currentLive.id == target.id && currentLive.text != last) {
                    stream.push(currentLive.text)
                    last = currentLive.text
                }
                kotlinx.coroutines.delay(70)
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
    val measuredContext by model.contextBytes.collectAsStateWithLifecycle()
    val pageSize by model.loadedPageSize.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val current = conversations.firstOrNull { it.id == selected }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val historyUndo by model.historyUndo.collectAsStateWithLifecycle()
    val undoLabel = stringResource(R.string.history_undo)
    val undoMessage = historyUndo?.let {
        stringResource(when (it.archived) {
            true -> R.string.history_archived_notice
            false -> R.string.history_unarchived_notice
            null -> R.string.history_trashed_notice
        })
    }
    var screen by rememberSaveable { mutableStateOf("home") }
    var chromeScreen by rememberSaveable { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (chromeScreen == screen) return@LaunchedEffect
        if (WorkspaceUiPolicy.chromeFollowsImmediately(screen)) chromeScreen = screen
        else {
            kotlinx.coroutines.delay(320)
            chromeScreen = screen
        }
    }
    LaunchedEffect(historyUndo, undoMessage, screen) {
        val action = historyUndo ?: return@LaunchedEffect
        if (!WorkspaceUiPolicy.undoSnackbarVisible(screen)) {
            snackbar.currentSnackbarData?.dismiss()
            model.finishHistoryUndo(action, undo = false)
            return@LaunchedEffect
        }
        val result = snackbar.showSnackbar(undoMessage.orEmpty(), undoLabel, withDismissAction = true, duration = SnackbarDuration.Short)
        model.finishHistoryUndo(action, result == SnackbarResult.ActionPerformed)
    }
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    var setupStep by rememberSaveable { mutableStateOf(SetupStep.WELCOME) }
    var setupDraft by rememberSaveable(stateSaver = SetupDraft.Saver) { mutableStateOf(SetupDraft()) }
    var setupRetake by rememberSaveable { mutableStateOf(false) }
    var setupBackup by rememberSaveable { mutableStateOf(false) }
    var setupProfileId by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    val setupPages = remember(setupDraft.preset, setupDraft.wantsAssistant, setupRetake) { setupSteps(setupDraft, setupRetake) }
    var providerPreset by rememberSaveable { mutableStateOf<ProviderPreset?>(null) }
    var pendingSearchTurn by rememberSaveable { mutableStateOf<Long?>(null) }
    var settingsParent by rememberSaveable { mutableStateOf(false) }
    var providerParent by rememberSaveable { mutableStateOf("chat") }
    var imageMode by rememberSaveable { mutableStateOf(false) }
    var videoMode by rememberSaveable { mutableStateOf(false) }
    val videoSeconds by model.videoSeconds.collectAsStateWithLifecycle()
    val videoAspect by model.videoAspect.collectAsStateWithLifecycle()
    val videoResolution by model.videoResolution.collectAsStateWithLifecycle()
    val imageSize by model.imageSize.collectAsStateWithLifecycle()
    val imageQuality by model.imageQuality.collectAsStateWithLifecycle()
    val imageAspect by model.imageAspect.collectAsStateWithLifecycle()
    val imageResolution by model.imageResolution.collectAsStateWithLifecycle()
    var freshImage by rememberSaveable(selected) { mutableStateOf(false) }
    var textAfterImage by rememberSaveable(selected) { mutableStateOf(false) }
    val lastAssistant = turns.firstOrNull { it.role == "assistant" }
    val continuingImage = lastAssistant?.imageRequest == true
    val previousImage = turns.firstOrNull { it.role == "assistant" && it.status == "complete" && it.imagePath != null }
    val videoSupported = provider?.wireFormat?.supportsVideoGeneration == true && provider?.videoModel?.isNotBlank() == true
    val videoInput = videoMode && videoSupported
    val imageInput = provider?.wireFormat?.supportsImageGeneration == true && (imageMode || continuingImage && !textAfterImage) && !videoInput
    val tab = WorkspaceTab.entries.firstOrNull { it.route == screen }
    val chromeTab = WorkspaceTab.entries.firstOrNull { it.route == chromeScreen }
    val keyboardVisible = rememberKeyboardVisible()
    val showNavigation = chromeTab != null && !keyboardVisible && markedChats.isEmpty()
    LaunchedEffect(providerListReady, setupFinished, screen, navigationRequest, incomingShare?.id) {
        if (providerListReady && !setupFinished && screen == "home" && navigationRequest == null && incomingShare == null) {
            if (model.providers.value.isEmpty()) screen = "setup" else appearanceModel.finishSetup()
        }
    }
    var toolbarExpanded by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(tab) { if (tab != null) toolbarExpanded = true }
    val toolbarScroll = workspaceToolbarScroll { if (tab != null) toolbarExpanded = it }
    fun navigate(target: String) {
        focus.clearFocus()
        if (target != "chat") { dictation.cancel(); pendingDictation = false }
        if (target != "chat") editingQueuedId = null
        markedChats = emptySet()
        if (target == "home") pendingSearchTurn = null
        if (target != "chat") { requestedPlayback = false; dictatedDraft = null; speech.stop() }
        screen = target
    }
    LaunchedEffect(screen, selected, pendingSearchTurn) {
        val target = pendingSearchTurn ?: return@LaunchedEffect
        val chatId = selected ?: return@LaunchedEffect
        if (screen == "chat" && !model.prepareSearchJump(chatId, target)) pendingSearchTurn = null
    }
    var confirmPrivateExit by remember { mutableStateOf(false) }
    var privateReturnToChat by rememberSaveable { mutableStateOf(false) }
    fun openPrivateChat(returnToChat: Boolean = false) {
        privateReturnToChat = returnToChat
        privateModel.start()
        navigate("private")
    }
    fun finishPrivateChat() {
        confirmPrivateExit = false
        speech.stop()
        privateModel.end()
        model.restoreCurrentChatSelection()
        navigate(if (privateReturnToChat) "chat" else "home")
        privateReturnToChat = false
    }
    LaunchedEffect(screen) { if (screen == "private") privateModel.start() }
    var editingProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var profilePicker by rememberSaveable { mutableStateOf(false) }
    var pickerForDefaultProfile by rememberSaveable { mutableStateOf(false) }
    var pickerForImages by rememberSaveable { mutableStateOf(false) }
    var pickerForVideo by rememberSaveable { mutableStateOf(false) }
    var voicePanel by rememberSaveable { mutableStateOf(false) }
    var assistPanel by rememberSaveable { mutableStateOf(false) }
    val historyDrawer = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(navigationRequest) {
        val request = navigationRequest ?: return@LaunchedEffect
        val inPrivateFlow = screen == "private" || (screen in listOf("providers", "edit") && providerParent == "private")
        if (!inPrivateFlow && !privateBusy) {
            when {
                request == "tasks" -> navigate("tasks")
                request == "new_chat" && !importing -> { model.openChat(null); imageMode = false; videoMode = false; navigate("chat") }
                request == "private_chat" && !busy && !importing -> openPrivateChat()
                request == "voice_chat" -> { imageMode = false; navigate("chat") }
                request == "floating_prompt" -> {
                    if (!busy && !importing) {
                        model.openChat(null)
                        model.consumeFloatingPrompt()?.let { prompt ->
                            val existing = model.draft.value.takeIf { it.isNotBlank() }
                            model.updateDraft(listOfNotNull(existing, prompt).joinToString("\n\n"))
                        }
                        imageMode = false
                        navigate("chat")
                    }
                }
                request == "system_assist" -> {
                    if (!busy && !importing) model.openChat(null)
                    imageMode = false
                    navigate("home")
                    assistPanel = true
                }
                request.startsWith("chat:") -> {
                    pendingSearchTurn = null
                    model.openNotificationChat(request.removePrefix("chat:"))
                    imageMode = false
                    navigate("chat")
                }
            }
            settingsParent = false
            voicePanel = request == "voice_chat"
            picker = false
        }
        appearanceModel.clearNavigationRequest()
    }
    LaunchedEffect(selected) { speech.stop() }
    var deleteChats by remember { mutableStateOf(emptySet<String>()) }
    var renameChat by remember { mutableStateOf<Conversation?>(null) }
    var badgeChatId by rememberSaveable { mutableStateOf<String?>(null) }
    var folderMoveIds by remember { mutableStateOf(emptySet<String>()) }
    var assignChat by remember { mutableStateOf<Conversation?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportId
        if (uri != null && id != null) model.exportChat(id, uri)
        exportId = null
    }
    val markdownLabels = ChatMarkdownLabels(stringResource(R.string.markdown_user), stringResource(R.string.markdown_assistant),
        stringResource(R.string.tool_output), stringResource(R.string.historical_system_message), stringResource(R.string.file_library))
    var markdownExportId by rememberSaveable { mutableStateOf<String?>(null) }
    val markdownLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val id = markdownExportId
        if (uri != null && id != null) model.exportChatMarkdown(id, uri, markdownLabels)
        markdownExportId = null
    }
    val contextEstimate = provider?.let { currentProvider ->
        val recent = turns.firstOrNull { !it.imageRequest }?.takeIf { it.role == "assistant" }
        val shouldUsePrevious = !busy && recent?.status == "complete" && recent?.contextSource == contextSource(currentProvider)
        val reported = recent?.contextTokens?.takeIf { shouldUsePrevious }
        val estimated = estimatedTokens(measuredContext.bytes.takeIf { measuredContext.conversationId == selected } ?: 0L)
        val maxOutput = profiles.firstOrNull { it.id == profileId }?.maxOutputTokens
        val estimatedCapacity = estimatedTokens(contextByteBudget(currentProvider.contextLimit, maxOutput))
        val retainedEstimate = minOf(estimated, estimatedCapacity)
        ContextMeterValue(reported ?: retainedEstimate, currentProvider.contextLimit,
            reported == null,
            if (reported == null) estimated > estimatedCapacity else
                recent?.contextTrimmed == true && recent.contextSource == contextSource(currentProvider))
    }
    var composerFocus by remember { mutableIntStateOf(0) }
    LaunchedEffect(provider?.wireFormat, provider?.videoModel) {
        if (provider?.wireFormat?.supportsImageGeneration != true) imageMode = false
        if (provider?.wireFormat?.supportsVideoGeneration != true || provider?.videoModel.isNullOrBlank()) videoMode = false
    }

    val noticeText = notice?.let {
        stringResource(when (it) {
            WorkspaceNotice.PROVIDER_SAVED -> R.string.provider_saved
            WorkspaceNotice.INVALID_PROVIDER -> R.string.invalid_provider
            WorkspaceNotice.PROVIDER_DELETED -> R.string.provider_deleted
            WorkspaceNotice.IMAGE_SAVED -> R.string.image_saved
            WorkspaceNotice.SAVE_FAILED -> R.string.save_failed
            WorkspaceNotice.PROJECT_SAVED -> R.string.project_saved
            WorkspaceNotice.PROFILE_SAVED -> R.string.profile_saved
            WorkspaceNotice.CHAT_EXPORTED -> R.string.chat_exported
            WorkspaceNotice.ATTACHMENT_FAILED -> R.string.attachment_failed
            WorkspaceNotice.ATTACHMENT_TOO_LARGE -> R.string.attachment_too_large
            WorkspaceNotice.ATTACHMENT_UNSUPPORTED -> R.string.attachment_unsupported
            WorkspaceNotice.IMAGE_MODE_ATTACHMENT_ERROR -> R.string.image_edit_only_images
            WorkspaceNotice.ROOT_UNAVAILABLE -> R.string.root_unavailable
            WorkspaceNotice.FILE_REVERTED -> R.string.file_reverted
            WorkspaceNotice.FILE_REVERT_CONFLICT -> R.string.file_revert_conflict
            WorkspaceNotice.VIDEO_MODE_ERROR -> R.string.video_mode_error
        })
    }
    LaunchedEffect(noticeText) {
        noticeText?.let { snackbar.showSnackbar(it); model.dismissNotice() }
    }

    fun configureProvider() {
        providerParent = screen
        navigate("providers")
    }
    fun pickModel() {
        if (providers.isEmpty()) configureProvider()
        else {
            pickerForImages = imageInput && screen == "chat"
            pickerForVideo = videoInput && screen == "chat"
            picker = true
        }
    }
    fun openNewChat() {
        model.openChat(null)
        imageMode = false
        videoMode = false
        navigate("chat")
    }
    fun openVoice() {
        imageMode = false
        textAfterImage = true
        focus.clearFocus()
        speech.stop()
        voicePanel = true
    }
    fun back() {
        if (screen == "settings" && settingsQuery.isNotBlank()) { focus.clearFocus(); settingsQuery = ""; return }
        if (screen == "setup") {
            val previous = setupPages.getOrNull(setupPages.indexOf(setupStep) - 1)
            if (previous != null) { setupStep = previous; return }
            appearanceModel.finishSetup()
        }
        if (screen == "edit" && providerPreset != null) { providerPreset = null; navigate("setup"); return }
        if (screen == "backup" && setupBackup) { setupBackup = false; navigate("setup"); return }
        if (screen == "private") {
            if (privateEntries.isNotEmpty() || privateDraft.isNotBlank() || privateFiles.isNotEmpty() || privateBusy || privateImporting) confirmPrivateExit = true
            else finishPrivateChat()
            return
        }
        navigate(when {
            screen == "providers" -> providerParent
            screen == "edit" -> "providers"
            screen == "setup" && settingsParent -> "settings"
            screen == "playground" -> "about"
            settingsParent && screen in listOf("appearance", "assistant", "agent", "backup", "usage", "chat_settings", "voice_settings", "projects", "profiles", "tasks", "about") -> "settings"
            else -> "home"
        })
        if (screen == "home") settingsParent = false
    }
    fun changeHistorySection(section: HistorySection) {
        historySection = section
        markedChats = emptySet()
        model.filterProject(null)
        model.filterFolder(null)
        scope.launch { historyListState.scrollToItem(0) }
    }
    fun fromHistoryDrawer(action: () -> Unit) {
        scope.launch { historyDrawer.close(); action() }
    }
    val backMotion = workspaceBackMotion(!historyDrawer.isOpen && (screen != "home" || markedChats.isNotEmpty() || historySection != HistorySection.CHATS || historySearch.isNotEmpty() || folderFilter != null)) {
        when {
            screen != "home" -> back()
            markedChats.isNotEmpty() -> markedChats = emptySet()
            historySearch.isNotEmpty() -> { focus.clearFocus(); model.searchHistory("") }
             else -> changeHistorySection(HistorySection.CHATS)
        }
    }
    fun export(chat: Conversation, markdown: Boolean) {
        val filename = chat.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60).ifBlank { "AnyChat" }
        if (markdown) { markdownExportId = chat.id; markdownLauncher.launch("$filename.md") }
        else { exportId = chat.id; exportLauncher.launch("$filename.json") }
    }
    ModalNavigationDrawer(drawerState = historyDrawer, gesturesEnabled = historyDrawer.isOpen, drawerContent = {
        ModalDrawerSheet(historyDrawer, Modifier.widthIn(max = 300.dp)) {
            HomeHistoryDrawer(folders, folderFilter,
                onFolder = { folder -> fromHistoryDrawer { changeHistorySection(HistorySection.CHATS); model.filterFolder(folder) } },
                onSection = { fromHistoryDrawer { changeHistorySection(it) } },
                onProfiles = { fromHistoryDrawer { settingsParent = false; navigate("profiles") } },
                onProjects = { fromHistoryDrawer { settingsParent = false; navigate("projects") } },
                onFolders = { fromHistoryDrawer { settingsParent = false; navigate("folders") } },
                 onPrivate = { fromHistoryDrawer { openPrivateChat() } },
                canOpenPrivate = !busy && !importing,
            )
        }
    }) {
    Scaffold(
            modifier = backMotion,
            contentWindowInsets = if (screen == "chat" || screen == "private") {
                ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            } else ScaffoldDefaults.contentWindowInsets,
            snackbarHost = { SnackbarHost(snackbar, Modifier.navigationBarsPadding().padding(bottom = if (showNavigation) WorkspaceNavigationClearance + 8.dp else 8.dp)) },
             topBar = {
                  if (chromeScreen !in listOf("chat", "private", "profiles", "setup")) TopAppBar(
                    title = {
                          Text(if (chromeScreen == "home" && historySection == HistorySection.CHATS && folderFilter != null) {
                             folders.firstOrNull { it.id == folderFilter }?.name ?: stringResource(R.string.history_chats)
                         } else stringResource(when (chromeScreen) {
                             "home" -> historySection.label
                            "providers" -> R.string.provider_settings
                            "edit" -> if (editingProvider == null) R.string.add_provider else R.string.edit_provider
                             "projects" -> R.string.projects
                             "folders" -> R.string.chat_folders
                            "files" -> R.string.file_library
                            "agent" -> R.string.agent_tools
                            "assistant" -> R.string.assistant_settings_title
                            "tasks" -> R.string.tasks
                            "settings" -> R.string.settings
                            "usage" -> R.string.usage_title
                             "chat_settings" -> R.string.chat_settings
                             "voice_settings" -> R.string.voice_settings
                             "about" -> R.string.anychat_about
                             "playground" -> R.string.pebble_playground
                            "backup" -> R.string.backup_migration
                            else -> R.string.appearance
                         }), fontSize = if (chromeTab != null) MaterialTheme.typography.headlineSmall.fontSize else MaterialTheme.typography.titleLarge.fontSize)
                     },
                     navigationIcon = {
                          if (chromeScreen == "home" && historySection == HistorySection.CHATS && folderFilter == null) {
                              IconButton(onClick = { focus.clearFocus(); scope.launch { historyDrawer.open() } }) {
                                  Icon(Icons.Default.Menu, stringResource(R.string.history_menu))
                              }
                          } else if (chromeTab == null || chromeScreen == "home") {
                              IconButton(onClick = { if (chromeScreen == "home") changeHistorySection(HistorySection.CHATS) else back() }) {
                                  Icon(Icons.Default.ArrowBack, stringResource(R.string.back))
                             }
                         }
                     },
                     actions = {
                         if (chromeScreen == "home" && historySection == HistorySection.CHATS) {
                             val defaultLabel = stringResource(R.string.profile_default_new_chat)
                             IconButton(onClick = { pickerForDefaultProfile = true; profilePicker = true }, enabled = !busy,
                                 modifier = Modifier.semantics { contentDescription = defaultLabel }) {
                                 AnyChatMark(40.dp, profile = profiles.firstOrNull { it.id == defaultProfileId })
                             }
                         }
                         if (chromeScreen == "home" && historySection == HistorySection.TRASH && markedChats.isEmpty()) {
                             val trashed = remember(conversations) { conversations.filter { it.trashedAt != null }.mapTo(linkedSetOf()) { it.id } }
                             TextButton(onClick = { deleteChats = trashed }, enabled = !busy && !importing && trashed.isNotEmpty()) {
                                 Text(stringResource(R.string.history_empty_trash))
                             }
                         }
                    },
                )
            },
             bottomBar = {
                 if (screen == "chat") {
                     Column {
                     val pendingMessages = queuedMessages.filter { it.chatId == selected }
                     if (pendingMessages.isNotEmpty()) QueuedMessagesStrip(pendingMessages,
                         onEdit = { editingQueuedId = it.id }, onRemove = model::removeQueuedMessage, onResume = if (busy) null else model::resumeQueuedMessages)
                     agentQuestion?.let { question -> key(question.id) {
                         AgentQuestionCard(question) { model.answerAgentQuestion(question.id, it) }
                     } }
                     agentMcpForm?.let { form -> key(form.id) {
                         AgentMcpFormCard(form) { model.answerAgentMcpForm(form.id, it) }
                     } }
                     ChatComposer(
                         model, busy, imageInput, { imageMode = it; textAfterImage = !it; freshImage = false }, imageSize, model::setImageSize,
                          provider, contextMeter = null, onConfigure = ::configureProvider,
                         liveContext = if (busy) model.live else null,
                        attachments = draftFiles, importingAttachments = importing,
                         onAttach = { attachmentPicker.launch(if (imageInput || videoInput) arrayOf("image/*") else arrayOf("*/*")) }, onRemoveAttachment = model::removeAttachment,
                         onPasteAttachments = if (!busy && !importing) ({ uris -> model.addAttachments(uris) }) else null,
                         onVoice = {
                             focus.clearFocus()
                             speech.stop()
                             if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                 dictation.start(appLocale.toLanguageTag())
                             } else { pendingDictation = true; microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }
                         },
                         dictation = dictation,
                        agentEnabled = agentEnabled, onAgent = model::toggleAgent,
                        onEffort = model::setEffort,
                          onSelectImageModel = { pickerForImages = true; pickerForVideo = false; picker = true },
                           onPickProfile = if (current == null) ({ pickerForDefaultProfile = false; profilePicker = true }) else null,
                          onOpenVoiceConversation = if (current == null && provider != null && !busy) ::openVoice else null,
                         autoImageReference = previousImage?.imagePath != null && !freshImage && draftFiles.isEmpty(),
                         freshImage = freshImage, onFreshImage = { freshImage = !freshImage },
                         availableSkills = if (agentEnabled && !imageInput && !videoInput) skills else emptyList(),
                         videoMode = videoInput,
                         videoSupported = videoSupported,
                         onVideoMode = { enabled ->
                             videoMode = enabled
                             if (enabled) { imageMode = false; textAfterImage = true; freshImage = false }
                         },
                         imageQuality = imageQuality, onImageQuality = model::setImageQuality,
                         imageAspect = imageAspect, onImageAspect = model::setImageAspect,
                         imageResolution = imageResolution, onImageResolution = model::setImageResolution,
                         videoSeconds = videoSeconds, onVideoSeconds = model::setVideoSeconds,
                         videoAspect = videoAspect, onVideoAspect = model::setVideoAspect,
                         videoResolution = videoResolution, onVideoResolution = model::setVideoResolution,
                         onSelectVideoModel = { pickerForImages = false; pickerForVideo = true; picker = true },
                         onQueue = if (selected != null && !imageInput && !videoInput && draftFiles.isEmpty() && !importing && queuedMessages.size < 8) ({
                            model.queueMessage(model.draft.value)
                        }) else null,
                         focusNonce = composerFocus,
                         onSend = {
                             val draft = model.draft.value
                             if (busy) { requestedPlayback = false; model.stop() }
                             else if (model.send(draft, imageInput, encodePhotoOptions(PhotoOptions(imageSize, imageQuality, imageAspect, imageResolution)), freshImage,
                                     video = videoInput, videoSeconds = videoSeconds, videoAspect = videoAspect, videoResolution = videoResolution)) {
                                 voiceBaseline = latestSpeechTurn?.id
                                 requestedPlayback = !imageInput && !videoInput && (autoSpeech == AutoSpeech.ALWAYS || autoSpeech == AutoSpeech.AFTER_DICTATION && dictatedDraft == draft)
                                 freshImage = false
                                 dictatedDraft = null
                                 model.updateDraft("")
                             }
                        },
                     )
                     }
                 }
            },
        ) { padding ->
              Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).nestedScroll(toolbarScroll)) {
                 AnimatedWorkspaceBody(screen, allowTabSwipe = !keyboardVisible && markedChats.isEmpty(), onTabSwipe = { target ->
                     if (tab != null && target != tab) { settingsParent = false; navigate(target.route) }
                 }) { destination ->
                 when (destination) {
                     "home" -> ChatHistoryScreen(
                          model = model, section = historySection, chats = conversations, projects = projects, projectFilter = projectFilter,
                          folders = folders, folderFilter = folderFilter,
                          onFolder = { markedChats = emptySet(); model.filterFolder(it); scope.launch { historyListState.scrollToItem(0) } },
                          onManageFolders = { settingsParent = false; navigate("folders") }, onMoveToFolder = { folderMoveIds = it },
                         query = historySearch, state = historyListState, marks = markedChats, busy = busy || importing,
                         bottomSpace = if (showNavigation) WorkspaceNavigationClearance else 12.dp,
                         onQuery = { next ->
                             markedChats = emptySet()
                             model.searchHistory(next)
                             if (next.isBlank() != historySearch.isBlank()) scope.launch { historyListState.scrollToItem(0) }
                         },
                         onFilter = { markedChats = emptySet(); model.filterProject(it); scope.launch { historyListState.scrollToItem(0) } },
                         onClear = { markedChats = emptySet() }, onSelectAll = { markedChats = it },
                         onToggle = { id -> focus.clearFocus(); markedChats = if (id in markedChats) markedChats - id else markedChats + id },
                         onOpen = { chat, turnId ->
                             if (chat.id == selected || !importing) {
                                 if (chat.id != selected) { imageMode = false; videoMode = false }
                                 model.openChat(chat.id)
                                  pendingSearchTurn = turnId
                                  navigate("chat")
                              }
                         },
                         activeChat = selected, activeChats = activeChats,
                         onRename = { renameChat = it }, onAssign = { assignChat = it }, onExport = ::export,
                         onArchive = { ids -> model.archiveChats(ids, historySection == HistorySection.CHATS); markedChats = emptySet() },
                         onTrash = { ids -> model.trashChats(ids); markedChats = emptySet() },
                         onRestore = { ids -> model.restoreChats(ids); markedChats = emptySet() },
                         onDelete = { deleteChats = it },
                     )
                     "providers" -> ProvidersScreen(providers, provider?.id, onAdd = { providerPreset = null; editingProvider = null; screen = "edit" }) {
                        editingProvider = it.id
                        screen = "edit"
                    }
                     "edit" -> {
                         val seed = if (editingProvider == null) providerPreset else null
                         val config = providers.firstOrNull { it.id == editingProvider } ?: remember(seed) { seed?.draft() }
                         key(editingProvider, seed) {
                             ProviderEditor(config, onSave = { saved, key -> model.saveProvider(saved, key) {
                                 if (seed != null) { providerPreset = null; screen = "setup" }
                                 else screen = "providers"
                             } }, onDelete = { model.deleteProvider(it); screen = "providers" }, canDelete = editingProvider != null)
                         }
                     }
                      "setup" -> SetupScreen(model, setupStep, setupPages, { setupStep = it }, setupDraft, { setupDraft = it },
                          onConfigure = { preset -> editingProvider = null; providerPreset = preset; navigate("edit") },
                          onPickModel = ::pickModel, onRestore = { setupBackup = true; navigate("backup") },
                          onFinish = { completed ->
                              appearanceModel.finishSetup()
                              if (completed) {
                                  val newProfile = setupDraft.profile(setupProfileId).takeIf { !setupRetake && SetupStep.FIRST_PROFILE in setupPages && profiles.isEmpty() }
                                  model.applySetup(setupDraft.preset, newProfile)
                              }
                              if (completed && !settingsParent && !busy && !importing) openNewChat()
                              else navigate(if (settingsParent) "settings" else "home")
                          })
                       "settings" -> SettingsHub(WorkspaceNavigationClearance, settingsQuery, { settingsQuery = it }) { target ->
                          settingsParent = true
                           if (target == "setup") {
                               setupRetake = true
                               setupStep = SetupStep.GOALS
                               setupDraft = SetupDraft(fallbackPreset = model.setupMode())
                               providerPreset = null
                           }
                         if (target == "providers") configureProvider() else navigate(target)
                     }
                     "backup" -> BackupMigrationScreen(model, onHistory.takeUnless { setupBackup })
                    "usage" -> UsageScreen(model)
                     "chat_settings" -> ChatSettingsScreen(model)
                     "voice_settings" -> VoiceSettingsScreen(model.voiceProviders, speech)
                     "about" -> AboutAnyChat { navigate("playground") }
                     "playground" -> PebblePlayground()
                    "private" -> CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                          PrivateChatScreen(privateModel, provider, speech, headerStyle, contextDisplay, onBack = ::back,
                              onPickModel = { images -> if (providers.isEmpty()) configureProvider() else { pickerForImages = images; pickerForVideo = false; picker = true } },
                              onConfigure = ::configureProvider, onEffort = model::setEffort,
                              onSelectImageModel = { pickerForImages = true; pickerForVideo = false; picker = true },
                              imageQuality = imageQuality, imageAspect = imageAspect, imageResolution = imageResolution,
                              onImageQuality = model::setImageQuality, onImageAspect = model::setImageAspect,
                              onImageResolution = model::setImageResolution, showTokenUsage = showTokenUsage)
                    }
                    "appearance" -> AppearanceScreen(appearance, appearanceModel)
                     "projects" -> ProjectManager(projects, model)
                     "folders" -> ChatFoldersScreen(folders, onSave = model::saveFolder, onDelete = model::deleteFolder)
                     "profiles" -> ProfileManager(profiles, profileId, model, !busy, onBack = ::back)
                     "files" -> FileLibraryScreen(model, !busy && !importing,
                          bottomSpace = if (showNavigation) WorkspaceNavigationClearance else 12.dp) { ids ->
                          model.stageLibraryFiles(ids); imageMode = false; navigate("chat")
                     }
                    "agent" -> AgentSettingsScreen(model)
                    "assistant" -> AssistantSettingsScreen()
                    "tasks" -> TasksScreen(model)
                     "chat" -> ConversationViewport(overlay = headerStyle == ChatHeaderStyle.COMPACT, header = {
                         val activeProfile = profiles.firstOrNull { it.id == profileId }
                         val displayedModel = displayedChatModel(provider, imageInput, videoInput)
                         ConversationHeader(
                             style = headerStyle, contextDisplay = contextDisplay, chat = current, modelLabel = displayedModel,
                             videoInput = videoInput,
                             contextEstimate = contextEstimate.takeIf { !imageInput && !videoInput }, live = model.live.takeIf { busy },
                             draft = "", draftFlow = model.draft, draftIncludedInEstimate = false, privateChat = false, canSwitchModel = !busy && !importing,
                             onBack = ::back, onPickModel = ::pickModel,
                             onTogglePrivate = if (selected == null && !importing) ({ openPrivateChat(returnToChat = true) }) else null,
                             privateToggleEnabled = !busy,
                             onRename = current?.takeIf { !busy }?.let { chat -> { renameChat = chat } },
                             onAppearance = current?.takeIf { !busy }?.let { chat -> { badgeChatId = chat.id } },
                             menuItems = current?.let { chat ->
                                 { close ->
                                     ChatOptions(chat, displayedModel, activeProfile, busy, importing, close,
                                         onPickModel = ::pickModel, onPickProfile = { pickerForDefaultProfile = false; profilePicker = true },
                                         onVoice = ::openVoice, voiceAvailable = provider != null,
                                         onAppearance = { badgeChatId = chat.id }, onMove = { folderMoveIds = setOf(chat.id) },
                                         onRename = { renameChat = chat }, onAssign = { assignChat = chat }, onExport = { export(chat, it) },
                                         onArchive = { model.archiveChats(setOf(chat.id), !chat.archived); navigate("home") },
                                         onTrash = { model.trashChats(setOf(chat.id)); navigate("home") },
                                     )
                                 }
                             },
                         )
                     }) { headerSpace ->
                         if (turns.isEmpty() && !busy) {
                             ChatWelcome(providers.isEmpty(), model, headerSpace, onConfigure = ::configureProvider, onPrompt = { prompt ->
                                 model.updateDraft(prompt)
                                 composerFocus += 1
                             })
                         } else key(selected) {
                             ConversationContent(turns, busy, pageSize, model, filesByTurn, tracesByTurn, speech,
                                 profile = profiles.firstOrNull { it.id == profileId }, headerSpace = headerSpace, showTokenUsage = showTokenUsage,
                                 searchTurn = pendingSearchTurn, onSearchTurnShown = { pendingSearchTurn = null },
                                 onStageImage = { path, edit -> imageMode = edit; textAfterImage = !edit; freshImage = false; model.stageGeneratedImage(path) })
                         }
                     }
                  }
                  }
                   if (chromeTab != null) AnimatedVisibility(showNavigation, Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 10.dp),
                       enter = fadeIn(tween(150)) + scaleIn(initialScale = .9f), exit = fadeOut(tween(110)) + scaleOut(targetScale = .92f)) {
                       WorkspaceNavigation(selected = chromeTab, expanded = toolbarExpanded, canCreate = !importing,
                           onSelect = { target ->
                               if (target != chromeTab) { settingsParent = false; navigate(target.route) }
                               else if (target == WorkspaceTab.CHATS) scope.launch { historyListState.animateScrollToItem(0) }
                           }, onNewChat = ::openNewChat)
                   }
             }
    }
    }
    if (voicePanel) VoiceConversation(model, speech, turns, profiles.firstOrNull { it.id == profileId }) { voicePanel = false }
    if (assistPanel) {
    val assistDraft by model.draft.collectAsStateWithLifecycle()
    AssistantQuickSheet(
        provider = provider, profile = profiles.firstOrNull { it.id == profileId }, draft = assistDraft,
        busy = busy, canSend = !importing && draftFiles.isEmpty(), onDraft = model::updateDraft,
        onDismiss = { assistPanel = false }, onOpenChat = { assistPanel = false; navigate("chat") },
        onSend = {
            if (model.send(model.draft.value, false, "")) { model.updateDraft(""); assistPanel = false; navigate("chat") }
        },
    )
    }
    if (profilePicker) ChatProfilePicker(profiles, if (pickerForDefaultProfile) defaultProfileId else profileId, onDismiss = { profilePicker = false }, onChoose = { id ->
        profilePicker = false
        if (pickerForDefaultProfile) model.setDefaultProfile(id) else model.chooseProfile(id)
    })
    if (folderMoveIds.isNotEmpty()) FolderDestinationDialog(folders, onDismiss = { folderMoveIds = emptySet() }, onMove = { id ->
        model.moveToFolder(folderMoveIds, id)
        folderMoveIds = emptySet()
        markedChats = emptySet()
    })
    if (confirmPrivateExit) AlertDialog(onDismissRequest = { confirmPrivateExit = false }, title = { Text(stringResource(R.string.private_exit_title)) },
        text = { Text(stringResource(R.string.private_exit_message)) },
          confirmButton = { Button(onClick = ::finishPrivateChat) { Text(stringResource(R.string.private_exit)) } },
        dismissButton = { TextButton(onClick = { confirmPrivateExit = false }) { Text(stringResource(R.string.cancel)) } })
    incomingShare?.let { share ->
        fun accept(newChat: Boolean) {
            if (screen == "private") {
                if (share.text.isNotBlank()) privateModel.updateDraft(listOf(privateModel.draft.value, share.text).filter(String::isNotBlank).joinToString("\n\n"))
                if (share.files.isNotEmpty()) privateModel.addAttachments(share.files)
                appearanceModel.dismissShare(share.id)
                return
            }
            if (newChat) model.openChat(null)
            if (share.text.isNotBlank()) model.updateDraft(listOf(model.draft.value, share.text).filter(String::isNotBlank).joinToString("\n\n"))
            if (share.files.isNotEmpty()) model.addAttachments(share.files)
             imageMode = false; voicePanel = false; settingsParent = false; navigate("chat")
            appearanceModel.dismissShare(share.id)
        }
        AlertDialog(onDismissRequest = { appearanceModel.dismissShare(share.id) }, title = { Text(stringResource(R.string.share_to_anychat)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (share.text.isNotBlank()) Text(share.text.take(1200), maxLines = 6, overflow = TextOverflow.Ellipsis)
                    if (share.files.isNotEmpty()) Text(stringResource(R.string.shared_files_count, share.files.size))
                    Text(stringResource(R.string.share_draft_hint), style = MaterialTheme.typography.bodySmall)
                    if (screen != "private" && !busy && !importing) OutlinedButton(onClick = { accept(true) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.new_chat)) }
                }
            }, confirmButton = { Button(onClick = { accept(false) }, enabled = !busy && !privateBusy && !privateImporting && !importing) { Text(stringResource(R.string.share_add_to_draft)) } },
            dismissButton = { TextButton(onClick = { appearanceModel.dismissShare(share.id) }) { Text(stringResource(R.string.cancel)) } })
    }
    approval?.let { request -> key(request.id) { ToolApprovalDialog(request) { model.approveTool(request.id, it) } } }
     if (picker) ModelPicker(model, onDismiss = { picker = false }, onAddProvider = { picker = false; configureProvider() }, applyToConversation = screen != "private",
         initialImageSelection = pickerForImages, initialVideoSelection = pickerForVideo)
     queuedMessages.firstOrNull { it.id == editingQueuedId && it.chatId == selected }?.let { message ->
         var text by rememberSaveable(message.id) { mutableStateOf(message.text) }
         AlertDialog(onDismissRequest = { editingQueuedId = null }, title = { Text(stringResource(R.string.queue_edit)) },
             text = { OutlinedTextField(text, { text = it.take(32_000) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 7) },
             confirmButton = {
                 TextButton(enabled = text.isNotBlank(), onClick = {
                     model.editQueuedMessage(message, text) { if (editingQueuedId == message.id) editingQueuedId = null }
                 }) { Text(stringResource(R.string.save)) }
             },
             dismissButton = { TextButton(onClick = { editingQueuedId = null }) { Text(stringResource(R.string.cancel)) } })
     }
    renameChat?.let { target ->
        var title by rememberSaveable(target.id) { mutableStateOf(target.title) }
        AlertDialog(onDismissRequest = { renameChat = null }, title = { Text(stringResource(R.string.rename_chat)) },
            text = { OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.chat_title)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { model.renameChat(target.id, title); renameChat = null }, enabled = title.isNotBlank()) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { renameChat = null }) { Text(stringResource(R.string.cancel)) } })
    }
    conversations.firstOrNull { it.id == badgeChatId && it.trashedAt == null }?.let { target ->
        ChatBadgeEditor(target, onDismiss = { badgeChatId = null }, onSave = { value ->
            badgeChatId = null
            model.setChatBadge(target.id, value)
        })
    }
    assignChat?.let { target ->
        AlertDialog(onDismissRequest = { assignChat = null }, title = { Text(stringResource(R.string.assign_project)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { model.assignProject(target.id, null); assignChat = null }) { Text(stringResource(R.string.project_none)) }
                    projects.forEach { project ->
                        TextButton(onClick = { model.assignProject(target.id, project.id); assignChat = null }) { Text(project.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { assignChat = null }) { Text(stringResource(R.string.close)) } })
    }
    if (deleteChats.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { deleteChats = emptySet() },
            title = { Text(stringResource(R.string.history_delete_forever)) },
            text = { Text(stringResource(R.string.history_delete_detail, deleteChats.size)) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                model.deleteTrashedChats(deleteChats)
                deleteChats = emptySet()
                markedChats = emptySet()
            }) { Text(stringResource(R.string.history_delete_forever), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleteChats = emptySet() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun HistorySelectionBar(
    section: HistorySection, count: Int, enabled: Boolean, onClear: () -> Unit, onSelectAll: () -> Unit,
    onArchive: () -> Unit, onTrash: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit,
    singleActions: (@Composable (close: () -> Unit) -> Unit)? = null,
) {
    var actions by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClear) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
        Text(stringResource(R.string.history_selection_count, count), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Box {
            IconButton(onClick = { actions = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, stringResource(R.string.chat_tools)) }
            DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.history_select_all)) }, onClick = { actions = false; onSelectAll() })
                singleActions?.invoke { actions = false }
                HistoryActions(section, { actions = false }, onArchive, onTrash, onRestore, onDelete)
            }
        }
    }
}

@Composable
private fun HistoryActions(section: HistorySection, close: () -> Unit, onArchive: () -> Unit,
    onTrash: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit) {
    if (section == HistorySection.TRASH) {
        DropdownMenuItem(text = { Text(stringResource(R.string.history_restore)) }, onClick = { close(); onRestore() })
        DropdownMenuItem(text = { Text(stringResource(R.string.history_delete_forever), color = MaterialTheme.colorScheme.error) },
            onClick = { close(); onDelete() })
    } else {
        DropdownMenuItem(text = { Text(stringResource(if (section == HistorySection.CHATS) R.string.history_move_to_archive else R.string.history_unarchive)) },
            onClick = { close(); onArchive() })
        DropdownMenuItem(text = { Text(stringResource(R.string.history_move_to_trash)) }, onClick = { close(); onTrash() })
    }
}

@Composable
internal fun HistoryChatRow(chat: Conversation, enabled: Boolean, actionsEnabled: Boolean, section: HistorySection, running: Boolean = false,
    title: AnnotatedString, preview: AnnotatedString?, timestamp: String, shape: Shape,
    selectionMode: Boolean, checked: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    Surface(
        color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 76.dp).combinedClickable(enabled = if (selectionMode || section == HistorySection.TRASH) actionsEnabled else enabled,
                 onLongClick = if (actionsEnabled && !selectionMode) onToggle else null,
                onLongClickLabel = stringResource(R.string.history_select),
                onClick = if (selectionMode || section == HistorySection.TRASH) onToggle else onOpen)
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (selectionMode) {
                    Checkbox(checked = checked, onCheckedChange = null)
                } else {
                    ConversationBadge(chat, 48.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitle = preview ?: (if (chat.parentId != null) stringResource(R.string.forked_chat) else chat.model)?.let { AnnotatedString(it) }
                    subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (running) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(timestamp, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 84.dp))
            }
        }
    }
}

@Composable
internal fun ChatManagementItems(onRename: () -> Unit, onAssign: () -> Unit, onExport: () -> Unit,
    onExportMarkdown: () -> Unit, enabled: Boolean = true) {
    DropdownMenuItem(text = { Text(stringResource(R.string.rename_chat)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
        enabled = enabled, onClick = onRename)
    DropdownMenuItem(text = { Text(stringResource(R.string.assign_project)) }, leadingIcon = { Icon(Icons.Default.List, null) },
        enabled = enabled, onClick = onAssign)
    DropdownMenuItem(text = { Text(stringResource(R.string.export_chat)) }, leadingIcon = { Icon(Icons.Default.Share, null) },
        enabled = enabled, onClick = onExport)
    DropdownMenuItem(text = { Text(stringResource(R.string.export_chat_markdown)) }, leadingIcon = { Icon(Icons.Default.Edit, null) },
        enabled = enabled, onClick = onExportMarkdown)
}

@Composable
private fun ChatOptions(
    chat: Conversation, modelLabel: String, profile: AssistantProfile?, busy: Boolean, importing: Boolean, close: () -> Unit,
    onPickModel: () -> Unit, onPickProfile: () -> Unit, onVoice: () -> Unit, voiceAvailable: Boolean,
    onAppearance: () -> Unit, onMove: () -> Unit, onRename: () -> Unit, onAssign: () -> Unit,
    onExport: (Boolean) -> Unit, onArchive: () -> Unit, onTrash: () -> Unit,
) {
    fun invoke(action: () -> Unit) { close(); action() }
    DropdownMenuItem(text = { HeaderMenuLabel(stringResource(R.string.select_model), modelLabel) },
        leadingIcon = { Icon(Icons.Default.Settings, null) }, enabled = !busy && !importing,
        onClick = { invoke(onPickModel) })
    DropdownMenuItem(text = { HeaderMenuLabel(stringResource(R.string.choose_profile), profile?.name ?: stringResource(R.string.default_profile)) },
        leadingIcon = { Icon(Icons.Default.Person, null) }, enabled = !busy,
        onClick = { invoke(onPickProfile) })
    DropdownMenuItem(text = { Text(stringResource(R.string.voice_conversation)) },
        leadingIcon = { Icon(Icons.Default.PlayArrow, null) }, enabled = voiceAvailable && !busy,
        onClick = { invoke(onVoice) })
    HorizontalDivider()
    DropdownMenuItem(text = { Text(stringResource(R.string.chat_badge_title)) }, leadingIcon = { Icon(Icons.Default.Star, null) },
        enabled = !busy, onClick = { invoke(onAppearance) })
    DropdownMenuItem(text = { Text(stringResource(R.string.folder_move)) }, leadingIcon = { Icon(Icons.Default.List, null) },
        enabled = !busy, onClick = { invoke(onMove) })
    ChatManagementItems(
        onRename = { invoke(onRename) }, onAssign = { invoke(onAssign) },
        onExport = { invoke { onExport(false) } }, onExportMarkdown = { invoke { onExport(true) } }, enabled = !busy,
    )
    HorizontalDivider()
    DropdownMenuItem(text = { Text(stringResource(if (chat.archived) R.string.history_unarchive else R.string.history_move_to_archive)) },
        leadingIcon = { Icon(if (chat.archived) Icons.Default.Refresh else Icons.Default.Check, null) },
        enabled = !busy && !importing, onClick = { invoke(onArchive) })
    DropdownMenuItem(text = { Text(stringResource(R.string.history_move_to_trash), color = if (busy || importing) LocalContentColor.current else MaterialTheme.colorScheme.error) },
        leadingIcon = { Icon(Icons.Default.Delete, null, tint = if (busy || importing) LocalContentColor.current else MaterialTheme.colorScheme.error) },
        enabled = !busy && !importing, onClick = { invoke(onTrash) })
}

@Composable
private fun ChatWelcome(noProvider: Boolean, model: ConversationViewModel, headerSpace: Dp, onConfigure: () -> Unit, onPrompt: (String) -> Unit) {
    val typedCharacters = model.draft.collectAsStateWithLifecycle().value.length
    val greeting = stringResource(when (rememberSaveable { java.time.LocalTime.now().hour }) {
        in 5..11 -> R.string.greeting_morning
        in 12..17 -> R.string.greeting_afternoon
        in 18..22 -> R.string.greeting_evening
        else -> R.string.greeting_night
    })
    val starters = listOf(
        Triple(Icons.Default.Info, R.string.starter_explain, R.string.prompt_explain),
        Triple(Icons.Default.Edit, R.string.starter_write, R.string.prompt_write),
        Triple(Icons.Default.Build, R.string.starter_code, R.string.prompt_code),
    )
    Column(
        Modifier.fillMaxSize().padding(top = headerSpace).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AnyChatMark(84.dp, lively = true, typedCharacters = typedCharacters)
        Spacer(Modifier.height(18.dp))
        Text(stringResource(R.string.welcome_start), style = MaterialTheme.typography.headlineMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(greeting, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.empty_chat_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        if (noProvider) {
            Text(stringResource(R.string.no_provider), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = onConfigure) { Text(stringResource(R.string.add_provider)) }
        } else {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                starters.forEach { (icon, label, prompt) ->
                    val labelText = stringResource(label)
                    val promptText = stringResource(prompt)
                    Surface(onClick = { onPrompt(promptText) }, shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(labelText, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Icon(Icons.Default.ArrowForward, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun Composer(
    draft: String, onDraft: (String) -> Unit, busy: Boolean,
    imageMode: Boolean, onImageMode: (Boolean) -> Unit, imageSize: String, onImageSize: (String) -> Unit,
    provider: ProviderConfig?, contextMeter: ContextMeterValue?, onConfigure: () -> Unit, attachments: List<StoredAttachment>,
    importingAttachments: Boolean, onAttach: () -> Unit, onRemoveAttachment: (String) -> Unit,
    onVoice: () -> Unit, agentEnabled: Boolean, onAgent: (Boolean) -> Unit, onEffort: (String) -> Unit, onSend: () -> Unit,
    agentAvailable: Boolean = true,
    onSelectImageModel: () -> Unit = onConfigure,
    onQueue: (() -> Unit)? = null,
    autoImageReference: Boolean = false,
    freshImage: Boolean = false,
    onFreshImage: (() -> Unit)? = null,
    availableSkills: List<Skill> = emptyList(),
    onPasteAttachments: ((List<android.net.Uri>) -> Unit)? = null,
    dictation: NativeSpeechInput? = null,
    liveContext: kotlinx.coroutines.flow.StateFlow<LiveTurn?>? = null,
    onPickProfile: (() -> Unit)? = null,
    onOpenVoiceConversation: (() -> Unit)? = null,
    imageQuality: String = "auto",
    onImageQuality: ((String) -> Unit)? = null,
    imageAspect: String = "auto",
    onImageAspect: ((String) -> Unit)? = null,
    imageResolution: String = "1k",
    onImageResolution: ((String) -> Unit)? = null,
    videoMode: Boolean = false,
    videoSupported: Boolean = false,
    onVideoMode: ((Boolean) -> Unit)? = null,
    videoSeconds: Int = 8,
    onVideoSeconds: ((Int) -> Unit)? = null,
    videoAspect: String = "16:9",
    onVideoAspect: ((String) -> Unit)? = null,
    videoResolution: String = "480p",
    onVideoResolution: ((String) -> Unit)? = null,
    onSelectVideoModel: (() -> Unit)? = null,
    focusNonce: Int = 0,
) {
    var settingsMenu by remember { mutableStateOf(false) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(focusNonce) {
        if (focusNonce > 0) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    var choosing by remember { mutableStateOf<String?>(null) }
    val imageSupported = provider?.wireFormat?.supportsImageGeneration == true
    val videoCapable = provider != null && provider.wireFormat.supportsVideoGeneration && provider.videoModel.isNotBlank()
    val efforts = remember(provider) { provider?.let { com.anychat.app.nativeui.network.reasoningLevels(it) }.orEmpty() }
    val canSend = provider != null && (imageMode || videoMode || provider.model.isNotBlank()) &&
        (draft.isNotBlank() || (!imageMode && !videoMode && attachments.isNotEmpty())) && (!imageMode || imageSupported) &&
        (!videoMode || videoCapable && draft.isNotBlank()) && !importingAttachments
    val colors = MaterialTheme.colorScheme
    val hasContent = draft.isNotBlank() || attachments.isNotEmpty()
    val listening = dictation?.status == VoiceInputStatus.LISTENING
    val transcribing = dictation?.status == VoiceInputStatus.PROCESSING
    val action = when {
        listening -> ComposerAction.FINISH_VOICE
        transcribing -> ComposerAction.TRANSCRIBING
        busy -> ComposerAction.STOP
        hasContent -> ComposerAction.SEND
        else -> ComposerAction.VOICE
    }
    val suggestions = remember(draft, availableSkills) { SkillMarkdown.suggestedCommands(draft, availableSkills) }
    val pasteHandler by rememberUpdatedState(onPasteAttachments)
    val paste = remember {
        ReceiveContentListener { transferred ->
            val handler = pasteHandler ?: return@ReceiveContentListener transferred
            val images = mutableListOf<android.net.Uri>()
            val remainder = transferred.consume { item ->
                val uri = item.uri?.takeIf { it.scheme == "content" && item.text == null && images.size < 4 }
                if (uri != null) { images.add(uri); true } else false
            }
            if (images.isNotEmpty()) handler(images)
            remainder
        }
    }
    val skillHaptics = workspaceHaptic()
    val toolsAngle by animateFloatAsState(if (settingsMenu) 18f else 0f, spring(dampingRatio = .67f, stiffness = 520f), label = "Attachment button")
    Surface(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
         shape = RoundedCornerShape(30.dp), color = colors.surfaceContainerHighest) {
        Column(Modifier.animateContentSize(spring(dampingRatio = .88f, stiffness = 500f)).padding(horizontal = 6.dp, vertical = 5.dp)) {
            if (listening || transcribing || dictation?.status == VoiceInputStatus.FAILED) Text(
                stringResource(when { listening -> R.string.voice_listening; transcribing -> R.string.voice_transcribing; else -> R.string.voice_recognition_failed }),
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                color = if (dictation?.status == VoiceInputStatus.FAILED) colors.error else colors.primary,
            )
            if (listening) LinearProgressIndicator(progress = { dictation?.volume ?: 0f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp))
            AnimatedVisibility(suggestions.isNotEmpty() && !busy, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestions.forEach { skill ->
                        AssistChip(onClick = {
                            skillHaptics(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                            onDraft("/${SkillMarkdown.command(skill.name)} ")
                        }, label = { Text("/${SkillMarkdown.command(skill.name)}", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            AttachmentStrip(attachments, onRemove = onRemoveAttachment)
            if (!imageMode && provider != null && attachments.any { !com.anychat.app.nativeui.data.AttachmentStore.supportsPayload(it, provider) }) {
                Text(stringResource(R.string.attachment_text_fallback), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            }
            if (importingAttachments) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp))
            if (agentEnabled && provider?.toolCallsSupported == false && !imageMode && !videoMode) Text(
                stringResource(R.string.agent_tool_unsupported), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (imageMode || videoMode || agentEnabled) Text(
                stringResource(when { videoMode -> R.string.video_mode; imageMode -> R.string.image_mode; else -> R.string.agent_mode }),
                modifier = Modifier.padding(start = 14.dp, top = 4.dp), style = MaterialTheme.typography.labelMedium, color = colors.primary,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                val hint = stringResource(when {
                    videoMode -> if (attachments.any { it.kind == "image" }) R.string.video_image_prompt else R.string.video_prompt
                    imageMode && (autoImageReference || attachments.any { it.kind == "image" }) -> R.string.image_edit_prompt
                    imageMode -> R.string.image_prompt
                    else -> R.string.chat_input_hint
                })
                Box {
                     IconButton(onClick = { if (listening || transcribing) dictation?.cancel() else settingsMenu = true }, modifier = Modifier.size(48.dp)) {
                         if (listening || transcribing) Icon(Icons.Default.Close, stringResource(R.string.cancel))
                         else Icon(painterResource(R.drawable.ic_attachment), stringResource(R.string.composer_tools), Modifier.rotate(toolsAngle))
                    }
                    DropdownMenu(expanded = settingsMenu, onDismissRequest = { settingsMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.attach_files)) }, enabled = !importingAttachments,
                            leadingIcon = { Icon(painterResource(R.drawable.ic_attachment), null) },
                            onClick = { settingsMenu = false; onAttach() })
                         if (provider == null) DropdownMenuItem(text = { Text(stringResource(R.string.add_provider)) },
                             onClick = { settingsMenu = false; onConfigure() })
                         if (onPickProfile != null) DropdownMenuItem(text = { Text(stringResource(R.string.choose_profile)) },
                             enabled = !busy, onClick = { settingsMenu = false; onPickProfile() })
                         if (onOpenVoiceConversation != null) DropdownMenuItem(text = { Text(stringResource(R.string.voice_conversation)) },
                             onClick = { settingsMenu = false; onOpenVoiceConversation() })
                        if (agentAvailable) DropdownMenuItem(text = { Text(stringResource(R.string.agent_mode)) }, enabled = !busy && !imageMode && !videoMode,
                            leadingIcon = { if (agentEnabled) Icon(Icons.Default.Check, null) }, onClick = { settingsMenu = false; onAgent(!agentEnabled) })
                        if (imageSupported || imageMode) DropdownMenuItem(text = { Text(stringResource(R.string.image_mode)) }, enabled = !busy && !videoMode,
                            leadingIcon = { if (imageMode) Icon(Icons.Default.Check, null) }, onClick = { settingsMenu = false; onImageMode(!imageMode) })
                        if (videoSupported || videoMode) DropdownMenuItem(text = { Text(stringResource(R.string.video_mode)) }, enabled = !busy,
                            leadingIcon = { if (videoMode) Icon(Icons.Default.Check, null) }, onClick = {
                                settingsMenu = false
                                val next = !videoMode
                                onVideoMode?.invoke(next)
                                if (next) onImageMode(false)
                            })
                        if (!imageMode && !videoMode && efforts.isNotEmpty()) DropdownMenuItem(text = { Text(effortLabel(provider?.reasoningEffort.orEmpty())) },
                            enabled = !busy, leadingIcon = { Icon(painterResource(R.drawable.ic_reasoning), null) },
                            onClick = { settingsMenu = false; choosing = "effort" })
                        if (imageMode) {
                            if (onFreshImage != null && attachments.isEmpty() && (autoImageReference || freshImage)) {
                                DropdownMenuItem(text = { Text(stringResource(if (freshImage) R.string.image_continue_latest else R.string.image_start_fresh)) }, enabled = !busy,
                                    onClick = { settingsMenu = false; onFreshImage() })
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.select_model)) }, enabled = !busy,
                                onClick = { settingsMenu = false; onSelectImageModel() })
                            val grok = provider?.imageModel?.let(::isGrokImageModel) == true
                            if (grok) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.image_aspect, imageAspect)) }, enabled = !busy,
                                    onClick = { settingsMenu = false; choosing = "image_aspect" })
                                DropdownMenuItem(text = { Text(stringResource(R.string.image_resolution, imageResolution)) }, enabled = !busy,
                                    onClick = { settingsMenu = false; choosing = "image_resolution" })
                            } else {
                                DropdownMenuItem(text = { Text(stringResource(sizeLabel(imageSize))) }, enabled = !busy,
                                    onClick = { settingsMenu = false; choosing = "size" })
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.image_quality, imageQualityLabel(imageQuality))) }, enabled = !busy,
                                onClick = { settingsMenu = false; choosing = "image_quality" })
                        }
                        if (videoMode) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.select_video_model)) }, enabled = !busy,
                                onClick = { settingsMenu = false; onSelectVideoModel?.invoke() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.video_duration, videoSeconds)) }, enabled = !busy,
                                onClick = { settingsMenu = false; choosing = "video_seconds" })
                            DropdownMenuItem(text = { Text(stringResource(R.string.video_aspect, videoAspect)) }, enabled = !busy,
                                onClick = { settingsMenu = false; choosing = "video_aspect" })
                            DropdownMenuItem(text = { Text(stringResource(R.string.video_resolution, videoResolution)) }, enabled = !busy,
                                onClick = { settingsMenu = false; choosing = "video_resolution" })
                        }
                        if (hasContent) DropdownMenuItem(text = { Text(stringResource(R.string.voice_input)) }, enabled = !busy,
                            onClick = { settingsMenu = false; onVoice() })
                    }
                }
                 BasicTextField(draft, onDraft, modifier = Modifier.weight(1f).contentReceiver(paste)
                    .focusRequester(focusRequester)
                    .onFocusChanged { if (it.isFocused) keyboard?.show() }, maxLines = 5, readOnly = listening || transcribing,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
                    decorationBox = { input ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                             if (draft.isEmpty()) Text(dictation?.partial?.takeIf { listening && it.isNotBlank() } ?: hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    })
                FilledIconButton(onClick = { when (action) {
                    ComposerAction.VOICE -> onVoice()
                    ComposerAction.FINISH_VOICE -> dictation?.stop()
                    ComposerAction.TRANSCRIBING -> Unit
                    else -> onSend()
                } }, enabled = action != ComposerAction.TRANSCRIBING && (listening || busy || !hasContent || canSend), modifier = Modifier.size(48.dp)) {
                    AnimatedContent(action, label = "Composer action", transitionSpec = {
                        (scaleIn(initialScale = .58f, animationSpec = tween(220)) + fadeIn(tween(160))) togetherWith
                            (scaleOut(targetScale = .68f, animationSpec = tween(110)) + fadeOut(tween(100)))
                    }) { icon ->
                        when (icon) {
                            ComposerAction.STOP -> Icon(painterResource(R.drawable.ic_stop_reply), stringResource(R.string.stop))
                            ComposerAction.SEND -> Icon(painterResource(R.drawable.ic_send_up), stringResource(R.string.send))
                            ComposerAction.VOICE -> Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_input))
                            ComposerAction.FINISH_VOICE -> Icon(Icons.Default.Check, stringResource(R.string.stop))
                            ComposerAction.TRANSCRIBING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                }
                if (busy && onQueue != null && draft.isNotBlank()) {
                    IconButton(onClick = onQueue) { Icon(painterResource(R.drawable.ic_send_up), stringResource(R.string.queue_message)) }
                }
            }
        }
    }
    choosing?.let { choice ->
        AlertDialog(onDismissRequest = { choosing = null },
            title = { Text(stringResource(when (choice) {
                "effort" -> R.string.reasoning_effort; "video_seconds" -> R.string.video_duration_label
                "video_aspect" -> R.string.video_aspect_label; "video_resolution" -> R.string.video_resolution_label
                "image_quality" -> R.string.image_quality_label; "image_aspect" -> R.string.image_aspect_label
                "image_resolution" -> R.string.image_resolution_label
                else -> R.string.image_size
            })) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                val options = when (choice) {
                    "effort" -> (listOf("") + efforts).map { it to effortLabel(it) }
                    "video_seconds" -> (listOf(2, 4, 6, 8, 10, 12, 15)).map { it.toString() to stringResource(R.string.video_duration, it) }
                    "video_aspect" -> listOf("16:9", "9:16", "1:1", "4:3", "3:4", "3:2", "2:3", "21:9", "5:2").map { it to it }
                    "video_resolution" -> listOf("480p", "720p", "1080p").map { it to it }
                    "image_quality" -> listOf("auto", "low", "medium", "high").map { it to imageQualityLabel(it) }
                    "image_aspect" -> listOf("auto", "1:1", "16:9", "9:16", "4:3", "3:4", "3:2", "2:3", "21:9", "5:2").map { it to it }
                    "image_resolution" -> listOf("1k", "2k").map { it to it }
                    else -> listOf("", "1024x1024", "1024x1536", "1536x1024").map { it to stringResource(sizeLabel(it)) }
                }
                options.forEach { (option, label) ->
                    TextButton(onClick = {
                        choosing = null
                        when (choice) {
                            "effort" -> onEffort(option)
                            "video_seconds" -> onVideoSeconds?.invoke(option.toIntOrNull() ?: 8)
                            "video_aspect" -> onVideoAspect?.invoke(option)
                            "video_resolution" -> onVideoResolution?.invoke(option)
                            "image_quality" -> onImageQuality?.invoke(option)
                            "image_aspect" -> onImageAspect?.invoke(option)
                            "image_resolution" -> onImageResolution?.invoke(option)
                            else -> onImageSize(option)
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(label) }
                }
            } },
            confirmButton = { TextButton(onClick = { choosing = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

@Composable
private fun ChatComposer(
    model: ConversationViewModel, busy: Boolean,
    imageMode: Boolean, onImageMode: (Boolean) -> Unit, imageSize: String, onImageSize: (String) -> Unit,
    provider: ProviderConfig?, contextMeter: ContextMeterValue?, onConfigure: () -> Unit, attachments: List<StoredAttachment>,
    importingAttachments: Boolean, onAttach: () -> Unit, onRemoveAttachment: (String) -> Unit,
    onVoice: () -> Unit, agentEnabled: Boolean, onAgent: (Boolean) -> Unit, onEffort: (String) -> Unit, onSend: () -> Unit,
    agentAvailable: Boolean = true,
    onSelectImageModel: () -> Unit = onConfigure,
    onQueue: (() -> Unit)? = null,
    autoImageReference: Boolean = false,
    freshImage: Boolean = false,
    onFreshImage: (() -> Unit)? = null,
    availableSkills: List<Skill> = emptyList(),
    onPasteAttachments: ((List<android.net.Uri>) -> Unit)? = null,
    dictation: NativeSpeechInput? = null,
    liveContext: kotlinx.coroutines.flow.StateFlow<LiveTurn?>? = null,
    onPickProfile: (() -> Unit)? = null,
    onOpenVoiceConversation: (() -> Unit)? = null,
    imageQuality: String = "auto",
    onImageQuality: ((String) -> Unit)? = null,
    imageAspect: String = "auto",
    onImageAspect: ((String) -> Unit)? = null,
    imageResolution: String = "1k",
    onImageResolution: ((String) -> Unit)? = null,
    videoMode: Boolean = false,
    videoSupported: Boolean = false,
    onVideoMode: ((Boolean) -> Unit)? = null,
    videoSeconds: Int = 8,
    onVideoSeconds: ((Int) -> Unit)? = null,
    videoAspect: String = "16:9",
    onVideoAspect: ((String) -> Unit)? = null,
    videoResolution: String = "480p",
    onVideoResolution: ((String) -> Unit)? = null,
    onSelectVideoModel: (() -> Unit)? = null,
    focusNonce: Int = 0,
) {
    val draft by model.draft.collectAsStateWithLifecycle()
    Composer(
        draft, model::updateDraft, busy, imageMode, onImageMode, imageSize, onImageSize,
        provider, contextMeter, onConfigure, attachments, importingAttachments, onAttach, onRemoveAttachment,
        onVoice, agentEnabled, onAgent, onEffort, onSend, agentAvailable, onSelectImageModel, onQueue,
        autoImageReference, freshImage, onFreshImage, availableSkills, onPasteAttachments, dictation, liveContext,
        onPickProfile, onOpenVoiceConversation, imageQuality, onImageQuality, imageAspect, onImageAspect,
        imageResolution, onImageResolution, videoMode, videoSupported, onVideoMode, videoSeconds, onVideoSeconds,
        videoAspect, onVideoAspect, videoResolution, onVideoResolution, onSelectVideoModel, focusNonce,
    )
}

private enum class ComposerAction { STOP, SEND, VOICE, FINISH_VOICE, TRANSCRIBING }

@Composable
private fun QueuedMessagesStrip(messages: List<SavedQueuedMessage>, onEdit: (SavedQueuedMessage) -> Unit, onRemove: (String) -> Unit, onResume: (() -> Unit)?) {
    val edit = stringResource(R.string.queue_edit)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.queued_messages), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            onResume?.let { resume -> TextButton(onClick = resume) { Text(stringResource(R.string.queue_resume)) } }
        }
        Column(Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            messages.forEach { message -> key(message.id) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(message.text, Modifier.weight(1f).clickable(onClickLabel = edit) { onEdit(message) }.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { onRemove(message.id) }) {
                            Icon(Icons.Default.Close, stringResource(R.string.queue_remove), Modifier.size(18.dp))
                        }
                    }
                }
            } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplySuggestions(choices: List<String>, onChoose: (String) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(stringResource(R.string.suggested_replies), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { choice -> AssistChip(onClick = { onChoose(choice) }, label = { Text(choice) }) }
        }
    }
}

@Composable
internal fun effortLabel(effort: String): String = when (effort) {
    "" -> stringResource(R.string.reasoning_auto)
    "none" -> stringResource(R.string.reasoning_off)
    "minimal" -> stringResource(R.string.reasoning_minimal)
    "low" -> stringResource(R.string.reasoning_low)
    "medium" -> stringResource(R.string.reasoning_medium)
    "high" -> stringResource(R.string.reasoning_high)
    "xhigh" -> stringResource(R.string.reasoning_xhigh)
    "max", "ultra" -> stringResource(R.string.reasoning_max)
    else -> effort
}

internal fun sizeLabel(size: String): Int = when (size) {
    "1024x1024" -> R.string.image_size_square
    "1024x1536" -> R.string.image_size_portrait
    "1536x1024" -> R.string.image_size_landscape
    else -> R.string.image_size_auto
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversationContent(
    turns: List<Turn>, busy: Boolean, pageSize: Int, model: ConversationViewModel,
    filesByTurn: Map<Long?, List<StoredAttachment>>,
    tracesByTurn: Map<Pair<Long, Int>, List<AgentStep>>,
    speech: SpeechOutput,
    profile: AssistantProfile?,
    headerSpace: Dp,
    showTokenUsage: Boolean,
    searchTurn: Long?, onSearchTurnShown: () -> Unit,
    onStageImage: (String, Boolean) -> Unit,
) {
    val state = rememberLazyListState()
    val newestId = turns.firstOrNull()?.id
    val searchIndex = remember(turns, searchTurn) { if (searchTurn == null) -1 else turns.indexOfFirst { it.id == searchTurn } }
    var revealed by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(searchTurn, searchIndex) {
        if (searchTurn != null && searchIndex >= 0) {
            state.scrollToItem(searchIndex)
            revealed = searchTurn
            onSearchTurnShown()
        }
    }
    LaunchedEffect(newestId) {
        if (newestId != null && searchTurn == null) state.scrollToItem(0)
    }
    LaunchedEffect(revealed) { if (revealed != null) { kotlinx.coroutines.delay(2400); revealed = null } }
    val scope = rememberCoroutineScope()
    val awayFromBottom by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 80 } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            reverseLayout = true,
            contentPadding = PaddingValues(start = 14.dp, top = headerSpace + 10.dp, end = 14.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            items(turns, key = { it.id }) { turn ->
                Box(Modifier.fillMaxWidth().background(
                    if (turn.id == revealed) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = .55f) else Color.Transparent,
                    MaterialTheme.shapes.medium,
                )) {
                    ChatTurn(turn, busy, turn.id == newestId, model, filesByTurn[turn.id].orEmpty(), speech,
                        tracesByTurn[turn.id to turn.variantIndex].orEmpty(), onStageImage, profile, showTokenUsage)
                }
            }
            if (turns.size == pageSize) item {
                OutlinedButton(onClick = model::loadOlder, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.load_older)) }
            }
        }
        if (awayFromBottom) SmallFloatingActionButton(onClick = { scope.launch { state.animateScrollToItem(0) } },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp),
            containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
            Icon(Icons.Default.ArrowDropDown, stringResource(R.string.jump_to_latest))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChatTurn(turn: Turn, busy: Boolean, latest: Boolean, model: ConversationViewModel, attachments: List<StoredAttachment>, speech: SpeechOutput, steps: List<AgentStep>, onStageImage: (String, Boolean) -> Unit, profile: AssistantProfile?, showTokenUsage: Boolean = false) {
    if (turn.role == "compaction") {
        val streaming = turn.status == "streaming" && busy
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (streaming) LoadingIndicator(Modifier.size(18.dp))
                    else Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(if (streaming) R.string.chat_compacting else R.string.chat_compacted_title),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                if (turn.content.isNotBlank()) RichMarkdown(turn.content, false)
            }
        }
        return
    }
    if (turn.role == "tool" || turn.role == "system") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (turn.role == "tool") R.string.tool_output else R.string.historical_system_message),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                AttachmentStrip(attachments)
                if (turn.content.isNotBlank()) RichMarkdown(turn.content, false)
            }
        }
        return
    }
    val user = turn.role == "user"
    val context = LocalContext.current
    val speechUnavailable = stringResource(R.string.speech_unavailable)
    val streamingTurn = turn.status == "streaming"
    val isStreaming = streamingTurn && busy
    val live = if (streamingTurn) model.live.collectAsStateWithLifecycle().value?.takeIf { it.id == turn.id } else null
    val text = if (streamingTurn) live?.text ?: turn.content else turn.content
    val reasoning = if (streamingTurn) live?.reasoning ?: turn.reasoning else turn.reasoning
    val quoteMessage = {
        val source = turn.content.trim().take(4000).lineSequence().joinToString("\n") { "> $it" }
        val draft = model.draft.value
        model.updateDraft(if (draft.isBlank()) "$source\n\n" else "${draft.trimEnd()}\n\n$source\n\n")
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var rewinding by rememberSaveable { mutableStateOf(false) }
    var messageMenu by remember { mutableStateOf(false) }
    var usageDetails by rememberSaveable { mutableStateOf(false) }
    val copyMessage = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AnyChat", turn.content))
    }
    val shareMessage = {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, turn.content) }, null))
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (user) {
            Box {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 6.dp, bottomStart = 24.dp),
                modifier = Modifier.fillMaxWidth(.90f).wrapContentWidth(Alignment.End),
            ) {
                Column(Modifier.combinedClickable(enabled = !busy, onClick = { messageMenu = true }, onLongClick = { messageMenu = true },
                    onLongClickLabel = stringResource(R.string.message_actions)).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    AttachmentStrip(attachments)
                    if (turn.content.isNotBlank()) SelectionContainer { Text(turn.content, style = MaterialTheme.typography.bodyLarge) }
                }
            }
            if (!busy) {
                DropdownMenu(messageMenu, onDismissRequest = { messageMenu = false }) {
                    if (text.isNotBlank()) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.copy_message)) }, onClick = { messageMenu = false; copyMessage() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.quote_message)) }, onClick = { messageMenu = false; quoteMessage() })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.edit_message)) }, onClick = { messageMenu = false; editing = true })
                    if (!latest) DropdownMenuItem(text = { Text(stringResource(R.string.rewind_chat)) }, onClick = { messageMenu = false; rewinding = true })
                }
            }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AnyChatMark(26.dp, profile = profile, working = isStreaming)
            }
            Spacer(Modifier.height(6.dp))
            AgentTimeline(steps, isStreaming)
            if (reasoning.isNotBlank()) {
                Surface(
                    onClick = { expanded = !expanded },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.size(30.dp)) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (isStreaming) LoadingIndicator(Modifier.size(18.dp))
                                    else Icon(Icons.Default.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(if (expanded) R.string.hide_reasoning else R.string.show_reasoning),
                                    style = MaterialTheme.typography.labelLarge)
                                val reasoningTokens = live?.usage?.reasoning ?: turn.reasoningTokens
                                if (reasoningTokens > 0) Text(stringResource(R.string.reasoning_tokens, reasoningTokens),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "Reasoning arrow")
                            Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(angle))
                        }
                        AnimatedVisibility(expanded, enter = expandVertically(tween(190)) + fadeIn(tween(150)),
                            exit = shrinkVertically(tween(170)) + fadeOut(tween(110))) {
                            Column(Modifier.padding(top = 8.dp)) { RichMarkdown(reasoning, isStreaming) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            AttachmentStrip(attachments)
            if (text.isNotBlank()) FoldableContent(streaming = isStreaming) {
                RichMarkdown(text, isStreaming, Modifier.padding(horizontal = 2.dp))
            }
            if (!isStreaming && steps.isNotEmpty()) AnswerSources(steps)
            if (latest && !busy && turn.status == "complete") {
                val suggestions = remember(steps) { suggestedReplies(steps) }
                if (suggestions.isNotEmpty()) ReplySuggestions(suggestions) { choice ->
                    model.updateDraft(listOf(model.draft.value, choice).filter(String::isNotBlank).joinToString("\n"))
                }
            }
            turn.imagePath?.let { ImageResult(it, model, onEdit = { if (!busy) onStageImage(it, true) }, onUse = { if (!busy) onStageImage(it, false) }, enabled = !busy) }
            turn.videoPath?.let { VideoResult(it, model) }
            if (isStreaming && text.isBlank() && reasoning.isBlank() && steps.lastOrNull()?.resultsJson != "[]") {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(32.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(when { turn.videoRequest -> R.string.video_generating; turn.imageRequest -> R.string.image_loading; else -> R.string.generating }), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (turn.status == "stopped") {
                Text(stringResource(R.string.message_stopped), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
            }
            if (turn.status == "failed") {
                val code = turn.error?.substringBefore('|')
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stringResource(when (code) {
                            "429" -> R.string.rate_limited
                            "503", "529" -> R.string.server_busy
                            "network" -> R.string.network_failed
                            "attachment_size" -> R.string.attachment_too_large
                            "attachment_unsupported" -> R.string.attachment_unsupported
                            else -> when { turn.videoRequest -> R.string.video_failed; turn.imageRequest -> R.string.image_failed; else -> R.string.request_failed }
                        }), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
                        turn.error?.substringAfter('|', "")?.takeIf { it.isNotBlank() }?.let {
                            Text(it, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            val usage = live?.usage?.takeIf { turn.status == "streaming" }
            val input = usage?.input ?: turn.inputTokens
            val output = usage?.output ?: turn.outputTokens
            val thinking = usage?.reasoning ?: turn.reasoningTokens
            val cached = usage?.cached ?: turn.cachedTokens
            val hasUsage = input > 0 || output > 0 || thinking > 0 || cached > 0
            if (showTokenUsage && hasUsage && !user) Text(
                stringResource(R.string.token_usage_inline, input, output),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            if (!busy && turn.status != "streaming" && (latest || text.isNotBlank() || turn.status == "failed" || turn.imagePath != null || turn.videoPath != null)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    if (text.isNotBlank()) IconButton(onClick = {
                        if (speech.playing == turn.id) speech.stop()
                         else if (!speech.speak(turn.id, text, voice = profile?.speechVoice)) Toast.makeText(context, speechUnavailable, Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(if (speech.playing == turn.id) Icons.Default.Close else Icons.Default.PlayArrow,
                            stringResource(if (speech.playing == turn.id) R.string.stop_speaking else R.string.speak_message), Modifier.size(19.dp))
                    }
                    if (text.isNotBlank()) {
                        IconButton(onClick = copyMessage, modifier = Modifier.size(40.dp)) { Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.copy_message), Modifier.size(19.dp)) }
                    }
                    if (latest && turn.variantCount > 1) {
                        IconButton(onClick = { model.switchVariant(turn.id, -1) }, enabled = turn.variantIndex > 0, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.ArrowBack, stringResource(R.string.previous_variant), Modifier.size(18.dp))
                        }
                        Text("${turn.variantIndex + 1}/${turn.variantCount}", style = MaterialTheme.typography.labelMedium)
                        IconButton(onClick = { model.switchVariant(turn.id, 1) }, enabled = turn.variantIndex < turn.variantCount - 1, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.ArrowForward, stringResource(R.string.next_variant), Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = { model.retry(turn.id) }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Refresh, stringResource(if (latest) R.string.retry else R.string.retry_in_branch), Modifier.size(20.dp))
                    }
                    Box {
                        IconButton(onClick = { messageMenu = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.MoreVert, stringResource(R.string.message_actions), Modifier.size(18.dp))
                        }
                        DropdownMenu(messageMenu, onDismissRequest = { messageMenu = false }) {
                            if (text.isNotBlank()) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.quote_message)) }, onClick = { messageMenu = false; quoteMessage() })
                                DropdownMenuItem(text = { Text(stringResource(R.string.share_message)) }, onClick = { messageMenu = false; shareMessage() })
                            }
                            if (hasUsage) DropdownMenuItem(text = { Text(stringResource(R.string.usage_title)) }, onClick = { messageMenu = false; usageDetails = true })
                            if (!latest) DropdownMenuItem(text = { Text(stringResource(R.string.rewind_chat)) }, onClick = { messageMenu = false; rewinding = true })
                        }
                    }
                }
            }
            if (usageDetails && hasUsage) AlertDialog(onDismissRequest = { usageDetails = false },
                title = { Text(stringResource(R.string.usage_title)) },
                text = { Text(stringResource(R.string.usage_summary, input, output, thinking, cached)) },
                confirmButton = { TextButton(onClick = { usageDetails = false }) { Text(stringResource(R.string.close)) } })
        }
    }
    if (editing) {
        var edited by rememberSaveable(turn.id) { mutableStateOf(turn.content) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(R.string.edit_message)) },
            text = { OutlinedTextField(edited, { edited = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8) },
            confirmButton = { TextButton(onClick = { model.editMessage(turn.id, edited); editing = false }, enabled = edited.isNotBlank()) {
                Text(stringResource(R.string.edit_and_regenerate))
            } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (rewinding) AlertDialog(onDismissRequest = { rewinding = false }, title = { Text(stringResource(R.string.rewind_chat)) },
        text = { Text(stringResource(R.string.rewind_detail)) },
        confirmButton = { TextButton(enabled = !busy, onClick = { rewinding = false; model.rewindChat(turn.conversationId, turn.id) }) {
            Text(stringResource(R.string.rewind_chat), color = MaterialTheme.colorScheme.error)
        } }, dismissButton = { TextButton(onClick = { rewinding = false }) { Text(stringResource(R.string.cancel)) } })

}

@Composable
internal fun VideoResult(path: String, model: ConversationViewModel) {
    val context = LocalContext.current
    val shareFailed = stringResource(R.string.open_file_failed)
    val mime = remember(path) { videoMime(path) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri != null) model.saveImage(path, uri)
    }
    val aspect by produceState(16f / 9f, path) { value = withContext(Dispatchers.IO) { videoAspectRatio(path) } }
    var player by remember(path) { mutableStateOf<VideoView?>(null) }
    var playing by remember(path) { mutableStateOf(false) }
    var controlsVisible by remember(path) { mutableStateOf(true) }
    var position by remember(path) { mutableStateOf(0L) }
    var duration by remember(path) { mutableStateOf(0L) }
    var fullscreen by rememberSaveable(path) { mutableStateOf(false) }
    DisposableEffect(path) { onDispose { player?.stopPlayback() } }
    LaunchedEffect(playing, controlsVisible, fullscreen) {
        if (playing && controlsVisible && !fullscreen) {
            kotlinx.coroutines.delay(2000)
            if (playing) controlsVisible = false
        }
    }
    LaunchedEffect(path, fullscreen) {
        while (!fullscreen) {
            kotlinx.coroutines.delay(250)
            player?.let { view ->
                position = view.currentPosition.toLong()
                duration = view.duration.toLong().takeIf { it > 0 } ?: duration
            }
        }
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.large) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoPath(path)
                    setOnPreparedListener { media -> media.isLooping = true; media.setVolume(1f, 1f); duration = media.duration.toLong() }
                    setOnErrorListener { _, _, _ -> playing = false; true }
                    setOnCompletionListener { playing = false }
                    player = this
                }
            }, modifier = Modifier.fillMaxSize())
            Box(Modifier.matchParentSize().clickable { controlsVisible = !controlsVisible })
            if (controlsVisible || !playing) {
                FilledIconButton(onClick = {
                    val view = player ?: return@FilledIconButton
                    if (view.isPlaying) { view.pause(); playing = false } else { view.start(); playing = true }
                    controlsVisible = true
                }, modifier = Modifier.size(56.dp)) {
                    if (playing) Icon(painterResource(R.drawable.ic_pause), stringResource(R.string.pause_video), Modifier.size(26.dp))
                    else Icon(Icons.Default.PlayArrow, stringResource(R.string.play_video), Modifier.size(26.dp))
                }
                IconButton(onClick = {
                    player?.let { if (it.isPlaying) it.pause() }
                    playing = false
                    controlsVisible = false
                    fullscreen = true
                }, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape)) {
                    Icon(painterResource(R.drawable.ic_fullscreen), stringResource(R.string.open_fullscreen), tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.5f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(formatVideoTime(position), color = Color.White, style = MaterialTheme.typography.labelSmall)
                    val total = duration.coerceAtLeast(1L)
                    Slider(
                        value = position.coerceIn(0L, total).toFloat(),
                        onValueChange = { value -> position = value.toLong(); player?.seekTo(value.toInt()); controlsVisible = true },
                        valueRange = 0f..total.toFloat(),
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.35f)),
                    )
                    Text(formatVideoTime(duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { saver.launch("AnyChat-${File(path).name}") }) { Text(stringResource(R.string.save_video)) }
            IconButton(onClick = {
                runCatching {
                    val file = File(path)
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mime; putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, null))
                }.onFailure { Toast.makeText(context, shareFailed, Toast.LENGTH_SHORT).show() }
            }) { Icon(Icons.Default.Share, stringResource(R.string.share_message), Modifier.size(20.dp)) }
        }
    }
    if (fullscreen) FullscreenVideoDialog(path) { fullscreen = false }
}

@Composable
internal fun ImageResult(path: String, model: ConversationViewModel, onEdit: () -> Unit, onUse: () -> Unit, enabled: Boolean) {
    val context = LocalContext.current
    val shareFailed = stringResource(R.string.open_file_failed)
    val fullscreenLabel = stringResource(R.string.open_fullscreen)
    val mime = remember(path) { imageMime(path) }
    var fullscreen by rememberSaveable(path) { mutableStateOf(false) }
    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { decodeScaledBitmap(path, 1200) }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        if (uri != null) model.saveImage(path, uri)
    }
    val shareImage: () -> Unit = {
        runCatching {
            val file = File(path)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, null))
        }.onFailure { Toast.makeText(context, shareFailed, Toast.LENGTH_SHORT).show() }
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.large) {
        bitmap?.let { image ->
            Image(image.asImageBitmap(), stringResource(R.string.image_result),
                Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1))
                    .clickable(onClickLabel = fullscreenLabel) { fullscreen = true }, contentScale = ContentScale.Fit)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { saver.launch("AnyChat-${File(path).name}") }) {
                Text(stringResource(R.string.save_image))
            }
            TextButton(onClick = onEdit, enabled = enabled) { Text(stringResource(R.string.image_edit)) }
            TextButton(onClick = onUse, enabled = enabled) { Text(stringResource(R.string.image_use_in_chat)) }
            IconButton(onClick = shareImage) { Icon(Icons.Default.Share, stringResource(R.string.share_message), Modifier.size(20.dp)) }
        }
    }
    if (fullscreen) FullscreenImageDialog(path, { fullscreen = false }, onShare = shareImage,
        onSave = { saver.launch("AnyChat-${File(path).name}") })
}


internal fun imageQualityLabel(value: String): String = when (value) {
    "low" -> "Low"
    "medium" -> "Medium"
    "high" -> "High"
    else -> "Auto"
}
