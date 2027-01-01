package com.anychat.app.nativeui

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.anychat.app.nativeui.agent.AgentCoordinator
import com.anychat.app.nativeui.agent.AgentPreferences
import com.anychat.app.nativeui.agent.AgentStep
import com.anychat.app.nativeui.agent.Skill
import com.anychat.app.nativeui.agent.SkillMarkdown
import com.anychat.app.nativeui.agent.McpServer
import com.anychat.app.nativeui.agent.ToolOutcome
import com.anychat.app.nativeui.agent.AgentImageTool
import com.anychat.app.nativeui.agent.AgentVideoTool
import com.anychat.app.nativeui.agent.AgentRevisionContext
import com.anychat.app.nativeui.agent.AgentExtraTool
import com.anychat.app.nativeui.network.ToolDefinition
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.anychat.app.nativeui.data.ProfileTool
import com.anychat.app.nativeui.data.ProfilePrompt
import com.anychat.app.nativeui.data.ChatCompaction
import com.anychat.app.nativeui.data.BackupSection
import com.anychat.app.nativeui.data.sectionCounts
import com.anychat.app.nativeui.data.SavedQueuedMessage
import com.anychat.app.nativeui.data.PendingRun
import com.anychat.app.nativeui.data.SemanticMemory
import com.anychat.app.nativeui.agent.PreparedAgent
import com.anychat.app.nativeui.linux.NativeLinuxEnvironment
import com.anychat.app.nativeui.tasks.TaskScheduler
import com.anychat.app.nativeui.tasks.ScheduledTask
import com.anychat.app.nativeui.agent.calls
import com.anychat.app.nativeui.agent.results
import com.anychat.app.nativeui.data.Conversation
import com.anychat.app.nativeui.data.AnswerVariant
import com.anychat.app.nativeui.data.AttachmentStore
import com.anychat.app.nativeui.data.AttachmentException
import com.anychat.app.nativeui.data.AttachmentProblem
import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.data.ChatProject
import com.anychat.app.nativeui.data.AssistantProfile
import com.anychat.app.nativeui.data.ProfileMemoryEntry
import com.anychat.app.nativeui.data.ProfileMemoryRepository
import com.anychat.app.nativeui.data.ConversationDatabase
import com.anychat.app.nativeui.data.LegacyMigration
import com.anychat.app.nativeui.data.LegacyMigrationResult
import com.anychat.app.nativeui.data.NativeBackupReader
import com.anychat.app.nativeui.data.NativeBackupWriter
import com.anychat.app.nativeui.data.NativeBackupRestore
import com.anychat.app.nativeui.data.NATIVE_BACKUP_FORMAT
import com.anychat.app.nativeui.data.BACKUP_MAX_BYTES
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.data.UsageRecord
import com.anychat.app.nativeui.network.CatalogModel
import com.anychat.app.nativeui.network.GenerationOptions
import com.anychat.app.nativeui.network.reasoningLevels
import com.anychat.app.nativeui.network.PromptMessage
import com.anychat.app.nativeui.network.ProviderApi
import com.anychat.app.nativeui.network.ProviderFailure
import com.anychat.app.nativeui.network.StreamUpdate
import com.anychat.app.nativeui.network.TokenUsage
import com.anychat.app.nativeui.network.ReasoningReplay
import com.anychat.app.nativeui.network.PhotoOptions
import com.anychat.app.nativeui.network.encodePhotoOptions
import com.anychat.app.nativeui.network.isGrokImageModel
import com.anychat.app.nativeui.network.ReplayItem
import com.anychat.app.nativeui.network.decodeReplay
import com.anychat.app.nativeui.network.encodeReplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class CatalogState(val loading: Boolean = false, val models: List<CatalogModel> = emptyList(), val failed: Boolean = false, val providerId: String? = null)
enum class WorkspaceNotice { PROVIDER_SAVED, INVALID_PROVIDER, PROVIDER_DELETED, IMAGE_SAVED, SAVE_FAILED, PROJECT_SAVED, PROFILE_SAVED, CHAT_EXPORTED, ATTACHMENT_FAILED, ATTACHMENT_TOO_LARGE, ATTACHMENT_UNSUPPORTED, IMAGE_MODE_ATTACHMENT_ERROR, ROOT_UNAVAILABLE, FILE_REVERTED, FILE_REVERT_CONFLICT, VIDEO_MODE_ERROR }
internal data class LegacyImportUiState(val state: ImportState = ImportState.IDLE, val result: LegacyMigrationResult? = null)
data class LinuxUiState(val installed: Boolean = false, val size: Long? = null, val working: Boolean = false, val output: String = "")
data class LiveTurn(val id: Long, val text: String = "", val reasoning: String = "", val usage: TokenUsage = TokenUsage(),
                    val requestUsage: TokenUsage = TokenUsage(), val contextTrimmed: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationViewModel(application: Application) : AndroidViewModel(application) {
    private val db = ConversationDatabase.open(application)
    private val dao = db.dao()
    private val vault = ProviderKeyVault()
    private val api = ProviderApi()
    private val attachmentStore = AttachmentStore(application)
    private val memoryRepository = ProfileMemoryRepository(db, SemanticMemory(api, vault))
    private val agent = AgentCoordinator(application)
    private val taskScheduler = TaskScheduler(application)
    private val prefs = application.getSharedPreferences("native_workspace", Application.MODE_PRIVATE)
    @Volatile private var pendingAssistantScreenNote: String? = null

    internal fun setAssistantScreenNote(note: String?) {
        pendingAssistantScreenNote = note
    }

    private val mutableEmbeddingModels = MutableStateFlow(prefs.all.mapNotNull { (key, value) ->
        (value as? String)?.takeIf { key.startsWith("memory_embedding:") }?.let { key.removePrefix("memory_embedding:") to it }
    }.toMap())
    internal val embeddingModels = mutableEmbeddingModels.asStateFlow()

    internal fun setEmbeddingModel(profileId: String, model: String?) {
        val value = model?.trim()?.takeIf { it.length in 1..200 }
        val editor = prefs.edit()
        if (value == null) {
            mutableEmbeddingModels.value = mutableEmbeddingModels.value - profileId
            editor.remove("memory_embedding:$profileId")
        } else {
            mutableEmbeddingModels.value = mutableEmbeddingModels.value + (profileId to value)
            editor.putString("memory_embedding:$profileId", value)
        }
        editor.apply()
    }
    internal val voiceProviders = VoiceProviders(application)
    private var foreground = true
    private val mutableResponseNotifications = MutableStateFlow(prefs.getBoolean("response_notifications", false))
    val responseNotifications = mutableResponseNotifications.asStateFlow()
    private fun notificationRunForCurrent(): ResponseNotifications.Run? = session(selected.value).notificationRun
    fun setAppForeground(value: Boolean) { foreground = value; if (value) maybeEmptyTrash(); refreshActiveResponseNotification() }
    fun setResponseNotifications(value: Boolean) {
        mutableResponseNotifications.value = value
        prefs.edit().putBoolean("response_notifications", value).apply()
        if (!value) ResponseNotifications.stopKeepingRunning()
        refreshActiveResponseNotification()
    }

    private fun refreshActiveResponseNotification() {
        val run = notificationRunForCurrent() ?: return
        val context = getApplication<Application>()
        if (mutableResponseNotifications.value) {
            if (foreground) { ResponseNotifications.hideActive(context, run); ResponseNotifications.keepRunning(context, run) }
            ResponseNotifications.updateQuestionState(context, run, agentQuestion.value != null, background = !foreground)
        } else ResponseNotifications.hideActive(context, run)
    }
    internal fun consumeFloatingPrompt(): String? = FloatingAssistant.consumePrompt(getApplication())

    fun openNotificationChat(id: String) {
        viewModelScope.launch {
            if (dao.conversation(id)?.let { it.trashedAt == null } == true) openChat(id)
        }
    }
    private val mutableProviderListReady = MutableStateFlow(false)
    internal val providerListReady = mutableProviderListReady.asStateFlow()
    private val mutableProviders = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val providers = mutableProviders.asStateFlow()
    val conversations = dao.observeConversations().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val selected = MutableStateFlow(prefs.getString("conversation", null))
    val conversationId = selected.asStateFlow()
    val tasks = taskScheduler.dao.observe().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun scheduleTask(task: ScheduledTask) { viewModelScope.launch {
        runCatching { taskScheduler.schedule(task) }.onFailure { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
    } }
    fun runTask(id: String) { viewModelScope.launch { taskScheduler.runNow(id) } }
    fun cancelTask(id: String) { viewModelScope.launch { taskScheduler.cancel(id) } }
    fun deleteTask(id: String) { viewModelScope.launch { taskScheduler.delete(id) } }
    private fun agentKey(id: String?) = "agent_${id ?: "new"}"
    private val mutableAgentEnabled = MutableStateFlow(prefs.getBoolean(agentKey(selected.value), false))
    val agentEnabled = mutableAgentEnabled.asStateFlow()
    val agentPreferences = agent.dao.observePreferences().map { it ?: AgentPreferences() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AgentPreferences())
    val skills = agent.dao.observeSkills().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val mcpServers = agent.dao.observeServers().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val mcpStatuses = agent.statuses
    val toolApproval = agent.approval
    internal val agentQuestion = agent.questions.question
    internal fun answerAgentQuestion(id: String, choice: Int?) = agent.questions.answer(id, choice)
    internal val agentMcpForm = agent.mcpForms.form
    internal fun answerAgentMcpForm(id: String, values: Map<String, String>?) = agent.mcpForms.answer(id, values)
    val linuxProgress = agent.linux.progress
    private val mutableLinux = MutableStateFlow(LinuxUiState())
    val linuxState = mutableLinux.asStateFlow()

    fun inspectLinux() {
        if (mutableLinux.value.working) return
        viewModelScope.launch {
            val settings = agentPreferences.value
            try {
                val result = agent.linux.execute("info", settings.linuxDistro, settings.linuxBackend)
                mutableLinux.value = LinuxUiState(result.exitCode == 0, result.sizeBytes)
            } catch (_: Exception) { mutableLinux.value = LinuxUiState() }
        }
    }

    fun setPhoneControl(enabled: Boolean) {
        viewModelScope.launch { agent.setPhoneControl(enabled) }
    }

    fun setPhoneApprovals(confirmPhoneActions: Boolean? = null, autoApproveOpenApp: Boolean? = null) {
        viewModelScope.launch { agent.setPhoneApprovals(confirmPhoneActions, autoApproveOpenApp) }
    }

    fun configureLinux(distro: String = agentPreferences.value.linuxDistro, backend: String = agentPreferences.value.linuxBackend,
        shell: Boolean = agentPreferences.value.shellEnabled, rootShell: Boolean = agentPreferences.value.rootShellEnabled,
        confirmShell: Boolean = agentPreferences.value.confirmShell, confirmRoot: Boolean = agentPreferences.value.confirmRoot) {
        if (mutableLinux.value.working || mutableBusy.value) return
        viewModelScope.launch {
            val current = agentPreferences.value
            if (backend == "chroot" && current.linuxBackend != "chroot" || rootShell && !current.rootShellEnabled) {
                val probe = runCatching { agent.linux.execute("checkRoot", distro, backend) }.getOrNull()
                if (probe?.exitCode != 0) {
                    mutableNotice.value = WorkspaceNotice.ROOT_UNAVAILABLE
                    return@launch
                }
            }
            agent.configureLinux(distro, backend, shell, rootShell, confirmShell, confirmRoot)
            val result = runCatching { agent.linux.execute("info", distro, backend) }.getOrNull()
            mutableLinux.value = LinuxUiState(result?.exitCode == 0, result?.sizeBytes)
        }
    }

    fun linuxAction(action: String) {
        if (mutableLinux.value.working || mutableBusy.value) return
        mutableLinux.value = mutableLinux.value.copy(working = true, output = "")
        viewModelScope.launch {
            val settings = agentPreferences.value
            try {
                val result = agent.linux.execute(action, settings.linuxDistro, settings.linuxBackend)
                val info = agent.linux.execute("info", settings.linuxDistro, settings.linuxBackend)
                mutableLinux.value = LinuxUiState(info.exitCode == 0, info.sizeBytes, output = result.toMap()["output"]?.toString().orEmpty())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableLinux.value = mutableLinux.value.copy(working = false, output = failure.message.orEmpty().take(600))
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            } finally {
                mutableLinux.value = mutableLinux.value.copy(working = false)
            }
        }
    }

    fun toggleAgent(enabled: Boolean) {
        if (mutableBusy.value) return
        mutableAgentEnabled.value = enabled
        prefs.edit().putBoolean(agentKey(selected.value), enabled).apply()
    }

    internal fun setupMode(): SetupPreset = enumPreference("setup_mode", if (prefs.getBoolean(agentKey(null), false)) SetupPreset.ASSISTANT else SetupPreset.CHAT)

    internal fun applySetup(preset: SetupPreset, profile: AssistantProfile?) {
        prefs.edit().putString("setup_mode", preset.name).putBoolean(agentKey(null), preset.agentEnabled).apply()
        if (selected.value == null && !mutableBusy.value) mutableAgentEnabled.value = preset.agentEnabled
        if (profile == null) return
        viewModelScope.launch {
            try {
                dao.saveProfile(profile)
                if (mutableDefaultProfileId.value == null) setDefaultProfile(profile.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    fun approveTool(id: String, approved: Boolean) = agent.respondToApproval(id, approved)
    fun approvePhoneToolAlways(id: String) {
        viewModelScope.launch {
            agent.setPhoneApprovals(confirmPhoneActions = false, autoApproveOpenApp = false)
            agent.respondToApproval(id, true)
        }
    }
    fun setAgentWorkspace(uri: Uri?) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            try {
                if (uri != null) resolver.takePersistableUriPermission(uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                val previous = agentPreferences.value.workspaceUri
                agent.setWorkspace(uri?.toString())
                if (previous != null && previous != uri?.toString()) runCatching {
                    resolver.releasePersistableUriPermission(Uri.parse(previous),
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
            } catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    fun saveSearchSettings(provider: String, enabled: Boolean, brave: String, exa: String) {
        viewModelScope.launch {
            runCatching { agent.savePreferences(provider, enabled, brave, exa) }
                .onFailure { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    fun saveSkill(skill: Skill) {
        if (skill.name.isBlank() || skill.markdown.length > SkillMarkdown.MAX_CHARS) return
        viewModelScope.launch {
            agent.dao.saveSkill(skill.copy(name = skill.name.trim(), description = skill.description.trim()))
        }
    }

    fun deleteSkill(id: String) { viewModelScope.launch { agent.dao.deleteSkill(id) } }

    fun importSkill(uri: Uri) {
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { input ->
                        val buffer = CharArray(SkillMarkdown.MAX_CHARS + 1)
                        var count = 0
                        while (count < buffer.size) {
                            val n = input.read(buffer, count, buffer.size - count)
                            if (n < 0) break
                            count += n
                        }
                        require(count <= SkillMarkdown.MAX_CHARS)
                        SkillMarkdown.parse(String(buffer, 0, count), "Imported skill")
                    } ?: error("Missing skill")
                }
                agent.dao.saveSkill(parsed)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.ATTACHMENT_FAILED }
        }
    }

    fun saveMcpServer(server: McpServer, key: String) {
        viewModelScope.launch {
            runCatching { agent.saveServer(server, key) }.onFailure { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }
    fun deleteMcpServer(id: String) {
        viewModelScope.launch {
            agent.dao.deleteServer(id)
            agent.clearMcpOAuth(id)
        }
    }
    fun inspectMcpServer(server: McpServer) { viewModelScope.launch { agent.inspectServer(server) } }
    fun signInMcp(server: McpServer) {
        viewModelScope.launch {
            val metadata = agent.statuses.value[server.id]?.resourceMetadataUrl
            runCatching { agent.beginMcpSignIn(server, metadata) }.onSuccess { url ->
                runCatching {
                    getApplication<Application>().startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }.onFailure { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }
    fun handleMcpCallback(uri: Uri?) {
        if (uri == null || !agent.isMcpCallback(uri)) return
        viewModelScope.launch { agent.completeMcpSignIn(uri) }
    }
    val projects = dao.observeProjects().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val folders = dao.observeFolders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val mutableFolderFilter = MutableStateFlow<String?>(null)
    val folderFilter = mutableFolderFilter.asStateFlow()

    fun filterFolder(id: String?) { mutableFolderFilter.value = id }

    fun saveFolder(id: String?, name: String) {
        val trimmed = name.trim().take(80)
        if (trimmed.isEmpty()) return
        folderAction {
            if (id == null) dao.saveFolder(com.anychat.app.nativeui.data.ChatFolder(name = trimmed))
            else db.withTransaction { if (dao.hasFolder(id)) dao.saveFolder(com.anychat.app.nativeui.data.ChatFolder(id, trimmed)) }
        }
    }

    fun deleteFolder(id: String) = folderAction {
        db.withTransaction { dao.detachFolder(id); dao.deleteFolder(id) }
        if (mutableFolderFilter.value == id) filterFolder(null)
    }

    fun moveToFolder(ids: Set<String>, folderId: String?) = folderAction {
        db.withTransaction {
            if (folderId == null || dao.hasFolder(folderId)) ids.chunked(400).forEach { dao.moveToFolder(it, folderId) }
        }
    }

    private fun folderAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }
    val profiles = dao.observeProfiles().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val mutableProjectFilter = MutableStateFlow(prefs.getString("project_filter", null))
    val projectFilter = mutableProjectFilter.asStateFlow()
    private val mutableDefaultProfileId = MutableStateFlow(prefs.getString("profile", null))
    val defaultProfileId = mutableDefaultProfileId.asStateFlow()
    private val mutableProfileId = MutableStateFlow(mutableDefaultProfileId.value)
    val activeProfileId = mutableProfileId.asStateFlow()
    private val mutableSearch = MutableStateFlow("")
    val search = mutableSearch.asStateFlow()
    val historyPreviews = mutableSearch.map(String::trim).distinctUntilChanged().debounce { if (it.isEmpty()) 0L else 180L }.flatMapLatest { term ->
        val pattern = term.takeIf { it.isNotEmpty() }?.let {
            "%" + it.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
        }
        val rows = if (pattern == null) dao.observeHistoryPreviewSnippets() else dao.observeHistoryPreviews(term, pattern)
        rows.map { found -> term to found.associateBy { it.conversationId } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "" to emptyMap())
    private val mutableDraft = MutableStateFlow(if (selected.value == null) prefs.getString("new_draft", "").orEmpty() else "")
    val draft = mutableDraft.asStateFlow()
    private var draftJob: Job? = null
    private var modelSelectionRevision = 0L
    private val selectedProvider = MutableStateFlow(prefs.getString("provider", null))
    val providerId = selectedProvider.asStateFlow()
    val provider = combine(providers, selectedProvider) { items, id -> items.firstOrNull { it.id == id } ?: items.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val pageSize = MutableStateFlow(80)

    val turns = combine(selected, pageSize) { id, limit -> id to limit }.flatMapLatest { (id, limit) ->
        if (id == null) flowOf(emptyList()) else dao.observeTurns(id, limit)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val visibleHistoryRange = combine(selected, turns) { id, rows ->
        id?.let { chatId -> rows.filter { it.conversationId == chatId }.minOfOrNull { it.id }?.let { chatId to it } }
    }.distinctUntilChanged()
    val agentSteps = visibleHistoryRange.flatMapLatest { range ->
        if (range == null) flowOf(emptyList()) else agent.dao.observeVisibleSteps(range.first, range.second)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val loadedPageSize = pageSize.asStateFlow()
    internal val contextBytes = selected.flatMapLatest { id ->
        if (id == null) flowOf(ContextBytes(null, 0))
        else dao.observeContextBytes(id).map { ContextBytes(id, it) }.onStart { emit(ContextBytes(id, 0)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContextBytes(null, 0))
    val stagedAttachments = selected.flatMapLatest { id -> dao.observeDraftAttachments(draftKey(id)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val conversationAttachments = visibleHistoryRange.flatMapLatest { range ->
        if (range == null) flowOf(emptyList()) else dao.observeVisibleChatAttachments(range.first, range.second)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val mutableImporting = MutableStateFlow(false)
    val importingAttachments = mutableImporting.asStateFlow()

    private val mutableLegacyImport = MutableStateFlow(LegacyImportUiState())
    internal val legacyImport = mutableLegacyImport.asStateFlow()
    private val mutableBackupExport = MutableStateFlow(ImportState.IDLE)
    internal val backupExport = mutableBackupExport.asStateFlow()
    internal data class BackupPreview(val uri: Uri, val digest: String, val counts: Map<BackupSection, Int>)
    private val mutableBackupPreview = MutableStateFlow<BackupPreview?>(null)
    internal val backupPreview = mutableBackupPreview.asStateFlow()
    internal fun dismissBackupPreview() { mutableBackupPreview.value = null }

    internal fun restorePreviewedBackup(selection: Set<BackupSection>) {
        val source = mutableBackupPreview.value ?: return
        if (selection.isEmpty() || mutableBusy.value) return
        dismissBackupPreview()
        importBackup(source.uri, selection, source.digest)
    }

    fun importLegacyBackup(uri: Uri) = importBackup(uri, null, null)

    private fun importBackup(uri: Uri, selection: Set<BackupSection>?, expectedDigest: String?) {
        if (mutableLegacyImport.value.state == ImportState.LOADING || mutableBackupExport.value == ImportState.LOADING || mutableBusy.value) return
        mutableLegacyImport.value = LegacyImportUiState(ImportState.LOADING)
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val application = getApplication<Application>()
                    val temp = File.createTempFile("restore-", ".gz", application.cacheDir)
                    try {
                        application.contentResolver.openInputStream(uri)?.use { source -> temp.outputStream().use { target ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val count = source.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= BACKUP_MAX_BYTES) { "Backup exceeds size limit" }
                                target.write(buffer, 0, count)
                            }
                        } } ?: error("Backup cannot be opened")
                        val format = temp.inputStream().use(NativeBackupReader::detect)
                        if (format == NATIVE_BACKUP_FORMAT && selection == null) {
                            val archive = temp.inputStream().use { NativeBackupReader.read(it) { _, _ -> } }
                            mutableBackupPreview.value = BackupPreview(uri, archive.digest, archive.sectionCounts())
                            null
                        } else temp.inputStream().use { input ->
                            if (format == NATIVE_BACKUP_FORMAT) NativeBackupRestore(db, agent.dao, attachmentStore).restore(input, requireNotNull(selection), expectedDigest)
                            else { require(selection == null); LegacyMigration(db, attachmentStore).import(input) }
                        }
                    } finally { temp.delete() }
                }
                mutableLegacyImport.value = if (result == null) LegacyImportUiState()
                    else LegacyImportUiState(if (result.duplicate) ImportState.DUPLICATE else ImportState.SUCCESS, result)
            } catch (cancelled: CancellationException) {
                mutableLegacyImport.value = LegacyImportUiState()
                throw cancelled
            } catch (_: Exception) {
                mutableLegacyImport.value = LegacyImportUiState(ImportState.FAILED)
            }
        }
    }

    fun exportWorkspaceBackup(uri: Uri) {
        if (mutableBackupExport.value == ImportState.LOADING || mutableLegacyImport.value.state == ImportState.LOADING || mutableBusy.value) return
        mutableBackupExport.value = ImportState.LOADING
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val application = getApplication<Application>()
                    val temporary = File.createTempFile("anychat-workspace-", ".gz", application.cacheDir)
                    try {
                        temporary.outputStream().use { NativeBackupWriter(db, agent.dao, attachmentStore).write(it) }
                        application.contentResolver.openOutputStream(uri, "wt")?.use { output -> temporary.inputStream().use { it.copyTo(output) } }
                            ?: error("Backup destination cannot be opened")
                    } finally { temporary.delete() }
                }
                mutableBackupExport.value = ImportState.SUCCESS
            } catch (cancelled: CancellationException) {
                mutableBackupExport.value = ImportState.IDLE
                throw cancelled
            } catch (_: Exception) {
                mutableBackupExport.value = ImportState.FAILED
            }
        }
    }

    fun projectDocuments(id: String) = dao.observeProjectDocuments(id)
    private fun draftKey(id: String?) = id ?: "new"

    fun addAttachments(uris: List<Uri>, projectId: String? = null) {
        if (uris.isEmpty() || mutableImporting.value) return
        val key = if (projectId == null) draftKey(selected.value) else null
        mutableImporting.value = true
        viewModelScope.launch {
            try {
                for (uri in uris) {
                    var imported: StoredAttachment? = null
                    try {
                        withContext(NonCancellable + Dispatchers.IO) {
                            imported = attachmentStore.import(uri, key, projectId)
                        }
                        val record = imported ?: continue
                        dao.insertAttachment(record)
                    } catch (cancelled: CancellationException) {
                        imported?.let { record -> withContext(NonCancellable + Dispatchers.IO) {
                            if (dao.attachment(record.id) == null) attachmentStore.delete(record.path)
                        } }
                        throw cancelled
                    } catch (failure: Exception) {
                        imported?.let { record -> withContext(Dispatchers.IO) { attachmentStore.delete(record.path) } }
                        mutableNotice.value = when ((failure as? AttachmentException)?.problem) {
                            AttachmentProblem.TOO_LARGE -> WorkspaceNotice.ATTACHMENT_TOO_LARGE
                            AttachmentProblem.UNSUPPORTED -> WorkspaceNotice.ATTACHMENT_UNSUPPORTED
                            else -> WorkspaceNotice.ATTACHMENT_FAILED
                        }
                    }
                }
            } finally {
                mutableImporting.value = false
            }
        }
    }

    fun stageGeneratedImage(path: String) {
        if (mutableBusy.value || mutableImporting.value) return
        val key = draftKey(selected.value)
        mutableImporting.value = true
        viewModelScope.launch {
            var copied: StoredAttachment? = null
            try {
                withContext(NonCancellable + Dispatchers.IO) { copied = attachmentStore.copyGeneratedImage(path, key) }
                copied?.let { dao.insertAttachment(it) }
            } catch (cancelled: CancellationException) {
                copied?.let { item -> withContext(NonCancellable + Dispatchers.IO) {
                    if (dao.attachment(item.id) == null) attachmentStore.delete(item.path)
                } }
                throw cancelled
            } catch (_: Exception) {
                copied?.let { withContext(Dispatchers.IO) { attachmentStore.delete(it.path) } }
                mutableNotice.value = WorkspaceNotice.ATTACHMENT_FAILED
            } finally { mutableImporting.value = false }
        }
    }

    fun removeAttachment(id: String) {
        if (mutableBusy.value) return
        viewModelScope.launch {
            val record = dao.attachment(id) ?: return@launch
            dao.deleteAttachment(id)
            deleteUnusedAttachments(listOf(record.path))
        }
    }

    private suspend fun deleteUnusedAttachments(paths: List<String>) {
        for (path in paths.distinct()) if (dao.attachmentReferences(path) == 0) {
            withContext(Dispatchers.IO) { runCatching { attachmentStore.delete(path) } }
        }
    }

    private class ChatSession(var id: String?) {
        val busy = MutableStateFlow(false)
        val live = MutableStateFlow<LiveTurn?>(null)
        var generation: Job? = null
        var queueJob: Job? = null
        var queuePaused = true
        var queueInsertPending = false
        var notificationRun: ResponseNotifications.Run? = null
    }
    private val sessions = mutableMapOf<String?, ChatSession>()
    private val mutableActiveChats = MutableStateFlow<Set<String>>(emptySet())
    val activeChatIds = mutableActiveChats.asStateFlow()
    private fun markActive(owner: ChatSession) { owner.id?.let { id -> mutableActiveChats.value = mutableActiveChats.value + id } }
    private fun session(id: String? = selected.value): ChatSession = synchronized(sessions) {
        sessions.getOrPut(id) { ChatSession(id) }
    }
    private fun moveSession(from: String?, to: String?) {
        if (from == to) return
        synchronized(sessions) {
            val old = sessions.remove(from) ?: return
            old.id = to
            sessions[to] = old
        }
    }
    private val mutableBusy get() = session().busy
    val busy: StateFlow<Boolean> = selected.flatMapLatest { id -> session(id).busy }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val mutableLive get() = session().live
    val live: StateFlow<LiveTurn?> = selected.flatMapLatest { id -> session(id).live }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val mutableCatalog = MutableStateFlow(CatalogState())
    val catalog = mutableCatalog.asStateFlow()
    private val mutableNotice = MutableStateFlow<WorkspaceNotice?>(null)
    val notice = mutableNotice.asStateFlow()
    private var generation: Job?
        get() = session().generation
        set(value) { session().generation = value }
    internal val queuedMessages = selected.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeQueuedMessages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var queueJob: Job?
        get() = session().queueJob
        set(value) { session().queueJob = value }
    private var queuePaused: Boolean
        get() = session().queuePaused
        set(value) { session().queuePaused = value }
    private var queueInsertPending: Boolean
        get() = session().queueInsertPending
        set(value) { session().queueInsertPending = value }

    internal fun queueMessage(text: String) {
        val run = notificationRunForCurrent() ?: return
        val prompt = text.trim()
        if (selected.value != run.chatId || !mutableBusy.value || prompt.isBlank() || prompt.length > 32_000 || queuePaused || queueInsertPending) return
        queueInsertPending = true
        viewModelScope.launch {
            try {
                val inserted = db.withTransaction {
                    if (queuePaused || dao.queuedCount(run.chatId) >= 8 || dao.conversation(run.chatId)?.let { it.trashedAt == null } != true) false
                    else { dao.insertQueuedMessage(SavedQueuedMessage(UUID.randomUUID().toString(), run.chatId, prompt, dao.nextQueuePosition(run.chatId))); true }
                }
                if (inserted && selected.value == run.chatId && mutableDraft.value == text) updateDraft("")
                if (inserted) drainQueuedMessages()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
            finally { queueInsertPending = false }
        }
    }

    internal fun removeQueuedMessage(id: String) {
        val chatId = selected.value ?: return
        viewModelScope.launch { runCatching { dao.deleteQueuedMessage(id, chatId) } }
    }

    internal fun editQueuedMessage(message: SavedQueuedMessage, text: String, onSaved: () -> Unit) {
        val prompt = text.trim()
        if (selected.value != message.chatId || prompt.isEmpty() || prompt.length > 32_000) return
        viewModelScope.launch {
            try {
                if (dao.updateQueuedMessage(message.id, message.chatId, prompt) == 1) onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    internal fun resumeQueuedMessages() { if (!mutableBusy.value) { queuePaused = false; drainQueuedMessages() } }

    private fun drainQueuedMessages() {
        if (mutableBusy.value || mutableImporting.value || queuePaused || queueJob?.isActive == true) return
        val current = selected.value ?: return
        queueJob = viewModelScope.launch {
            try {
                val next = dao.firstQueuedMessage(current) ?: return@launch
                queueJob = null
                if (selected.value == current && !queuePaused) startSend(next.text, image = false, size = "", queued = next)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    private fun onGenerationComplete(owner: ChatSession, job: Job) {
        job.invokeOnCompletion { error ->
            viewModelScope.launch {
                owner.live.value = null
                owner.busy.value = false
                owner.generation = null
                owner.id?.let { id -> mutableActiveChats.value = mutableActiveChats.value - id }
                if (error !is CancellationException && !owner.queuePaused && owner.id != null && owner.id == selected.value) drainQueuedMessages()
            }
        }
    }
    private var catalogJob: Job? = null
    private data class CachedCatalog(val config: ProviderConfig, val models: List<CatalogModel>, val fetched: Long)
    private val catalogCache = linkedMapOf<String, CachedCatalog>()
    private fun catalogMatches(current: ProviderConfig, previous: ProviderConfig): Boolean =
        current.id == previous.id && current.baseUrl == previous.baseUrl && current.format == previous.format &&
            current.encryptedKey == previous.encryptedKey && current.userAgent == previous.userAgent && current.apiKeyHeader == previous.apiKeyHeader

    init {
        viewModelScope.launch {
            dao.observeProviders().collect { rows ->
                mutableProviders.value = rows
                mutableProviderListReady.value = true
            }
        }
        viewModelScope.launch { agentQuestion.collect { refreshActiveResponseNotification() } }
        viewModelScope.launch { importingAttachments.collect { if (!it && !queuePaused) drainQueuedMessages() } }
        viewModelScope.launch {
            val resumable = runCatching { dao.pendingRuns() }.getOrDefault(emptyList())
            val keep = resumable.map { it.turnId }
            if (keep.isEmpty()) dao.recoverInterruptedTurns() else dao.recoverInterruptedTurnsExcept(keep)
            agent.recoverInterrupted()
            for (run in resumable) resumePendingRun(run)
            val initialId = selected.value
            val initialRevision = modelSelectionRevision
            if (initialId == null) restoreNewChatPreference(initialRevision)
            initialId?.let { id ->
                val chat = dao.conversation(id)
                if (selected.value == id && chat != null && chat.trashedAt == null) {
                    mutableDraft.value = chat.draft
                    mutableProfileId.value = chat.profileId
                    chat.providerId?.let { restoreModel(it, chat.model) { selected.value == id && modelSelectionRevision == initialRevision } }
                } else if (selected.value == id) {
                    openChat(null)
                }
            }
        }
    }

    private fun resumePendingRun(run: PendingRun) {
        viewModelScope.launch {
            val chat = dao.conversation(run.chatId)?.takeIf { it.trashedAt == null }
            val turn = dao.turn(run.turnId)?.takeIf { it.status == "streaming" && it.conversationId == run.chatId }
            val config = chat?.providerId?.let { dao.provider(it) }
            if (chat == null || turn == null || config == null) {
                runCatching {
                    if (turn != null && turn.status == "streaming") dao.updateTurn(turn.copy(status = "stopped"))
                    dao.deletePendingRun(run.chatId)
                }
                return@launch
            }
            val owner = session(chat.id)
            if (owner.busy.value) return@launch
            owner.busy.value = true
            owner.queuePaused = true
            markActive(owner)
            val job = viewModelScope.launch {
                try {
                    generate(owner, turn, config, run.prompt)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    runCatching { dao.deletePendingRun(run.chatId) }
                }
            }
            owner.generation = job
            onGenerationComplete(owner, job)
        }
    }

    fun updateDraft(text: String) {
        mutableDraft.value = text
        val id = selected.value
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(350)
            persistDraft(id, text)
        }
    }

    private suspend fun persistDraft(id: String?, text: String) {
        if (id == null) prefs.edit().putString("new_draft", text).apply()
        else dao.saveDraft(id, text)
    }

    fun openChat(id: String?) {
        if (selected.value == id) return
        if (id != null && conversations.value.any { it.id == id && it.trashedAt != null }) return
        val revision = ++modelSelectionRevision
        val previous = selected.value
        session(previous).queuePaused = true
        val previousDraft = mutableDraft.value
        draftJob?.cancel()
        pageSize.value = 80
        selected.value = id
        session(id).queuePaused = true
        mutableAgentEnabled.value = prefs.getBoolean(agentKey(id), false)
        val cached = conversations.value.firstOrNull { it.id == id }
        mutableDraft.value = if (id == null) prefs.getString("new_draft", "").orEmpty() else cached?.draft.orEmpty()
        mutableProfileId.value = if (id == null) prefs.getString("profile", null) else cached?.profileId
        prefs.edit().putString("conversation", id).apply()
        viewModelScope.launch {
            persistDraft(previous, previousDraft)
            val chat = id?.let { dao.conversation(it) }
            if (selected.value != id) return@launch
            if (id != null && (chat == null || chat.trashedAt != null)) {
                openChat(null)
                return@launch
            }
            if (mutableDraft.value.isEmpty()) mutableDraft.value = chat?.draft ?: prefs.getString("new_draft", "").orEmpty()
            if (modelSelectionRevision == revision) {
                if (id == null) restoreNewChatPreference(revision)
                else chat?.providerId?.let { saved -> restoreModel(saved, chat.model) { selected.value == id && modelSelectionRevision == revision } }
            }
        }
    }

    fun searchHistory(query: String) { mutableSearch.value = query }

    fun setChatBadge(id: String, badge: String?) {
        viewModelScope.launch {
            try { dao.updateConversationBadge(id, badge) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    fun filterProject(id: String?) {
        if (mutableProjectFilter.value == id) return
        mutableProjectFilter.value = id
        prefs.edit().putString("project_filter", id).apply()
        if (selected.value == null && !mutableBusy.value) {
            val revision = ++modelSelectionRevision
            viewModelScope.launch { restoreNewChatPreference(revision) }
        }
    }

    private suspend fun restoreNewChatPreference(revision: Long) {
        val projectId = mutableProjectFilter.value
        val profileId = mutableProfileId.value
        val project = projectId?.let { dao.project(it) }
        val profile = profileId?.let { dao.profile(it) }
        val preference = newChatModelPreference(project, profile) ?: return
        restoreModel(preference.providerId, preference.model) {
            selected.value == null && mutableProjectFilter.value == projectId && mutableProfileId.value == profileId &&
                !mutableBusy.value && modelSelectionRevision == revision
        }
    }

    fun chooseProfile(id: String?) {
        if (mutableBusy.value) return
        mutableProfileId.value = id
        val chatId = selected.value
        val revision = ++modelSelectionRevision
        viewModelScope.launch {
            chatId?.let { dao.assignProfile(it, id) }
            if (chatId == null) restoreNewChatPreference(revision)
            else {
                val profile = id?.let { dao.profile(it) }
                if (mutableProfileId.value == id && selected.value == chatId && profile?.preferredProviderId != null && modelSelectionRevision == revision) {
                    restoreModel(profile.preferredProviderId, profile.preferredModel) {
                        mutableProfileId.value == id && selected.value == chatId && modelSelectionRevision == revision
                    }
                }
            }
        }
    }

    fun setDefaultProfile(id: String?) {
        if (mutableBusy.value) return
        mutableDefaultProfileId.value = id
        prefs.edit().putString("profile", id).apply()
        if (selected.value == null) chooseProfile(id)
    }

    val fileRevisions = agent.dao.observeRevisions().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun revertFileRevision(id: String) {
        viewModelScope.launch {
            try {
                agent.revertRevision(id)
                mutableNotice.value = WorkspaceNotice.FILE_REVERTED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableNotice.value = if (failure.message?.contains("changed since") == true) WorkspaceNotice.FILE_REVERT_CONFLICT else WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    fun profileMemories(id: String) = dao.observeMemories(id)
    fun fileLibrary() = dao.observeFileLibrary()
    internal fun generatedLibraryImages() = dao.observeGeneratedImages().map { paths ->
        withContext(Dispatchers.IO) { paths.mapNotNull { path ->
            runCatching { attachmentStore.backupImage(path) }.getOrNull()?.let { file ->
                StoredAttachment(id = "generated:$path", name = file.name, mime = if (file.extension.equals("png", true)) "image/png" else
                    if (file.extension.equals("webp", true)) "image/webp" else "image/jpeg", size = file.length(), path = path, kind = "image")
            }
        } }
    }

    fun stageLibraryFiles(ids: Set<String>) {
        if (ids.isEmpty() || mutableBusy.value || mutableImporting.value) return
        val key = draftKey(selected.value)
        mutableImporting.value = true
        viewModelScope.launch {
            try {
                for (id in ids.take(32).filter { it.startsWith("generated:") }) {
                    val path = id.removePrefix("generated:")
                    if (!dao.hasLibraryImage(path)) continue
                    withContext(NonCancellable + Dispatchers.IO) {
                        val file = attachmentStore.copyGeneratedImage(path, key)
                        try { dao.insertAttachment(file) }
                        catch (failure: Exception) { attachmentStore.delete(file.path); throw failure }
                    }
                }
                db.withTransaction {
                    val paths = dao.draftAttachments(key).mapTo(hashSetOf()) { it.path }
                    for (id in ids.take(32).filterNot { it.startsWith("generated:") }) {
                        val file = dao.attachment(id) ?: continue
                        if (file.draftKey != null || (file.turnId == null && file.projectId == null)) continue
                        if (paths.add(file.path)) dao.insertAttachment(file.copy(id = UUID.randomUUID().toString(), turnId = null, projectId = null, draftKey = key))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.ATTACHMENT_FAILED
            } finally {
                mutableImporting.value = false
            }
        }
    }

    fun modelUsage(since: Long) = dao.observeModelUsage(since)
    fun dayUsage(since: Long) = dao.observeDayUsage(since)
    fun clearUsage() { viewModelScope.launch { dao.clearUsage() } }

    fun saveProfileMemory(profileId: String, title: String, content: String, previous: ProfileMemoryEntry?, pinned: Boolean) {
        viewModelScope.launch {
            try { memoryRepository.saveManual(profileId, title, content, previous, pinned) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    fun deleteProfileMemory(entry: ProfileMemoryEntry) {
        viewModelScope.launch {
            try { memoryRepository.forget(entry.profileId, entry, requireApprovalScope = false) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
        }
    }

    private suspend fun restoreModel(providerId: String, model: String?, stillCurrent: () -> Boolean) {
        val config = dao.provider(providerId) ?: return
        if (!stillCurrent()) return
        if (!model.isNullOrBlank() && config.model != model) {
            val declared = catalogCache[providerId]?.takeIf { catalogMatches(config, it.config) }?.models?.firstOrNull { it.id == model }
            val updated = config.copy(model = model, reasoningSupported = declared?.reasoningSupport, toolCallsSupported = declared?.toolCalls,
                reasoningEffort = "", contextLimit = declared?.contextLimit, reasoningLevels = declared?.reasoningEfforts?.joinToString(",").orEmpty(),
                inputModalities = declared?.inputModalities?.joinToString(","), chatSupported = declared?.chatSupported)
            dao.saveProvider(updated.copy(reasoningEffort = savedEffort(updated)))
        }
        if (stillCurrent()) selectProvider(providerId)
    }

    fun saveProject(project: ChatProject) {
        if (project.name.isBlank()) return
        viewModelScope.launch {
            dao.saveProject(project.copy(name = project.name.trim(), preferredModel = project.preferredModel?.trim()?.takeIf { it.isNotBlank() }))
            if (selected.value == null && mutableProjectFilter.value == project.id && !mutableBusy.value) {
                restoreNewChatPreference(++modelSelectionRevision)
            }
            mutableNotice.value = WorkspaceNotice.PROJECT_SAVED
        }
    }

    fun removeProject(id: String) {
        if (mutableBusy.value || mutableImporting.value) return
        viewModelScope.launch {
            val paths = dao.projectDocuments(id).map { it.path }
            db.withTransaction {
                dao.detachProject(id)
                dao.deleteProjectDocuments(id)
                dao.deleteProject(id)
            }
            deleteUnusedAttachments(paths)
            if (mutableProjectFilter.value == id) filterProject(null)
        }
    }

    fun saveProfile(profile: AssistantProfile) {
        if (profile.name.isBlank()) return
        viewModelScope.launch {
            dao.saveProfile(profile.copy(name = profile.name.trim()))
            mutableNotice.value = WorkspaceNotice.PROFILE_SAVED
        }
    }

    fun removeProfile(id: String) {
        if (mutableBusy.value) return
        viewModelScope.launch {
            db.withTransaction {
                dao.detachProfile(id)
                dao.deleteProfile(id)
            }
            setEmbeddingModel(id, null)
            if (mutableDefaultProfileId.value == id) setDefaultProfile(null)
            if (mutableProfileId.value == id) chooseProfile(null)
        }
    }

    fun renameChat(id: String, title: String) {
        if (title.isNotBlank()) viewModelScope.launch { dao.renameConversation(id, title.trim()) }
    }

    fun rewindChat(chatId: String, turnId: Long) {
        if (selected.value != chatId || mutableBusy.value || mutableImporting.value || mutableLegacyImport.value.state == ImportState.LOADING) return
        val owner = session(chatId)
        owner.busy.value = true
        owner.queuePaused = true
        viewModelScope.launch {
            try {
                val cleanup = db.withTransaction {
                    if (dao.turn(turnId)?.conversationId != chatId || dao.conversation(chatId)?.trashedAt != null) return@withTransaction null
                    val removed = dao.turnIdsAfter(chatId, turnId)
                    if (removed.isEmpty()) return@withTransaction null
                    val images = dao.imagesAfter(chatId, turnId)
                    val videos = dao.videosAfter(chatId, turnId)
                    val attachments = dao.attachmentPathsAfter(chatId, turnId)
                    dao.unlinkForkAnchorsAfter(chatId, turnId)
                    dao.deleteTurnsAfter(chatId, turnId)
                    Quad(removed, images, videos, attachments)
                }
                if (cleanup != null) withContext(NonCancellable) {
                    cleanup.first.chunked(400).forEach { agent.dao.deleteTurnSteps(chatId, it) }
                    deleteUnusedAttachments(cleanup.fourth)
                    for (path in cleanup.second) if (dao.imageReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                    for (path in cleanup.third) if (dao.videoReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED }
            finally { owner.busy.value = false }
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun assignProject(chatId: String, projectId: String?) {
        if (!mutableBusy.value) viewModelScope.launch { dao.assignProject(chatId, projectId) }
    }

    fun selectProvider(id: String) {
        modelSelectionRevision++
        if (selectedProvider.value == id) return
        selectedProvider.value = id
        prefs.edit().putString("provider", id).apply()
        catalogJob?.cancel()
        mutableCatalog.value = CatalogState()
    }

    fun saveProvider(config: ProviderConfig, newKey: String, onSaved: () -> Unit) {
        viewModelScope.launch {
            try {
                require(config.name.isNotBlank())
                ProviderApi.endpoint(config, "models")
                require(config.userAgent.none { it == '\r' || it == '\n' })
                val saved = withContext(Dispatchers.IO) {
                    val secret = if (newKey.isNotBlank()) vault.encrypt(newKey.trim()) else config.encryptedKey
                    config.copy(
                        name = config.name.trim(), baseUrl = config.baseUrl.trim(),
                        model = config.model.trim(), userAgent = config.userAgent.trim(), encryptedKey = secret, imageModel = config.imageModel.trim(), videoModel = config.videoModel.trim(),
                    ).also { dao.saveProvider(it) }
                }
                catalogJob?.cancel()
                catalogCache.remove(saved.id)
                rememberEffort(saved)
                selectProvider(saved.id)
                mutableCatalog.value = CatalogState()
                mutableNotice.value = WorkspaceNotice.PROVIDER_SAVED
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.INVALID_PROVIDER
            }
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            catalogCache.remove(id)
            db.withTransaction { dao.detachProfileProvider(id); dao.detachProjectProvider(id); dao.deleteProvider(id) }
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith("reasoning_effort:$id:") }.forEach { editor.remove(it) }
            editor.apply()
            if (selectedProvider.value == id) {
                selectedProvider.value = null
                prefs.edit().remove("provider").apply()
            }
            mutableNotice.value = WorkspaceNotice.PROVIDER_DELETED
        }
    }

    fun restoreCurrentChatSelection() {
        val id = selected.value
        val revision = ++modelSelectionRevision
        viewModelScope.launch {
            if (id == null) restoreNewChatPreference(revision)
            else {
                val chat = dao.conversation(id) ?: return@launch
                chat.providerId?.let { restoreModel(it, chat.model) { selected.value == id && modelSelectionRevision == revision } }
            }
        }
    }

    fun setModel(id: String, applyToConversation: Boolean = true) {
        val config = provider.value ?: return
        if (id.isBlank()) return
        val revision = ++modelSelectionRevision
        val chatId = selected.value
        viewModelScope.launch {
            val catalogModel = mutableCatalog.value.takeIf { it.providerId == config.id }?.models?.firstOrNull { it.id == id }
                ?: catalogCache[config.id]?.takeIf { catalogMatches(config, it.config) }?.models?.firstOrNull { it.id == id }
            val current = dao.provider(config.id) ?: return@launch
            if (modelSelectionRevision != revision || selected.value != chatId) return@launch
            val capability = catalogModel?.reasoningSupport ?: current.reasoningSupported.takeIf { current.model == id }
            val declared = catalogModel?.reasoningEfforts.orEmpty()
            val updated = current.copy(
                model = id.trim(), reasoningSupported = capability, toolCallsSupported = catalogModel?.toolCalls ?: current.toolCallsSupported.takeIf { current.model == id },
                contextLimit = catalogModel?.contextLimit ?: current.contextLimit.takeIf { current.model == id },
                reasoningLevels = catalogModel?.reasoningEfforts?.joinToString(",") ?: current.reasoningLevels.takeIf { current.model == id }.orEmpty(),
                inputModalities = catalogModel?.inputModalities?.joinToString(",") ?: current.inputModalities.takeIf { current.model == id },
                chatSupported = catalogModel?.chatSupported ?: current.chatSupported.takeIf { current.model == id },
                reasoningEffort = if (current.model == id && capability != false && (declared.isEmpty() || current.reasoningEffort in declared)) current.reasoningEffort else "",
            )
            dao.saveProvider(if (current.model == updated.model) updated else updated.copy(reasoningEffort = savedEffort(updated)))
            if (applyToConversation && modelSelectionRevision == revision && selectedProvider.value == config.id && selected.value == chatId) chatId?.let { dao.assignConversationModel(it, config.id, id.trim()) }
        }
    }

    fun setImageModel(id: String) {
        val providerId = provider.value?.id ?: return
        viewModelScope.launch { dao.provider(providerId)?.let { dao.saveProvider(it.copy(imageModel = id.trim())) } }
    }

    fun setVideoModel(id: String) {
        val providerId = provider.value?.id ?: return
        viewModelScope.launch { dao.provider(providerId)?.let { dao.saveProvider(it.copy(videoModel = id.trim())) } }
    }

    fun setEffort(effort: String) {
        val config = provider.value ?: return
        viewModelScope.launch {
            val current = dao.provider(config.id) ?: return@launch
            if (current.model == config.model && (effort.isBlank() || effort in reasoningLevels(current))) {
                val updated = current.copy(reasoningEffort = effort)
                dao.saveProvider(updated)
                rememberEffort(updated)
            }
        }
    }

    private fun effortKey(config: ProviderConfig) = "reasoning_effort:${config.id}:${config.model}"

    private fun rememberEffort(config: ProviderConfig) {
        val editor = prefs.edit()
        if (config.reasoningEffort.isBlank()) editor.remove(effortKey(config)) else editor.putString(effortKey(config), config.reasoningEffort)
        editor.apply()
    }

    private fun savedEffort(config: ProviderConfig): String = prefs.getString(effortKey(config), null)
        ?.takeIf { it in reasoningLevels(config) }.orEmpty()

    fun loadModels(force: Boolean = false) {
        val config = provider.value ?: return
        val cached = catalogCache[config.id]?.takeIf { catalogMatches(config, it.config) }
        if (!force && cached != null && SystemClock.elapsedRealtime() - cached.fetched < 5 * 60_000L) {
            mutableCatalog.value = CatalogState(models = cached.models, providerId = config.id)
            return
        }
        if (WorkspaceUiPolicy.reuseCatalogLoad(force, catalogJob?.isActive == true, mutableCatalog.value.providerId, config.id)) return
        catalogJob?.cancel()
        catalogJob = viewModelScope.launch {
            mutableCatalog.value = CatalogState(loading = true, models = cached?.models.orEmpty(), providerId = config.id)
            try {
                val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
                val found = api.models(config, key)
                val current = dao.provider(config.id)
                if (current != null && provider.value?.id == config.id && catalogMatches(current, config)) {
                    catalogCache[config.id] = CachedCatalog(config, found, SystemClock.elapsedRealtime())
                    while (catalogCache.size > 8) catalogCache.remove(catalogCache.keys.first())
                    mutableCatalog.value = CatalogState(models = found, providerId = config.id)
                    val catalogModel = found.firstOrNull { it.id == current.model }
                    if (catalogModel != null) {
                        val updated = current.copy(
                            reasoningSupported = catalogModel.reasoningSupport,
                            toolCallsSupported = catalogModel.toolCalls,
                            contextLimit = catalogModel.contextLimit ?: current.contextLimit,
                            reasoningLevels = catalogModel.reasoningEfforts.joinToString(","),
                            inputModalities = catalogModel.inputModalities?.joinToString(","),
                            chatSupported = catalogModel.chatSupported,
                            reasoningEffort = if (catalogModel.reasoningSupport == false || catalogModel.reasoningEfforts.isNotEmpty() && current.reasoningEffort !in catalogModel.reasoningEfforts) "" else current.reasoningEffort,
                        )
                        if (updated != current) dao.saveProvider(updated)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (provider.value?.id == config.id) mutableCatalog.value = CatalogState(models = cached?.models.orEmpty(), failed = true, providerId = config.id)
            }
        }
    }

    fun loadOlder() {
        pageSize.value += 80
    }

    suspend fun prepareSearchJump(chatId: String, turnId: Long): Boolean {
        val target = dao.turn(turnId) ?: return false
        if (target.conversationId != chatId || selected.value != chatId) return false
        val newer = dao.turnsAfter(chatId, turnId)
        if (selected.value != chatId) return false
        pageSize.value = maxOf(pageSize.value, (newer.toLong() + 41L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        return true
    }

    fun send(input: String, image: Boolean, size: String, freshImage: Boolean = false, video: Boolean = false,
             videoSeconds: Int = 8, videoAspect: String = "16:9", videoResolution: String = "480p"): Boolean {
        if (!image && !video && input.trim().equals("/compact", ignoreCase = true)) {
            compactChat()
            return true
        }
        val sent = startSend(input, image, size, freshImage = freshImage, video = video, videoSeconds = videoSeconds,
            videoAspect = videoAspect, videoResolution = videoResolution)
        if (sent) queuePaused = false
        return sent
    }

    internal fun compactChat() {
        val config = provider.value ?: return
        val chatId = selected.value ?: return
        val owner = session(chatId)
        if (owner.busy.value || mutableImporting.value) return
        owner.queuePaused = true
        owner.busy.value = true
        markActive(owner)
        val job = viewModelScope.launch {
            var placeholder: Turn? = null
            try {
                val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
                val all = dao.turns(chatId).filter { it.role in setOf("user", "assistant", "compaction") }
                val lastCompaction = all.indexOfLast { it.role == "compaction" && it.status == "complete" }
                val effective = if (lastCompaction >= 0) listOf(all[lastCompaction]) + all.drop(lastCompaction + 1) else all
                if (effective.none { it.role in setOf("user", "assistant") && it.content.isNotBlank() }) return@launch
                val created = dao.insertTurn(Turn(conversationId = chatId, role = "compaction", status = "streaming", model = config.model))
                placeholder = Turn(conversationId = chatId, role = "compaction", status = "streaming", model = config.model, id = created)
                owner.live.value = LiveTurn(created)
                val messages = mutableListOf<PromptMessage>()
                messages.add(PromptMessage("system", ProfilePrompt.style(config.wireFormat)))
                for (turn in effective) {
                    if (turn.role == "compaction") messages.add(PromptMessage("user", ChatCompaction.wrap(turn.content)))
                    else if (turn.content.isNotBlank()) messages.add(PromptMessage(turn.role, turn.content))
                }
                messages.add(PromptMessage("user", ChatCompaction.INSTRUCTION))
                val collector = ResponseCollector(created, owner.live, config.wireFormat)
                api.chat(config, key, messages, emptyList(), GenerationOptions(), collector::accept)
                val snapshot = collector.snapshot()
                val text = snapshot.text.trim()
                if (text.isEmpty()) throw ProviderFailure(detail = "Empty compaction summary")
                val result = placeholder!!.copy(content = text, status = "complete",
                    inputTokens = snapshot.usage.input ?: 0, outputTokens = snapshot.usage.output ?: 0,
                    reasoningTokens = snapshot.usage.reasoning ?: 0, cachedTokens = snapshot.usage.cached ?: 0)
                db.withTransaction {
                    dao.updateTurn(result)
                    UsageRecord.from(config, config.model, snapshot.usage)?.let { dao.insertUsage(it) }
                }
            } catch (cancelled: CancellationException) {
                placeholder?.let { runCatching { dao.updateTurn(it.copy(status = "stopped")) } }
                throw cancelled
            } catch (_: Exception) {
                placeholder?.let { runCatching { dao.updateTurn(it.copy(status = "failed", error = "compact|")) } }
            } finally {
                owner.queuePaused = false
            }
        }
        owner.generation = job
        onGenerationComplete(owner, job)
    }

    private fun startSend(input: String, image: Boolean, size: String, queued: SavedQueuedMessage? = null, freshImage: Boolean = false,
                          video: Boolean = false, videoSeconds: Int = 8, videoAspect: String = "16:9", videoResolution: String = "480p"): Boolean {
        val fromQueue = queued != null
        val config = provider.value ?: return false
        val prompt = input.trim()
        val originId = selected.value
        val owner = session(originId)
        val key = draftKey(originId)
        val profileId = mutableProfileId.value
        val projectId = mutableProjectFilter.value
        val folderId = mutableFolderFilter.value
        val autoTitle = mutableAutoTitle.value
        val agentEnabled = mutableAgentEnabled.value
        val files = if (fromQueue) emptyList() else stagedAttachments.value.filter { it.draftKey == key }
        if ((prompt.isBlank() && files.isEmpty()) || (!image && !video && config.model.isBlank()) || owner.busy.value || mutableImporting.value) return false
        if (image && (files.any { it.kind != "image" } || files.size > 4 || prompt.isBlank())) {
            mutableNotice.value = WorkspaceNotice.IMAGE_MODE_ATTACHMENT_ERROR
            return false
        }
        if (video && (prompt.isBlank() || files.size > 1 || files.any { it.kind != "image" } || !config.wireFormat.supportsVideoGeneration || config.videoModel.isBlank())) {
            mutableNotice.value = WorkspaceNotice.VIDEO_MODE_ERROR
            return false
        }
        if (files.sumOf { if (image || video) it.size else attachmentStore.requestCost(it, config) } > AttachmentStore.MAX_REQUEST_BYTES) {
            mutableNotice.value = WorkspaceNotice.ATTACHMENT_TOO_LARGE
            return false
        }
        if (image && !config.wireFormat.supportsImageGeneration) return false
        owner.busy.value = true
        markActive(owner)
        val job = viewModelScope.launch {
            var inheritedImage: StoredAttachment? = null
            try {
                val existing = originId?.let { dao.conversation(it) }
                if (originId != null && (existing == null || existing.trashedAt != null)) return@launch
                val conversation = existing ?: Conversation(
                    title = if (autoTitle) prompt.replace(Regex("\\s+"), " ").take(60).ifBlank { files.firstOrNull()?.name.orEmpty() } else getApplication<Application>().getString(R.string.new_chat),
                    providerId = config.id, model = config.model,
                    projectId = projectId, profileId = profileId,
                )
                if (image && !freshImage && files.isEmpty() && existing != null) {
                    val previous = dao.lastGeneratedImageBefore(existing.id, Long.MAX_VALUE)
                    if (previous != null) {
                        withContext(NonCancellable + Dispatchers.IO) { inheritedImage = attachmentStore.copyGeneratedImage(previous, key) }
                    }
                }
                val prepared = db.withTransaction {
                    val latest = if (existing != null) dao.conversation(conversation.id)?.takeIf { it.trashedAt == null } ?: return@withTransaction null
                        else conversation.copy(folderId = folderId?.takeIf { dao.hasFolder(it) })
                    val actualPrompt = if (queued == null) prompt else {
                        if (owner.queuePaused) return@withTransaction null
                        val latestQueued = dao.firstQueuedMessage(conversation.id)?.takeIf { it.id == queued.id } ?: return@withTransaction null
                        if (dao.deleteQueuedMessage(queued.id, conversation.id) != 1) return@withTransaction null
                        latestQueued.text
                    }
                    dao.saveConversation(latest.copy(updatedAt = System.currentTimeMillis(), providerId = config.id, model = config.model,
                         profileId = profileId, draft = if (fromQueue) latest.draft else ""))
                    val userTurnId = dao.insertTurn(Turn(conversationId = conversation.id, role = "user", content = actualPrompt, imageRequest = image, imageSize = size,
                        videoRequest = video, videoAspect = videoAspect, videoResolution = videoResolution, videoSeconds = videoSeconds))
                    if (!fromQueue) dao.attachDraft(key, userTurnId)
                    inheritedImage?.let { dao.insertAttachment(it.copy(draftKey = null, turnId = userTurnId)) }
                    val pending = Turn(conversationId = conversation.id, role = "assistant", status = "streaming",
                        model = when { video -> config.videoModel.ifBlank { null }; image -> config.imageModel.ifBlank { null }; else -> config.model },
                        imageRequest = image, imageSize = size, videoRequest = video, videoAspect = videoAspect, videoResolution = videoResolution, videoSeconds = videoSeconds)
                    pending.copy(id = dao.insertTurn(pending)) to actualPrompt
                } ?: return@launch
                val (assistant, sentPrompt) = prepared
                moveSession(originId, conversation.id)
                if (selected.value == originId) {
                    selected.value = conversation.id
                    prefs.edit().putString("conversation", conversation.id).putBoolean(agentKey(conversation.id), agentEnabled).remove("new_draft").apply()
                }
                dao.savePendingRun(PendingRun(conversation.id, assistant.id, sentPrompt, image, size, videoRequest = video,
                    videoAspect = videoAspect, videoResolution = videoResolution, videoSeconds = videoSeconds))
                markActive(owner)
                generate(owner, assistant, config, sentPrompt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (fromQueue) owner.queuePaused = true
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            } finally {
                withContext(NonCancellable) {
                    inheritedImage?.let { file ->
                        if (dao.attachment(file.id) == null) withContext(Dispatchers.IO) { attachmentStore.delete(file.path) }
                    }
                }
            }
        }
        owner.generation = job
        onGenerationComplete(owner, job)
        return true
    }

    fun retry(turnId: Long) {
        val config = provider.value ?: return
        val originId = selected.value ?: return
        val owner = session(originId)
        if (owner.busy.value) return
        owner.queuePaused = false
        owner.busy.value = true
        markActive(owner)
        val job = viewModelScope.launch {
            try {
                val id = originId
                val history = dao.turns(id)
                val old = history.firstOrNull { it.id == turnId && it.role == "assistant" } ?: return@launch
                val source = history.lastOrNull { it.id < old.id && it.role == "user" } ?: return@launch
                val prompt = source.content
                if (history.lastOrNull()?.id != old.id) {
                    generateFork(source, config, prompt, owner, originId)
                    return@launch
                }
                if (old.videoRequest && (!config.wireFormat.supportsVideoGeneration || config.videoModel.isBlank())) return@launch
                if (old.imageRequest && !config.wireFormat.supportsImageGeneration) return@launch
                if (!old.imageRequest && !old.videoRequest && config.model.isBlank()) return@launch
                val pending = db.withTransaction {
                    dao.saveVariant(AnswerVariant.from(old))
                    val next = old.copy(content = "", reasoning = "", imagePath = null, videoPath = null, status = "streaming",
                        model = when { old.videoRequest -> config.videoModel.ifBlank { null }; old.imageRequest -> config.imageModel.ifBlank { null }; else -> config.model },
                        inputTokens = 0, outputTokens = 0, reasoningTokens = 0, cachedTokens = 0, error = null,
                        variantIndex = old.variantCount, variantCount = old.variantCount + 1, contextTokens = null, contextSource = null, replayJson = null, contextTrimmed = null)
                    dao.updateTurn(next)
                    next
                }
                dao.savePendingRun(PendingRun(id, pending.id, prompt, pending.imageRequest, pending.imageSize, videoRequest = pending.videoRequest,
                    videoAspect = pending.videoAspect, videoResolution = pending.videoResolution, videoSeconds = pending.videoSeconds))
                generate(owner, pending, config, prompt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            }
        }
        owner.generation = job
        onGenerationComplete(owner, job)
    }

    fun editMessage(turnId: Long, edited: String) {
        val config = provider.value ?: return
        val prompt = edited.trim()
        if (prompt.isBlank()) return
        viewModelScope.launch {
            val source = dao.turn(turnId)?.takeIf { it.role == "user" } ?: return@launch
            val originId = source.conversationId
            if (dao.conversation(originId)?.trashedAt != null) return@launch
            val owner = session(originId)
            if (owner.busy.value) return@launch
            owner.queuePaused = false
            owner.busy.value = true
            markActive(owner)
            val job = viewModelScope.launch {
            try {
                if (source.videoRequest && (!config.wireFormat.supportsVideoGeneration || config.videoModel.isBlank())) return@launch
                if (source.imageRequest && !config.wireFormat.supportsImageGeneration) return@launch
                if (!source.imageRequest && !source.videoRequest && config.model.isBlank()) return@launch
                val cleanup = db.withTransaction {
                    val current = dao.turn(turnId)?.takeIf { it.role == "user" && it.conversationId == originId } ?: return@withTransaction null
                    val removed = dao.turnIdsAfter(originId, turnId)
                    val images = dao.imagesAfter(originId, turnId)
                    val videos = dao.videosAfter(originId, turnId)
                    val attachments = dao.attachmentPathsAfter(originId, turnId)
                    dao.unlinkForkAnchorsAfter(originId, turnId)
                    dao.deleteTurnsAfter(originId, turnId)
                    dao.updateTurn(current.copy(content = prompt))
                    dao.conversation(originId)?.let { chat ->
                        dao.saveConversation(chat.copy(updatedAt = System.currentTimeMillis(), draft = chat.draft))
                    }
                    val pending = Turn(conversationId = originId, role = "assistant", status = "streaming",
                        model = when { current.videoRequest -> config.videoModel.ifBlank { null }; current.imageRequest -> config.imageModel.ifBlank { null }; else -> config.model },
                        imageRequest = current.imageRequest, imageSize = current.imageSize,
                        videoRequest = current.videoRequest, videoAspect = current.videoAspect,
                        videoResolution = current.videoResolution, videoSeconds = current.videoSeconds)
                    val pendingId = dao.insertTurn(pending)
                    Quad(removed, images, videos, attachments) to pending.copy(id = pendingId)
                }
                if (cleanup != null) {
                    val (truncated, pending) = cleanup
                    withContext(NonCancellable) {
                        truncated.first.chunked(400).forEach { agent.dao.deleteTurnSteps(originId, it) }
                        deleteUnusedAttachments(truncated.fourth)
                        for (path in truncated.second) if (dao.imageReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                        for (path in truncated.third) if (dao.videoReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                    }
                    dao.savePendingRun(PendingRun(originId, pending.id, prompt, pending.imageRequest, pending.imageSize,
                        videoRequest = pending.videoRequest, videoAspect = pending.videoAspect,
                        videoResolution = pending.videoResolution, videoSeconds = pending.videoSeconds))
                    generate(owner, pending, config, prompt)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            }
            }
            owner.generation = job
            onGenerationComplete(owner, job)
        }
    }

    fun forkMessage(turnId: Long, edited: String) {
        val config = provider.value ?: return
        val prompt = edited.trim()
        val originId = selected.value
        val owner = session(originId)
        if (owner.busy.value || prompt.isBlank()) return
        owner.queuePaused = false
        owner.busy.value = true
        markActive(owner)
        val job = viewModelScope.launch {
            try {
                val source = dao.turn(turnId)?.takeIf { it.role == "user" && it.conversationId == originId } ?: return@launch
                generateFork(source, config, prompt, owner, originId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            }
        }
        owner.generation = job
        onGenerationComplete(owner, job)
    }

    private suspend fun generateFork(source: Turn, config: ProviderConfig, prompt: String, owner: ChatSession, originId: String?) {
        if (source.videoRequest && (!config.wireFormat.supportsVideoGeneration || config.videoModel.isBlank())) return
        if (source.imageRequest && !config.wireFormat.supportsImageGeneration) return
        if (!source.imageRequest && !source.videoRequest && config.model.isBlank()) return
        val original = dao.conversation(source.conversationId) ?: return
        val history = dao.turns(original.id).filter { it.id < source.id }
        val attachments = dao.chatAttachments(original.id).groupBy { it.turnId }
        if (prompt.isBlank() && attachments[source.id].isNullOrEmpty()) return
        val branch = original.copy(id = UUID.randomUUID().toString(), title = prompt.take(60).ifBlank { original.title },
            parentId = original.id, forkedFromTurnId = source.id, updatedAt = System.currentTimeMillis(),
            providerId = config.id, model = config.model, draft = "", profileId = mutableProfileId.value,
            legacyMetadata = null, archived = false, trashedAt = null)
        val ids = mutableMapOf<Long, Long>()
        val pending = db.withTransaction {
            dao.saveConversation(branch)
            for (turn in history) {
                val newId = dao.insertTurn(turn.copy(id = 0, conversationId = branch.id))
                ids[turn.id] = newId
                if (turn.variantCount > 1) dao.variants(turn.id).forEach { dao.saveVariant(it.copy(turnId = newId)) }
                for (file in attachments[turn.id].orEmpty()) dao.insertAttachment(file.copy(id = UUID.randomUUID().toString(), turnId = newId))
            }
            val userId = dao.insertTurn(Turn(conversationId = branch.id, role = "user", content = prompt,
                imageRequest = source.imageRequest, imageSize = source.imageSize, videoRequest = source.videoRequest,
                videoAspect = source.videoAspect, videoResolution = source.videoResolution, videoSeconds = source.videoSeconds))
            for (file in attachments[source.id].orEmpty()) dao.insertAttachment(file.copy(id = UUID.randomUUID().toString(), turnId = userId))
            val answer = Turn(conversationId = branch.id, role = "assistant", status = "streaming",
                model = when { source.videoRequest -> config.videoModel.ifBlank { null }; source.imageRequest -> config.imageModel.ifBlank { null }; else -> config.model },
                imageRequest = source.imageRequest, imageSize = source.imageSize, videoRequest = source.videoRequest,
                videoAspect = source.videoAspect, videoResolution = source.videoResolution, videoSeconds = source.videoSeconds)
            answer.copy(id = dao.insertTurn(answer))
        }
        try {
            for (trace in agent.dao.steps(original.id)) {
                val newTurnId = ids[trace.turnId] ?: continue
                agent.dao.saveStep(trace.copy(conversationId = branch.id, turnId = newTurnId))
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                agent.dao.deleteConversationSteps(branch.id)
                dao.deleteConversation(branch.id)
            }
            throw failure
        }
        moveSession(originId, branch.id)
        if (selected.value == originId) {
            pageSize.value = 80
            selected.value = branch.id
            mutableDraft.value = ""
            prefs.edit().putString("conversation", branch.id).putBoolean(agentKey(branch.id), mutableAgentEnabled.value).apply()
        }
        dao.savePendingRun(PendingRun(branch.id, pending.id, prompt, pending.imageRequest, pending.imageSize, videoRequest = pending.videoRequest,
            videoAspect = pending.videoAspect, videoResolution = pending.videoResolution, videoSeconds = pending.videoSeconds))
        markActive(owner)
        generate(owner, pending, config, prompt)
    }

    private suspend fun generate(owner: ChatSession, pending: Turn, config: ProviderConfig, prompt: String) {
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        val run = ResponseNotifications.start(pending.conversationId) {
            owner.queuePaused = true
            job?.cancel()
        }
        owner.notificationRun = run
        refreshActiveResponseNotification()
        owner.live.value = LiveTurn(pending.id)
        var collector = ResponseCollector(pending.id, owner.live, config.wireFormat)
        var activeAgent: PreparedAgent? = null
        var result = pending
        var status = "complete"
        var contextTrimmed = false
        var imageDelivered = false
        var videoDelivered = false
        val assistantNow = java.time.ZonedDateTime.now()
        val assistantBattery = ProfilePrompt.batteryLevel(getApplication())
        val assistantScreenNote = pendingAssistantScreenNote.also { pendingAssistantScreenNote = null }
        try {
            val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
            if (pending.videoRequest) {
                val user = dao.lastUserBefore(pending.conversationId, pending.id)
                val reference = dao.chatAttachments(pending.conversationId).firstOrNull { it.turnId == user?.id && it.kind == "image" }
                    ?.let { File(it.path) to it.mime }
                val generated = api.generateVideo(config, key, prompt, pending.videoSeconds, pending.videoAspect, pending.videoResolution, reference)
                withContext(NonCancellable + Dispatchers.IO) {
                    result = result.copy(videoPath = persistVideo(generated.bytes, generated.mime), model = generated.model ?: pending.model)
                }
            } else if (pending.imageRequest) {
                val user = dao.lastUserBefore(pending.conversationId, pending.id)
                val files = dao.chatAttachments(pending.conversationId).filter { it.turnId == user?.id }
                val generated = if (files.isEmpty()) api.generateImage(config, key, prompt, pending.imageSize)
                    else api.editImage(config, key, prompt, pending.imageSize, files.map { File(it.path) to it.mime })
                collector.accept(StreamUpdate(text = generated.text, usage = generated.usage))
                withContext(NonCancellable + Dispatchers.IO) {
                    result = result.copy(imagePath = persistImage(generated.bytes), model = generated.model ?: pending.model)
                }
            } else {
                val conversation = dao.conversation(pending.conversationId)
                val project = conversation?.projectId?.let { dao.project(it) }
                val profile = conversation?.profileId?.let { dao.profile(it) }
                val options = GenerationOptions(profile?.temperature, profile?.maxOutputTokens)
                val enabled = prefs.getBoolean(agentKey(pending.conversationId), false)
                val remembered = profile?.let { memoryRepository.recall(it, prompt, config, mutableEmbeddingModels.value[it.id]) }.orEmpty()
                val mediaToolsAvailable = config.toolCallsSupported != false
                val imageProvider = if (mediaToolsAvailable) {
                    val available = providers.value.filter { it.wireFormat.supportsImageGeneration && it.imageModel.isNotBlank() }
                    if (config.wireFormat.supportsImageGeneration && config.imageModel.isNotBlank()) config else
                        available.firstOrNull { it.id == config.id } ?: available.singleOrNull()
                } else null
                val imageTool = imageProvider?.let { destination ->
                    val user = dao.lastUserBefore(pending.conversationId, pending.id)
                    val supplied = dao.chatAttachments(pending.conversationId).filter { it.turnId == user?.id && it.kind == "image" }.lastOrNull()
                    val previousImage = dao.lastGeneratedImageBefore(pending.conversationId, pending.id)
                    val imageLock = Mutex()
                    AgentImageTool("${destination.name} · ${destination.imageModel}", supplied != null || previousImage != null) { description, toolSize, toolQuality, toolAspect, toolResolution, edit ->
                        imageLock.withLock {
                            check(!imageDelivered) { "An image was already created for this reply" }
                            val references = if (!edit) emptyList() else withContext(Dispatchers.IO) {
                                listOf(if (supplied != null) attachmentStore.backupFile(supplied.path) to supplied.mime
                                else attachmentStore.backupImage(requireNotNull(previousImage)).let { file -> file to generatedImageMime(file.extension) })
                            }
                            val secret = if (destination.id == config.id) key else withContext(Dispatchers.IO) { vault.decrypt(destination.encryptedKey) }
                            val photoSize = encodePhotoOptions(PhotoOptions(
                                size = toolSize.ifBlank { imageSize.value },
                                quality = toolQuality.ifBlank { imageQuality.value },
                                aspect = toolAspect.ifBlank { imageAspect.value },
                                resolution = toolResolution.ifBlank { imageResolution.value },
                            ))
                            val generated = try {
                                if (references.isEmpty()) api.generateImage(destination, secret, description, photoSize)
                                else api.editImage(destination, secret, description, photoSize, references)
                            } catch (failure: ProviderFailure) {
                                if (references.isNotEmpty() && isGrokImageModel(destination.imageModel)) {
                                    api.generateImage(destination, secret, description, photoSize)
                                } else throw failure
                            }
                            withContext(NonCancellable) {
                                result = result.copy(imagePath = withContext(Dispatchers.IO) { persistImage(generated.bytes) })
                                imageDelivered = true
                                UsageRecord.from(destination, generated.model ?: destination.imageModel, generated.usage)?.let { dao.insertUsage(it) }
                            }
                            "Image created and displayed in this chat."
                        }
                    }
                }
                val videoProvider = if (mediaToolsAvailable) {
                    val available = providers.value.filter { it.wireFormat.supportsVideoGeneration && it.videoModel.isNotBlank() }
                    if (config.wireFormat.supportsVideoGeneration && config.videoModel.isNotBlank()) config else
                        available.firstOrNull { it.id == config.id } ?: available.singleOrNull()
                } else null
                val videoTool = videoProvider?.let { destination ->
                    val user = dao.lastUserBefore(pending.conversationId, pending.id)
                    val suppliedVideoImage = dao.chatAttachments(pending.conversationId)
                        .filter { it.turnId == user?.id && it.kind == "image" }.lastOrNull()
                    val previousVideoImage = dao.lastGeneratedImageBefore(pending.conversationId, pending.id)
                    val videoLock = Mutex()
                    AgentVideoTool("${destination.name} · ${destination.videoModel}") { description, duration, aspect, resolution ->
                        videoLock.withLock {
                            check(!videoDelivered) { "A video was already created for this reply" }
                            val reference = withContext(Dispatchers.IO) {
                                val supplied = suppliedVideoImage?.let { file ->
                                    val image = File(file.path)
                                    image.takeIf { it.isFile && it.length() in 1..(20L * 1024 * 1024) }?.let { it to file.mime }
                                }
                                supplied ?: previousVideoImage?.let { path ->
                                    val image = File(path)
                                    image.takeIf { it.isFile && it.length() in 1..(20L * 1024 * 1024) }
                                        ?.let { it to generatedImageMime(it.extension) }
                                }
                            }
                            val secret = if (destination.id == config.id) key else withContext(Dispatchers.IO) { vault.decrypt(destination.encryptedKey) }
                            val generated = api.generateVideo(destination, secret, description,
                                duration ?: videoSeconds.value, aspect ?: videoAspect.value, resolution ?: videoResolution.value, reference)
                            withContext(NonCancellable) {
                                result = result.copy(videoPath = withContext(Dispatchers.IO) { persistVideo(generated.bytes, generated.mime) })
                                videoDelivered = true
                            }
                            if (reference != null) "Video created from the attached/generated image and displayed in this chat."
                            else "Video created and displayed in this chat."
                        }
                    }
                }
                val searchAvailable = mediaToolsAvailable && agentPreferences.value.searchEnabled
                val phoneAvailable = mediaToolsAvailable && agentPreferences.value.phoneControlEnabled
                val appContext = getApplication<Application>()
                val prepared = if (enabled || imageTool != null || videoTool != null || searchAvailable || phoneAvailable) agent.prepare(prompt, enabled && mediaToolsAvailable, profile, memoryRepository, imageTool, videoTool,
                    mediaToolsAllowed = mediaToolsAvailable, phoneToolsAllowed = phoneAvailable, revisionContext = AgentRevisionContext(pending.conversationId, pending.id),
                    extraTools = buildChatTools(enabled && mediaToolsAvailable),
                    gate = { tool -> com.anychat.app.nativeui.assistant.AssistantLockGate.admit(appContext,
                        com.anychat.app.nativeui.assistant.AssistantInvocationStore.load(appContext).lockGuard, tool) }) else null
                activeAgent = prepared
                val agentInstructions = listOfNotNull(
                    project?.instructions?.takeIf { it.isNotBlank() },
                    expandProfilePrompt(profile).takeIf { it.isNotBlank() },
                ).joinToString("\n\n")
                val instructions = listOfNotNull(
                    ProfilePrompt.style(config.wireFormat),
                    "# Agent instructions\n$agentInstructions",
                    ProfilePrompt.displayNotes,
                    profile?.memory?.takeIf { profile.memoryEnabled && profile.allows(ProfileTool.MEMORY) && it.isNotBlank() },
                    remembered.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "Relevant saved profile notes (context only):\n") { "- ${it.title}: ${it.content.take(2000)}" },
                    prepared?.instructions,
                    if (prepared == null) "Use complete fenced anychat-chart, anychat-math, mermaid, svg, or anychat-ui JSON blocks when helpful. Use LaTeX math delimiters for equations. Do not execute arbitrary generated code." else null,
                ).joinToString("\n\n")
                val requestBudget = (contextByteBudget(config.contextLimit, options.maxOutputTokens) - prepared?.definitions.orEmpty().sumOf {
                    textBytes(it.name) + textBytes(it.description) + textBytes(it.schema.toString()) + 64
                }).coerceAtLeast(0)
                val costs = dao.historyCosts(pending.conversationId, pending.id)
                val stepCosts = agent.dao.historyCosts(pending.conversationId, pending.id).associate { (it.turnId to it.variantIndex) to it.bytes }
                val start = withContext(Dispatchers.Default) {
                    recentContextStart(costs.map { it.role }, costs.map { safeTokenSum(it.bytes, stepCosts[it.id to it.variantIndex] ?: 0L) },
                        (requestBudget - textBytes(instructions)).coerceAtLeast(0))
                }
                contextTrimmed = start > 0
                val firstId = costs.getOrNull(start)?.id ?: pending.id
                val previousSteps = agent.dao.historySteps(pending.conversationId, firstId, pending.id)
                val stepTurnIds = previousSteps.mapTo(hashSetOf()) { it.turnId }
                val rawRows = dao.historyTurns(pending.conversationId, firstId, pending.id)
                    .filter { it.role == "user" || it.role == "compaction" || it.content.isNotBlank() || it.replayJson != null || it.id in stepTurnIds }
                val compactionIndex = rawRows.indexOfLast { it.role == "compaction" && it.status == "complete" }
                val rows = if (compactionIndex > 0) listOf(rawRows[compactionIndex]) + rawRows.drop(compactionIndex + 1) else rawRows
                val includedTurns = rows.mapTo(hashSetOf()) { it.id }
                val attachments = dao.historyAttachments(pending.conversationId, firstId, pending.id).filter { it.turnId in includedTurns }
                val documents = project?.id?.let { dao.projectDocuments(it) }.orEmpty()
                val byTurn = attachments.groupBy { it.turnId }
                val lastUser = rows.lastOrNull { it.role == "user" }?.id
                val history = withContext(Dispatchers.IO) {
                    val preparedFiles = mutableMapOf<String, com.anychat.app.nativeui.network.PromptAttachment>()
                    var remaining = AttachmentStore.MAX_REQUEST_BYTES
                    fun include(file: StoredAttachment, required: Boolean) {
                        if (file.id in preparedFiles) return
                        val cost = attachmentStore.requestCost(file, config)
                        if (cost > remaining) {
                            if (required) throw AttachmentException(AttachmentProblem.TOO_LARGE)
                            preparedFiles[file.id] = attachmentStore.metadata(file, "File contents omitted from this request due to the attachment budget.")
                            return
                        }
                        try {
                            preparedFiles[file.id] = attachmentStore.prompt(file, config)
                            remaining -= cost
                        } catch (failure: Exception) {
                            if (required) throw (failure as? AttachmentException ?: AttachmentException(AttachmentProblem.READ_FAILED))
                            preparedFiles[file.id] = attachmentStore.metadata(file, "The original file is unavailable in this request.")
                        }
                    }
                    lastUser?.let { byTurn[it].orEmpty().forEach { file -> include(file, required = true) } }
                    documents.forEach { include(it, required = false) }
                    rows.asReversed().forEach { turn -> byTurn[turn.id].orEmpty().forEach { include(it, required = false) } }
                    rows.map { turn ->
                        val files = byTurn[turn.id].orEmpty() + if (turn.id == lastUser) documents else emptyList()
                        val content = when {
                            turn.role == "tool" -> "Historical tool result:\n${turn.content}"
                            turn.role == "compaction" -> ChatCompaction.wrap(turn.content)
                            turn.role == "user" -> {
                                val last = turn.id == lastUser
                                val moment = if (last) assistantNow else turn.createdAt?.let {
                                    java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())
                                } ?: assistantNow
                                val contextNote = ProfilePrompt.contextText(moment, if (last) assistantBattery else null,
                                    if (last) assistantScreenNote else null)
                                turn.content + "\n\n<context>" + contextNote + "</context>"
                            }
                            else -> turn.content
                        }
                        PromptMessage(when (turn.role) {
                            "tool" -> "assistant"
                            "compaction" -> "user"
                            else -> turn.role
                        }, content,
                            files.mapNotNull { preparedFiles[it.id] }, reasoning = turn.reasoning.takeIf { turn.role == "assistant" && turn.contextSource == contextSource(config) },
                            replay = if (turn.role == "assistant" && turn.contextSource == contextSource(config)) decodeReplay(config.wireFormat, turn.replayJson) else emptyList())
                    }
                }
                val context = mutableListOf<PromptMessage>()
                if (instructions.isNotBlank()) context.add(PromptMessage("system", instructions))
                val oldSteps = previousSteps.groupBy { it.turnId to it.variantIndex }
                val toolNames = prepared?.definitions.orEmpty().mapTo(hashSetOf()) { it.name }
                for ((index, message) in history.withIndex()) {
                    val row = rows[index]
                    var replayCompatible = true
                    if (row.role == "assistant") {
                        for (step in oldSteps[row.id to row.variantIndex].orEmpty()) {
                            val calls = step.calls()
                            val outcomes = step.results()
                            if (calls.isEmpty() || calls.map { it.id }.toSet() != outcomes.map { it.id }.toSet()) {
                                replayCompatible = false
                                continue
                            }
                            if (toolNames.isNotEmpty() && row.contextSource == contextSource(config) && calls.all { it.name in toolNames }) {
                                context.add(PromptMessage("assistant", step.text, toolCalls = calls, reasoning = step.reasoning,
                                    replay = if (step.replaySource == contextSource(config)) decodeReplay(config.wireFormat, step.replayJson) else emptyList()))
                                outcomes.forEach { output ->
                                    context.add(PromptMessage("tool", output.output, toolCallId = output.id,
                                        toolName = calls.first { it.id == output.id }.name))
                                }
                            } else {
                                replayCompatible = false
                                val summary = step.text + outcomes.joinToString("\n") { output ->
                                    "\nPrevious tool result (${output.name}):\n${output.output.take(12_000)}"
                                }
                                context.add(PromptMessage("assistant", summary))
                            }
                        }
                    }
                    val finalMessage = if (replayCompatible) message else message.copy(replay = emptyList())
                    if (finalMessage.role == "user" || finalMessage.content.isNotBlank() || finalMessage.attachments.isNotEmpty() || finalMessage.replay.isNotEmpty()) context.add(finalMessage)
                }
                var accumulated = TokenUsage()
                var lastRequestUsage = TokenUsage()
                for (step in 0 until 15) {
                    val bounded = withContext(Dispatchers.Default) { boundPromptHistory(context, requestBudget) }
                    contextTrimmed = contextTrimmed || bounded.trimmed
                    if (bounded.trimmed) {
                        context.clear()
                        context.addAll(bounded.messages)
                    }
                    collector = ResponseCollector(pending.id, owner.live, config.wireFormat, accumulated, lastRequestUsage, contextTrimmed)
                    val messages = addTrimmedContextNotice(context, contextTrimmed)
                    val calls = try {
                        api.chat(config, key, messages, prepared?.definitions.orEmpty(), options, collector::accept)
                    } catch (failure: ProviderFailure) {
                        if (!collector.canRetry(failure)) throw failure
                        delay(1_500)
                        collector = ResponseCollector(pending.id, owner.live, config.wireFormat, accumulated, lastRequestUsage, contextTrimmed)
                        api.chat(config, key, messages, prepared?.definitions.orEmpty(), options, collector::accept)
                    }
                    val snapshot = collector.snapshot()
                    val replay = collector.replayItems()
                    accumulated = snapshot.usage
                    lastRequestUsage = snapshot.requestUsage
                    if (calls.isEmpty()) break
                    if (prepared == null || prepared.definitions.isEmpty()) throw ProviderFailure(detail = "Model requested unavailable tools")
                    if (calls.size > 12) throw ProviderFailure(detail = "Too many tool calls")
                    val record = AgentStep(pending.conversationId, pending.id, pending.variantIndex, step,
                        snapshot.reasoning, snapshot.text, agent.saveJson(calls), "[]", encodeReplay(replay), contextSource(config))
                    agent.dao.saveStep(record)
                    collector = ResponseCollector(pending.id, owner.live, config.wireFormat, accumulated, lastRequestUsage, contextTrimmed)
                    owner.live.value = collector.snapshot()
                    val results = try {
                        val phoneStep = calls.any { it.name == "read_screen" || it.name.startsWith("phone_") }
                        if (phoneStep) calls.map { prepared.execute(it) }
                        else coroutineScope { calls.map { call -> async { prepared.execute(call) } }.awaitAll() }
                    } catch (cancelled: CancellationException) {
                        withContext(NonCancellable) {
                            agent.dao.saveStep(record.copy(resultsJson = agent.saveResults(calls.map {
                                ToolOutcome(it.id, it.name, "Tool invocation stopped", failed = true)
                            })))
                        }
                        throw cancelled
                    }
                    agent.dao.saveStep(record.copy(resultsJson = agent.saveResults(results)))
                    context.add(PromptMessage("assistant", snapshot.text, toolCalls = calls, reasoning = snapshot.reasoning, replay = replay))
                    results.forEach { output ->
                        output.extraAttachments?.forEach { file ->
                            runCatching {
                                dao.insertAttachment(file.copy(id = UUID.randomUUID().toString(), turnId = pending.id,
                                    draftKey = null, projectId = null))
                            }
                        }
                        context.add(PromptMessage("tool", output.output, toolCallId = output.id,
                            toolName = calls.first { it.id == output.id }.name))
                    }
                    if (step == 14) throw ProviderFailure(detail = "Agent step limit reached")
                }
                if (collector.snapshot().text.isBlank() && collector.snapshot().reasoning.isBlank() && !imageDelivered && !videoDelivered) throw ProviderFailure(detail = "Empty response")
            }
        } catch (cancelled: CancellationException) {
            status = "stopped"
            throw cancelled
        } catch (failure: AttachmentException) {
            status = "failed"
            result = result.copy(error = if (failure.problem == AttachmentProblem.TOO_LARGE) "attachment_size|" else "attachment_unsupported|")
        } catch (failure: ProviderFailure) {
            status = "failed"
            val code = failure.status?.toString() ?: if (failure.detail.isBlank()) "network" else "other"
            result = result.copy(error = "$code|${failure.detail.take(320)}")
        } catch (_: Exception) {
            status = "failed"
            result = result.copy(error = "other|")
        } finally {
            ResponseNotifications.finish(getApplication<Application>(), run)
            if (owner.notificationRun === run) owner.notificationRun = null
            runCatching { activeAgent?.close?.invoke() }
            val snapshot = collector.snapshot()
            result = result.copy(
                content = snapshot.text, reasoning = snapshot.reasoning, status = status,
                inputTokens = snapshot.usage.input ?: 0, outputTokens = snapshot.usage.output ?: 0,
                reasoningTokens = snapshot.usage.reasoning ?: 0, cachedTokens = snapshot.usage.cached ?: 0,
                contextTokens = if (!pending.imageRequest && !pending.videoRequest) snapshot.requestUsage.input?.let { input -> safeTokenSum(input, snapshot.requestUsage.output ?: 0) } else null,
                contextSource = if (!pending.imageRequest && !pending.videoRequest) contextSource(config) else null,
                replayJson = if (!pending.imageRequest && !pending.videoRequest && status == "complete") encodeReplay(collector.replayItems()) else null,
                contextTrimmed = if (!pending.imageRequest && !pending.videoRequest) contextTrimmed else null,
            )
            withContext(NonCancellable) {
                runCatching { dao.deletePendingRun(pending.conversationId) }
                db.withTransaction {
                    dao.updateTurn(result)
                    if (result.variantCount > 1) dao.saveVariant(AnswerVariant.from(result))
                    if (result.status == "complete") {
                        val chat = dao.conversation(pending.conversationId)
                        if (chat != null && chat.badge == null) {
                            dao.updateConversationBadge(chat.id, ChatBadge.defaultForTitle(chat.id, chat.title).encode())
                        }
                    }
                    UsageRecord.from(config, when { pending.videoRequest -> result.model ?: config.videoModel; pending.imageRequest -> result.model ?: config.imageModel; else -> config.model }, snapshot.usage)?.let { dao.insertUsage(it) }
                }
                if (!foreground && mutableResponseNotifications.value && status != "stopped") {
                    runCatching { ResponseNotifications.post(getApplication<Application>(), pending.conversationId, status == "complete") }
                }
            }
        }
    }

    fun stop() {
        session().queuePaused = true
        agent.cancelApproval()
        runCatching { com.anychat.app.nativeui.assistant.PhoneAccessibilityService.currentService()?.endPhoneUse() }
        session().generation?.cancel()
    }

    private fun buildChatTools(enabled: Boolean): List<AgentExtraTool> {
        if (!enabled) return emptyList()
        val gson = com.google.gson.Gson()
        fun stringArg(args: com.google.gson.JsonObject, key: String): String? =
            args.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        fun intArg(args: com.google.gson.JsonObject, key: String): Int? =
            args.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
        fun schema(vararg fields: String): com.google.gson.JsonObject {
            val root = com.google.gson.JsonObject()
            root.addProperty("type", "object")
            val props = com.google.gson.JsonObject()
            val required = com.google.gson.JsonArray()
            fields.forEach { field ->
                val spec = com.google.gson.JsonObject()
                spec.addProperty("type", "string")
                props.add(field, spec)
                required.add(field)
            }
            root.add("properties", props)
            root.add("required", required)
            root.addProperty("additionalProperties", false)
            return root
        }
        fun emptySchema(): com.google.gson.JsonObject =
            JsonParser.parseString("""{"type":"object","properties":{}}""").asJsonObject
        return listOf(
            AgentExtraTool(
                ToolDefinition("list_chats", "List recent chats on the device with their ids and titles. Use the ids with read_chat, search_messages or export_chat.", schema()),
                { call, args ->
                    val limit = (intArg(args, "limit") ?: 20).coerceIn(1, 50)
                    val query = stringArg(args, "query")?.trim()?.takeIf { it.isNotEmpty() }
                    val chats = conversations.value.asSequence()
                        .filter { it.trashedAt == null }
                        .filter { query == null || it.title.contains(query, ignoreCase = true) }
                        .sortedByDescending { it.updatedAt }
                        .take(limit)
                        .map { mapOf("id" to it.id, "title" to it.title, "updatedAt" to it.updatedAt,
                            "archived" to it.archived, "model" to it.model) }
                        .toList()
                    ToolOutcome(call.id, call.name, gson.toJson(chats))
                },
            ),
            AgentExtraTool(
                ToolDefinition("read_chat", "Read recent messages from a chat by its id.", schema("chatId")),
                { call, args ->
                    val chatId = stringArg(args, "chatId").orEmpty()
                    val chat = dao.conversation(chatId) ?: error("Chat not found")
                    val limit = (intArg(args, "limit") ?: 40).coerceIn(1, 100)
                    val turns = dao.turns(chatId).filter { it.role == "user" || it.role == "assistant" || it.role == "tool" }.takeLast(limit)
                    val text = buildString {
                        append("Chat: ").append(chat.title).append(" (").append(chat.id).append(")\n")
                        turns.forEach { turn ->
                            append("\n[").append(turn.id).append("] ").append(turn.role).append(":\n")
                            append(turn.content.take(6000)).append('\n')
                        }
                    }
                    ToolOutcome(call.id, call.name, text.take(32_000))
                },
            ),
            AgentExtraTool(
                ToolDefinition("search_messages", "Search message text across recent chats and return matching excerpts with chat and message ids.", schema("query")),
                { call, args ->
                    val query = stringArg(args, "query").orEmpty().trim()
                    require(query.length in 1..200) { "Query is empty or too long" }
                    val limit = (intArg(args, "limit") ?: 20).coerceIn(1, 50)
                    val matches = mutableListOf<Map<String, Any?>>()
                    for (chat in conversations.value.filter { it.trashedAt == null }.sortedByDescending { it.updatedAt }.take(80)) {
                        if (matches.size >= limit) break
                        for (turn in dao.turns(chat.id).asReversed()) {
                            if (matches.size >= limit) break
                            if (turn.role !in setOf("user", "assistant") || turn.content.isBlank()) continue
                            val index = turn.content.indexOf(query, ignoreCase = true)
                            if (index < 0) continue
                            val from = (index - 80).coerceAtLeast(0)
                            val to = (index + query.length + 160).coerceAtMost(turn.content.length)
                            matches.add(mapOf("chatId" to chat.id, "title" to chat.title, "turnId" to turn.id,
                                "role" to turn.role, "excerpt" to turn.content.substring(from, to)))
                        }
                    }
                    ToolOutcome(call.id, call.name, gson.toJson(matches))
                },
            ),
            AgentExtraTool(
                ToolDefinition("send_files", "Show files from the phone to the user right in the chat as attachment cards. Use it whenever the user wants to see or get a file instead of just naming the path. Give absolute paths, up to 10 files.",
                    JsonParser.parseString("""{"type":"object","properties":{"paths":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":10},"captions":{"type":"array","items":{"type":"string"},"maxItems":10}},"required":["paths"]}""").asJsonObject),
                { call, args ->
                    val array = args.getAsJsonArray("paths") ?: error("Give at least one path in paths")
                    val paths = array.mapNotNull { it.takeIf { item -> item.isJsonPrimitive && item.asJsonPrimitive.isString }?.asString?.trim()?.takeIf(String::isNotEmpty) }
                    require(paths.isNotEmpty() && paths.size <= 10) { "Up to 10 file paths are allowed" }
                    val captions = args.getAsJsonArray("captions")?.mapNotNull {
                        it.takeIf { item -> item.isJsonPrimitive && item.asJsonPrimitive.isString }?.asString?.trim()?.takeIf(String::isNotEmpty)
                    }.orEmpty()
                    val sent = mutableListOf<StoredAttachment>()
                    val failures = mutableListOf<String>()
                    for ((index, path) in paths.withIndex()) {
                        val file = File(path)
                        try {
                            require(file.isFile && file.canRead()) { "File is not readable" }
                            require(file.length() <= AttachmentStore.MAX_BYTES) { "File is too large" }
                            val imported = withContext(Dispatchers.IO) { attachmentStore.importLocal(file) }
                            sent += imported
                        } catch (failure: Exception) {
                            failures += "$path: ${failure.message ?: "Could not read file"}"
                        }
                    }
                    val report = buildList {
                        if (sent.isNotEmpty()) add("Shown to the user: ${sent.joinToString { it.name }}")
                        if (failures.isNotEmpty()) add("Could not send:\n" + failures.joinToString("\n"))
                    }.joinToString("\n")
                    ToolOutcome(call.id, call.name, report, failed = sent.isEmpty(), extraAttachments = sent.takeIf { it.isNotEmpty() })
                },
            ),
            AgentExtraTool(
                ToolDefinition("export_chat", "Export a chat as a Markdown file into the app storage and return its path.", schema("chatId")),
                { call, args ->
                    val chatId = stringArg(args, "chatId").orEmpty()
                    val chat = dao.conversation(chatId) ?: error("Chat not found")
                    val turns = dao.turns(chatId).filter { it.role == "user" || it.role == "assistant" }
                    val directory = File(getApplication<Application>().filesDir, "exports").apply { mkdirs() }
                    val file = File(directory, "chat-${chat.id.take(8)}-${System.currentTimeMillis()}.md")
                    val markdown = buildString {
                        append("# ").append(chat.title).append("\n\n")
                        turns.forEach { turn ->
                            append("## ").append(if (turn.role == "user") "User" else "Assistant").append("\n\n")
                            append(turn.content).append("\n\n")
                        }
                    }
                    withContext(Dispatchers.IO) { file.writeText(markdown) }
                    ToolOutcome(call.id, call.name, "Exported ${turns.size} messages to ${file.absolutePath}")
                },
            ),
        )
    }

    private fun expandProfilePrompt(profile: AssistantProfile?): String {
        val context = com.anychat.app.nativeui.data.AppLanguages.wrap(getApplication<Application>())
        return ProfilePrompt.expandAssistant(
            profile?.instructions,
            profile?.name?.takeIf { it.isNotBlank() } ?: "Assistant",
            java.time.ZonedDateTime.now(),
            context.resources.configuration.locales[0],
            android.os.Build.VERSION.RELEASE,
            ProfilePrompt.deviceName(),
            ProfilePrompt.batteryLevel(context),
        )
    }

    fun switchVariant(turnId: Long, offset: Int) {
        if (mutableBusy.value) return
        viewModelScope.launch {
            db.withTransaction {
                val turn = dao.turn(turnId) ?: return@withTransaction
                if (dao.latestTurn(turn.conversationId)?.id != turnId) return@withTransaction
                val targetIndex = turn.variantIndex + offset
                if (targetIndex !in 0 until turn.variantCount) return@withTransaction
                dao.saveVariant(AnswerVariant.from(turn))
                val variant = dao.variant(turnId, targetIndex) ?: return@withTransaction
                dao.updateTurn(variant.applyTo(turn))
            }
        }
    }

    internal data class HistoryUndo(val ids: Set<String>, val archived: Boolean? = null, val trashedAt: Long? = null)
    private val mutableHistoryUndo = MutableStateFlow<HistoryUndo?>(null)
    internal val historyUndo = mutableHistoryUndo.asStateFlow()
    private val mutableStartSwipe = MutableStateFlow(readSwipe("swipe_start", HistorySwipe.ARCHIVE))
    private val mutableEndSwipe = MutableStateFlow(readSwipe("swipe_end", HistorySwipe.TRASH))
    internal val startSwipe = mutableStartSwipe.asStateFlow()
    internal val endSwipe = mutableEndSwipe.asStateFlow()
    private val mutableAutoEmptyTrash = MutableStateFlow(prefs.getBoolean("trash_auto_empty", false))
    val autoEmptyTrash = mutableAutoEmptyTrash.asStateFlow()
    private val mutableChatHeaderStyle = MutableStateFlow(enumPreference("chat_header_style", ChatHeaderStyle.COMPACT))
    internal val chatHeaderStyle = mutableChatHeaderStyle.asStateFlow()
    private val mutableChatContextDisplay = MutableStateFlow(enumPreference("chat_context_display", ChatContextDisplay.NUMBERS))
    internal val chatContextDisplay = mutableChatContextDisplay.asStateFlow()
    private val mutableShowTokenUsage = MutableStateFlow(prefs.getBoolean("show_token_usage", false))
    internal val showTokenUsage = mutableShowTokenUsage.asStateFlow()
    private val mutableAutoTitle = MutableStateFlow(prefs.getBoolean("auto_title", true))
    internal val autoTitle = mutableAutoTitle.asStateFlow()
    private val mutableBlockScreenshots = MutableStateFlow(prefs.getBoolean("block_screenshots", false))
    internal val blockScreenshots = mutableBlockScreenshots.asStateFlow()
    internal val imageSize = MutableStateFlow(prefs.getString("image_size", "") ?: "")
    internal val imageQuality = MutableStateFlow(prefs.getString("image_quality", "auto") ?: "auto")
    internal val imageAspect = MutableStateFlow(prefs.getString("image_aspect", "auto") ?: "auto")
    internal val imageResolution = MutableStateFlow(prefs.getString("image_resolution", "1k") ?: "1k")
    internal val videoSeconds = MutableStateFlow(prefs.getInt("video_seconds", 8))
    internal val videoAspect = MutableStateFlow(prefs.getString("video_aspect", "16:9") ?: "16:9")
    internal val videoResolution = MutableStateFlow(prefs.getString("video_resolution", "480p") ?: "480p")
    internal fun setImageSize(value: String) { imageSize.value = value; prefs.edit().putString("image_size", value).apply() }
    internal fun setImageQuality(value: String) { imageQuality.value = value; prefs.edit().putString("image_quality", value).apply() }
    internal fun setImageAspect(value: String) { imageAspect.value = value; prefs.edit().putString("image_aspect", value).apply() }
    internal fun setImageResolution(value: String) { imageResolution.value = value; prefs.edit().putString("image_resolution", value).apply() }
    internal fun setVideoSeconds(value: Int) { videoSeconds.value = value.coerceIn(1, 15); prefs.edit().putInt("video_seconds", videoSeconds.value).apply() }
    internal fun setVideoAspect(value: String) { videoAspect.value = value; prefs.edit().putString("video_aspect", value).apply() }
    internal fun setVideoResolution(value: String) { videoResolution.value = value; prefs.edit().putString("video_resolution", value).apply() }
    internal fun setShowTokenUsage(value: Boolean) {
        mutableShowTokenUsage.value = value
        prefs.edit().putBoolean("show_token_usage", value).apply()
    }
    internal fun setAutoTitle(value: Boolean) {
        mutableAutoTitle.value = value
        prefs.edit().putBoolean("auto_title", value).apply()
    }
    internal fun setBlockScreenshots(value: Boolean) {
        mutableBlockScreenshots.value = value
        prefs.edit().putBoolean("block_screenshots", value).apply()
    }
    private var trashCleanup: Job? = null

    private inline fun <reified T : Enum<T>> enumPreference(key: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == prefs.getString(key, null) } ?: fallback

    internal fun setChatHeaderStyle(style: ChatHeaderStyle) {
        mutableChatHeaderStyle.value = style
        prefs.edit().putString("chat_header_style", style.name).apply()
    }

    internal fun setChatContextDisplay(display: ChatContextDisplay) {
        mutableChatContextDisplay.value = display
        prefs.edit().putString("chat_context_display", display.name).apply()
    }

    private fun readSwipe(key: String, fallback: HistorySwipe) = HistorySwipe.entries.firstOrNull { it.name == prefs.getString(key, null) } ?: fallback

    internal fun setHistorySwipe(towardEnd: Boolean, action: HistorySwipe) {
        (if (towardEnd) mutableStartSwipe else mutableEndSwipe).value = action
        prefs.edit().putString(if (towardEnd) "swipe_start" else "swipe_end", action.name).apply()
    }

    fun setAutoEmptyTrash(enabled: Boolean) {
        mutableAutoEmptyTrash.value = enabled
        prefs.edit().putBoolean("trash_auto_empty", enabled).apply()
        if (enabled) maybeEmptyTrash() else trashCleanup?.cancel()
    }

    private fun maybeEmptyTrash() {
        if (!mutableAutoEmptyTrash.value || trashCleanup?.isActive == true) return
        trashCleanup = viewModelScope.launch {
            val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
            while (mutableAutoEmptyTrash.value && !mutableBusy.value && !mutableImporting.value) {
                val batch = try { dao.expiredTrash(cutoff) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { break }
                if (batch.isEmpty() || mutableBusy.value || mutableImporting.value) break
                var finished = false
                changeHistory(batch.toSet(), closeSelected = true, transactional = false, after = { finished = true }) { ids ->
                    deleteTrashBatch(ids, cutoff)
                }?.join() ?: break
                if (!finished) break
            }
        }
    }

    fun archiveChats(ids: Set<String>, archived: Boolean) {
        val affected = mutableSetOf<String>()
        changeHistory(ids, after = {
            if (affected.isNotEmpty()) mutableHistoryUndo.value = HistoryUndo(affected.toSet(), archived = archived)
        }) { batch ->
            affected += dao.chatsWithOppositeArchiveState(batch, archived)
            dao.archiveConversations(batch, archived)
        }
    }

    fun trashChats(ids: Set<String>) {
        val timestamp = System.currentTimeMillis()
        val affected = mutableSetOf<String>()
        changeHistory(ids, closeSelected = true, after = {
            if (affected.isNotEmpty()) mutableHistoryUndo.value = HistoryUndo(affected.toSet(), trashedAt = timestamp)
        }) { batch ->
            affected += dao.activeHistoryIds(batch)
            dao.trashConversations(batch, timestamp)
        }
    }

    internal fun finishHistoryUndo(action: HistoryUndo, undo: Boolean) {
        if (!mutableHistoryUndo.compareAndSet(action, null) || !undo) return
        changeHistory(action.ids) { batch ->
            val timestamp = action.trashedAt
            if (timestamp != null) dao.undoTrash(batch, timestamp)
            else action.archived?.let { dao.archiveConversations(batch, !it) }
        }
    }

    fun restoreChats(ids: Set<String>) = changeHistory(ids) { batch -> dao.restoreConversations(batch) }

    fun deleteTrashedChats(ids: Set<String>) {
        changeHistory(ids, closeSelected = true, transactional = false) { deleteTrashBatch(it, null) }
    }

    private suspend fun deleteTrashBatch(batch: List<String>, cutoff: Long?) {
        for (id in batch) {
            val trashedAt = dao.conversation(id)?.trashedAt ?: continue
            if (cutoff != null && (!mutableAutoEmptyTrash.value || trashedAt > cutoff)) continue
            val files = (dao.turnImages(id) + dao.variantImages(id)).distinct()
            val videos = (dao.turnVideos(id) + dao.variantVideos(id)).distinct()
            val attached = (dao.chatAttachments(id) + dao.draftAttachments(draftKey(id))).map { it.path }
            withContext(NonCancellable) {
                db.withTransaction {
                    dao.detachConversationBranches(id)
                    dao.deleteDraftAttachments(draftKey(id))
                    dao.deleteConversation(id)
                }
                deleteUnusedAttachments(attached)
                agent.dao.deleteConversationSteps(id)
                for (path in files) {
                    if (dao.imageReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                }
                for (path in videos) {
                    if (dao.videoReferences(path) == 0) withContext(Dispatchers.IO) { File(path).delete() }
                }
                prefs.edit().remove(agentKey(id)).apply()
            }
        }
    }

    private fun changeHistory(
        ids: Set<String>, closeSelected: Boolean = false, transactional: Boolean = true,
        after: () -> Unit = {},
        change: suspend (List<String>) -> Unit,
    ): Job? {
        if (ids.isEmpty() || mutableBusy.value || mutableImporting.value) return null
        val owner = session(selected.value)
        owner.busy.value = true
        return viewModelScope.launch {
            val current = selected.value?.takeIf { closeSelected && it in ids }
            try {
                if (current != null) {
                    draftJob?.cancel()
                    persistDraft(current, mutableDraft.value)
                }
                val batches = ids.chunked(400)
                if (transactional) db.withTransaction { batches.forEach { change(it) } }
                else batches.forEach { change(it) }
                after()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            } finally {
                owner.busy.value = false
                if (current != null && selected.value == current) openChat(null)
            }
        }
    }

    fun exportChat(chatId: String, uri: Uri) {
        viewModelScope.launch {
            mutableNotice.value = try {
                val steps = agent.dao.steps(chatId).groupBy { it.turnId }
                val snapshot = db.withTransaction {
                    val chat = dao.conversation(chatId) ?: error("Missing chat")
                    val filesByTurn = dao.chatAttachments(chatId).groupBy { it.turnId }
                    val messages = dao.turns(chatId).map { turn ->
                        val versions = dao.variants(turn.id).map { variant ->
                            mapOf("index" to variant.variantIndex, "content" to variant.content,
                                "reasoning" to variant.reasoning, "model" to variant.model, "status" to variant.status,
                                "image" to variant.imagePath?.let { File(it).name },
                                "usage" to mapOf("input" to variant.inputTokens, "output" to variant.outputTokens,
                                    "reasoning" to variant.reasoningTokens, "cached" to variant.cachedTokens))
                        }
                        mapOf("role" to turn.role, "content" to turn.content, "reasoning" to turn.reasoning,
                            "model" to turn.model, "status" to turn.status, "selectedVariant" to turn.variantIndex,
                            "createdAt" to turn.createdAt,
                            "attachments" to filesByTurn[turn.id].orEmpty().map { file -> mapOf("name" to file.name, "mime" to file.mime, "size" to file.size) },
                            "variants" to versions, "image" to turn.imagePath?.let { File(it).name },
                            "agentSteps" to steps[turn.id].orEmpty().map { trace ->
                                mapOf("variant" to trace.variantIndex, "step" to trace.step, "text" to trace.text,
                                    "reasoning" to trace.reasoning, "calls" to trace.calls(), "results" to trace.results())
                            },
                            "usage" to mapOf("input" to turn.inputTokens, "output" to turn.outputTokens,
                                "reasoning" to turn.reasoningTokens, "cached" to turn.cachedTokens))
                    }
                    mapOf("format" to "anychat-native-chat", "version" to 1, "title" to chat.title,
                        "updatedAt" to chat.updatedAt, "legacy" to chat.legacyMetadata?.let { com.google.gson.JsonParser.parseString(it) }, "messages" to messages)
                }
                withContext(Dispatchers.IO) {
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri) ?: error("Missing output")
                    output.bufferedWriter(Charsets.UTF_8).use { writer ->
                        com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(snapshot, writer)
                    }
                }
                WorkspaceNotice.CHAT_EXPORTED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    fun exportChatMarkdown(chatId: String, uri: Uri, labels: ChatMarkdownLabels) {
        viewModelScope.launch {
            mutableNotice.value = try {
                val snapshot = db.withTransaction {
                    val chat = dao.conversation(chatId) ?: error("Missing chat")
                    Triple(chat.title, dao.turns(chatId), dao.chatAttachments(chatId).groupBy { it.turnId })
                }
                val (title, turns, attachments) = snapshot
                withContext(Dispatchers.IO) {
                    val output = getApplication<Application>().contentResolver.openOutputStream(uri) ?: error("Missing output")
                    output.bufferedWriter(Charsets.UTF_8).use { it.writeChatMarkdown(title, turns, attachments, labels) }
                }
                WorkspaceNotice.CHAT_EXPORTED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    fun saveImage(path: String, uri: Uri) {
        viewModelScope.launch {
            mutableNotice.value = try {
                withContext(Dispatchers.IO) {
                    val file = File(path)
                    val destination = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: error("Missing output stream")
                    destination.use { out -> file.inputStream().use { it.copyTo(out) } }
                }
                WorkspaceNotice.IMAGE_SAVED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                WorkspaceNotice.SAVE_FAILED
            }
        }
    }

    fun dismissNotice() { mutableNotice.value = null }

    private fun persistVideo(bytes: ByteArray, mime: String): String {
        require(bytes.isNotEmpty() && bytes.size <= 128 * 1024 * 1024) { "Invalid video size" }
        val extension = if (mime.contains("webm", true)) "webm" else "mp4"
        val directory = File(getApplication<Application>().filesDir, "generated").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}.$extension")
        try {
            file.writeBytes(bytes)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return file.absolutePath
    }

    private fun persistImage(bytes: ByteArray): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth > 0 && options.outHeight > 0 && options.outWidth.toLong() * options.outHeight <= 32_000_000)
        val extension = when (options.outMimeType) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> throw ProviderFailure(detail = "Unsupported image format")
        }
        val directory = File(getApplication<Application>().filesDir, "generated").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}.$extension")
        try {
            file.writeBytes(bytes)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return file.absolutePath
    }

    private fun generatedImageMime(extension: String): String = when (extension.lowercase(java.util.Locale.ROOT)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    private class ResponseCollector(private val id: Long, private val flow: MutableStateFlow<LiveTurn?>,
        format: ProviderFormat, private val previousUsage: TokenUsage = TokenUsage(), private val previousRequestUsage: TokenUsage = TokenUsage(), private val contextTrimmed: Boolean = false) {
        private val text = StringBuilder()
        private val reasoning = StringBuilder()
        private val replay = ReasoningReplay(format)
        private var usage = TokenUsage()
        private var lastPublish = 0L
        private var receivedOutput = false

        @Synchronized fun accept(update: StreamUpdate) {
            receivedOutput = receivedOutput || update.text.isNotEmpty() || update.thinking.isNotEmpty() || update.tools.isNotEmpty() || update.replay.isNotEmpty()
            usage = usage.merge(update.usage)
            replay.accept(update.replay)
            val remaining = 512 * 1024 - text.length - reasoning.length
            if (update.text.length + update.thinking.length > remaining) {
                val textPart = update.text.take(remaining)
                text.append(textPart)
                reasoning.append(update.thinking.take(remaining - textPart.length))
                throw ProviderFailure(detail = "Response exceeds size limit")
            }
            text.append(update.text)
            reasoning.append(update.thinking)
            val now = SystemClock.elapsedRealtime()
            if (lastPublish == 0L || now - lastPublish >= 40) {
                flow.value = snapshot()
                lastPublish = now
            }
        }

        @Synchronized fun replayItems(): List<ReplayItem> = replay.snapshot()
        @Synchronized fun canRetry(failure: ProviderFailure): Boolean = !receivedOutput && usage == TokenUsage() &&
            (failure.status in setOf(429, 502, 503, 504, 529) || (failure.status == null && failure.detail.isBlank()))

        @Synchronized fun snapshot() = LiveTurn(id, text.toString(), reasoning.toString(), previousUsage + usage, if (usage.input != null) usage else previousRequestUsage, contextTrimmed)
    }
}
