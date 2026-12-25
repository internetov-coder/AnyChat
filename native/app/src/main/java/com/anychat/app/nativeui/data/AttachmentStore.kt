package com.anychat.app.nativeui.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.anychat.app.nativeui.network.PromptAttachment
import okio.ByteString.Companion.toByteString
import okio.ByteString.Companion.decodeBase64
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.UUID

enum class AttachmentProblem { TOO_LARGE, UNSUPPORTED, READ_FAILED }
class AttachmentException(val problem: AttachmentProblem) : IOException(problem.name)

class AttachmentStore(private val context: Context, privateDirectory: File? = null) {
    private val directory = (privateDirectory ?: File(context.filesDir, "attachments")).apply { mkdirs() }

    fun import(uri: Uri, draftKey: String? = null, projectId: String? = null): StoredAttachment {
        require((draftKey != null) != (projectId != null))
        val resolver = context.contentResolver
        var label = "attachment"
        var sizeHint: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) label = cursor.getString(nameIndex).take(240)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) sizeHint = cursor.getLong(sizeIndex)
            }
        }
        if ((sizeHint ?: 0) > MAX_BYTES) throw AttachmentException(AttachmentProblem.TOO_LARGE)
        val extension = label.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{1,12}")) }.orEmpty()
        val mime = resolver.getType(uri)?.takeUnless { it.isBlank() || it == "application/octet-stream" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
        val destination = File(directory, UUID.randomUUID().toString() + if (extension.isBlank()) "" else ".$extension")
        var total = 0L
        try {
            val input = resolver.openInputStream(uri) ?: throw AttachmentException(AttachmentProblem.READ_FAILED)
            input.use { source ->
                destination.outputStream().buffered().use { target ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BYTES) throw AttachmentException(AttachmentProblem.TOO_LARGE)
                        target.write(buffer, 0, count)
                    }
                }
            }
            val kind = when {
                mime.startsWith("image/") -> "image"
                mime.startsWith("audio/") -> "audio"
                mime.startsWith("video/") -> "video"
                mime == "application/pdf" || extension == "pdf" -> "pdf"
                isText(destination) -> "text"
                else -> "binary"
            }
            return StoredAttachment(name = label, mime = if (kind == "pdf") "application/pdf" else mime, size = total,
                path = destination.absolutePath, kind = kind, draftKey = draftKey, projectId = projectId)
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        }
    }

    fun importLocal(source: File, draftKey: String? = null, projectId: String? = null): StoredAttachment {
        require(source.isFile && source.canRead()) { "File is not readable" }
        require(source.length() <= MAX_BYTES) { "File is too large" }
        val label = source.name.take(240).ifBlank { "attachment" }
        val extension = label.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{1,12}")) }.orEmpty()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        val destination = File(directory, UUID.randomUUID().toString() + if (extension.isBlank()) "" else ".$extension")
        try {
            source.inputStream().buffered().use { input ->
                destination.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            val kind = when {
                mime.startsWith("image/") -> "image"
                mime.startsWith("audio/") -> "audio"
                mime.startsWith("video/") -> "video"
                mime == "application/pdf" || extension == "pdf" -> "pdf"
                isText(destination) -> "text"
                else -> "binary"
            }
            return StoredAttachment(name = label, mime = if (kind == "pdf") "application/pdf" else mime,
                size = destination.length(), path = destination.absolutePath, kind = kind,
                draftKey = draftKey, projectId = projectId)
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        }
    }

    internal fun stageLegacyPayload(payload: String, runId: String, hash: String): File {
        require(runId.matches(Regex("[a-f0-9-]{36}")) && hash.matches(Regex("[a-f0-9]{64}")))
        if (payload.length.toLong() > (MAX_BYTES * 4 / 3 + 4)) throw AttachmentException(AttachmentProblem.TOO_LARGE)
        val data = payload.decodeBase64() ?: throw AttachmentException(AttachmentProblem.READ_FAILED)
        if (data.size > MAX_BYTES) throw AttachmentException(AttachmentProblem.TOO_LARGE)
        val target = File(directory, "legacy-$runId-$hash.blob")
        try { target.outputStream().use { data.write(it) }; return target }
        catch (failure: Exception) { target.delete(); throw failure }
    }

    internal fun stageLegacyText(text: String, runId: String): File {
        require(runId.matches(Regex("[a-f0-9-]{36}")))
        val data = text.toByteArray(Charsets.UTF_8)
        if (data.size > MAX_BYTES) throw AttachmentException(AttachmentProblem.TOO_LARGE)
        val target = File(directory, "legacy-$runId-${UUID.randomUUID()}.txt")
        try { target.writeBytes(data); return target }
        catch (failure: Exception) { target.delete(); throw failure }
    }

    internal fun legacyAttachment(file: File, name: String, mime: String, turnId: Long? = null, projectId: String? = null, draftKey: String? = null): StoredAttachment {
        require(listOf(turnId, projectId, draftKey).count { it != null } == 1 && ownedFile(file.path).isFile)
        val normalizedMime = mime.lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")) }
            ?: "application/octet-stream"
        val kind = when {
            normalizedMime.startsWith("image/") -> "image"
            normalizedMime.startsWith("audio/") -> "audio"
            normalizedMime.startsWith("video/") -> "video"
            normalizedMime == "application/pdf" || name.endsWith(".pdf", true) -> "pdf"
            isText(file) -> "text"
            else -> "binary"
        }
        return StoredAttachment(name = name.take(240).ifBlank { "attachment" },
            mime = if (kind == "pdf") "application/pdf" else normalizedMime, size = file.length(),
            path = file.absolutePath, kind = kind, turnId = turnId, projectId = projectId, draftKey = draftKey)
    }

    internal fun legacyFiles(): List<File> = directory.listFiles { file -> file.isFile && file.name.startsWith("legacy-") }?.toList().orEmpty()

    internal fun backupFile(path: String): File = ownedFile(path).also { require(it.isFile && it.length() <= MAX_BYTES) }

    internal fun backupImage(path: String): File = File(path).canonicalFile.also {
        require(it.parentFile == File(context.filesDir, "generated").canonicalFile && it.isFile && it.length() <= MAX_BYTES)
    }

    internal fun backupVideo(path: String): File = File(path).canonicalFile.also {
        require(it.parentFile == File(context.filesDir, "generated").canonicalFile && it.isFile && it.length() <= MAX_VIDEO_BYTES)
    }

    internal fun restoreImage(source: File, extension: String): File {
        require(extension in setOf("jpg", "jpeg", "png", "webp") && ownedFile(source.path).isFile)
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(source.path, options)
        require(options.outWidth in 1..16384 && options.outHeight in 1..16384) { "Invalid backup image" }
        val directory = File(context.filesDir, "generated").apply { mkdirs() }
        val target = File(directory, "restored-${UUID.randomUUID()}.$extension")
        try { source.copyTo(target, false); return target }
        catch (failure: Exception) { target.delete(); throw failure }
    }

    internal fun restoreVideo(source: File, extension: String): File {
        require(extension in setOf("mp4", "webm") && ownedFile(source.path).isFile && source.length() <= MAX_VIDEO_BYTES)
        val directory = File(context.filesDir, "generated").apply { mkdirs() }
        val target = File(directory, "restored-${UUID.randomUUID()}.$extension")
        try { source.copyTo(target, false); return target }
        catch (failure: Exception) { target.delete(); throw failure }
    }

    internal fun restoredImages(): List<File> = File(context.filesDir, "generated")
        .listFiles { file -> file.isFile && file.name.startsWith("restored-") }?.toList().orEmpty()

    fun copyGeneratedImage(path: String, draftKey: String): StoredAttachment {
        val source = File(path).canonicalFile
        require(source.parentFile == File(context.filesDir, "generated").canonicalFile)
        require(source.isFile && source.length() <= MAX_BYTES)
        val extension = source.extension.lowercase(Locale.ROOT)
        val mime = when (extension) { "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; else -> error("Invalid image") }
        val target = File(directory, UUID.randomUUID().toString() + ".$extension")
        try {
            source.copyTo(target, false)
            return StoredAttachment(name = "AnyChat-image.$extension", mime = mime, size = target.length(), path = target.absolutePath,
                kind = "image", draftKey = draftKey)
        } catch (failure: Exception) { target.delete(); throw failure }
    }

    fun prompt(attachment: StoredAttachment, provider: ProviderConfig): PromptAttachment {
        val file = ownedFile(attachment.path)
        if (!file.isFile || file.length() > MAX_BYTES) throw AttachmentException(AttachmentProblem.READ_FAILED)
        if (attachment.kind == "binary") {
            val extracted = runCatching { ArchiveText.read(file, attachment.name) }.getOrNull()
            return if (extracted != null) PromptAttachment(attachment.name, "text/plain", "text", text = extracted)
                else metadata(attachment, "Binary contents are retained locally; this file format has no supported model payload.")
        }
        if (!supportsPayload(attachment, provider)) return metadata(attachment, "This provider cannot receive the original media format.")
        val bytes = file.readBytes()
        return if (attachment.kind == "text") PromptAttachment(attachment.name, attachment.mime, attachment.kind, text = decodeText(bytes))
        else PromptAttachment(attachment.name, attachment.mime, attachment.kind, data = bytes.toByteString().base64())
    }

    fun metadata(attachment: StoredAttachment, reason: String): PromptAttachment = PromptAttachment(attachment.name, "text/plain", "text",
        text = "File: ${attachment.name.replace('\n', ' ')} (${attachment.mime}, ${attachment.size} bytes). $reason")

    fun requestCost(attachment: StoredAttachment, provider: ProviderConfig): Long = when {
        attachment.kind == "binary" && ArchiveText.recognized(attachment.name) -> ArchiveText.MAX_BYTES.toLong()
        !supportsPayload(attachment, provider) -> 512L
        else -> attachment.size
    }

    fun delete(path: String) { ownedFile(path).delete() }

    private fun ownedFile(path: String): File {
        val file = File(path).canonicalFile
        require(file.parentFile == directory.canonicalFile)
        return file
    }

    private fun isText(file: File): Boolean {
        if (file.length() == 0L) return true
        return try {
            val sample = file.inputStream().use { it.readNBytesCompat(4096) }
            val utf16 = sample.size >= 2 && ((sample[0] == 0xff.toByte() && sample[1] == 0xfe.toByte()) ||
                (sample[0] == 0xfe.toByte() && sample[1] == 0xff.toByte()))
            if (!utf16 && sample.any { it == 0.toByte() }) false
            else {
                // Checking the complete file also handles UTF-8 sequences split at the sample boundary.
                decodeText(file.readBytes())
                true
            }
        } catch (_: Exception) { false }
    }

    private fun decodeText(bytes: ByteArray): String = try {
        val charset = if (bytes.size >= 2 && ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
            (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))) Charsets.UTF_16 else Charsets.UTF_8
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: Exception) {
        throw AttachmentException(AttachmentProblem.UNSUPPORTED)
    }

    private fun java.io.InputStream.readNBytesCompat(count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < buffer.size) {
            val n = read(buffer, offset, buffer.size - offset)
            if (n < 0) break
            offset += n
        }
        return buffer.copyOf(offset)
    }

    companion object {
        fun supportsPayload(attachment: StoredAttachment, provider: ProviderConfig): Boolean {
            val inputs = provider.declaredInputs
            if (inputs != null && attachment.kind in setOf("image", "audio", "video", "pdf") && attachment.kind !in inputs &&
                !(attachment.kind == "pdf" && "image" in inputs)) return false
            return supportsPayload(attachment, provider.wireFormat)
        }

        fun supportsPayload(attachment: StoredAttachment, format: ProviderFormat): Boolean = when (attachment.kind) {
            "text", "image", "pdf" -> true
            "audio" -> format == ProviderFormat.GEMINI || (format == ProviderFormat.OPENAI && attachment.mime in listOf("audio/wav", "audio/x-wav", "audio/mpeg", "audio/mp3"))
            "video" -> format == ProviderFormat.GEMINI || format == ProviderFormat.OPENAI
            else -> false
        }

        const val MAX_BYTES = 20L * 1024 * 1024
        const val MAX_VIDEO_BYTES = 128L * 1024 * 1024
        const val MAX_REQUEST_BYTES = 24L * 1024 * 1024
    }
}
