package com.anychat.app.nativeui.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.zip.GZIPInputStream

data class LegacyChat(
    val id: Long,
    val title: String,
    val projectId: Long?,
    val activeBranchId: Long?,
    val lastUserAt: Long,
    val lastUserMessageId: Long?,
    val usageInput: Long,
    val usageOutput: Long,
    val usageThinking: Long,
    val usageCacheRead: Long?,
)

data class LegacyBranch(
    val id: Long,
    val chatId: Long,
    val name: String,
    val forkedFromMessageId: Long?,
)

data class LegacyMessage(
    val id: Long,
    val chatId: Long,
    val branchId: Long,
    val parentId: Long?,
    val role: String,
    val content: String,
    val reasoning: String?,
    val model: String?,
    val reasoningTokens: Long?,
    val attachmentNames: List<String>,
    val truncated: Boolean,
)

data class LegacyProject(val id: Long, val name: String)

data class LegacySnapshot(
    val digest: String,
    val version: Int,
    val chats: List<LegacyChat>,
    val branches: List<LegacyBranch>,
    val messages: List<LegacyMessage>,
    val projects: List<LegacyProject>,
    val documentCount: Int,
    val attachmentCount: Int,
)

class BackupFormatException(message: String) : IOException(message)

/**
 * Reads an AnyChat archive for the native migration preview.
 * Original attachments and full legacy content remain in the source archive.
 */
