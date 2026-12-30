package com.anychat.app.nativeui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.anychat.app.nativeui.data.AttachmentStore
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.data.StoredAttachment
import com.anychat.app.nativeui.network.PromptMessage
import com.anychat.app.nativeui.network.ProviderApi
import com.anychat.app.nativeui.network.ProviderFailure
import com.anychat.app.nativeui.network.TokenUsage
import com.anychat.app.nativeui.network.ReplayItem
import com.anychat.app.nativeui.network.ReasoningReplay
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

internal data class PrivateAnswer(
    val content: String = "", val reasoning: String = "", val usage: TokenUsage = TokenUsage(),
    val status: String = "streaming", val model: String? = null, val error: String? = null, val image: String? = null,
    val source: String? = null,
    val replay: List<ReplayItem> = emptyList(),
    val contextTrimmed: Boolean = false,
)
internal sealed interface PrivateEntry { val id: Long }
internal data class PrivateUser(override val id: Long, val text: String, val files: List<StoredAttachment>, val imageRequest: Boolean, val imageSize: String,
    val imageReference: String? = null) : PrivateEntry
internal data class PrivateAssistant(override val id: Long, val answers: List<PrivateAnswer>, val selected: Int) : PrivateEntry {
    val answer: PrivateAnswer get() = answers[selected]
}

internal fun privateTextHistory(history: List<PrivateEntry>, files: Map<String, com.anychat.app.nativeui.network.PromptAttachment>, source: String? = null): List<PromptMessage> =
    listOf(PromptMessage("system", "Use complete fenced anychat-chart, anychat-math, mermaid, svg, or anychat-ui blocks when helpful. Use LaTeX for math.")) +
        history.mapNotNull { entry -> when (entry) {
            is PrivateUser -> if (entry.imageRequest) null else PromptMessage("user", entry.text, entry.files.mapNotNull { files[it.id] })
            is PrivateAssistant -> entry.answer.takeIf { it.image == null && (it.content.isNotBlank() || source != null && it.source == source && it.replay.isNotEmpty()) }?.let {
                PromptMessage("assistant", it.content, replay = it.replay.takeIf { _ -> source != null && it.source == source }.orEmpty())
            }
        } }

