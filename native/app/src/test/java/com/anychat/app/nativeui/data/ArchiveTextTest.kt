package com.anychat.app.nativeui.data

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveTextTest {
    @Test fun zipPreviewReadsTextAndNeverExtractsPaths() {
        val file = File.createTempFile("anychat-archive", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("../example.kt")); zip.write("fun main() = Unit".toByteArray()); zip.closeEntry()
                zip.putNextEntry(ZipEntry("binary.bin")); zip.write(byteArrayOf(0, 4, 1)); zip.closeEntry()
            }
            val result = ArchiveText.read(file, "fixture.zip")!!
            assertTrue(result.contains("fun main() = Unit"))
            assertTrue(result.contains("binary or empty"))
        } finally { file.delete() }
    }

    @Test fun archivePreviewStopsAtInflatedByteBudget() {
        val file = File.createTempFile("anychat-large", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("huge.txt")); zip.write(ByteArray(ArchiveText.MAX_BYTES + 100) { 65 }); zip.closeEntry()
                zip.putNextEntry(ZipEntry("after.txt")); zip.write("not read".toByteArray()); zip.closeEntry()
            }
            val result = ArchiveText.read(file, "huge.zip")!!
            assertTrue(result.contains("Preview limit reached"))
            assertFalse(result.contains("not read"))
        } finally { file.delete() }
    }
}
