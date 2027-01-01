package com.suibian.sunfile

import com.suibian.sunfile.data.HexFileIO
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HexFileIOTest {
    @Test fun saveUsesCompleteTempAndPreservesOutputOnFailure() {
        val root = Files.createTempDirectory("hex-safe-save").toFile()
        try {
            val target = File(root, "binary").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            assertTrue(HexFileIO.save(target, byteArrayOf(9, 8, 7, 6)))
            assertArrayEquals(byteArrayOf(9, 8, 7, 6), target.readBytes())
            assertFalse(HexFileIO.save(target, ByteArray(200), maxBytes = 100))
            assertArrayEquals(byteArrayOf(9, 8, 7, 6), target.readBytes())
            assertFalse(HexFileIO.save(File(root, "missing/child"), byteArrayOf(1)))
            assertEquals(listOf("binary"), root.listFiles()!!.map { it.name })
        } finally { clean(root) }
    }
    @Test fun refusesSymlinkTargetAndFolderAsTarget() {
        val root = Files.createTempDirectory("hex-no-links").toFile()
        try {
            val original = File(root, "original").apply { writeText("safe") }
            val link = File(root, "link")
            Files.createSymbolicLink(link.toPath(), original.toPath())
            assertFalse(HexFileIO.save(link, "bad".toByteArray()))
            assertEquals("safe", original.readText())
            val dir = File(root, "folder").apply { mkdir() }
            assertFalse(HexFileIO.save(dir, byteArrayOf(1)))
        } finally { clean(root) }
    }

    @Test fun refusesWriteWhenComparedFileChangedSinceBaseline() {
        val root = Files.createTempDirectory("hex-stale").toFile()
        try {
            val target = File(root, "binary").apply { writeText("baseline") }
            val expected = HexFileIO.sha256(target)
            assertNotNull(expected)
            target.writeText("external change")
            assertFalse(HexFileIO.save(target, "edited".toByteArray(), expectedSha256 = expected))
            assertEquals("external change", target.readText())
        } finally { clean(root) }
    }

    private fun clean(root: File) {
        Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}
