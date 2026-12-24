package com.anychat.app.nativeui.data

import androidx.room.withTransaction
import com.anychat.app.nativeui.agent.AgentDao
import com.anychat.app.nativeui.agent.AgentStep
import com.anychat.app.nativeui.agent.Skill
import com.anychat.app.nativeui.agent.calls
import com.anychat.app.nativeui.agent.results
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal const val NATIVE_BACKUP_FORMAT = "anychat-native-backup"
internal const val BACKUP_MAX_BYTES = 96L * 1024 * 1024
private const val MAX_ROWS = 100_000
internal val backupHashPattern = Regex("[a-f0-9]{64}")
internal fun backupHash(data: String): String = MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

internal data class BackupImage(val hash: String, val extension: String)
internal data class BackupVariant(val value: AnswerVariant, val image: BackupImage?, val video: BackupImage? = null)
internal data class BackupTurn(val value: Turn, val image: BackupImage?, val variants: List<BackupVariant>, val steps: List<AgentStep>, val video: BackupImage? = null)
internal data class BackupAttachment(val value: StoredAttachment, val hash: String)
internal data class NativeArchive(
    val digest: String,
    val projects: List<ChatProject>,
    val profiles: List<AssistantProfile>,
    val memories: List<ProfileMemoryEntry>,
    val conversations: List<Conversation>,
    val turns: List<BackupTurn>,
    val attachments: List<BackupAttachment>,
    val skills: List<Skill>,
    val usage: List<UsageRecord> = emptyList(),
    val folders: List<ChatFolder> = emptyList(),
)

/** A portable native workspace archive. Provider and MCP secrets are excluded by construction. */
internal class NativeBackupWriter(private val db: ConversationDatabase, private val agents: AgentDao, private val store: AttachmentStore) {
    private val dao = db.dao()
    private val gson = Gson()

    suspend fun write(output: OutputStream) {
        val coroutine = currentCoroutineContext()
        val payloads = linkedMapOf<String, File>()
        val seenPaths = hashMapOf<String, String>()
        fun addPayload(file: File): String = seenPaths.getOrPut(file.absolutePath) {
            coroutine.ensureActive()
            require(file.isFile && file.length() <= AttachmentStore.MAX_BYTES)
            val hash = backupHash(file.readBytes().toByteString().base64())
            payloads.putIfAbsent(hash, file)
            hash
        }
        fun image(path: String?): BackupImage? = path?.let {
            val file = store.backupImage(it)
            BackupImage(addPayload(file), file.extension.lowercase(Locale.ROOT))
        }
        fun video(path: String?): BackupImage? = path?.let {
            val file = store.backupVideo(it)
            BackupImage(addPayload(file), file.extension.lowercase(Locale.ROOT))
        }
        JsonWriter(OutputStreamWriter(BoundedBackupOutput(GZIPOutputStream(BoundedBackupOutput(output))), Charsets.UTF_8)).use { writer ->
            var metadataChars = 0L
            fun <T : Any> row(value: T) {
                coroutine.ensureActive()
                val serialized = gson.toJson(value)
                metadataChars += serialized.length
                require(metadataChars <= 24L * 1024 * 1024) { "Backup metadata exceeds memory limit" }
                writer.jsonValue(serialized)
            }
            fun <T : Any> array(name: String, items: List<T>) {
                require(items.size <= MAX_ROWS)
                writer.name(name).beginArray(); items.forEach { row(it) }; writer.endArray()
            }
            writer.beginObject()
            writer.name("format").value(NATIVE_BACKUP_FORMAT)
            writer.name("version").value(1L)
            db.withTransaction {
                val conversations = dao.backupConversations()
                val profiles = dao.backupProfiles()
                array("projects", dao.backupProjects())
                array("folders", dao.backupFolders())
                array("profiles", profiles)
                writer.name("memories").beginArray()
                var memoryCount = 0
                for (profile in profiles) dao.memories(profile.id).forEach { require(++memoryCount <= MAX_ROWS); row(it) }
                writer.endArray()
                array("conversations", conversations)
                writer.name("turns").beginArray()
                var turnCount = 0
                for (chat in conversations) {
                    val steps = agents.steps(chat.id).groupBy { it.turnId }
                    var after = 0L
                    while (true) {
                        val page = dao.backupTurns(chat.id, after)
                        if (page.isEmpty()) break
                        for (turn in page) {
                            require(++turnCount <= MAX_ROWS)
                            val variants = dao.variants(turn.id).map { variant -> BackupVariant(variant.copy(imagePath = null, videoPath = null), image(variant.imagePath), video(variant.videoPath)) }
                            row(BackupTurn(turn.copy(imagePath = null, videoPath = null), image(turn.imagePath), variants, steps[turn.id].orEmpty(), video(turn.videoPath)))
                        }
                        after = page.last().id
                    }
                }
                writer.endArray()
                writer.name("attachments").beginArray()
                val attachments = dao.backupAttachments()
                require(attachments.size <= MAX_ROWS)
                for (attachment in attachments) {
                    val file = store.backupFile(attachment.path)
                    row(BackupAttachment(attachment.copy(path = "", size = file.length()), addPayload(file)))
                }
                writer.endArray()
                array("skills", agents.allSkills())
                array("usage", dao.backupUsage())
                writer.name("blobs").beginArray()
                require(payloads.size <= MAX_ROWS)
                for ((hash, file) in payloads) {
                    coroutine.ensureActive()
                    val data = file.readBytes().toByteString().base64()
                    check(backupHash(data) == hash) { "Attachment changed during backup" }
                    writer.beginObject().name("hash").value(hash).name("data").value(data).endObject()
                }
                writer.endArray()
            }
            writer.endObject()
        }
    }
}

