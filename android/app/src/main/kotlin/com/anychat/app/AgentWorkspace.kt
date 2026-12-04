package com.anychat.app

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

internal class AgentWorkspace(private val activity: Activity) {
    private val resolver = activity.contentResolver
    private val worker = Executors.newSingleThreadExecutor()
    private val preferences = activity.getSharedPreferences("agent_workspace", 0)
    private var picker: MethodChannel.Result? = null

    private data class Entry(val uri: Uri, val name: String, val mime: String) {
        val directory get() = mime == Doc.MIME_TYPE_DIR
    }

    fun handle(call: MethodCall, result: MethodChannel.Result) {
        if (call.method == "choose") {
            if (picker != null) {
                result.error("busy", null, null)
                return
            }
            picker = result
            try {
                activity.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    ),
                    pickerRequest,
                )
            } catch (error: Exception) {
                picker = null
                result.error("workspace", error.message, null)
            }
            return
        }

        worker.execute {
            try {
                val output = if (call.method == "current") {
                    current()
                } else {
                    operation(call)
                }
                activity.runOnUiThread { result.success(output) }
            } catch (error: Exception) {
                activity.runOnUiThread { result.error("workspace", error.message, null) }
            }
        }
    }

    fun picked(request: Int, code: Int, data: Intent?): Boolean {
        if (request != pickerRequest) return false
        val result = picker ?: return true
        picker = null
        val uri = data?.data
        val grantedFlags = data?.flags ?: 0
        if (code != Activity.RESULT_OK || uri == null) {
            result.success(null)
            return true
        }
        worker.execute {
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                require((grantedFlags and flags) == flags) { "Read and write access is required" }
                resolver.takePersistableUriPermission(uri, flags)
                val root = root(uri)
                val old = preferences.getString("tree", null)
                preferences.edit().putString("tree", uri.toString()).apply()
                if (old != null && old != uri.toString()) {
                    runCatching { resolver.releasePersistableUriPermission(Uri.parse(old), flags) }
                }
                activity.runOnUiThread { result.success(mapOf("id" to uri.toString(), "name" to root.name)) }
            } catch (error: Exception) {
                activity.runOnUiThread { result.error("workspace", error.message, null) }
            }
        }
        return true
    }

    private fun current(): Map<String, String>? {
        val id = preferences.getString("tree", null) ?: return null
        val tree = Uri.parse(id)
        if (!hasGrant(tree)) return null
        return mapOf("id" to id, "name" to root(tree).name)
    }

    private fun hasGrant(tree: Uri) = resolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    private fun root(tree: Uri): Entry {
        val id = Docs.getTreeDocumentId(tree)
        val uri = Docs.buildDocumentUriUsingTree(tree, id)
        return resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) entry(tree, cursor) else null
        } ?: error("Workspace folder is unavailable")
    }

    private fun entry(tree: Uri, cursor: Cursor) = Entry(
        Docs.buildDocumentUriUsingTree(tree, cursor.getString(0)),
        cursor.getString(1),
        cursor.getString(2),
    )

    private fun children(tree: Uri, folder: Entry, limit: Int): List<Entry> {
        require(folder.directory) { "Not a directory" }
        val uri = Docs.buildChildDocumentsUriUsingTree(tree, Docs.getDocumentId(folder.uri))
        return resolver.query(uri, columns, null, null, null)?.use { cursor ->
            buildList {
                while (size < limit && cursor.moveToNext()) add(entry(tree, cursor))
            }
        } ?: error("Cannot list folder")
    }

    private fun child(tree: Uri, folder: Entry, name: String): Entry? {
        val matches = children(tree, folder, maxEntries + 1)
        require(matches.size <= maxEntries) { "Folder is too large to resolve file names" }
        val found = matches.filter { it.name == name }
        require(found.size <= 1) { "Ambiguous file name" }
        return found.firstOrNull()
    }

    private fun operation(call: MethodCall): Any? {
        val id = call.argument<String>("tree")
        require(id != null && id == preferences.getString("tree", null)) { "Select the workspace again" }
        val tree = Uri.parse(id)
        require(hasGrant(tree)) { "Workspace permission was revoked" }
        val parts = call.argument<List<String>>("path").orEmpty()
        require(parts.size <= 32 && parts.all {
            it.isNotEmpty() && it != "." && it != ".." &&
                it.none { ch -> ch == '/' || ch == '\\' || ch == ':' || ch.isISOControl() }
        }) { "Invalid workspace path" }
        var folder = root(tree)
        if (call.method == "list") {
            for (part in parts) folder = child(tree, folder, part) ?: error("Folder not found")
            return children(tree, folder, 101).map { mapOf("name" to it.name, "directory" to it.directory) }
        }
        require(parts.isNotEmpty()) { "A file path is required" }
        for (part in parts.dropLast(1)) folder = child(tree, folder, part) ?: error("Folder not found")
        val name = parts.last()
        val existing = child(tree, folder, name)
        require(existing == null || !existing.directory) { "Only files can be changed" }
        return when (call.method) {
            "read" -> existing?.let { read(it) }
            "fingerprint" -> existing?.let { fingerprint(it) }
            "write" -> {
                val expected = call.argument<ByteArray>("expected")
                val current = existing?.let { read(it) }
                require(if (expected == null) current == null else current?.contentEquals(expected) == true) {
                    "File changed since it was reviewed"
                }
                val bytes = call.argument<ByteArray>("bytes") ?: error("Missing text")
                require(bytes.size <= maxFileBytes) { "File is too large" }
                write(tree, folder, name, existing, bytes)
                true
            }
            "delete" -> {
                val file = existing ?: error("File not found")
                val expected = call.argument<String>("expected") ?: error("Missing file snapshot")
                require(fingerprint(file) == expected) { "File changed since it was reviewed" }
                check(Docs.deleteDocument(resolver, file.uri)) { "Provider could not delete the file" }
                true
            }
            else -> error("Unsupported workspace operation")
        }
    }

    private fun read(entry: Entry): ByteArray {
        return resolver.openInputStream(entry.uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= maxFileBytes) { "File is too large" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("Cannot read file")
    }

    private fun fingerprint(entry: Entry): String {
        val digest = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(entry.uri)?.use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        } ?: error("Cannot read file")
        return android.util.Base64.encodeToString(digest.digest(), android.util.Base64.NO_WRAP)
    }

    private fun write(tree: Uri, folder: Entry, name: String, existing: Entry?, bytes: ByteArray) {
        val temporaryName = ".anychat-write-${UUID.randomUUID()}"
        val mime = existing?.mime ?: android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "text/plain"
        val staged = Docs.createDocument(resolver, folder.uri, mime, temporaryName)
            ?: error("Cannot stage file")
        var backup: Uri? = null
        var installed = false
        try {
            resolver.openOutputStream(staged, "w")?.use { it.write(bytes) }
                ?: error("Cannot write file")
            if (existing != null) {
                backup = Docs.renameDocument(resolver, existing.uri, ".anychat-backup-${UUID.randomUUID()}")
                    ?: error("This folder cannot safely replace files")
            }
            val renamed = Docs.renameDocument(resolver, staged, name) ?: error("Cannot save file")
            if (child(tree, folder, name)?.uri != renamed) {
                runCatching { Docs.deleteDocument(resolver, renamed) }
                error("Provider changed the file name")
            }
            installed = true
        } finally {
            if (!installed) {
                runCatching { Docs.deleteDocument(resolver, staged) }
                backup?.let { runCatching { Docs.renameDocument(resolver, it, name) } }
            } else {
                backup?.let { runCatching { Docs.deleteDocument(resolver, it) } }
            }
        }
    }

    fun close() {
        picker?.error("workspace", "Workspace picker closed", null)
        picker = null
        worker.shutdown()
    }

    companion object {
        private const val pickerRequest = 4203
        private const val maxFileBytes = 64 * 1024
        private const val maxEntries = 5000
        private val columns = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE)
    }
}
