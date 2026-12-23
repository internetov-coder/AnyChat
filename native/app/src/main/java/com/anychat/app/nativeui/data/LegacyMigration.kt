package com.anychat.app.nativeui.data

import androidx.room.withTransaction
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

internal data class LegacyMigrationResult(val conversations: Int, val missingAttachments: Int = 0, val duplicate: Boolean = false)

/** Imports a validated backup into normal, editable conversations. */
internal class LegacyMigration(private val database: ConversationDatabase, private val store: AttachmentStore) {
    private val dao = database.dao()

    suspend fun import(input: InputStream): LegacyMigrationResult = withContext(Dispatchers.IO) {
        val runId = UUID.randomUUID().toString()
        val staged = linkedMapOf<String, File>()
        val localText = arrayListOf<File>()
        val coroutine = currentCoroutineContext()
        try {
            // Remove interrupted imports' unused payloads without touching ordinary attachments.
            val referenced = dao.legacyAttachmentPaths().toHashSet()
            for (file in store.legacyFiles()) {
                coroutine.ensureActive()
                if (file.absolutePath !in referenced) file.delete()
            }
            val snapshot = input.use {
                LegacyBackupReader().read(it, LegacyPayloadSink { hash, payload ->
                    coroutine.ensureActive()
                    if (hash !in staged) staged[hash] = store.stageLegacyPayload(payload, runId, hash)
                })
            }
            var missing = 0
            fun stable(kind: String, id: Long): String = UUID.nameUUIDFromBytes("${snapshot.digest}:$kind:$id".toByteArray(Charsets.UTF_8)).toString()
            fun textAttachment(text: String, name: String, turnId: Long? = null, projectId: String? = null): StoredAttachment {
                val file = store.stageLegacyText(text, runId).also { localText.add(it) }
                return store.legacyAttachment(file, name, "text/plain", turnId, projectId)
            }
            suspend fun attachments(items: List<LegacyAttachment>, turnId: Long? = null, projectId: String? = null) {
                for (item in items) {
                    coroutine.ensureActive()
                    val file = item.payloadHash?.let(staged::get)
                    if (file != null) {
                        dao.insertAttachment(store.legacyAttachment(file, item.name, item.mime, turnId, projectId))
                    } else {
                        missing++
                        item.documentText?.takeIf { it.isNotBlank() }?.let { text ->
                            dao.insertAttachment(textAttachment(text, item.name + ".txt", turnId, projectId))
                        }
                    }
                }
            }
            val result = database.withTransaction {
                dao.importedArchive(snapshot.digest)?.let { return@withTransaction LegacyMigrationResult(it.conversations, duplicate = true) }
                val projects = snapshot.projects.associate { project ->
                    val id = stable("project", project.id)
                    dao.saveProject(ChatProject(id, project.name, project.instructions, preferredModel = project.modelId))
                    project.id to id
                }
                for (document in snapshot.documents) {
                    val id = projects.getValue(document.projectId)
                    if (document.content.isNotBlank()) dao.insertAttachment(textAttachment(document.content, document.name + ".txt", projectId = id))
                    attachments(document.attachments, projectId = id)
                }
                val projectById = snapshot.projects.associateBy { it.id }
                val gson = Gson()
                val byChat = snapshot.branches.groupBy { it.chatId }
                val byBranch = snapshot.messages.groupBy { it.branchId }
                val conversationIds = hashMapOf<Long, String>()
                val messageIds = hashMapOf<Long, Long>()
                val branchByMessage = snapshot.messages.associate { it.id to it.branchId }
                val conversations = arrayListOf<Pair<LegacyBranch?, Conversation>>()
                for (chat in snapshot.chats) {
                    coroutine.ensureActive()
                    val branches = byChat[chat.id].orEmpty()
                    val activeId = chat.activeBranchId ?: branches.firstOrNull { it.forkedFromMessageId == null }?.id ?: branches.firstOrNull()?.id
                    val profile = chat.systemPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
                        stable("profile", chat.id).also { dao.saveProfile(AssistantProfile(it, chat.title, prompt)) }
                    }
                    val projectModel = chat.projectId?.let(projectById::get)?.modelId
                    val allBranches: List<LegacyBranch?> = if (branches.isEmpty()) listOf(null) else branches
                    for (branch in allBranches) {
                        val branchMessages = branch?.let { byBranch[it.id] }.orEmpty().sortedBy { it.id }
                        val isActive = branch == null || branch.id == activeId
                        val id = if (isActive) stable("chat", chat.id) else stable("branch", branch!!.id)
                        if (branch != null) conversationIds[branch.id] = id
                        val metadata = gson.toJson(mapOf(
                            "archive" to snapshot.digest, "chatId" to chat.id, "branchId" to branch?.id,
                            "branchName" to branch?.name, "active" to isActive, "createdAt" to chat.createdAt,
                            "branchCreatedAt" to branch?.createdAt, "forkedFromMessageId" to branch?.forkedFromMessageId,
                            "usageInput" to chat.usageInput, "usageOutput" to chat.usageOutput,
                            "usageThinking" to chat.usageThinking, "usageCacheRead" to chat.usageCacheRead,
                            "projectModel" to projectModel,
                        ))
                        val conversation = Conversation(id = id,
                            title = if (isActive) chat.title else "${chat.title} · ${branch!!.name}",
                            updatedAt = if (isActive) chat.lastUserAt else branchMessages.lastOrNull { it.role == "user" }?.createdAt ?: branch?.createdAt ?: chat.lastUserAt,
                            providerId = null, model = branchMessages.lastOrNull { it.role == "assistant" }?.model ?: projectModel,
                            projectId = chat.projectId?.let(projects::get), profileId = profile, legacyMetadata = metadata)
                        dao.saveConversation(conversation)
                        conversations.add(branch to conversation)
                        for (message in branchMessages) {
                            coroutine.ensureActive()
                            require(message.role in setOf("user", "assistant", "tool", "system")) { "Unsupported message role" }
                            val error = message.errorType?.let { type -> "$type|${message.errorDetails.orEmpty()}" }
                            val turn = dao.insertTurn(Turn(conversationId = id, role = message.role, content = message.content,
                                reasoning = message.reasoning.orEmpty(), status = if (error == null) "complete" else "failed",
                                model = message.model, reasoningTokens = message.reasoningTokens?.coerceAtLeast(0) ?: 0,
                                error = error, createdAt = message.createdAt))
                            messageIds[message.id] = turn
                            attachments(message.attachments, turnId = turn)
                        }
                    }
                }
                for ((branch, conversation) in conversations) {
                    val origin = branch?.forkedFromMessageId ?: continue
                    val parent = branchByMessage[origin]?.let(conversationIds::get)?.takeUnless { it == conversation.id }
                    if (parent != null) dao.saveConversation(conversation.copy(parentId = parent, forkedFromTurnId = messageIds[origin]))
                }
                dao.recordImport(LegacyImportRecord(snapshot.digest, System.currentTimeMillis(), conversations.size))
                LegacyMigrationResult(conversations.size, missing)
            }
            result
        } finally {
            // Room rolls back on failure; keep files referenced by committed rows even if cancellation
            // arrives immediately after commit, and discard unused or duplicate payloads.
            withContext(NonCancellable + Dispatchers.IO) {
                val referenced = dao.legacyAttachmentPaths().toHashSet()
                for (file in staged.values + localText) {
                    if (file.absolutePath !in referenced) file.delete()
                }
            }
        }
    }
}