class LegacyBackupReader(
    private val maxBytes: Long = 96L * 1024 * 1024,
) {
    fun read(input: InputStream): LegacySnapshot {
        val digest = MessageDigest.getInstance("SHA-256")
        val chats = linkedMapOf<Long, LegacyChat>()
        val branches = linkedMapOf<Long, LegacyBranch>()
        val messages = linkedMapOf<Long, LegacyMessage>()
        val projects = linkedMapOf<Long, LegacyProject>()
        val documents = linkedMapOf<Long, Long>()
        val hashes = hashSetOf<String>()
        val messageReferences = hashSetOf<String>()
        val documentReferences = hashSetOf<String>()
        val sections = hashSetOf<String>()
        var format: String? = null
        var version = 0

        val compressed = LimitedStream(input, maxBytes)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        compressed.use { source ->
            val gzip = GZIPInputStream(object : FilterInputStream(source) {
                override fun close() = Unit
            })
            val decoded = DigestInputStream(LimitedStream(gzip, maxBytes), digest)
            JsonReader(InputStreamReader(decoded, decoder)).use { reader ->
                reader.strictness = Strictness.STRICT
                reader.beginObject()
                while (reader.hasNext()) {
                    val field = reader.nextName()
                    requireBackup(sections.add(field), "Duplicate backup field")
                    when (field) {
                        "format" -> format = reader.nextString()
                        "version" -> version = reader.nextInt()
                        "projects" -> reader.rows { row ->
                            val id = row.id("id")
                            projects.addUnique(id, LegacyProject(id, row.text("name")))
                        }
                        "documents" -> reader.rows { row ->
                            val id = row.id("id")
                            documents.addUnique(id, row.id("projectId"))
                            row.attachments(documentReferences)
                        }
                        "chats" -> reader.rows { row ->
                            val id = row.id("id")
                            chats.addUnique(
                                id,
                                LegacyChat(
                                    id = id,
                                    title = row.text("title"),
                                    projectId = row.number("projectId"),
                                    activeBranchId = row.number("activeBranchId"),
                                    lastUserAt = row.date("lastUserAt") ?: row.date("createdAt") ?: 0,
                                    lastUserMessageId = row.number("lastUserMessageId"),
                                    usageInput = row.number("usageInput") ?: 0,
                                    usageOutput = row.number("usageOutput") ?: 0,
                                    usageThinking = row.number("usageThinking") ?: 0,
                                    usageCacheRead = row.number("usageCacheRead"),
                                ),
                            )
                        }
                        "branches" -> reader.rows { row ->
                            val id = row.id("id")
                            branches.addUnique(
                                id,
                                LegacyBranch(id, row.id("chatId"), row.text("name"), row.number("forkedFromMessageId")),
                            )
                        }
                        "messages" -> reader.rows { row ->
                            val id = row.id("id")
                            val content = row.text("content")
                            val reasoning = row.optionalText("reasoningText")
                            messages.addUnique(
                                id,
                                LegacyMessage(
                                    id = id,
                                    chatId = row.id("chatId"),
                                    branchId = row.id("branchId"),
                                    parentId = row.number("parentId"),
                                    role = row.text("role"),
                                    content = content.take(PREVIEW_TEXT_LIMIT),
                                    reasoning = reasoning?.take(PREVIEW_TEXT_LIMIT),
                                    model = row.optionalText("model"),
                                    reasoningTokens = row.number("reasoningTokens"),
                                    attachmentNames = row.attachments(messageReferences),
                                    truncated = content.length > PREVIEW_TEXT_LIMIT ||
                                        (reasoning?.length ?: 0) > PREVIEW_TEXT_LIMIT,
                                ),
                            )
                        }
                        "blobs" -> reader.rows { row ->
                            val hash = row.text("hash")
                            val payload = row.text("data")
                            requireBackup(hash.matches(HASH_PATTERN), "Invalid attachment hash")
                            requireBackup(hashes.add(hash), "Duplicate attachment blob")
                            val calculated = MessageDigest.getInstance("SHA-256")
                                .digest(payload.toByteArray(Charsets.UTF_8)).hex()
                            requireBackup(calculated == hash, "Attachment checksum mismatch")
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                requireBackup(reader.peek() == JsonToken.END_DOCUMENT, "Trailing archive data")
            }
            // Account for bytes after the gzip member as well as decoder read-ahead.
            val buffer = ByteArray(8192)
            while (source.read(buffer) != -1) {
                // The bounded stream enforces the complete compressed size.
            }
        }
        requireBackup(format == "anychat-backup" && version in 1..2, "Unsupported AnyChat backup")
        requireBackup(sections.containsAll(REQUIRED_ARRAYS), "Missing backup table")
        val allReferences = messageReferences + documentReferences
        // Version 1 only exported blobs referenced by messages.
        val requiredReferences = if (version == 1) messageReferences else allReferences
        requireBackup(hashes.containsAll(requiredReferences) && allReferences.containsAll(hashes),
            "Missing or unreferenced attachments")

        for ((_, projectId) in documents) {
            requireBackup(projects.containsKey(projectId), "Invalid document project")
        }
        for (chat in chats.values) {
            requireBackup(chat.projectId == null || projects.containsKey(chat.projectId), "Invalid chat project")
            requireBackup(
                chat.activeBranchId == null || branches[chat.activeBranchId]?.chatId == chat.id,
                "Invalid active branch",
            )
            requireBackup(
                messages[chat.lastUserMessageId]?.chatId?.let { it == chat.id } ?: true,
                "Invalid last message",
            )
        }
        for (branch in branches.values) {
            requireBackup(chats.containsKey(branch.chatId), "Invalid branch chat")
            requireBackup(
                branch.forkedFromMessageId == null || messages[branch.forkedFromMessageId]?.chatId == branch.chatId,
                "Invalid branch origin",
            )
        }
        for (message in messages.values) {
            requireBackup(branches[message.branchId]?.chatId == message.chatId, "Invalid message branch")
            requireBackup(
                message.parentId == null ||
                    (messages[message.parentId]?.chatId == message.chatId &&
                        messages[message.parentId]?.branchId == message.branchId),
                "Invalid parent message",
            )
        }
        return LegacySnapshot(
            digest.digest().hex(),
            version,
            chats.values.toList(),
            branches.values.toList(),
            messages.values.toList(),
            projects.values.toList(),
            documents.size,
            hashes.size,
        )
    }

    private fun JsonReader.rows(read: (JsonObject) -> Unit) {
        beginArray()
        var count = 0
        while (hasNext()) {
            requireBackup(++count <= 100_000, "Too many backup rows")
            val item = JsonParser.parseReader(this)
            requireBackup(item.isJsonObject, "Invalid backup row")
            read(item.asJsonObject)
        }
        endArray()
    }

    private fun JsonObject.id(name: String): Long =
        number(name)?.takeIf { it > 0 } ?: throw BackupFormatException("Invalid row ID")

    private fun JsonObject.number(name: String): Long? {
        val value = get(name) ?: return null
        if (value.isJsonNull) return null
        requireBackup(value.isJsonPrimitive && value.asJsonPrimitive.isNumber, "Invalid numeric field")
        return value.asString.toLongOrNull() ?: throw BackupFormatException("Invalid number")
    }

    private fun JsonObject.optionalText(name: String): String? {
        val value = get(name) ?: return null
        if (value.isJsonNull) return null
        requireBackup(value.isJsonPrimitive && value.asJsonPrimitive.isString, "Invalid text field")
        return value.asString
    }

    private fun JsonObject.text(name: String): String =
        optionalText(name) ?: throw BackupFormatException("Missing text field")

    private fun JsonObject.date(name: String): Long? {
        val value = get(name) ?: return null
        if (value.isJsonNull) return null
        return if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
            number(name)
        } else {
            try {
                // Drift JSON primarily stores epoch milliseconds. Accept old ISO strings too.
                val text = optionalText(name) ?: return null
                parseLegacyDate(text)
            } catch (_: Exception) {
                throw BackupFormatException("Invalid timestamp")
            }
        }
    }

    private fun JsonObject.attachments(refs: MutableSet<String>): List<String> {
        val source = optionalText("attachments") ?: return emptyList()
        val list = try {
            JsonParser.parseString(source)
        } catch (_: com.google.gson.JsonParseException) {
            return emptyList()
        }
        if (!list.isJsonArray) return emptyList()
        return list.asJsonArray.mapNotNull { item ->
            if (!item.isJsonObject) return@mapNotNull null
            val row = item.asJsonObject
            row.get("ref")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.let {
                requireBackup(it.matches(HASH_PATTERN), "Invalid attachment reference")
                refs.add(it)
            }
            row.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.take(1024)
        }
    }

    private fun <T> MutableMap<Long, T>.addUnique(id: Long, row: T) {
        requireBackup(putIfAbsent(id, row) == null, "Duplicate backup ID")
    }

    companion object {
        const val PREVIEW_TEXT_LIMIT = 128 * 1024
        private val HASH_PATTERN = Regex("[a-f0-9]{64}")
        private val REQUIRED_ARRAYS = setOf("projects", "documents", "chats", "branches", "messages", "blobs")
    }
}

private fun requireBackup(value: Boolean, message: String) {
    if (!value) throw BackupFormatException(message)
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun parseLegacyDate(value: String): Long = try {
    Instant.parse(value).toEpochMilli()
} catch (_: DateTimeParseException) {
    LocalDateTime.parse(value).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

private class LimitedStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    private var total = 0L

    override fun read(): Int = super.read().also { if (it >= 0) account(1) }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        super.read(buffer, offset, length).also { if (it > 0) account(it) }

    private fun account(bytes: Int) {
        total += bytes
        requireBackup(total <= limit, "Backup exceeds size limit")
    }
}
