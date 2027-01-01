package com.suibian.sunfile

import com.suibian.sunfile.ui.spaceTiles
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class StorageManifestTest {
    @Test fun treemapTilesCoverBoundsWithoutNegativeGeometry() {
        val tiles = spaceTiles(listOf(8, 0, 3, 1).map(Int::toLong), 100f, 80f)
        assertEquals(3, tiles.size)
        assertTrue(tiles.all { it.left >= 0 && it.top >= 0 && it.width >= 0 && it.height >= 0 })
        assertEquals(0, spaceTiles(listOf(0, 0), 100f, 80f).size)
        assertTrue(runCatching { spaceTiles(listOf(-1), 100f, 80f) }.isFailure)
    }

    @Test fun scanKeepsVerifiedDigestAndExportsStableEntries() {
        val root = Files.createTempDirectory("storage-manifest").toFile()
        try {
            val a = File(root, "small.txt").apply { writeText("stable") }
            File(root, "copy.txt").writeText("stable")
            val report = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            assertEquals(2, report.manifest.size)
            val expected = MessageDigest.getInstance("SHA-256").digest("stable".toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertTrue(report.manifest.all { it.sha256 == expected && it.bytes == 6L })
            assertTrue(report.manifest.all { it.format == "未识别" && it.confidence == "未知" })
            assertTrue(report.duplicates.single().any { it.path == a.toPath() })
            assertEquals(report.manifest.map { it.path }.sorted(), report.manifest.map { it.path })
        } finally { clean(root) }
    }
    @Test fun manifestCarriesHeaderFormatAndConfidenceSeparatelyFromExtension() {
        val root = Files.createTempDirectory("storage-format-manifest").toFile()
        try {
            val file = File(root, "disguised.txt").apply {
                writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2))
            }
            val report = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            val entry = report.manifest.single()
            assertEquals(file.name, entry.path)
            assertEquals("PNG", entry.format)
            assertEquals("强前缀匹配", entry.confidence)
        } finally { clean(root) }
    }

    @Test fun signatureLengthIsBoundedByAvailableHeaderBytes() {
        val pngPrefix = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        assertEquals("PNG", com.suibian.sunfile.data.storageSignature(pngPrefix, Int.MAX_VALUE))
        assertEquals("未识别", com.suibian.sunfile.data.storageSignature(pngPrefix, -1))
    }

    @Test fun mutationAfterSnapshotIsNotIncludedAsVerified() {
        // A second deterministic scan after a change must hash the new bytes, not reuse stale metadata.
        val root = Files.createTempDirectory("storage-manifest-mutation").toFile()
        try {
            val file = File(root, "change.txt").apply { writeText("before") }
            val before = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            file.writeText("after!")
            val after = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            assertNotEquals(before.manifest.single().sha256, after.manifest.single().sha256)
        } finally { clean(root) }
    }
    @Test fun scanSkipsSymlinksAndSpecialFilesWithoutFollowingThem() {
        val root = Files.createTempDirectory("storage-readonly-links").toFile()
        val targetDir = Files.createTempDirectory("storage-link-target").toFile()
        try {
            val target = File(targetDir, "target.txt").apply { writeText("payload") }
            val alias = File(root, "alias.txt")
            Files.createSymbolicLink(alias.toPath(), java.nio.file.Paths.get(target.getAbsolutePath()))
            val sub = File(root, "sub").apply { mkdir() }
            File(sub, "inside.bin").writeBytes(byteArrayOf(1, 2, 3))
            val report = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            assertEquals(setOf("sub/inside.bin"), report.manifest.map { it.path }.toSet())
            assertTrue(report.skipped >= 1)
            assertTrue(runCatching { kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(alias) } }.isFailure)
        } finally {
            clean(root)
            clean(targetDir)
        }
    }

    @Test fun scanRejectsFilesystemRootAndNormalizesTreeSizes() {
        val root = Files.createTempDirectory("storage-tree-sizes").toFile()
        try {
            File(root, "a").writeBytes(ByteArray(3))
            val nested = File(root, "nested").apply { mkdir() }
            File(nested, "b").writeBytes(ByteArray(5))
            val report = kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(root) }
            assertEquals(8L, report.root.bytes)
            assertEquals(5L, report.root.children!!.single { it.name == "nested" }.bytes)
            assertTrue(runCatching { kotlinx.coroutines.runBlocking { com.suibian.sunfile.data.inspectStorage(File("/")) } }.isFailure)
        } finally { clean(root) }
    }

    private fun clean(root: File) {
        Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}
