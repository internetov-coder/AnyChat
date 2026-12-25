package com.anychat.app.nativeui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModelProvider
import com.anychat.app.nativeui.visualization.LatexRenderer
import com.anychat.app.nativeui.visualization.LocalLatexRenderer
import com.anychat.app.nativeui.visualization.LocalMermaidRenderer
import com.anychat.app.nativeui.visualization.NativeMermaidRenderer
import com.anychat.app.nativeui.data.Appearance
import com.anychat.app.nativeui.data.AccentPreference
import com.anychat.app.nativeui.data.AppLanguage
import com.anychat.app.nativeui.data.AppLanguages
import com.anychat.app.nativeui.data.PreviewChat
import com.anychat.app.nativeui.data.PreviewMessage
import com.anychat.app.nativeui.data.ThemePreference

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguages.wrap(newBase))

    private val conversationModel by lazy { ConversationSession.model(application) }

    internal fun selectLanguage(language: AppLanguage) {
        if (AppLanguages.selected(this) == language) return
        AppLanguages.set(this, language)
        if (Build.VERSION.SDK_INT < 33) recreate()
    }

    private fun handleEntry(intent: Intent) {
        val model = ViewModelProvider(this)[PreviewViewModel::class.java]
        runCatching { IncomingShare.from(intent) }.getOrNull()?.let(model::offerShare)
        if (intent.getBooleanExtra("open_tasks", false)) model.navigateToTasks()
        if (intent.action == Intent.ACTION_ASSIST) model.navigateToQuickEntry("system_assist")
        if (intent.getBooleanExtra(FloatingAssistant.EXTRA_OPEN, false)) model.navigateToQuickEntry("floating_prompt")
        intent.getStringExtra(AnyChatTileService.ENTRY_EXTRA)?.takeIf { it in setOf("new_chat", "private_chat", "voice_chat") }
            ?.let(model::navigateToQuickEntry)
        intent.getStringExtra("open_chat")?.takeIf { it.length in 1..100 }?.let(model::navigateToChat)
        conversationModel.handleMcpCallback(intent.data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleEntry(intent)
    }

    override fun onStart() {
        super.onStart()
        ResponseNotifications.clearStaleActive(applicationContext)
        conversationModel.setAppForeground(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) conversationModel.setAppForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleEntry(intent)
        enableEdgeToEdge()
        setContent {
            val model: PreviewViewModel = viewModel()
            val appearance by model.appearance.collectAsStateWithLifecycle()
            val incoming by model.incomingShare.collectAsStateWithLifecycle()
            val navigation by model.navigationRequest.collectAsStateWithLifecycle()
            val blockScreenshots by conversationModel.blockScreenshots.collectAsStateWithLifecycle()
            SideEffect {
                if (blockScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            val mermaid = remember { NativeMermaidRenderer(applicationContext) }
            val latex = remember { LatexRenderer(applicationContext) }
            DisposableEffect(mermaid, latex) { onDispose { mermaid.close(); latex.close() } }
            AnyChatTheme(appearance) {
                CompositionLocalProvider(LocalMermaidRenderer provides mermaid, LocalLatexRenderer provides latex, LocalWorkspaceHaptics provides appearance.haptics) {
                    var history by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(incoming?.id, navigation) { if (incoming != null || navigation != null) history = false }
                    if (history) PreviewApp(model, appearance) { history = false }
                     else NativeWorkspace(model, appearance, conversationModel, onHistory = { history = true })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnyChatTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance.theme) {
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }
    val context = LocalContext.current
    val colors = remember(appearance, dark, context, androidx.compose.ui.platform.LocalConfiguration.current) {
        when {
            appearance.dynamicColors && Build.VERSION.SDK_INT >= 31 ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            else -> nativePalette(appearance.accent, dark)
        }
    }
    SideEffect {
        (context as? ComponentActivity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = MotionScheme.expressive(),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewApp(model: PreviewViewModel, appearance: Appearance, onExit: () -> Unit) {
    val chats by model.chats.collectAsStateWithLifecycle()
    val status by model.importState.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    var selectedArchive by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedChatId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = chats.firstOrNull { it.archiveId == selectedArchive && it.legacyId == selectedChatId }
    val goBack = {
        if (settings) settings = false else if (selected != null) {
            selectedArchive = null
            selectedChatId = null
        } else onExit()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importArchive)
    }
    val openArchive = { launcher.launch(arrayOf("*/*")) }
    val snackbars = remember { SnackbarHostState() }
    val statusMessage = when (status) {
        ImportState.SUCCESS -> stringResource(R.string.import_success)
        ImportState.DUPLICATE -> stringResource(R.string.import_duplicate)
        ImportState.FAILED -> stringResource(R.string.import_failed)
        else -> null
    }
    LaunchedEffect(status, statusMessage) {
        if (statusMessage != null) {
            snackbars.showSnackbar(statusMessage)
            model.dismissImportStatus()
        }
    }
    BackHandler(onBack = goBack)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (settings) stringResource(R.string.appearance) else selected?.title ?: "AnyChat",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = goBack) { Text(stringResource(R.string.back)) }
                },
                actions = {
                    if (!settings && selected == null) {
                        TextButton(onClick = { settings = true }) { Text(stringResource(R.string.settings)) }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (status == ImportState.LOADING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.importing), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            when {
                settings -> AppearanceScreen(appearance, model)
                selected != null -> key(selected.archiveId, selected.legacyId) { ChatScreen(selected, model) }
                else -> LibraryScreen(chats, status != ImportState.LOADING, openArchive) {
                    selectedArchive = it.archiveId
                    selectedChatId = it.legacyId
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    chats: List<PreviewChat>,
    importEnabled: Boolean,
    onImport: () -> Unit,
    onOpen: (PreviewChat) -> Unit,
) {
    var search by rememberSaveable { mutableStateOf("") }
    val filtered = remember(chats, search) {
        chats.filter { it.title.contains(search, ignoreCase = true) || it.projectName?.contains(search, ignoreCase = true) == true }
    }
    if (chats.isEmpty()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            AnyChatMark(76.dp)
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.welcome_description), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onImport, enabled = importEnabled) { Text(stringResource(R.string.import_backup)) }
        }
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.preview_description), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text(stringResource(R.string.search_chats)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilledTonalButton(onClick = onImport, enabled = importEnabled) { Text(stringResource(R.string.import_backup)) }
                }
            }
            if (filtered.isEmpty()) item {
                Text(stringResource(R.string.no_chats), Modifier.padding(12.dp))
            }
            items(filtered, key = { "${it.archiveId}:${it.legacyId}" }) { chat ->
                Card(onClick = { onOpen(chat) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(chat.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        chat.projectName?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                        Text(stringResource(R.string.chat_usage_short, chat.usageInput, chat.usageOutput), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatScreen(chat: PreviewChat, model: PreviewViewModel) {
    val branches by remember(chat.archiveId, chat.legacyId) { model.branches(chat.archiveId, chat.legacyId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var branchId by rememberSaveable { mutableStateOf(chat.activeBranchId) }
    val branch = branches.firstOrNull { it.legacyId == branchId } ?: branches.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.chat_usage, chat.usageInput, chat.usageOutput, chat.usageThinking), style = MaterialTheme.typography.labelMedium)
                chat.usageCacheRead?.let { Text(stringResource(R.string.cached_tokens, it), style = MaterialTheme.typography.labelMedium) }
                if (branches.size > 1) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        branches.forEach {
                            FilterChip(
                                selected = branch?.legacyId == it.legacyId,
                                onClick = { branchId = it.legacyId },
                                label = { Text(it.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
            }
        }
        if (branch == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.empty_chat)) }
        } else {
            key(branch.legacyId) {
                var limit by rememberSaveable { mutableIntStateOf(80) }
                val messages by remember(chat.archiveId, branch.legacyId, limit) {
                    model.messages(chat.archiveId, branch.legacyId, limit)
                }.collectAsStateWithLifecycle(initialValue = emptyList())
                LazyColumn(
                    Modifier.fillMaxSize(),
                    reverseLayout = true,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(messages, key = { it.legacyId }) { MessageCard(it) }
                    if (messages.size == limit) item {
                        OutlinedButton(onClick = { limit += 80 }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.load_older))
                        }
                    }
                    if (messages.isEmpty()) item { Text(stringResource(R.string.empty_chat)) }
                }
            }
        }
    }
}

@Composable
private fun MessageCard(message: PreviewMessage) {
    val isUser = message.role == "user"
    var reasoningExpanded by rememberSaveable { mutableStateOf(false) }
    var contentExpanded by rememberSaveable { mutableStateOf(false) }
    val role = when (message.role) {
        "user" -> stringResource(R.string.role_user)
        "assistant" -> message.model ?: "AnyChat"
        "tool" -> stringResource(R.string.role_tool)
        else -> message.role
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Text(role, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            modifier = if (isUser) Modifier.fillMaxWidth(0.92f) else Modifier.fillMaxWidth(),
            color = if (isUser) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                message.reasoning?.takeIf { it.isNotBlank() }?.let { reasoning ->
                    FilledTonalButton(onClick = { reasoningExpanded = !reasoningExpanded }) {
                        Text(stringResource(if (reasoningExpanded) R.string.hide_reasoning else R.string.show_reasoning))
                    }
                    message.reasoningTokens?.let { Text(stringResource(R.string.reasoning_tokens, it), style = MaterialTheme.typography.labelSmall) }
                    if (reasoningExpanded) SelectionContainer { Text(reasoning.take(8000), style = MaterialTheme.typography.bodyMedium) }
                }
                if (message.content.isNotEmpty()) SelectionContainer {
                    Text(if (contentExpanded) message.content else message.content.take(8000), style = MaterialTheme.typography.bodyLarge)
                }
                if (message.content.length > 8000) TextButton(onClick = { contentExpanded = !contentExpanded }) {
                    Text(stringResource(if (contentExpanded) R.string.collapse_text else R.string.expand_text))
                }
                if (message.attachmentNames.isNotEmpty()) {
                    Text(stringResource(R.string.attachments), style = MaterialTheme.typography.labelMedium)
                    Text(message.attachmentNames, style = MaterialTheme.typography.bodySmall)
                }
                if (message.truncated) Text(stringResource(R.string.preview_truncated), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceScreen(appearance: Appearance, model: PreviewViewModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.theme), style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemePreference.entries.forEachIndexed { index, theme ->
                        SegmentedButton(selected = appearance.theme == theme, onClick = { model.setTheme(theme) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemePreference.entries.size),
                            label = { Text(stringResource(when (theme) {
                                ThemePreference.SYSTEM -> R.string.theme_system
                                ThemePreference.LIGHT -> R.string.theme_light
                                ThemePreference.DARK -> R.string.theme_dark
                            }), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
        }
        Card {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.dynamic_colors), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.dynamic_description), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = appearance.dynamicColors, onCheckedChange = model::setDynamicColors, enabled = Build.VERSION.SDK_INT >= 31)
            }
        }
        Card {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.appearance_haptics), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = appearance.haptics, onCheckedChange = model::setHaptics)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.titleMedium)
                val darkPreview = when (appearance.theme) {
                    ThemePreference.SYSTEM -> isSystemInDarkTheme()
                    ThemePreference.LIGHT -> false
                    ThemePreference.DARK -> true
                }
                AccentPreference.entries.chunked(3).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEach { accent ->
                            val palette = remember(accent, darkPreview) { nativePalette(accent, darkPreview) }
                            val chosen = appearance.accent == accent && (!appearance.dynamicColors || Build.VERSION.SDK_INT < 31)
                            Surface(onClick = { model.setAccent(accent) }, shape = MaterialTheme.shapes.large,
                                color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.weight(1f)) {
                                Column(Modifier.padding(vertical = 12.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(shape = CircleShape, color = palette.primary, contentColor = palette.onPrimary, modifier = Modifier.size(42.dp)) {
                                        Box(contentAlignment = Alignment.Center) { if (chosen) Icon(Icons.Default.Check, null) }
                                    }
                                    Text(stringResource(when (accent) {
                                        AccentPreference.VIOLET -> R.string.accent_violet
                                        AccentPreference.BLUE -> R.string.accent_blue
                                        AccentPreference.GREEN -> R.string.accent_green
                                        AccentPreference.AMBER -> R.string.accent_amber
                                        AccentPreference.ROSE -> R.string.accent_rose
                                        AccentPreference.MONOCHROME -> R.string.accent_monochrome
                                    }), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            val context = LocalContext.current
            val selected = AppLanguages.selected(context)
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.app_language), style = MaterialTheme.typography.titleMedium)
                AppLanguage.entries.forEach { language ->
                    val label = language.nativeName ?: stringResource(R.string.theme_system)
                    Surface(onClick = { (context as? MainActivity)?.selectLanguage(language) },
                        shape = MaterialTheme.shapes.medium, color = if (selected == language) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (selected == language) Icon(Icons.Default.Check, null, Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