/** A private session never uses Room, agent tools, profile memory, or persistent chat storage. */
internal class PrivateChatViewModel(application: Application) : AndroidViewModel(application) {
    private val api = ProviderApi()
    private val vault = ProviderKeyVault()
    private val root = File(application.cacheDir, "private-chat")
    private val processRoot = File(root, processToken)
    private var directory: File? = null
    private var store: AttachmentStore? = null
    @Volatile private var session: String? = null
    private var generation: Job? = null
    private var importer: Job? = null
    private var nextId = 1L
    private val mutableEntries = MutableStateFlow<List<PrivateEntry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    private val mutableDraft = MutableStateFlow("")
    val draft = mutableDraft.asStateFlow()
    private val mutableFiles = MutableStateFlow<List<StoredAttachment>>(emptyList())
    val files = mutableFiles.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableImporting = MutableStateFlow(false)
    val importing = mutableImporting.asStateFlow()
    private val mutableActive = MutableStateFlow(false)
    val active = mutableActive.asStateFlow()
    private val mutableLive = MutableStateFlow<PrivateAnswer?>(null)
    val live = mutableLive.asStateFlow()
    private val mutableNotice = MutableStateFlow<WorkspaceNotice?>(null)
    val notice = mutableNotice.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            root.listFiles()?.filter { it.name != processToken }?.forEach { it.deleteRecursively() }
        }
    }

    fun start() {
        if (session != null) return
        val id = UUID.randomUUID().toString()
        val folder = File(processRoot, id)
        if (!folder.mkdirs() && !folder.isDirectory) { mutableNotice.value = WorkspaceNotice.SAVE_FAILED; return }
        session = id
        directory = folder
        store = AttachmentStore(getApplication<Application>(), folder)
        mutableEntries.value = emptyList(); mutableFiles.value = emptyList(); mutableDraft.value = ""
        mutableActive.value = true; mutableBusy.value = false; mutableLive.value = null; mutableImporting.value = false
        nextId = 1L
    }

    fun updateDraft(value: String) { if (session != null) mutableDraft.value = value }
    fun dismissNotice() { mutableNotice.value = null }

    fun addAttachments(uris: List<Uri>) {
        val id = session ?: return
        val storage = store ?: return
        if (mutableImporting.value || uris.isEmpty()) return
        mutableImporting.value = true
        importer = viewModelScope.launch {
            try {
                for (uri in uris.take(16)) {
                    val file = withContext(NonCancellable + Dispatchers.IO) { storage.import(uri, draftKey = "private") }
                    if (session != id) { withContext(Dispatchers.IO) { storage.delete(file.path) }; break }
                    mutableFiles.value = mutableFiles.value + file
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (session == id) mutableNotice.value = WorkspaceNotice.ATTACHMENT_FAILED }
            finally { if (session == id) mutableImporting.value = false }
        }
    }

    fun removeAttachment(id: String) {
        val file = mutableFiles.value.firstOrNull { it.id == id } ?: return
        val storage = store ?: return
        mutableFiles.value = mutableFiles.value.filterNot { it.id == id }
        viewModelScope.launch(Dispatchers.IO) { runCatching { storage.delete(file.path) } }
    }

    fun stageImage(path: String) {
        val folder = directory ?: return
        val id = session ?: return
        if (mutableImporting.value || mutableBusy.value) return
        mutableImporting.value = true
        importer = viewModelScope.launch {
            var copied: File? = null
            try {
                val file = withContext(NonCancellable + Dispatchers.IO) {
                    val original = File(path).canonicalFile
                    require(original.parentFile == folder.canonicalFile && original.isFile && original.length() <= AttachmentStore.MAX_BYTES)
                    File(folder, "${UUID.randomUUID()}.${original.extension}").also { target -> copied = target; original.copyTo(target) }
                }
                if (session == id) mutableFiles.value += StoredAttachment(name = "AnyChat-image.${file.extension}", mime = imageMime(file.extension),
                    size = file.length(), path = file.absolutePath, kind = "image", draftKey = "private")
                else withContext(Dispatchers.IO) { file.delete() }
            } catch (cancelled: CancellationException) { withContext(NonCancellable + Dispatchers.IO) { copied?.delete() }; throw cancelled }
            catch (_: Exception) { withContext(Dispatchers.IO) { copied?.delete() }; if (session == id) mutableNotice.value = WorkspaceNotice.ATTACHMENT_FAILED }
            finally { if (session == id) mutableImporting.value = false }
        }
    }

    fun send(provider: ProviderConfig?, image: Boolean, size: String, freshImage: Boolean = false): Boolean {
        val config = provider ?: return false
        val storage = store ?: return false
        val prompt = mutableDraft.value.trim()
        val attachments = mutableFiles.value
        if (mutableBusy.value || mutableImporting.value || (prompt.isBlank() && attachments.isEmpty())) return false
        if (image && (prompt.isBlank() || attachments.size > 4 || attachments.any { it.kind != "image" } || !config.wireFormat.supportsImageGeneration)) {
            mutableNotice.value = WorkspaceNotice.IMAGE_MODE_ATTACHMENT_ERROR; return false
        }
        if (!image && config.model.isBlank()) return false
        if (attachments.sumOf { if (image) it.size else storage.requestCost(it, config) } > AttachmentStore.MAX_REQUEST_BYTES) {
            mutableNotice.value = WorkspaceNotice.ATTACHMENT_TOO_LARGE; return false
        }
        val reference = if (image && !freshImage && attachments.isEmpty()) {
            mutableEntries.value.asReversed().firstNotNullOfOrNull { entry ->
                (entry as? PrivateAssistant)?.answer?.takeIf { it.status == "complete" }?.image
            }
        } else null
        val user = PrivateUser(nextId++, prompt, attachments, image, size, reference)
        val answer = PrivateAssistant(nextId++, listOf(PrivateAnswer(model = if (image) config.imageModel else config.model)), 0)
        mutableEntries.value += listOf(user, answer)
        mutableDraft.value = ""; mutableFiles.value = emptyList()
        generate(config, user, answer)
        return true
    }

    fun retry(id: Long, provider: ProviderConfig?) {
        val config = provider ?: return
        if (mutableBusy.value) return
        val entries = mutableEntries.value
        val answer = entries.lastOrNull() as? PrivateAssistant ?: return
        if (answer.id != id) return
        val user = entries.getOrNull(entries.lastIndex - 1) as? PrivateUser ?: return
        if (user.imageRequest && !config.wireFormat.supportsImageGeneration || !user.imageRequest && config.model.isBlank()) return
        val next = answer.copy(answers = answer.answers + PrivateAnswer(model = if (user.imageRequest) config.imageModel else config.model), selected = answer.answers.size)
        mutableEntries.value = entries.dropLast(1) + next
        generate(config, user, next)
    }

    fun switchVariant(id: Long, delta: Int) {
        if (mutableBusy.value) return
        val entries = mutableEntries.value
        val assistant = entries.lastOrNull() as? PrivateAssistant ?: return
        if (assistant.id != id) return
        mutableEntries.value = entries.dropLast(1) + assistant.copy(selected = (assistant.selected + delta).coerceIn(assistant.answers.indices))
    }

    fun editUser(id: Long, text: String, provider: ProviderConfig?) {
        val config = provider ?: return
        if (mutableBusy.value) return
        val index = mutableEntries.value.indexOfFirst { it.id == id && it is PrivateUser }
        if (index < 0) return
        val original = mutableEntries.value[index] as PrivateUser
        val prompt = text.trim()
        if (prompt.isBlank() && original.files.isEmpty() || original.imageRequest && prompt.isBlank()) return
        if (original.imageRequest && !config.wireFormat.supportsImageGeneration || !original.imageRequest && config.model.isBlank()) return
        val user = original.copy(text = prompt)
        val answer = PrivateAssistant(nextId++, listOf(PrivateAnswer(model = if (user.imageRequest) config.imageModel else config.model)), 0)
        mutableEntries.value = mutableEntries.value.take(index) + listOf(user, answer)
        generate(config, user, answer)
    }

    private fun generate(config: ProviderConfig, user: PrivateUser, assistant: PrivateAssistant) {
        val id = session ?: return
        val storage = store ?: return
        val folder = directory ?: return
        val history = mutableEntries.value.dropLast(1)
        mutableBusy.value = true
        mutableLive.value = assistant.answer
        generation = viewModelScope.launch {
            var result = assistant.answer
            val text = StringBuilder()
            val reasoning = StringBuilder()
            val replay = ReasoningReplay(config.wireFormat)
            var usage = TokenUsage()
            var status = "complete"
            try {
                val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
                if (user.imageRequest) {
                    val references = user.files.map { File(it.path) to it.mime }.ifEmpty {
                        user.imageReference?.let { File(it).canonicalFile }?.let { file ->
                            require(file.parentFile == folder.canonicalFile)
                            listOf(file to imageMime(file.extension))
                        }.orEmpty()
                    }
                    val generated = if (references.isEmpty()) api.generateImage(config, key, user.text, user.imageSize)
                        else api.editImage(config, key, user.text, user.imageSize, references)
                    result = withContext(NonCancellable + Dispatchers.IO) {
                        result.copy(image = persistImage(folder, generated.bytes), model = generated.model ?: result.model)
                    }
                    usage = generated.usage
                    text.append(generated.text)
                } else {
                    val messages = withContext(Dispatchers.IO) {
                        val prepared = mutableMapOf<String, com.anychat.app.nativeui.network.PromptAttachment>()
                        var budget = AttachmentStore.MAX_REQUEST_BYTES
                        history.filterIsInstance<PrivateUser>().filterNot { it.imageRequest }.asReversed().forEach { item -> item.files.forEach { file ->
                            val cost = storage.requestCost(file, config)
                            prepared[file.id] = if (cost <= budget) {
                                budget -= cost; storage.prompt(file, config)
                            } else storage.metadata(file, "File contents omitted due to the attachment budget.")
                        } }
                        privateTextHistory(history, prepared, contextSource(config))
                    }
                    val bounded = withContext(Dispatchers.Default) { boundPromptHistory(messages, contextByteBudget(config.contextLimit, null)) }
                    result = result.copy(contextTrimmed = bounded.trimmed)
                    var published = 0L
                    val toolCalls = api.chat(config, key, addTrimmedContextNotice(bounded.messages, bounded.trimmed)) { update ->
                        usage = usage.merge(update.usage)
                        replay.accept(update.replay)
                        val remaining = 512 * 1024 - text.length - reasoning.length
                        if (update.text.length + update.thinking.length > remaining) throw ProviderFailure(detail = "Response exceeds size limit")
                        text.append(update.text); reasoning.append(update.thinking)
                        val now = SystemClock.elapsedRealtime()
                        if ((published == 0L || now - published >= 16) && session == id) {
                            mutableLive.value = result.copy(content = text.toString(), reasoning = reasoning.toString(), usage = usage, source = contextSource(config))
                            published = now
                        }
                    }
                    if (toolCalls.isNotEmpty() || text.isBlank() && reasoning.isBlank()) throw ProviderFailure(detail = "Empty or unsupported response")
                }
            } catch (cancelled: CancellationException) { status = "stopped"; throw cancelled }
            catch (failure: ProviderFailure) { status = "failed"; result = result.copy(error = "${failure.status?.toString() ?: if (failure.detail.isBlank()) "network" else "other"}|${failure.detail.take(320)}") }
            catch (_: Exception) { status = "failed"; result = result.copy(error = "other|") }
            finally {
                if (session == id) {
                    val finished = result.copy(content = text.toString(), reasoning = reasoning.toString(), usage = usage, status = status,
                        source = if (!user.imageRequest) contextSource(config) else null,
                        replay = if (!user.imageRequest && status == "complete") replay.snapshot() else emptyList())
                    val updated = assistant.answers.toMutableList().apply { set(assistant.selected, finished) }
                    mutableEntries.value = mutableEntries.value.dropLast(1) + assistant.copy(answers = updated)
                    mutableLive.value = null; mutableBusy.value = false
                }
            }
        }
    }

    fun stop() { generation?.cancel() }

    fun saveImage(path: String, uri: Uri) {
        val folder = directory ?: return
        viewModelScope.launch {
            mutableNotice.value = try {
                withContext(Dispatchers.IO) {
                    val file = File(path).canonicalFile
                    require(file.parentFile == folder.canonicalFile && file.isFile)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
                        ?: error("Cannot open destination")
                }
                WorkspaceNotice.IMAGE_SAVED
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { WorkspaceNotice.SAVE_FAILED }
        }
    }

    fun end() {
        val folder = directory ?: return
        val running = generation
        val copying = importer
        session = null; directory = null; store = null; mutableActive.value = false
        running?.cancel(); copying?.cancel()
        mutableEntries.value = emptyList(); mutableDraft.value = ""; mutableFiles.value = emptyList()
        mutableLive.value = null; mutableBusy.value = false; mutableImporting.value = false
        viewModelScope.launch(Dispatchers.IO + NonCancellable) { running?.join(); copying?.join(); folder.deleteRecursively() }
    }

    override fun onCleared() {
        generation?.cancel(); importer?.cancel(); directory?.deleteRecursively()
        super.onCleared()
    }

    private fun persistImage(folder: File, bytes: ByteArray): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..16384 && bounds.outHeight in 1..16384)
        val extension = when (bounds.outMimeType) { "image/jpeg" -> "jpg"; "image/webp" -> "webp"; "image/png" -> "png"; else -> error("Unsupported image") }
        return File(folder, "${UUID.randomUUID()}.$extension").also { it.writeBytes(bytes) }.absolutePath
    }

    private fun imageMime(extension: String): String = when (extension) { "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; else -> "image/png" }
    companion object { private val processToken = UUID.randomUUID().toString() }
}
