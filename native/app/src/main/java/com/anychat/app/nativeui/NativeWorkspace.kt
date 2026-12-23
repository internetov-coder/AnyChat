package com.anychat.app.nativeui

import android.graphics.BitmapFactory
import android.app.Activity
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.FileProvider
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anychat.app.nativeui.data.Appearance
import com.anychat.app.nativeui.agent.AgentSettingsScreen
import com.anychat.app.nativeui.agent.AgentStep
import com.anychat.app.nativeui.agent.AgentTimeline
import com.anychat.app.nativeui.agent.ToolApprovalDialog
import com.anychat.app.nativeui.tasks.TasksScreen
import com.anychat.app.nativeui.data.Conversation
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.data.StoredAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class HistorySection(val label: Int) {
    CHATS(R.string.history_chats), ARCHIVE(R.string.history_archive), TRASH(R.string.history_trash);

    fun contains(chat: Conversation): Boolean = when (this) {
        CHATS -> chat.trashedAt == null && !chat.archived
        ARCHIVE -> chat.trashedAt == null && chat.archived
        TRASH -> chat.trashedAt != null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NativeWorkspace(appearanceModel: PreviewViewModel, appearance: Appearance, onHistory: () -> Unit, initialScreen: String = "chat") {
    val model: ConversationViewModel = viewModel()
    val privateModel: PrivateChatViewModel = viewModel()
    val privateBusy by privateModel.busy.collectAsStateWithLifecycle()
    val privateImporting by privateModel.importing.collectAsStateWithLifecycle()
    val privateEntries by privateModel.entries.collectAsStateWithLifecycle()
    val privateDraft by privateModel.draft.collectAsStateWithLifecycle()
    val privateFiles by privateModel.files.collectAsStateWithLifecycle()
    val providers by model.providers.collectAsStateWithLifecycle()
    val provider by model.provider.collectAsStateWithLifecycle()
    val conversations by model.conversations.collectAsStateWithLifecycle()
    val projects by model.projects.collectAsStateWithLifecycle()
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val projectFilter by model.projectFilter.collectAsStateWithLifecycle()
    val profileId by model.activeProfileId.collectAsStateWithLifecycle()
    val historySearch by model.search.collectAsStateWithLifecycle()
    val searchResults by model.searchResults.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val speech = remember(context) { SpeechOutput(context) }
    DisposableEffect(speech) { onDispose { speech.close() } }
    val incomingShare by appearanceModel.incomingShare.collectAsStateWithLifecycle()
    val navigationRequest by appearanceModel.navigationRequest.collectAsStateWithLifecycle()
    val unavailableVoice = stringResource(R.string.voice_unavailable)
    val voiceInput = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) model.updateDraft(listOf(draft, spoken).filter { it.isNotBlank() }.joinToString(" "))
        }
    }

    var historySection by rememberSaveable { mutableStateOf(HistorySection.CHATS) }
    var markedChats by remember { mutableStateOf(emptySet<String>()) }
    val historyItems = remember(conversations, searchResults, historySearch, projectFilter, historySection) {
        (if (historySearch.isBlank()) conversations else searchResults).filter {
            historySection.contains(it) && (projectFilter == null || it.projectId == projectFilter)
        }
    }
    val today = java.time.LocalDate.now()
    val groups = remember(historyItems, today) { historyItems.groupBy { chat ->
        val date = java.time.Instant.ofEpochMilli(chat.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        when {
            !date.isBefore(today) -> R.string.history_today
            date == today.minusDays(1) -> R.string.history_yesterday
            !date.isBefore(today.minusDays(7)) -> R.string.history_week
            else -> R.string.history_older
        }
    } }
    val selected by model.conversationId.collectAsStateWithLifecycle()
    val agentEnabled by model.agentEnabled.collectAsStateWithLifecycle()
    val approval by model.toolApproval.collectAsStateWithLifecycle()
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
    val live by model.live.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val measuredContext by model.contextBytes.collectAsStateWithLifecycle()
    val pageSize by model.loadedPageSize.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val current = conversations.firstOrNull { it.id == selected }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(drawer.isOpen) { if (!drawer.isOpen) markedChats = emptySet() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var screen by rememberSaveable { mutableStateOf(initialScreen) }
    var settingsParent by rememberSaveable { mutableStateOf(false) }
    var privateReturn by rememberSaveable { mutableStateOf(false) }
    var confirmPrivateExit by remember { mutableStateOf(false) }
    LaunchedEffect(screen) { if (screen == "private") privateModel.start() }
    var editingProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var pickerForImages by rememberSaveable { mutableStateOf(false) }
    var voicePanel by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(navigationRequest) {
        if (navigationRequest == "tasks") { screen = "tasks"; voicePanel = false; picker = false; appearanceModel.clearNavigationRequest() }
        else navigationRequest?.takeIf { it.startsWith("chat:") }?.let { request ->
            if (screen != "private" && !privateReturn && !privateBusy) {
                screen = "chat"; settingsParent = false; voicePanel = false; picker = false
                model.openNotificationChat(request.removePrefix("chat:"))
            }
            appearanceModel.clearNavigationRequest()
        }
    }
    LaunchedEffect(selected) { speech.stop() }
    var deleteChats by remember { mutableStateOf(emptySet<String>()) }
    var renameChat by remember { mutableStateOf<Conversation?>(null) }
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
    var imageMode by rememberSaveable { mutableStateOf(false) }
    var imageSize by rememberSaveable { mutableStateOf("") }
    val contextMeter = provider?.let { currentProvider ->
        val draftTokens = remember(draft) { estimatedTokens(draft.toByteArray(Charsets.UTF_8).size.toLong()) }
        val recent = turns.firstOrNull { !it.imageRequest }?.takeIf { it.role == "assistant" }
        val liveUsage = live?.requestUsage?.takeIf { busy && it.input != null }
        val shouldUsePrevious = !busy && recent?.status == "complete" && recent?.contextSource == contextSource(currentProvider)
        val reported = liveUsage?.let { usage -> usage.input?.let { safeTokenSum(it, usage.output ?: 0L) } }
            ?: recent?.contextTokens?.takeIf { shouldUsePrevious }
        val estimated = estimatedTokens(measuredContext.bytes.takeIf { measuredContext.conversationId == selected } ?: 0L)
        val maxOutput = profiles.firstOrNull { it.id == profileId }?.maxOutputTokens
        val estimatedCapacity = estimatedTokens(contextByteBudget(currentProvider.contextLimit, maxOutput))
        val retainedEstimate = minOf(estimated, estimatedCapacity)
        ContextMeterValue(safeTokenSum(reported ?: retainedEstimate, draftTokens), currentProvider.contextLimit,
            reported == null || draftTokens > 0 || (busy && liveUsage?.output == null),
            if (busy) live?.contextTrimmed == true else if (reported == null) estimated > estimatedCapacity else
                recent?.contextTrimmed == true && recent.contextSource == contextSource(currentProvider))
    }
    LaunchedEffect(provider?.wireFormat) {
        if (provider?.wireFormat?.supportsImageGeneration != true) imageMode = false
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
        })
    }
    LaunchedEffect(noticeText) {
        noticeText?.let { snackbar.showSnackbar(it); model.dismissNotice() }
    }

    fun closeDrawer(action: () -> Unit) {
        scope.launch { drawer.close(); action() }
    }
    fun back() {
        if (screen == "private") {
            if (privateEntries.isNotEmpty() || privateDraft.isNotBlank() || privateFiles.isNotEmpty() || privateBusy || privateImporting) confirmPrivateExit = true
            else { privateModel.end(); model.restoreCurrentChatSelection(); screen = "chat" }
            return
        }
        screen = when {
            privateReturn && screen == "providers" -> "private"
            screen == "edit" -> "providers"
            settingsParent && screen in listOf("providers", "appearance", "agent", "backup", "usage", "chat_settings") -> "settings"
            else -> "chat"
        }
        if (screen == "chat") { settingsParent = false; privateReturn = false }
        if (screen == "private") privateReturn = false
    }
    BackHandler(screen != "chat") { back() }
    BackHandler(drawer.isOpen && markedChats.isNotEmpty()) { markedChats = emptySet() }
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = screen == "chat" && !busy,
        drawerContent = {
            ModalDrawerSheet(Modifier.widthIn(max = 344.dp)) {
                Column(Modifier.fillMaxHeight()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AnyChatMark(34.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("AnyChat", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { closeDrawer { model.openChat(null); screen = "chat" } }, modifier = Modifier.weight(1f), enabled = !busy) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.new_chat))
                        }
                        FilledTonalIconButton(onClick = { closeDrawer { privateModel.start(); screen = "private" } }, enabled = !busy,
                            modifier = Modifier.size(48.dp)) { Icon(painterResource(R.drawable.ic_private_chat), stringResource(R.string.private_chat)) }
                    }
                    OutlinedTextField(historySearch, { markedChats = emptySet(); model.searchHistory(it) }, placeholder = { Text(stringResource(R.string.search_history)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(22.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HistorySection.entries.forEach { section ->
                            FilterChip(selected = historySection == section, onClick = { historySection = section; markedChats = emptySet() },
                                label = { Text(stringResource(section.label)) })
                        }
                    }
                    if (projects.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = projectFilter == null, onClick = { markedChats = emptySet(); model.filterProject(null) },
                            label = { Text(stringResource(R.string.all_projects)) })
                        projects.forEach { project ->
                            FilterChip(selected = projectFilter == project.id, onClick = { markedChats = emptySet(); model.filterProject(project.id) },
                                label = { Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                    if (markedChats.isNotEmpty()) {
                        HistorySelectionBar(historySection, markedChats.size, !busy,
                            onClear = { markedChats = emptySet() },
                            onSelectAll = { markedChats = historyItems.mapTo(mutableSetOf()) { it.id } },
                            onArchive = { model.archiveChats(markedChats, historySection == HistorySection.CHATS); markedChats = emptySet() },
                            onTrash = { model.trashChats(markedChats); markedChats = emptySet() },
                            onRestore = { model.restoreChats(markedChats); markedChats = emptySet() },
                            onDelete = { deleteChats = markedChats })
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (historyItems.isEmpty()) item {
                            Text(stringResource(when {
                                historySearch.isNotBlank() || projectFilter != null -> R.string.no_results
                                historySection == HistorySection.ARCHIVE -> R.string.history_archive_empty
                                historySection == HistorySection.TRASH -> R.string.history_trash_empty
                                else -> R.string.history_empty
                            }),
                                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        groups.forEach { (label, chats) ->
                            item(key = "heading-$label") {
                                Text(stringResource(label), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            items(chats, key = { it.id }) { chat ->
                                HistoryChatRow(chat, selected == chat.id, !busy, historySection,
                                    selectionMode = markedChats.isNotEmpty(), checked = chat.id in markedChats,
                                    onToggle = { markedChats = if (chat.id in markedChats) markedChats - chat.id else markedChats + chat.id },
                                    onOpen = { closeDrawer { model.openChat(chat.id); screen = "chat" } },
                                    onRename = { renameChat = chat }, onAssign = { assignChat = chat },
                                    onArchive = { model.archiveChats(setOf(chat.id), !chat.archived) },
                                    onTrash = { model.trashChats(setOf(chat.id)) },
                                    onRestore = { model.restoreChats(setOf(chat.id)) },
                                    onDelete = { deleteChats = setOf(chat.id) },
                                    onExportMarkdown = {
                                        markdownExportId = chat.id
                                        val filename = chat.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60).ifBlank { "AnyChat" }
                                        markdownLauncher.launch("$filename.md")
                                    },
                                    onExport = {
                                        exportId = chat.id
                                        val filename = chat.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60).ifBlank { "AnyChat" }
                                        exportLauncher.launch("$filename.json")
                                    })
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(onClick = { closeDrawer { settingsParent = true; screen = "settings" } }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Settings, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.settings), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { closeDrawer { screen = "projects" } }) { Icon(Icons.Default.List, stringResource(R.string.projects)) }
                        IconButton(onClick = { closeDrawer { screen = "files" } }) { Icon(Icons.Default.List, stringResource(R.string.file_library)) }
                        IconButton(onClick = { closeDrawer { screen = "profiles" } }) { Icon(Icons.Default.Person, stringResource(R.string.assistant_profiles)) }
                        IconButton(onClick = { closeDrawer { screen = "tasks" } }) { Icon(Icons.Default.DateRange, stringResource(R.string.tasks)) }
                    }
                }
            }
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = {
                        if (screen == "chat" || screen == "private") {
                            Surface(
                                onClick = { if (providers.isEmpty()) { privateReturn = screen == "private"; screen = "providers" } else { pickerForImages = imageMode && screen == "chat"; picker = true } },
                                enabled = !busy && !privateBusy,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f, fill = false)) {
                                        val displayedModel = provider?.let { config ->
                                            if (screen == "chat" && imageMode) config.imageModel.ifBlank {
                                                if (config.wireFormat == ProviderFormat.GEMINI) config.model else stringResource(R.string.image_model_default)
                                            } else config.model
                                        }?.takeIf { it.isNotBlank() } ?: "AnyChat"
                                        Text(displayedModel, style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        provider?.let { Text(if (screen == "private") stringResource(R.string.private_chat) else it.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                    Icon(Icons.Default.ArrowDropDown, stringResource(R.string.select_model), Modifier.size(20.dp))
                                }
                            }
                        } else Text(stringResource(when (screen) {
                            "providers" -> R.string.provider_settings
                            "edit" -> if (editingProvider == null) R.string.add_provider else R.string.edit_provider
                            "projects" -> R.string.projects
                            "files" -> R.string.file_library
                            "profiles" -> R.string.assistant_profiles
                            "agent" -> R.string.agent_tools
                            "tasks" -> R.string.tasks
                            "settings" -> R.string.settings
                            "usage" -> R.string.usage_title
                            "chat_settings" -> R.string.chat_settings
                            "backup" -> R.string.backup_migration
                            else -> R.string.appearance
                        }))
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (screen == "chat") scope.launch { drawer.open() } else back() }) {
                            Icon(if (screen == "chat") Icons.Default.Menu else Icons.Default.ArrowBack,
                                stringResource(if (screen == "chat") R.string.recent_chats else R.string.back))
                        }
                    },
                    actions = {
                        if (screen == "chat") {
                            IconButton(onClick = { imageMode = false; speech.stop(); voicePanel = true }, enabled = provider != null) {
                                Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_conversation), Modifier.size(22.dp))
                            }
                            IconButton(onClick = { model.openChat(null) }, enabled = !busy) {
                                Icon(Icons.Default.Add, stringResource(R.string.new_chat))
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (screen == "chat") {
                    Composer(
                        draft, model::updateDraft, busy, imageMode, { imageMode = it }, imageSize, { imageSize = it },
                        provider, contextMeter = contextMeter, onConfigure = { screen = "providers" },
                        attachments = draftFiles, importingAttachments = importing,
                        onAttach = { attachmentPicker.launch(if (imageMode) arrayOf("image/*") else arrayOf("*/*")) }, onRemoveAttachment = model::removeAttachment,
                        onVoice = {
                            runCatching { voiceInput.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, appLocale.toLanguageTag())
                            }) }.onFailure { Toast.makeText(context, unavailableVoice, Toast.LENGTH_SHORT).show() }
                        },
                        agentEnabled = agentEnabled, onAgent = model::toggleAgent,
                        onEffort = model::setEffort,
                        onSelectImageModel = { pickerForImages = true; picker = true },
                        onSend = {
                            if (busy) model.stop()
                            else if (model.send(draft, imageMode, imageSize)) model.updateDraft("")
                        },
                    )
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (screen) {
                    "providers" -> ProvidersScreen(providers, provider?.id, onAdd = { editingProvider = null; screen = "edit" }) {
                        editingProvider = it.id
                        screen = "edit"
                    }
                    "edit" -> {
                        val config = providers.firstOrNull { it.id == editingProvider }
                        key(editingProvider) {
                            ProviderEditor(config, onSave = { saved, key -> model.saveProvider(saved, key) { screen = "providers" } },
                                onDelete = { model.deleteProvider(it); screen = "providers" })
                        }
                    }
                    "settings" -> SettingsHub { target -> settingsParent = true; screen = target }
                    "backup" -> BackupMigrationScreen(model, onHistory)
                    "usage" -> UsageScreen(model)
                    "chat_settings" -> ChatSettingsScreen(model)
                    "private" -> CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                        PrivateChatScreen(privateModel, provider, speech, onConfigure = { privateReturn = true; screen = "providers" }, onEffort = model::setEffort,
                            onSelectImageModel = { pickerForImages = true; picker = true })
                    }
                    "appearance" -> AppearanceScreen(appearance, appearanceModel)
                    "projects" -> ProjectManager(projects, model)
                    "profiles" -> ProfileManager(profiles, profileId, model, !busy)
                    "files" -> FileLibraryScreen(model, !busy && !importing) { id -> model.stageLibraryFile(id); screen = "chat" }
                    "agent" -> AgentSettingsScreen(model)
                    "tasks" -> TasksScreen(model)
                    else -> if (turns.isEmpty() && !busy) {
                        ChatWelcome(current?.title ?: profiles.firstOrNull { it.id == profileId }?.name, providers.isEmpty(), onConfigure = { screen = "providers" })
                    } else key(selected) {
                        ConversationContent(turns, live, busy, pageSize, model, filesByTurn, tracesByTurn, speech,
                            profile = profiles.firstOrNull { it.id == profileId },
                            onStageImage = { path, edit -> imageMode = edit; model.stageGeneratedImage(path) })
                    }
                }
            }
        }
    }
    if (voicePanel) VoiceConversation(model, speech, turns) { voicePanel = false }
    if (confirmPrivateExit) AlertDialog(onDismissRequest = { confirmPrivateExit = false }, title = { Text(stringResource(R.string.private_exit_title)) },
        text = { Text(stringResource(R.string.private_exit_message)) },
        confirmButton = { Button(onClick = { confirmPrivateExit = false; speech.stop(); privateModel.end(); model.restoreCurrentChatSelection(); screen = "chat"; privateReturn = false }) { Text(stringResource(R.string.private_exit)) } },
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
            imageMode = false; voicePanel = false; screen = "chat"; settingsParent = false
            scope.launch { drawer.close() }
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
    if (picker) ModelPicker(model, onDismiss = { picker = false }, onAddProvider = { picker = false; privateReturn = screen == "private"; screen = "providers" }, applyToConversation = screen != "private", initialImageSelection = pickerForImages)
    renameChat?.let { target ->
        var title by rememberSaveable(target.id) { mutableStateOf(target.title) }
        AlertDialog(onDismissRequest = { renameChat = null }, title = { Text(stringResource(R.string.rename_chat)) },
            text = { OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.chat_title)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { model.renameChat(target.id, title); renameChat = null }, enabled = title.isNotBlank()) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { renameChat = null }) { Text(stringResource(R.string.cancel)) } })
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
private fun HistorySelectionBar(
    section: HistorySection, count: Int, enabled: Boolean, onClear: () -> Unit, onSelectAll: () -> Unit,
    onArchive: () -> Unit, onTrash: () -> Unit, onRestore: () -> Unit, onDelete: () -> Unit,
) {
    var actions by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClear) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) }
        Text(stringResource(R.string.history_selection_count, count), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Box {
            IconButton(onClick = { actions = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, stringResource(R.string.chat_tools)) }
            DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.history_select_all)) }, onClick = { actions = false; onSelectAll() })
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
private fun HistoryChatRow(chat: Conversation, selected: Boolean, enabled: Boolean, section: HistorySection,
    selectionMode: Boolean, checked: Boolean, onToggle: () -> Unit, onOpen: () -> Unit,
    onRename: () -> Unit, onAssign: () -> Unit, onArchive: () -> Unit, onTrash: () -> Unit,
    onRestore: () -> Unit, onDelete: () -> Unit, onExport: () -> Unit, onExportMarkdown: () -> Unit) {
    var actions by remember { mutableStateOf(false) }
    Surface(
        color = if (selected || checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).combinedClickable(enabled = enabled, onLongClick = onToggle,
                onLongClickLabel = stringResource(R.string.history_select),
                onClick = if (selectionMode || section == HistorySection.TRASH) onToggle else onOpen)
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Spacer(Modifier.width(10.dp))
                }
                Column {
                    Text(chat.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (chat.parentId != null) Text(stringResource(R.string.forked_chat), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!selectionMode) Box {
                IconButton(onClick = { actions = true }, enabled = enabled) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.chat_tools), Modifier.size(20.dp))
                }
                DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_select)) }, onClick = { actions = false; onToggle() })
                    if (section != HistorySection.TRASH) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rename_chat)) }, onClick = { actions = false; onRename() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.assign_project)) }, onClick = { actions = false; onAssign() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_chat)) }, onClick = { actions = false; onExport() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.export_chat_markdown)) }, onClick = { actions = false; onExportMarkdown() })
                    }
                    HistoryActions(section, { actions = false }, onArchive, onTrash, onRestore, onDelete)
                }
            }
        }
    }
}

