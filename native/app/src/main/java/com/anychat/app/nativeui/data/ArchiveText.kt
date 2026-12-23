package com.anychat.app.nativeui.data

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.InputStream
import java.io.FilterInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Reads a bounded, text-only archive preview without extracting files onto the device. */
internal object ArchiveText {
    const val MAX_BYTES = 192 * 1024
    private const val MAX_ENTRIES = 128
    private data class Entry(val name: String, val regular: Boolean, val size: Long)

    fun recognized(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return listOf(".zip", ".jar", ".tar", ".tar.gz", ".tgz").any(lower::endsWith)
    }

    fun read(file: File, name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        if (!recognized(name)) return null
        return file.inputStream().buffered().use { input ->
            if (lower.endsWith(".zip") || lower.endsWith(".jar")) {
                ZipInputStream(input).use { zip -> collect(zip) { zip.nextEntry?.let { Entry(it.name, !it.isDirectory, it.size) } } }
            } else {
                val source = if (lower.endsWith(".gz") || lower.endsWith(".tgz")) GZIPInputStream(input) else input
                TarArchiveInputStream(BoundedArchiveStream(source)).use { tar -> collect(tar) { tar.nextTarEntry?.let { Entry(it.name, it.isFile, it.size) } } }
            }
        }
    }

    private fun collect(input: InputStream, next: () -> Entry?): String {
        val output = StringBuilder("Archive preview (text entries only):\n")
        var remaining = MAX_BYTES
        val buffer = ByteArray(4096)
        repeat(MAX_ENTRIES) {
            val entry = next() ?: return output.toString()
            val name = entry.name.replace(Regex("[\\p{Cntrl}]"), " ").take(220)
            output.append("\n• ").append(name)
            if (!entry.regular) return@repeat
            if (remaining <= 0 || entry.size > remaining) return output.append("\n[Preview limit reached. Remaining files retained in archive.]").toString()
            val bytes = java.io.ByteArrayOutputStream()
            while (true) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
                if (read < 0) break
                if (read == 0) continue
                if (read > remaining) return output.append("\n[Preview limit reached. Remaining files retained in archive.]").toString()
                bytes.write(buffer, 0, read)
                remaining -= read
            }
            val data = bytes.toByteArray()
            val text = if (data.any { it == 0.toByte() }) null else runCatching {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString()
            }.getOrNull()
            if (text != null && text.isNotBlank()) output.append("\n---\n").append(text).append("\n---\n")
            else output.append(" [binary or empty]")
        }
        return output.append("\n[Preview entry limit reached.]").toString()
    }
    private class BoundedArchiveStream(input: InputStream) : FilterInputStream(input) {
        private var remaining = 2L * MAX_BYTES + 512L * MAX_ENTRIES
        private fun account(count: Int) {
            if (count > 0) { remaining -= count; if (remaining < 0) throw IOException("Archive preview limit reached") }
        }
        override fun read(): Int = super.read().also { if (it >= 0) account(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::account)
        override fun skip(n: Long): Long {
            if (n > remaining) throw IOException("Archive preview limit reached")
            return super.skip(n).also { remaining -= it }
        }
    }
}
