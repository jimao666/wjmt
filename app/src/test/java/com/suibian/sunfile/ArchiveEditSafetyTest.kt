package com.suibian.sunfile

import com.suibian.sunfile.data.ArchiveEdit
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ArchiveEditSafetyTest {
    @Test fun rejectsZipSlipAndLeavesOriginalArchiveUntouched() {
        val dir = Files.createTempDirectory("archive-safe-entry").toFile()
        try {
            val zip = File(dir, "test.zip")
            createZip(zip, "safe.txt" to "old")
            val oldHash = sha(zip)
            assertFalse(ArchiveEdit.zipPut(zip, "../escape.txt", "bad".toByteArray()))
            assertFalse(ArchiveEdit.zipPut(zip, "/absolute.txt", "bad".toByteArray()))
            assertFalse(ArchiveEdit.zipPut(zip, "a//b.txt", "bad".toByteArray()))
            assertFalse(ArchiveEdit.zipRename(zip, "safe.txt", "../escape.txt"))
            assertFalse(ArchiveEdit.zipDelete(zip, setOf("../safe.txt")))
            assertEquals(oldHash, sha(zip))
            assertEquals("old", entry(zip, "safe.txt"))
        } finally { clean(dir) }
    }

    @Test fun successfulWriteCreatesVerifiedBackupAndNoOverwrite() {
        val dir = Files.createTempDirectory("archive-safe-backup").toFile()
        try {
            val zip = File(dir, "test.zip")
            createZip(zip, "safe.txt" to "old")
            val oldHash = sha(zip)
            assertTrue(ArchiveEdit.zipPut(zip, "safe.txt", "new".toByteArray(), backup = true))
            val backup = File(dir, "test.zip.bak")
            assertTrue(backup.isFile)
            assertEquals(oldHash, sha(backup))
            assertEquals("new", entry(zip, "safe.txt"))
        } finally { clean(dir) }
    }

    @Test fun renameDeleteAndAddUseAtomicRewrite() {
        val dir = Files.createTempDirectory("archive-rewrite") .toFile()
        try {
            val zip = File(dir, "test.zip")
            createZip(zip, "folder/a.txt" to "A", "keep.txt" to "K")
            assertTrue(ArchiveEdit.zipRename(zip, "folder", "moved"))
            assertEquals("A", entry(zip, "moved/a.txt"))
            assertFalse(entryNames(zip).contains("folder/a.txt"))
            assertTrue(ArchiveEdit.zipAddBytes(zip, listOf("added.txt" to "new".toByteArray())))
            assertEquals("new", entry(zip, "added.txt"))
            assertTrue(ArchiveEdit.zipDelete(zip, setOf("moved")))
            assertFalse(entryNames(zip).any { it.startsWith("moved/") })
            assertEquals("K", entry(zip, "keep.txt"))
        } finally { clean(dir) }
    }

    @Test fun requiredBackupFailureBlocksMutation() {
        val dir = Files.createTempDirectory("archive-backup-fail").toFile()
        try {
            val zip = File(dir, "test.zip")
            createZip(zip, "safe.txt" to "old")
            val hash = sha(zip)
            File(dir, "test.zip.bak").mkdir()
            assertFalse(ArchiveEdit.zipPut(zip, "safe.txt", "new".toByteArray(), backup = true))
            assertEquals(hash, sha(zip))
            assertEquals("old", entry(zip, "safe.txt"))
        } finally { clean(dir) }
    }

    @Test fun addEntriesRejectsSymlinkSource() {
        val dir = Files.createTempDirectory("archive-safe-source").toFile()
        try {
            val zip = File(dir, "test.zip")
            createZip(zip, "safe.txt" to "old")
            val outside = File(dir, "outside.txt").apply { writeText("external") }
            val link = File(dir, "link.txt")
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            val oldHash = sha(zip)
            assertFalse(ArchiveEdit.zipAddEntries(zip, listOf("link.txt" to link)))
            assertEquals(oldHash, sha(zip))
            assertFalse(entryNames(zip).contains("link.txt"))
        } finally { clean(dir) }
    }

    private fun createZip(file: File, vararg entries: Pair<String, String>) {
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, value) -> out.putNextEntry(ZipEntry(name)); out.write(value.toByteArray()); out.closeEntry() }
        }
    }
    private fun entry(file: File, name: String): String = ZipFile(file).use { z -> z.getInputStream(z.getEntry(name)).bufferedReader().readText() }
    private fun entryNames(file: File): Set<String> = ZipFile(file).use { z -> z.entries().asSequence().map { it.name }.toSet() }
    private fun sha(file: File) = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun clean(dir: File) { Files.walk(dir.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
}