@Composable
private fun ChatWelcome(title: String?, noProvider: Boolean, onConfigure: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AnyChatMark(72.dp)
        Spacer(Modifier.height(20.dp))
        Text(title ?: stringResource(R.string.chat_welcome), style = MaterialTheme.typography.headlineMedium)
        if (noProvider) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.no_provider), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onConfigure) { Text(stringResource(R.string.add_provider)) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Composer(
    draft: String, onDraft: (String) -> Unit, busy: Boolean,
    imageMode: Boolean, onImageMode: (Boolean) -> Unit, imageSize: String, onImageSize: (String) -> Unit,
    provider: ProviderConfig?, contextMeter: ContextMeterValue?, onConfigure: () -> Unit, attachments: List<StoredAttachment>,
    importingAttachments: Boolean, onAttach: () -> Unit, onRemoveAttachment: (String) -> Unit,
    onVoice: () -> Unit, agentEnabled: Boolean, onAgent: (Boolean) -> Unit, onEffort: (String) -> Unit, onSend: () -> Unit,
    agentAvailable: Boolean = true,
    onSelectImageModel: () -> Unit = onConfigure,
) {
    var effortMenu by remember { mutableStateOf(false) }
    var sizeMenu by remember { mutableStateOf(false) }
    val imageSupported = provider?.wireFormat?.supportsImageGeneration == true
    val efforts = remember(provider) { provider?.let { com.anychat.app.nativeui.network.reasoningLevels(it) }.orEmpty() }
    val canSend = provider != null && (imageMode || provider.model.isNotBlank()) &&
        (draft.isNotBlank() || (!imageMode && attachments.isNotEmpty())) && (!imageMode || imageSupported) && !importingAttachments
    Surface(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            AttachmentStrip(attachments, onRemove = onRemoveAttachment)
            if (!imageMode && provider != null && attachments.any { !com.anychat.app.nativeui.data.AttachmentStore.supportsPayload(it, provider) }) {
                Text(stringResource(R.string.attachment_text_fallback), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            }
            if (importingAttachments) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp))
            if (agentEnabled && provider?.toolCallsSupported == false && !imageMode) Text(
                stringResource(R.string.agent_tool_unsupported), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (provider == null) TextButton(onClick = onConfigure) { Text(stringResource(R.string.add_provider)) }
            TextField(
                draft, onDraft,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(if (imageMode && attachments.any { it.kind == "image" }) R.string.image_edit_prompt
                    else if (imageMode) R.string.image_prompt else R.string.chat_input_hint)) },
                minLines = 1, maxLines = 5,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                ),
            )
            if (imageMode && provider != null) Text(
                provider.imageModel.ifBlank { if (provider.wireFormat == ProviderFormat.GEMINI) provider.model.ifBlank { stringResource(R.string.image_model_default) } else stringResource(R.string.image_model_default) },
                Modifier.padding(start = 12.dp, bottom = 2.dp).clickable(enabled = !busy, onClick = onSelectImageModel),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onAttach, enabled = !importingAttachments, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Add, stringResource(R.string.attach_files), Modifier.size(22.dp))
                }
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (agentAvailable) FilterChip(selected = agentEnabled, onClick = { onAgent(!agentEnabled) }, enabled = !busy && !imageMode,
                        label = { Text(stringResource(R.string.agent_mode)) })
                    FilterChip(selected = imageMode, onClick = { onImageMode(!imageMode) }, enabled = (imageSupported || imageMode) && !busy,
                        label = { Text(stringResource(R.string.image_mode)) })
                    if (!imageMode && efforts.isNotEmpty()) {
                        Box {
                            FilterChip(selected = provider?.reasoningEffort?.isNotBlank() == true, onClick = { effortMenu = true },
                                enabled = !busy, leadingIcon = { Icon(painterResource(R.drawable.ic_reasoning), null, Modifier.size(16.dp)) }, label = { Text(effortLabel(provider?.reasoningEffort.orEmpty())) })
                            DropdownMenu(expanded = effortMenu, onDismissRequest = { effortMenu = false }) {
                                (listOf("") + efforts).forEach { effort ->
                                    DropdownMenuItem(text = { Text(effortLabel(effort)) },
                                        onClick = { onEffort(effort); effortMenu = false })
                                }
                            }
                        }
                    }
                    if (imageMode) Box {
                        FilterChip(selected = imageSize.isNotBlank(), onClick = { sizeMenu = true }, enabled = !busy,
                            label = { Text(stringResource(sizeLabel(imageSize))) })
                        DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
                            listOf("", "1024x1024", "1024x1536", "1536x1024").forEach { size ->
                                DropdownMenuItem(text = { Text(stringResource(sizeLabel(size))) },
                                    onClick = { onImageSize(size); sizeMenu = false })
                            }
                        }
                    }
                }
                if (!imageMode && contextMeter != null) ContextMeter(contextMeter)
                IconButton(onClick = onVoice, enabled = !busy, modifier = Modifier.size(40.dp)) {
                    Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_input), Modifier.size(20.dp))
                }
                Spacer(Modifier.width(4.dp))
                FilledIconButton(onClick = onSend, enabled = busy || canSend, modifier = Modifier.size(46.dp)) {
                    Icon(if (busy) Icons.Default.Close else Icons.Default.Send, stringResource(if (busy) R.string.stop else R.string.send))
                }
            }
        }
    }
}

