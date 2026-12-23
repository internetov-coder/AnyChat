package com.anychat.app.nativeui.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import com.google.gson.JsonParser
import com.google.gson.JsonArray
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class LegacyBackupReaderTest {
    private val hash = "d9cae0dbdbf078b2020e2abe5fcd74bc1edba83c35f6b8a86d638ed9b8d3d1f9"
    private val fixture = """
        {
          "format": "anychat-backup",
          "version": 2,
          "projects": [{"id": 1, "name": "Example"}],
          "documents": [{"id": 2, "projectId": 1, "name": "File", "content": ""}],
          "chats": [{"id": 3, "title": "Sample chat", "projectId": 1, "activeBranchId": 4,
            "lastUserAt": 1700000000000, "lastUserMessageId": 5,
            "usageInput": 100, "usageOutput": 50, "usageThinking": 20, "usageCacheRead": 10}],
          "branches": [{"id": 4, "chatId": 3, "name": "main"},
            {"id": 7, "chatId": 3, "name": "retry", "forkedFromMessageId": 5}],
          "messages": [
            {"id": 5, "chatId": 3, "branchId": 4, "role": "user", "content": "Hello",
              "attachments": "[{\"name\":\"file.txt\",\"mime\":\"text/plain\",\"ref\":\"$hash\",\"length\":4}]"},
            {"id": 6, "chatId": 3, "branchId": 4, "parentId": 5, "role": "assistant",
              "content": "Hi", "reasoningText": "Example reasoning", "reasoningTokens": 20, "model": "example"}
          ],
          "blobs": [{"hash": "$hash", "data": "QUJD"}]
        }
    """.trimIndent()

    @Test fun importsChatBranchesUsageAndAttachmentNames() {
        val archive = read()
        assertEquals(2, archive.version)
        assertEquals(1, archive.documentCount)
        assertEquals(1, archive.attachmentCount)
        val chat = archive.chats.single()
        assertEquals(4L, chat.activeBranchId)
        assertEquals(1700000000000L, chat.lastUserAt)
        assertEquals(20L, chat.usageThinking)
        assertEquals(10L, chat.usageCacheRead)
        assertEquals(2, archive.branches.size)
        assertEquals(listOf("file.txt"), archive.messages.first().attachmentNames)
        assertEquals("Example reasoning", archive.messages.last().reasoning)
        assertEquals(20L, archive.messages.last().reasoningTokens)
        assertEquals(5L, archive.messages.last().parentId)
    }

    @Test fun acceptsVersionOneAndIsoDates() {
        val archive = read(fixture.replace("\"version\": 2", "\"version\": 1")
            .replace("1700000000000", "\"2023-11-14T22:13:20Z\""))
        assertEquals(1, archive.version)
        assertEquals(1700000000000L, archive.chats.single().lastUserAt)
    }

    @Test fun acceptsLegacyLocalTimestamp() {
        val timestamp = "2023-11-14T22:13:20.000"
        val expected = LocalDateTime.parse(timestamp).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val archive = read(fixture.replace("1700000000000", "\"$timestamp\""))
        assertEquals(expected, archive.chats.single().lastUserAt)
    }

    @Test fun acceptsVersionOneDocumentReferenceWithoutBlob() {
        val root = JsonParser.parseString(fixture).asJsonObject
        root.addProperty("version", 1)
        val metadata = root.getAsJsonArray("messages")[0].asJsonObject.remove("attachments")
        root.getAsJsonArray("documents")[0].asJsonObject.add("attachments", metadata)
        root.add("blobs", JsonArray())
        val archive = read(root.toString())
        assertEquals(0, archive.attachmentCount)
        assertEquals(1, archive.documentCount)
    }

    @Test fun verifiesDocumentOnlyBlobInVersionTwo() {
        val root = JsonParser.parseString(fixture).asJsonObject
        val metadata = root.getAsJsonArray("messages")[0].asJsonObject.remove("attachments")
        root.getAsJsonArray("documents")[0].asJsonObject.add("attachments", metadata)
        assertEquals(1, read(root.toString()).attachmentCount)
        root.add("blobs", JsonArray())
        assertThrows(BackupFormatException::class.java) { read(root.toString()) }
    }

    @Test fun toleratesMalformedLegacyAttachmentMetadata() {
        val root = JsonParser.parseString(fixture).asJsonObject
        root.getAsJsonArray("messages")[0].asJsonObject.addProperty("attachments", "{invalid")
        root.add("blobs", JsonArray())
        assertTrue(read(root.toString()).messages.first().attachmentNames.isEmpty())
    }

    @Test fun digestIsStableForSameArchive() {
        val bytes = zip(fixture)
        assertEquals(
            LegacyBackupReader().read(bytes.inputStream()).digest,
            LegacyBackupReader().read(bytes.inputStream()).digest,
        )
    }

    @Test fun sameDecodedArchiveHasSameDigestAcrossGzipHeaders() {
        val bytes = zip(fixture)
        val repacked = bytes.copyOf()
        repacked[4] = 1 // A different gzip modification timestamp.
        assertEquals(
            LegacyBackupReader().read(bytes.inputStream()).digest,
            LegacyBackupReader().read(repacked.inputStream()).digest,
        )
    }

    @Test fun rejectsCompressedInputOverLimitEvenAfterGzipMember() {
        val bytes = zip(fixture) + ByteArray(4096)
        assertThrows(java.io.IOException::class.java) {
            LegacyBackupReader(maxBytes = 3000).read(bytes.inputStream())
        }
    }

    @Test fun rejectsInvalidAttachmentChecksum() {
        assertThrows(BackupFormatException::class.java) { read(fixture.replace("QUJD", "QUJE")) }
    }

    @Test fun rejectsMissingAttachment() {
        assertThrows(BackupFormatException::class.java) {
            read(fixture.replace("""{"hash": "$hash", "data": "QUJD"}""", ""))
        }
    }

    @Test fun rejectsDuplicateId() {
        assertThrows(BackupFormatException::class.java) {
            read(fixture.replace("\"id\": 6", "\"id\": 5"))
        }
    }

    @Test fun rejectsCrossBranchParent() {
        assertThrows(BackupFormatException::class.java) {
            read(fixture.replace("\"branchId\": 4, \"parentId\": 5", "\"branchId\": 7, \"parentId\": 5"))
        }
    }

    @Test fun rejectsExcessiveDecodedSize() {
        assertThrows(BackupFormatException::class.java) {
            LegacyBackupReader(maxBytes = 512).read(zip(fixture).inputStream())
        }
    }

    @Test fun rejectsNonGzip() {
        assertThrows(java.io.IOException::class.java) {
            LegacyBackupReader().read(fixture.byteInputStream())
        }
    }

    @Test fun boundsExtremelyLongMessages() {
        val archive = read(fixture.replace("\"Hi\"", "\""+ "a".repeat(LegacyBackupReader.PREVIEW_TEXT_LIMIT + 1) + "\""))
        assertEquals(LegacyBackupReader.PREVIEW_TEXT_LIMIT, archive.messages.last().content.length)
        assertTrue(archive.messages.last().truncated)
    }

    @Test fun fullImportPreservesCompleteTextAndStreamsBlob() {
        val root = JsonParser.parseString(fixture).asJsonObject
        root.getAsJsonArray("chats")[0].asJsonObject.addProperty("systemPrompt", "Personal instructions")
        root.getAsJsonArray("documents")[0].asJsonObject.addProperty("content", "Project reference")
        val longText = "z".repeat(LegacyBackupReader.PREVIEW_TEXT_LIMIT + 7)
        root.getAsJsonArray("messages")[1].asJsonObject.addProperty("content", longText)
        val blobs = linkedMapOf<String, String>()
        val archive = LegacyBackupReader().read(zip(root.toString()).inputStream(), LegacyPayloadSink { key, value -> blobs[key] = value })
        assertEquals(longText, archive.messages.last().content)
        assertTrue(!archive.messages.last().truncated)
        assertEquals("Personal instructions", archive.chats.single().systemPrompt)
        assertEquals("Project reference", archive.documents.single().content)
        assertEquals(hash, archive.messages.first().attachments.single().payloadHash)
        assertEquals(mapOf(hash to "QUJD"), blobs)
    }

    @Test fun fullImportAcceptsInlineAttachmentAndRejectsMalformedMetadata() {
        val root = JsonParser.parseString(fixture).asJsonObject
        root.getAsJsonArray("messages")[0].asJsonObject.addProperty("attachments", """[{"name":"inline.txt","mime":"text/plain","data":"QUJD"}]""")
        root.add("blobs", JsonArray())
        val payloads = linkedMapOf<String, String>()
        val sink = LegacyPayloadSink { key, value -> payloads[key] = value }
        val archive = LegacyBackupReader().read(zip(root.toString()).inputStream(), sink)
        assertEquals("inline.txt", archive.messages.first().attachments.single().name)
        assertEquals(mapOf(hash to "QUJD"), payloads)
        root.getAsJsonArray("messages")[0].asJsonObject.addProperty("attachments", "broken")
        assertThrows(BackupFormatException::class.java) { LegacyBackupReader().read(zip(root.toString()).inputStream(), sink) }
    }

    private fun read(source: String = fixture) = LegacyBackupReader().read(zip(source).inputStream())

    private fun zip(source: String): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(source.toByteArray(Charsets.UTF_8)) }
        return output.toByteArray()
    }
}
