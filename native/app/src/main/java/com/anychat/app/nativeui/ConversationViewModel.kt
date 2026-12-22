package com.anychat.app.nativeui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.anychat.app.nativeui.data.Conversation
import com.anychat.app.nativeui.data.AnswerVariant
import com.anychat.app.nativeui.data.ConversationDatabase
import com.anychat.app.nativeui.data.ProviderConfig
import com.anychat.app.nativeui.data.ProviderFormat
import com.anychat.app.nativeui.data.ProviderKeyVault
import com.anychat.app.nativeui.data.Turn
import com.anychat.app.nativeui.network.CatalogModel
import com.anychat.app.nativeui.network.PromptMessage
import com.anychat.app.nativeui.network.ProviderApi
import com.anychat.app.nativeui.network.ProviderFailure
import com.anychat.app.nativeui.network.StreamUpdate
import com.anychat.app.nativeui.network.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class CatalogState(val loading: Boolean = false, val models: List<CatalogModel> = emptyList(), val failed: Boolean = false)
enum class WorkspaceNotice { PROVIDER_SAVED, INVALID_PROVIDER, PROVIDER_DELETED, IMAGE_SAVED, SAVE_FAILED }
data class LiveTurn(val id: Long, val text: String = "", val reasoning: String = "", val usage: TokenUsage = TokenUsage())

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModel(application: Application) : AndroidViewModel(application) {
    private val db = ConversationDatabase.open(application)
    private val dao = db.dao()
    private val vault = ProviderKeyVault()
    private val api = ProviderApi()
    private val prefs = application.getSharedPreferences("native_workspace", Application.MODE_PRIVATE)
    val providers = dao.observeProviders().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val conversations = dao.observeConversations().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val selected = MutableStateFlow(prefs.getString("conversation", null))
    val conversationId = selected.asStateFlow()
    private val selectedProvider = MutableStateFlow(prefs.getString("provider", null))
    val providerId = selectedProvider.asStateFlow()
    val provider = combine(providers, selectedProvider) { items, id -> items.firstOrNull { it.id == id } ?: items.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val pageSize = MutableStateFlow(80)

    val turns = combine(selected, pageSize) { id, limit -> id to limit }.flatMapLatest { (id, limit) ->
        if (id == null) flowOf(emptyList()) else dao.observeTurns(id, limit)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val loadedPageSize = pageSize.asStateFlow()

    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableLive = MutableStateFlow<LiveTurn?>(null)
    val live = mutableLive.asStateFlow()
    private val mutableCatalog = MutableStateFlow(CatalogState())
    val catalog = mutableCatalog.asStateFlow()
    private val mutableNotice = MutableStateFlow<WorkspaceNotice?>(null)
    val notice = mutableNotice.asStateFlow()
    private var generation: Job? = null
    private var catalogJob: Job? = null

    init {
        viewModelScope.launch { dao.recoverInterruptedTurns() }
    }

    fun openChat(id: String?) {
        if (mutableBusy.value) return
        pageSize.value = 80
        selected.value = id
        prefs.edit().putString("conversation", id).apply()
        if (id != null) viewModelScope.launch {
            dao.conversation(id)?.providerId?.let { saved ->
                if (selected.value == id && dao.provider(saved) != null) selectProvider(saved)
            }
        }
    }

    fun selectProvider(id: String) {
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
                        model = config.model.trim(), userAgent = config.userAgent.trim(), encryptedKey = secret,
                    ).also { dao.saveProvider(it) }
                }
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
            dao.deleteProvider(id)
            if (selectedProvider.value == id) {
                selectedProvider.value = null
                prefs.edit().remove("provider").apply()
            }
            mutableNotice.value = WorkspaceNotice.PROVIDER_DELETED
        }
    }

    fun setModel(id: String) {
        val config = provider.value ?: return
        if (id.isBlank()) return
        viewModelScope.launch {
            val capability = mutableCatalog.value.models.firstOrNull { it.id == id }?.reasoningSupport
            val current = dao.provider(config.id) ?: return@launch
            dao.saveProvider(current.copy(
                model = id.trim(), reasoningSupported = capability,
                reasoningEffort = if (current.model == id && capability != false) current.reasoningEffort else "",
            ))
        }
    }

    fun setEffort(effort: String) {
        val config = provider.value ?: return
        viewModelScope.launch {
            val current = dao.provider(config.id) ?: return@launch
            if (current.reasoningSupported != false) dao.saveProvider(current.copy(reasoningEffort = effort))
        }
    }

    fun loadModels() {
        val config = provider.value ?: return
        catalogJob?.cancel()
        catalogJob = viewModelScope.launch {
            mutableCatalog.value = CatalogState(loading = true)
            try {
                val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
                val found = api.models(config, key)
                if (provider.value?.id == config.id) mutableCatalog.value = CatalogState(models = found)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (provider.value?.id == config.id) mutableCatalog.value = CatalogState(failed = true)
            }
        }
    }

    fun loadOlder() {
        pageSize.value += 80
    }

    fun send(input: String, image: Boolean, size: String): Boolean {
        val config = provider.value ?: return false
        val prompt = input.trim()
        if (prompt.isBlank() || config.model.isBlank() || mutableBusy.value) return false
        if (image && config.wireFormat !in listOf(ProviderFormat.OPENAI, ProviderFormat.RESPONSES)) return false
        mutableBusy.value = true
        generation = viewModelScope.launch {
            try {
                val conversation = selected.value?.let { dao.conversation(it) } ?: Conversation(
                    title = prompt.replace(Regex("\\s+"), " ").take(60),
                    providerId = config.id, model = config.model,
                )
                val assistant = db.withTransaction {
                    dao.saveConversation(conversation.copy(updatedAt = System.currentTimeMillis(), providerId = config.id, model = config.model))
                    dao.insertTurn(Turn(conversationId = conversation.id, role = "user", content = prompt, imageRequest = image, imageSize = size))
                    val pending = Turn(conversationId = conversation.id, role = "assistant", status = "streaming", model = config.model, imageRequest = image, imageSize = size)
                    pending.copy(id = dao.insertTurn(pending))
                }
                selected.value = conversation.id
                prefs.edit().putString("conversation", conversation.id).apply()
                generate(assistant, config, prompt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            } finally {
                withContext(NonCancellable) { runCatching { dao.recoverInterruptedTurns() } }
            }
        }.also { job ->
            job.invokeOnCompletion {
                mutableLive.value = null
                mutableBusy.value = false
            }
        }
        return true
    }

    fun retry(turnId: Long) {
        val config = provider.value ?: return
        if (mutableBusy.value || config.model.isBlank()) return
        mutableBusy.value = true
        generation = viewModelScope.launch {
            try {
                val id = selected.value ?: return@launch
                val history = dao.turns(id)
                val old = history.lastOrNull()?.takeIf { it.id == turnId && it.role == "assistant" } ?: return@launch
                val prompt = history.getOrNull(history.lastIndex - 1)?.takeIf { it.role == "user" }?.content ?: return@launch
                if (old.imageRequest && config.wireFormat !in listOf(ProviderFormat.OPENAI, ProviderFormat.RESPONSES)) return@launch
                val pending = db.withTransaction {
                    dao.saveVariant(AnswerVariant.from(old))
                    val next = old.copy(content = "", reasoning = "", imagePath = null, status = "streaming", model = config.model,
                        inputTokens = 0, outputTokens = 0, reasoningTokens = 0, cachedTokens = 0, error = null,
                        variantIndex = old.variantCount, variantCount = old.variantCount + 1)
                    dao.updateTurn(next)
                    next
                }
                generate(pending, config, prompt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableNotice.value = WorkspaceNotice.SAVE_FAILED
            } finally {
                withContext(NonCancellable) { runCatching { dao.recoverInterruptedTurns() } }
            }
        }.also { job ->
            job.invokeOnCompletion {
                mutableLive.value = null
                mutableBusy.value = false
            }
        }
    }

    private suspend fun generate(pending: Turn, config: ProviderConfig, prompt: String) {
        val collector = ResponseCollector(pending.id, mutableLive)
        var result = pending
        var status = "complete"
        try {
            val key = withContext(Dispatchers.IO) { vault.decrypt(config.encryptedKey) }
            if (pending.imageRequest) {
                val bytes = api.generateImage(config, key, prompt, pending.imageSize)
                withContext(NonCancellable + Dispatchers.IO) {
                    result = result.copy(imagePath = persistImage(bytes))
                }
            } else {
                val history = dao.turns(pending.conversationId)
                    .filter { it.id < pending.id && !it.imageRequest && (it.role == "user" || it.content.isNotBlank()) }
                    .map { PromptMessage(it.role, it.content) }
                api.chat(config, key, history, collector::accept)
                if (collector.snapshot().text.isBlank() && collector.snapshot().reasoning.isBlank()) throw ProviderFailure(detail = "Empty response")
            }
        } catch (cancelled: CancellationException) {
            status = "stopped"
            throw cancelled
        } catch (failure: ProviderFailure) {
            status = "failed"
            val code = failure.status?.toString() ?: if (failure.detail.isBlank()) "network" else "other"
            result = result.copy(error = "$code|${failure.detail.take(320)}")
        } catch (_: Exception) {
            status = "failed"
            result = result.copy(error = "other|")
        } finally {
            val snapshot = collector.snapshot()
            result = result.copy(
                content = snapshot.text, reasoning = snapshot.reasoning, status = status,
                inputTokens = snapshot.usage.input ?: 0, outputTokens = snapshot.usage.output ?: 0,
                reasoningTokens = snapshot.usage.reasoning ?: 0, cachedTokens = snapshot.usage.cached ?: 0,
            )
            withContext(NonCancellable) {
                db.withTransaction {
                    dao.updateTurn(result)
                    if (result.variantCount > 1) dao.saveVariant(AnswerVariant.from(result))
                }
            }
        }
    }

    fun stop() { generation?.cancel() }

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

    fun removeConversation(id: String) {
        if (mutableBusy.value) return
        viewModelScope.launch {
            val files = (dao.turns(id).mapNotNull { it.imagePath } + dao.variantImages(id)).distinct()
            dao.deleteConversation(id)
            withContext(Dispatchers.IO) { files.forEach { File(it).delete() } }
            if (selected.value == id) openChat(null)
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

    private class ResponseCollector(private val id: Long, private val flow: MutableStateFlow<LiveTurn?>) {
        private val text = StringBuilder()
        private val reasoning = StringBuilder()
        private var usage = TokenUsage()
        private var lastPublish = 0L

        @Synchronized fun accept(update: StreamUpdate) {
            usage = usage.merge(update.usage)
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
            if (now - lastPublish >= 35) {
                flow.value = snapshot()
                lastPublish = now
            }
        }

        @Synchronized fun snapshot() = LiveTurn(id, text.toString(), reasoning.toString(), usage)
    }
}
