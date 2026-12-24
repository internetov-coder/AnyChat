package com.anychat.app.nativeui.agent

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

internal class WorkspaceFiles(private val context: Context, uri: String) {
    private val root = DocumentFile.fromTreeUri(context, Uri.parse(uri)) ?: error("Workspace unavailable")
    private val gson = Gson()
    private val resolver = context.contentResolver

    private fun segments(path: String): List<String> {
        if (path.isBlank() || path == ".") return emptyList()
        require(path.length <= 512 && !path.startsWith("/") && !path.contains('\\'))
        return path.split('/').also { parts ->
            require(parts.size <= 20 && parts.all { it.isNotBlank() && it != "." && it != ".." && it.length <= 128 && it.none(Char::isISOControl) })
        }
    }

    private fun resolve(parts: List<String>): DocumentFile = parts.fold(root) { parent, name ->
        require(parent.isDirectory)
        parent.findFile(name) ?: throw IOException("File not found")
    }

    suspend fun list(path: String): String = withContext(Dispatchers.IO) {
        val directory = resolve(segments(path))
        require(directory.isDirectory)
        gson.toJson(directory.listFiles().take(100).map {
            mapOf("name" to it.name, "directory" to it.isDirectory, "size" to it.length())
        })
    }

    suspend fun read(path: String): String = withContext(Dispatchers.IO) {
        decodeText(readDocument(resolve(segments(path))))
    }

    suspend fun beforeWrite(path: String, content: String): String? = withContext(Dispatchers.IO) {
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_WRITE)
        val parts = segments(path)
        require(parts.isNotEmpty())
        val parent = resolve(parts.dropLast(1))
        val existing = parent.findFile(parts.last())
        existing?.let { decodeText(readDocument(it)) }
    }

    suspend fun write(path: String, content: String, expected: String?): String = withContext(NonCancellable + Dispatchers.IO) {
        val data = content.toByteArray(Charsets.UTF_8)
        require(data.size <= MAX_WRITE)
        val parts = segments(path)
        require(parts.isNotEmpty())
        val parent = resolve(parts.dropLast(1))
        val old = parent.findFile(parts.last())
        val original = old?.let(::readDocument)
        require(original?.let(::decodeText) == expected) { "File changed before approval" }
        val target = old ?: parent.createFile("application/octet-stream", parts.last()) ?: error("Cannot create file")
        if (old == null && target.name != parts.last()) {
            target.delete()
            error("Provider changed the requested file name")
        }
        try {
            resolver.openOutputStream(target.uri, "wt")?.use { it.write(data) } ?: error("No output stream")
            require(readDocument(target).contentEquals(data)) { "Write verification failed" }
        } catch (failure: Exception) {
            if (old == null) target.delete()
            else if (original != null) runCatching { resolver.openOutputStream(old.uri, "wt")?.use { it.write(original) } }
            throw failure
        }
        "Saved $path (${data.size} bytes)"
    }

    suspend fun textOrNull(path: String): String? = withContext(Dispatchers.IO) {
        val file = resolve(segments(path)).takeIf { it.isFile } ?: return@withContext null
        runCatching { decodeText(readDocument(file)) }.getOrNull()
    }

    suspend fun restore(path: String, expectedCurrent: String?, target: String?): String = withContext(NonCancellable + Dispatchers.IO) {
        val parts = segments(path)
        require(parts.isNotEmpty())
        val parent = resolve(parts.dropLast(1))
        val existing = parent.findFile(parts.last())
        if (existing != null && existing.isDirectory) error("Path is a directory")
        val current = existing?.let { decodeText(readDocument(it)) }
        require(current == expectedCurrent) { "File changed since this revision" }
        if (target == null) {
            require(existing != null) { "File is already absent" }
            require(existing.delete()) { "Deletion failed" }
            "Removed $path"
        } else {
            val data = target.toByteArray(Charsets.UTF_8)
            require(data.size <= MAX_WRITE)
            val file = existing ?: parent.createFile("application/octet-stream", parts.last()) ?: error("Cannot create file")
            if (existing == null && file.name != parts.last()) {
                file.delete()
                error("Provider changed the requested file name")
            }
            try {
                resolver.openOutputStream(file.uri, "wt")?.use { it.write(data) } ?: error("No output stream")
                require(readDocument(file).contentEquals(data)) { "Write verification failed" }
            } catch (failure: Exception) {
                if (existing == null) file.delete()
                else runCatching { resolver.openOutputStream(file.uri, "wt")?.use { it.write(current!!.toByteArray(Charsets.UTF_8)) } }
                throw failure
            }
            "Restored $path (${data.size} bytes)"
        }
    }

    suspend fun createDirectory(path: String): String = withContext(Dispatchers.IO) {
        val parts = segments(path)
        require(parts.isNotEmpty())
        val parent = resolve(parts.dropLast(1))
        require(parent.findFile(parts.last()) == null)
        parent.createDirectory(parts.last()) ?: error("Cannot create directory")
        "Created $path"
    }

    suspend fun delete(path: String): String = withContext(Dispatchers.IO) {
        val parts = segments(path)
        require(parts.isNotEmpty())
        val file = resolve(parts)
        require(!file.isDirectory || file.listFiles().isEmpty()) { "Directory is not empty" }
        require(file.delete()) { "Deletion failed" }
        "Deleted $path"
    }

    private fun decodeText(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes)).toString()

    private fun readDocument(file: DocumentFile): ByteArray {
        require(file.isFile && file.length() <= MAX_WRITE)
        val input = resolver.openInputStream(file.uri) ?: error("Cannot open file")
        input.use {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                require(out.size() + n <= MAX_WRITE) { "File is too large" }
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }

    companion object { private const val MAX_WRITE = 128 * 1024 }
}