@Composable
private fun effortLabel(effort: String): String = when (effort) {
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

private fun sizeLabel(size: String): Int = when (size) {
    "1024x1024" -> R.string.image_size_square
    "1024x1536" -> R.string.image_size_portrait
    "1536x1024" -> R.string.image_size_landscape
    else -> R.string.image_size_auto
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversationContent(
    turns: List<Turn>, live: LiveTurn?, busy: Boolean, pageSize: Int, model: ConversationViewModel,
    filesByTurn: Map<Long?, List<StoredAttachment>>,
    tracesByTurn: Map<Pair<Long, Int>, List<AgentStep>>,
    speech: SpeechOutput,
    profile: AssistantProfile?,
    onStageImage: (String, Boolean) -> Unit,
) {
    val state = rememberLazyListState()
    val newestId = turns.firstOrNull()?.id
    LaunchedEffect(newestId) {
        if (newestId != null && state.firstVisibleItemIndex <= 1) state.scrollToItem(0)
    }
    val scope = rememberCoroutineScope()
    val awayFromBottom by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 80 } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            items(turns, key = { it.id }) { turn ->
                ChatTurn(turn, live?.takeIf { it.id == turn.id }, busy, turn.id == newestId, model, filesByTurn[turn.id].orEmpty(), speech,
                     tracesByTurn[turn.id to turn.variantIndex].orEmpty(), onStageImage, profile)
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
private fun ChatTurn(turn: Turn, live: LiveTurn?, busy: Boolean, latest: Boolean, model: ConversationViewModel, attachments: List<StoredAttachment>, speech: SpeechOutput, steps: List<AgentStep>, onStageImage: (String, Boolean) -> Unit, profile: AssistantProfile?) {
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
    val isStreaming = turn.status == "streaming" && busy
    val text = if (turn.status == "streaming") live?.text ?: turn.content else turn.content
    val reasoning = if (turn.status == "streaming") live?.reasoning ?: turn.reasoning else turn.reasoning
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        if (user) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp),
                modifier = Modifier.widthIn(max = 310.dp),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    AttachmentStrip(attachments)
                    if (text.isNotBlank()) SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
                }
            }
            if (!busy) IconButton(onClick = { editing = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, stringResource(R.string.edit_message), Modifier.size(16.dp))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AnyChatMark(26.dp, profile = profile, working = isStreaming)
                Text(turn.model ?: "AnyChat", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            AgentTimeline(steps, isStreaming)
            if (reasoning.isNotBlank()) {
                Surface(
                    onClick = { expanded = !expanded },
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isStreaming) {
                                LoadingIndicator(Modifier.size(24.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(if (expanded) R.string.hide_reasoning else R.string.show_reasoning),
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        if (expanded) RichMarkdown(reasoning, isStreaming)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            AttachmentStrip(attachments)
            if (text.isNotBlank()) RichMarkdown(text, isStreaming, Modifier.padding(horizontal = 2.dp))
            turn.imagePath?.let { ImageResult(it, model, onEdit = { if (!busy) onStageImage(it, true) }, onUse = { if (!busy) onStageImage(it, false) }, enabled = !busy) }
            if (isStreaming && text.isBlank() && reasoning.isBlank() && steps.lastOrNull()?.resultsJson != "[]") {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LoadingIndicator(Modifier.size(32.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (turn.imageRequest) R.string.image_loading else R.string.generating), style = MaterialTheme.typography.bodyMedium)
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
                            else -> if (turn.imageRequest) R.string.image_failed else R.string.request_failed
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
            if (listOf(input, output, thinking, cached).any { it > 0 }) Text(
                stringResource(R.string.usage_summary, input, output, thinking, cached),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 5.dp),
            )
            if (!busy && turn.status != "streaming" && (latest || text.isNotBlank() || turn.status == "failed" || turn.imagePath != null)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    if (text.isNotBlank()) IconButton(onClick = {
                        if (speech.playing == turn.id) speech.stop()
                        else if (!speech.speak(turn.id, text)) Toast.makeText(context, speechUnavailable, Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(if (speech.playing == turn.id) Icons.Default.Close else Icons.Default.PlayArrow,
                            stringResource(if (speech.playing == turn.id) R.string.stop_speaking else R.string.speak_message), Modifier.size(19.dp))
                    }
                    if (text.isNotBlank()) {
                        IconButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("AnyChat", text))
                        }, modifier = Modifier.size(40.dp)) { Icon(painterResource(R.drawable.ic_content_copy), stringResource(R.string.copy_message), Modifier.size(19.dp)) }
                        IconButton(onClick = {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, null))
                        }, modifier = Modifier.size(40.dp)) { Icon(Icons.Default.Share, stringResource(R.string.share_message), Modifier.size(19.dp)) }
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
                }
            }
        }
    }
    if (editing) {
        var edited by rememberSaveable(turn.id) { mutableStateOf(turn.content) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(R.string.fork_message)) },
            text = { OutlinedTextField(edited, { edited = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8) },
            confirmButton = { TextButton(onClick = { model.forkMessage(turn.id, edited); editing = false }, enabled = edited.isNotBlank()) {
                Text(stringResource(R.string.edit_and_fork))
            } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } })
    }

}

