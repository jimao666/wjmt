package com.suibian.sunfile

import com.suibian.sunfile.data.SafeDownload
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SafeDownloadTest {
    @Test fun rejectsTraversalAndKeepsExistingFiles() {
        val root = Files.createTempDirectory("safe-download").toFile()
        try {
            for (name in listOf("", ".", "..", "../escape", "a/b", "a\\b", "a\u0000b", "a\nb")) {
                assertTrue(name, runCatching { SafeDownload.writeUnique(root, name) {} }.isFailure)
                assertTrue(name, runCatching { SafeDownload.directory(root, name) }.isFailure)
            }
            File(root, "name.txt").writeText("old")
            val result = SafeDownload.writeUnique(root, "name.txt") { it.write("new".toByteArray()) }
            assertEquals("name (1).txt", result.name)
            assertEquals("old", File(root, "name.txt").readText())
            assertEquals("new", result.readText())
            assertTrue(runCatching { SafeDownload.writeUnique(root, "failed") { it.write(1); error("network") } }.isFailure)
            assertFalse(File(root, "failed").exists())
        } finally { clean(root) }
    }
    @Test fun doesNotFollowExistingLeafOrChildDirectoryLinks() {
        val root = Files.createTempDirectory("safe-links").toFile()
        try {
            val target = File(root, "target").apply { writeText("unchanged") }
            Files.createSymbolicLink(File(root, "name").toPath(), target.toPath())
            val created = SafeDownload.writeUnique(root, "name") { it.write(1) }
            assertEquals("name (1)", created.name)
            assertEquals("unchanged", target.readText())
            Files.createSymbolicLink(File(root, "dirlink").toPath(), root.toPath())
            assertTrue(runCatching { SafeDownload.directory(root, "dirlink") }.isFailure)
        } finally { clean(root) }
    }
    private fun clean(root: File) {
        Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}
