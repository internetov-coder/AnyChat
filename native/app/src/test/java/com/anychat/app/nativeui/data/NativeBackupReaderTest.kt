package com.anychat.app.nativeui.data

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class NativeBackupReaderTest {
    private val gson = Gson()
    private val hash = backupHash("QUJD")

    private fun fixture(): JsonObject {
        val project = ChatProject("project", "Project", "Use local docs")
        val profile = AssistantProfile("profile", "Assistant", memoryEnabled = true)
        val chat = Conversation(id = "chat", title = "A conversation", providerId = null, model = "model", projectId = project.id, profileId = profile.id)
        val turn = Turn(id = 1, conversationId = chat.id, role = "assistant", content = "Answer", variantCount = 2, variantIndex = 1)
        val file = StoredAttachment(id = "file", name = "notes.txt", mime = "text/plain", size = 3, path = "", kind = "text", projectId = project.id)
        return gson.toJsonTree(mapOf("format" to NATIVE_BACKUP_FORMAT, "version" to 1,
            "projects" to listOf(project), "profiles" to listOf(profile),
            "memories" to listOf(ProfileMemoryEntry(profileId = profile.id, title = "Topic", normalizedTitle = "topic", content = "Kotlin")),
            "conversations" to listOf(chat), "turns" to listOf(BackupTurn(turn, null,
                listOf(BackupVariant(AnswerVariant.from(turn.copy(variantIndex = 0, content = "Old answer")), null)), emptyList())),
            "attachments" to listOf(BackupAttachment(file, hash)), "skills" to emptyList<Any>(), "blobs" to listOf(mapOf("hash" to hash, "data" to "QUJD")))).asJsonObject
    }

    private fun pack(root: JsonObject): ByteArray = ByteArrayOutputStream().also { output ->
        GZIPOutputStream(output).use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
    }.toByteArray()

    @Test fun readsNativeArchiveWithProfileMemoryAndVariants() {
        val bytes = pack(fixture())
        assertEquals(NATIVE_BACKUP_FORMAT, NativeBackupReader.detect(bytes.inputStream()))
        val payloads = linkedMapOf<String, String>()
        val archive = NativeBackupReader.read(bytes.inputStream(), LegacyPayloadSink { key, data -> payloads[key] = data })
        assertEquals("Kotlin", archive.memories.single().content)
        assertTrue(archive.profiles.single().memoryEnabled)
        assertNull(archive.profiles.single().badgeShape)
        assertNull(archive.profiles.single().badgeTone)
        assertEquals("Old answer", archive.turns.single().variants.single().value.content)
        assertEquals("project", archive.attachments.single().value.projectId)
        assertFalse(archive.conversations.single().archived)
        assertNull(archive.conversations.single().trashedAt)
        assertEquals(mapOf(hash to "QUJD"), payloads)
        assertEquals(archive.digest, NativeBackupReader.read(bytes.inputStream(), LegacyPayloadSink { _, _ -> }).digest)
    }

    @Test fun retainsProfileAppearanceInNativeBackups() {
        val root = fixture()
        root.getAsJsonArray("profiles")[0].asJsonObject.apply {
            addProperty("badgeShape", "TILE")
            addProperty("badgeTone", "TERTIARY")
        }
        val profile = NativeBackupReader.read(pack(root).inputStream(), LegacyPayloadSink { _, _ -> }).profiles.single()
        assertEquals("TILE", profile.badgeShape)
        assertEquals("TERTIARY", profile.badgeTone)
    }

    @Test fun preservesArchiveAndTrashStateInNativeBackups() {
        val root = fixture()
        root.getAsJsonArray("conversations")[0].asJsonObject.apply {
            addProperty("archived", true)
            addProperty("trashedAt", 1234L)
        }
        val chat = NativeBackupReader.read(pack(root).inputStream(), LegacyPayloadSink { _, _ -> }).conversations.single()
        assertTrue(chat.archived)
        assertEquals(1234L, chat.trashedAt)
    }

    @Test fun usageRecordsAreOptionalAndDeduplicatedByStableIdentity() {
        val old = NativeBackupReader.read(pack(fixture()).inputStream(), LegacyPayloadSink { _, _ -> })
        assertTrue(old.usage.isEmpty())
        val record = UsageRecord(id = "event-id", providerId = "provider", providerName = "Example", model = "model",
            inputTokens = 100, outputTokens = 20, reasoningTokens = null, cachedTokens = 10)
        val fresh = fixture().apply { add("usage", gson.toJsonTree(listOf(record))) }
        assertEquals(record, NativeBackupReader.read(pack(fresh).inputStream(), LegacyPayloadSink { _, _ -> }).usage.single())
        val duplicate = fresh.apply { getAsJsonArray("usage").add(getAsJsonArray("usage")[0]) }
        assertThrows(BackupFormatException::class.java) { NativeBackupReader.read(pack(duplicate).inputStream(), LegacyPayloadSink { _, _ -> }) }
    }

    @Test fun rejectsDanglingOrCorruptPayloads() {
        val missing = fixture().apply { add("blobs", JsonArray()) }
        assertThrows(BackupFormatException::class.java) { NativeBackupReader.read(pack(missing).inputStream(), LegacyPayloadSink { _, _ -> }) }
        val corrupt = fixture().apply { getAsJsonArray("blobs")[0].asJsonObject.addProperty("data", "REVG") }
        assertThrows(BackupFormatException::class.java) { NativeBackupReader.read(pack(corrupt).inputStream(), LegacyPayloadSink { _, _ -> }) }
    }

    @Test fun rejectsCrossChatAndDuplicateTurnIds() {
        val wrong = fixture().apply { getAsJsonArray("turns")[0].asJsonObject.getAsJsonObject("value").addProperty("conversationId", "missing") }
        assertThrows(BackupFormatException::class.java) { NativeBackupReader.read(pack(wrong).inputStream(), LegacyPayloadSink { _, _ -> }) }
        val duplicate = fixture().apply { getAsJsonArray("turns").add(getAsJsonArray("turns")[0]) }
        assertThrows(BackupFormatException::class.java) { NativeBackupReader.read(pack(duplicate).inputStream(), LegacyPayloadSink { _, _ -> }) }
    }
}
