package com.anychat.app.nativeui.data

import androidx.room.withTransaction
import com.anychat.app.nativeui.agent.AgentDao
import com.anychat.app.nativeui.agent.ToolOutcome
import com.anychat.app.nativeui.agent.calls
import com.anychat.app.nativeui.agent.results
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

internal class NativeBackupRestore(private val db: ConversationDatabase, private val agents: AgentDao, private val store: AttachmentStore) {
    private val dao = db.dao()

    suspend fun restore(input: InputStream, selection: Set<BackupSection> = BackupSection.entries.toSet(), expectedDigest: String? = null): LegacyMigrationResult = withContext(Dispatchers.IO) {
        require(selection.isNotEmpty())
        val coroutine = currentCoroutineContext()
        val runId = UUID.randomUUID().toString()
        val payloads = linkedMapOf<String, File>()
        val images = linkedMapOf<BackupImage, File>()
        val videos = linkedMapOf<BackupImage, File>()
        val insertedSkills = arrayListOf<String>()
        val insertedConversations = arrayListOf<String>()
        var digest: String? = null
        try {
            val referenced = dao.legacyAttachmentPaths().toHashSet()
            for (file in store.legacyFiles()) if (file.absolutePath !in referenced) file.delete()
            for (file in store.restoredImages()) if (dao.imageReferences(file.absolutePath) == 0 && dao.videoReferences(file.absolutePath) == 0) file.delete()
            val original = input.use { source -> NativeBackupReader.read(source, LegacyPayloadSink { hash, data ->
                coroutine.ensureActive()
                payloads[hash] = store.stageLegacyPayload(data, runId, hash)
            }) }
            require(expectedDigest == null || original.digest == expectedDigest) { "Backup changed after preview" }
            val archive = original.copy(
                projects = original.projects.takeIf { BackupSection.PROJECTS in selection }.orEmpty(),
                folders = original.folders.takeIf { BackupSection.CHATS in selection }.orEmpty(),
                profiles = original.profiles.takeIf { BackupSection.PROFILES in selection }.orEmpty(),
                memories = original.memories.takeIf { BackupSection.PROFILES in selection }.orEmpty(),
                conversations = original.conversations.takeIf { BackupSection.CHATS in selection }.orEmpty(),
                turns = original.turns.takeIf { BackupSection.CHATS in selection }.orEmpty(),
                attachments = original.attachments.filter {
                    when {
                        it.value.projectId != null -> BackupSection.PROJECTS in selection
                        else -> BackupSection.CHATS in selection
                    }
                },
                skills = original.skills.takeIf { BackupSection.SKILLS in selection }.orEmpty(),
                usage = original.usage.takeIf { BackupSection.USAGE in selection }.orEmpty(),
            )
            val importKey = if (selection.size == BackupSection.entries.size) archive.digest else backupHash("${archive.digest}:${selection.sortedBy { it.name }.joinToString()}")
            digest = importKey
            fun id(kind: String, original: String): String = UUID.nameUUIDFromBytes("$importKey:$kind:$original".toByteArray(Charsets.UTF_8)).toString()
            fun image(value: BackupImage?): String? = value?.let { image ->
                images.getOrPut(image) { store.restoreImage(payloads.getValue(image.hash), image.extension) }.absolutePath
            }
            fun video(value: BackupImage?): String? = value?.let { video ->
                videos.getOrPut(video) { store.restoreVideo(payloads.getValue(video.hash), video.extension) }.absolutePath
            }
            val providers = mutableMapOf<String, String?>()
            suspend fun existingProvider(original: String?): String? {
                if (original == null) return null
                if (original !in providers) providers[original] = dao.provider(original)?.id
                return providers[original]
            }
            val gson = Gson()
            val result = db.withTransaction {
                dao.importedArchive(importKey)?.let { return@withTransaction LegacyMigrationResult(it.conversations, duplicate = true) }
                val projects = archive.projects.associate { it.id to id("project", it.id) }
                val folders = archive.folders.associate { it.id to id("folder", it.id) }
                val profiles = archive.profiles.associate { it.id to id("profile", it.id) }
                val conversations = archive.conversations.associate { it.id to id("chat", it.id) }
                val turns = hashMapOf<Long, Long>()
                for (project in archive.projects) dao.saveProject(project.copy(id = projects.getValue(project.id), preferredProviderId = existingProvider(project.preferredProviderId)))
                for (folder in archive.folders) dao.saveFolder(folder.copy(id = folders.getValue(folder.id)))
                for (profile in archive.profiles) {
                    val preferred = existingProvider(profile.preferredProviderId)
                    dao.saveProfile(profile.copy(id = profiles.getValue(profile.id), preferredProviderId = preferred,
                        toolMask = profile.toolMask and 127,
                         temperature = profile.temperature?.takeIf { it.isFinite() && it in 0.0..1.0 },
                         speechVoice = profile.speechVoice?.trim()?.takeIf { it.length in 1..100 },
                        maxOutputTokens = profile.maxOutputTokens?.takeIf { it in 1..262144 }))
                }
                for (record in archive.usage) dao.insertUsage(record)
                for (memory in archive.memories) dao.saveMemory(memory.copy(id = id("memory", memory.id), profileId = profiles.getValue(memory.profileId)))
                for (chat in archive.conversations) {
                    val destination = conversations.getValue(chat.id)
                    dao.saveConversation(chat.copy(id = destination, providerId = existingProvider(chat.providerId),
                        projectId = chat.projectId?.let(projects::get), profileId = chat.profileId?.let(profiles::get),
                         parentId = chat.parentId?.let(conversations::get), forkedFromTurnId = null, folderId = chat.folderId?.let(folders::get)))
                    insertedConversations.add(destination)
                }
                for (entry in archive.turns.sortedBy { it.value.id }) {
                    coroutine.ensureActive()
                    val old = entry.value
                    val destination = conversations.getValue(old.conversationId)
                    val restored = old.copy(id = 0, conversationId = destination, imagePath = image(entry.image), videoPath = video(entry.video),
                        status = if (old.status == "streaming") "stopped" else old.status)
                    val newId = dao.insertTurn(restored)
                    turns[old.id] = newId
                    for (variant in entry.variants) dao.saveVariant(variant.value.copy(turnId = newId, imagePath = image(variant.image),
                        videoPath = video(variant.video), status = if (variant.value.status == "streaming") "stopped" else variant.value.status))
                    for (step in entry.steps) {
                        val calls = step.calls()
                        val outcomes = step.results()
                        val recovered = if (calls.isNotEmpty() && outcomes.isEmpty()) gson.toJson(calls.map {
                            ToolOutcome(it.id, it.name, "Tool invocation interrupted before backup", failed = true)
                        }) else step.resultsJson
                        agents.saveStep(step.copy(conversationId = destination, turnId = newId, resultsJson = recovered))
                    }
                }
                for (chat in archive.conversations) {
                    val source = chat.forkedFromTurnId ?: continue
                    val destination = conversations.getValue(chat.id)
                    val stored = dao.conversation(destination) ?: continue
                    dao.saveConversation(stored.copy(forkedFromTurnId = turns[source]))
                }
                for (entry in archive.attachments) {
                    coroutine.ensureActive()
                    val file = payloads.getValue(entry.hash)
                    val old = entry.value
                    require(file.length() == old.size) { "Attachment size mismatch" }
                    val stored = store.legacyAttachment(file, old.name, old.mime,
                        turnId = old.turnId?.let(turns::getValue), projectId = old.projectId?.let(projects::getValue),
                        draftKey = old.draftKey?.let { if (it == "new") it else conversations.getValue(it) })
                    dao.insertAttachment(stored.copy(id = id("attachment", old.id)))
                }
                val names = agents.allSkills().associateBy { it.name.lowercase(java.util.Locale.ROOT) }.toMutableMap()
                for (skill in archive.skills) {
                    val existing = names[skill.name.lowercase(java.util.Locale.ROOT)]
                    if (existing?.markdown == skill.markdown) continue
                    var name = skill.name
                    var suffix = 2
                    while (name.lowercase(java.util.Locale.ROOT) in names) name = "${skill.name} ($suffix)".also { suffix++ }
                    val restored = skill.copy(id = id("skill", skill.id), name = name)
                    agents.saveSkill(restored)
                    insertedSkills.add(restored.id)
                    names[name.lowercase(java.util.Locale.ROOT)] = restored
                }
                dao.recordImport(LegacyImportRecord(importKey, System.currentTimeMillis(), conversations.size))
                LegacyMigrationResult(conversations.size)
            }
            result
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                val committed = digest?.let { dao.importedArchive(it) } != null
                if (!committed) {
                    insertedConversations.forEach { agents.deleteConversationSteps(it) }
                    insertedSkills.forEach { agents.deleteSkill(it) }
                }
                val referenced = dao.legacyAttachmentPaths().toHashSet()
                for (file in payloads.values) if (file.absolutePath !in referenced) file.delete()
                for (file in images.values) if (dao.imageReferences(file.absolutePath) == 0) file.delete()
                for (file in videos.values) if (dao.videoReferences(file.absolutePath) == 0) file.delete()
            }
        }
    }
}

internal enum class BackupSection { CHATS, PROJECTS, PROFILES, SKILLS, USAGE }

internal fun NativeArchive.sectionCounts(): Map<BackupSection, Int> = mapOf(
    BackupSection.CHATS to (conversations.size + folders.size + attachments.count { it.value.draftKey == "new" }), BackupSection.PROJECTS to projects.size,
    BackupSection.PROFILES to profiles.size, BackupSection.SKILLS to skills.size, BackupSection.USAGE to usage.size,
)