@Composable
private fun ImageResult(path: String, model: ConversationViewModel, onEdit: () -> Unit, onUse: () -> Unit, enabled: Boolean) {
    val context = LocalContext.current
    val shareFailed = stringResource(R.string.open_file_failed)
    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1200) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) model.saveImage(path, uri)
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.large) {
        bitmap?.let { image ->
            Image(image.asImageBitmap(), stringResource(R.string.image_result),
                Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height.coerceAtLeast(1)), contentScale = ContentScale.Fit)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { saver.launch("AnyChat-${File(path).name}") }) {
                Text(stringResource(R.string.save_image))
            }
            TextButton(onClick = onEdit, enabled = enabled) { Text(stringResource(R.string.image_edit)) }
            TextButton(onClick = onUse, enabled = enabled) { Text(stringResource(R.string.image_use_in_chat)) }
            IconButton(onClick = {
                runCatching {
                    val file = File(path)
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                    val mime = when (file.extension.lowercase(java.util.Locale.ROOT)) { "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; else -> "image/png" }
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mime; putExtra(Intent.EXTRA_STREAM, uri); clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, null))
                }.onFailure { Toast.makeText(context, shareFailed, Toast.LENGTH_SHORT).show() }
            }) { Icon(Icons.Default.Share, stringResource(R.string.share_message), Modifier.size(20.dp)) }
        }
    }
}