internal object NativeBackupReader {
    private val gson = Gson()
    private val required = setOf("projects", "profiles", "memories", "conversations", "turns", "attachments", "skills", "blobs")

    fun detect(input: InputStream): String = reader(input).use { json ->
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() == "format") return@use json.nextString()
            json.skipValue()
        }
        throw BackupFormatException("Missing backup format")
    }

    fun read(input: InputStream, sink: LegacyPayloadSink): NativeArchive {
        val digest = MessageDigest.getInstance("SHA-256")
        val projects = arrayListOf<ChatProject>()
        val folders = arrayListOf<ChatFolder>()
        val profiles = arrayListOf<AssistantProfile>()
        val memories = arrayListOf<ProfileMemoryEntry>()
        val conversations = arrayListOf<Conversation>()
        val turns = arrayListOf<BackupTurn>()
        val attachments = arrayListOf<BackupAttachment>()
        val skills = arrayListOf<Skill>()
        val usage = arrayListOf<UsageRecord>()
        val hashes = hashSetOf<String>()
        val sections = hashSetOf<String>()
        var format = ""
        var version = 0
        var metadataChars = 0L
        val decompressed = DigestInputStream(BoundedBackupInput(GZIPInputStream(BoundedBackupInput(input))), digest)
        JsonReader(InputStreamReader(decompressed, Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))).use { json ->
            json.strictness = Strictness.STRICT
            fun <T> rows(type: Class<T>, list: MutableList<T>) {
                readRows(json) { row ->
                    metadataChars += row.toString().length
                    requireBackupNative(metadataChars <= 24L * 1024 * 1024, "Backup metadata exceeds memory limit")
                    list.add(gson.fromJson(row, type))
                }
            }
            json.beginObject()
            while (json.hasNext()) {
                val field = json.nextName()
                requireBackupNative(sections.add(field), "Duplicate archive field")
                when (field) {
                    "format" -> format = json.nextString()
                    "version" -> version = json.nextInt()
                    "projects" -> rows(ChatProject::class.java, projects)
                    "folders" -> rows(ChatFolder::class.java, folders)
                    "profiles" -> rows(AssistantProfile::class.java, profiles)
                    "memories" -> rows(ProfileMemoryEntry::class.java, memories)
                    "conversations" -> rows(Conversation::class.java, conversations)
                    "turns" -> rows(BackupTurn::class.java, turns)
                    "attachments" -> rows(BackupAttachment::class.java, attachments)
                    "skills" -> rows(Skill::class.java, skills)
                    "usage" -> rows(UsageRecord::class.java, usage)
                    "blobs" -> readRows(json) { row ->
                        val hash = row.get("hash")?.asString ?: throw BackupFormatException("Missing blob hash")
                        val data = row.get("data")?.asString ?: throw BackupFormatException("Missing blob data")
                        requireBackupNative(hash.matches(backupHashPattern) && hashes.add(hash) && backupHash(data) == hash, "Invalid blob checksum")
                        sink.store(hash, data)
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
            requireBackupNative(json.peek() == JsonToken.END_DOCUMENT, "Trailing archive data")
        }
        requireBackupNative(format == NATIVE_BACKUP_FORMAT && version == 1 && sections.containsAll(required), "Unsupported native backup")
        val archive = NativeArchive(digest.digest().toByteString().hex(), projects, profiles, memories, conversations, turns, attachments, skills, usage, folders)
        validate(archive, hashes)
        return archive
    }

    private fun reader(input: InputStream) = JsonReader(InputStreamReader(BoundedBackupInput(GZIPInputStream(BoundedBackupInput(input))), Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))).apply {
        strictness = Strictness.STRICT
    }

    private fun readRows(json: JsonReader, block: (JsonObject) -> Unit) {
        json.beginArray()
        var count = 0
        while (json.hasNext()) {
            requireBackupNative(++count <= MAX_ROWS, "Too many archive rows")
            val row = JsonParser.parseReader(json)
            requireBackupNative(row.isJsonObject, "Invalid archive row")
            block(row.asJsonObject)
        }
        json.endArray()
    }

    private fun validate(archive: NativeArchive, hashes: Set<String>) {
        fun <T> unique(values: List<T>, label: String): Set<T> = values.toHashSet().also { requireBackupNative(it.size == values.size, "Duplicate $label") }
        val projects = unique(archive.projects.map { it.id }, "project")
        val folders = unique(archive.folders.map { it.id }, "folder")
        requireBackupNative(archive.folders.all { !it.id.isNullOrBlank() && it.id.length <= 200 && !it.name.isNullOrBlank() && it.name.length <= 80 } &&
            archive.conversations.all { it.folderId == null || it.folderId in folders }, "Invalid folder")
        val profiles = unique(archive.profiles.map { it.id }, "profile")
        val conversations = unique(archive.conversations.map { it.id }, "conversation")
        unique(archive.memories.map { it.id }, "memory")
        unique(archive.memories.map { it.profileId to it.normalizedTitle }, "memory title")
        unique(archive.skills.map { it.id }, "skill")
        unique(archive.usage.map { it.id }, "usage record")
        requireBackupNative(archive.usage.all { record ->
            record.id.length in 1..100 && record.recordedAt in 0..253402300799999L && record.providerId.length in 1..200 &&
                record.providerName.length <= 200 && record.model.length <= 300 &&
                listOf(record.inputTokens, record.outputTokens, record.reasoningTokens, record.cachedTokens).any { it != null } &&
                listOf(record.inputTokens, record.outputTokens, record.reasoningTokens, record.cachedTokens).all { it == null || it in 0..UsageRecord.MAX_COUNTER }
        }, "Invalid usage record")
        val turnIds = unique(archive.turns.map { it.value.id }, "turn")
        unique(archive.attachments.map { it.value.id }, "attachment")
        requireBackupNative(archive.memories.all { it.profileId in profiles && it.title.length in 1..100 && it.content.length in 1..4000 && it.normalizedTitle == MemoryRecall.titleKey(it.title) }, "Invalid memory")
        requireBackupNative(archive.memories.groupingBy { it.profileId }.eachCount().values.all { it <= 256 }, "Too many profile memories")
        requireBackupNative(archive.memories.filter { it.pinned }.groupingBy { it.profileId }.eachCount().values.all { it <= MemoryRecall.PIN_LIMIT }, "Too many pinned memories")
        val referenced = hashSetOf<String>()
        fun media(media: BackupImage?, extensions: Set<String>, label: String) {
            if (media == null) return
            requireBackupNative(media.hash in hashes && media.extension in extensions, "Missing $label payload")
            referenced.add(media.hash)
        }
        fun image(image: BackupImage?) = media(image, setOf("jpg", "jpeg", "png", "webp"), "image")
        fun video(video: BackupImage?) = media(video, setOf("mp4", "webm"), "video")
        for (entry in archive.turns) {
            val turn = entry.value
            requireBackupNative(turn.id > 0 && turn.conversationId in conversations && turn.role in setOf("user", "assistant", "tool", "system") &&
                turn.variantCount in 1..10000 && turn.variantIndex in 0 until turn.variantCount && turn.status in setOf("complete", "failed", "stopped", "streaming"), "Invalid turn")
            image(entry.image)
            video(entry.video)
            unique(entry.variants.map { it.value.variantIndex }, "variant")
            for (variant in entry.variants) {
                requireBackupNative(variant.value.turnId == turn.id && variant.value.variantIndex in 0 until turn.variantCount, "Invalid variant")
                image(variant.image)
                video(variant.video)
            }
            unique(entry.steps.map { it.variantIndex to it.step }, "agent step")
            requireBackupNative(entry.steps.all { it.turnId == turn.id && it.conversationId == turn.conversationId && it.variantIndex in 0 until turn.variantCount && it.step in 0..14 }, "Invalid agent history")
            for (step in entry.steps) {
                val calls = step.calls()
                val results = step.results()
                requireBackupNative(calls.size in 1..12 && calls.all { it.id.isNotBlank() && it.name.isNotBlank() } && calls.map { it.id }.distinct().size == calls.size, "Invalid tool calls")
                requireBackupNative(results.isEmpty() && step.resultsJson.trim() == "[]" ||
                    results.size == calls.size && results.map { it.id }.toSet() == calls.map { it.id }.toSet() && results.all { it.output.length <= 256 * 1024 }, "Invalid tool results")
            }
        }
        for (entry in archive.attachments) {
            val file = entry.value
            val owners = listOf(file.turnId, file.projectId, file.draftKey).count { it != null }
            requireBackupNative(owners == 1 && (file.turnId == null || file.turnId in turnIds) && (file.projectId == null || file.projectId in projects) &&
                (file.draftKey == null || file.draftKey == "new" || file.draftKey in conversations) && file.size in 0..AttachmentStore.MAX_BYTES && entry.hash in hashes, "Invalid attachment")
            referenced.add(entry.hash)
        }
        requireBackupNative(referenced == hashes, "Unreferenced archive payload")
    }
}

private fun requireBackupNative(valid: Boolean, message: String) { if (!valid) throw BackupFormatException(message) }
private class BoundedBackupInput(input: InputStream) : FilterInputStream(input) {
    private var count = 0L
    private fun account(size: Int) { if (size > 0) { count += size; if (count > BACKUP_MAX_BYTES) throw IOException("Backup exceeds size limit") } }
    override fun read(): Int = super.read().also { if (it >= 0) account(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::account)
}
private class BoundedBackupOutput(output: OutputStream) : FilterOutputStream(output) {
    private var count = 0L
    private fun account(size: Int) { count += size; if (count > BACKUP_MAX_BYTES) throw IOException("Backup exceeds size limit") }
    override fun write(b: Int) { account(1); out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { account(len); out.write(b, off, len) }
}
