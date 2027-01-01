package com.suibian.sunfile

import com.suibian.sunfile.data.HistoryStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class HistoryStoreCompatibilityTest {
    private fun hash(bytes: ByteArray, algorithm: String = "SHA-256") =
        MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun sandbox(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("history-case-").toFile().canonicalFile
        try { block(dir) } finally {
            Files.walk(dir.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
        }
    }

    @Test fun legacyDirectoryWithoutMarkerCanListLabelAndRestore() = sandbox { dir ->
        val target = File(dir, "笔记.txt").apply { writeText("现在") }
        val root = File(dir, "history")
        val legacyDir = File(root, hash(target.absolutePath.toByteArray(), "SHA-1").take(24)).apply { mkdirs() }
        File(legacyDir, "42.rev").writeText("")
        val store = HistoryStore(root)
        val revision = store.revisions(target).single()
        assertEquals("", store.readOrNull(revision))
        assertTrue(store.setLabel(target, revision.id, "旧版"))
        assertTrue(store.restore(target, revision, hash(target.readBytes())).success)
        assertEquals("", target.readText())
        assertTrue(store.revisions(target).any { it.label == "恢复前快照" && store.readOrNull(it) == "现在" })
    }

    @Test fun depthSevenRemainsReadableAndDeletingBasePreservesChildren() = sandbox { dir ->
        val target = File(dir, "target").apply { writeText("current") }
        val store = HistoryStore(File(dir, "history"))
        val texts = (0..8).map { "前缀".repeat(100) + it + "后缀".repeat(100) }
        val versions = texts.map { checkNotNull(store.snapshot(target, it)) }
        assertTrue(versions[7].isDelta)
        assertFalse(versions[8].isDelta)
        assertEquals(texts[7], store.readOrNull(versions[7]))
        assertEquals(versions[7].snapshot.length(), versions[7].storedSize)
        assertTrue(store.deleteRevision(target, versions[0].id))
        assertEquals(texts[7], store.readOrNull(versions[7]))
        assertFalse(store.revisions(target).single { it.id == versions[1].id }.isDelta)
    }

    @Test fun restoreDoesNotOverwriteNonUtf8CurrentFile() = sandbox { dir ->
        val target = File(dir, "target").apply { writeText("current") }
        val store = HistoryStore(File(dir, "history"))
        val saved = checkNotNull(store.snapshot(target, "saved"))
        val original = byteArrayOf(0xc3.toByte(), 0x28)
        target.writeBytes(original)
        assertFalse(store.restore(target, saved, hash(original)).success)
        assertArrayEquals(original, target.readBytes())
        assertEquals(1, store.revisions(target).size)
    }

    @Test fun previewRejectsSameLengthChangeToLegacySnapshot() = sandbox { dir ->
        val target = File(dir, "legacy.txt").apply { writeText("current") }
        val root = File(dir, "history")
        val legacyDir = File(root, hash(target.absolutePath.toByteArray(), "SHA-1").take(24)).apply { mkdirs() }
        val file = File(legacyDir, "42.rev").apply { writeText("old") }
        val store = HistoryStore(root)
        val preview = checkNotNull(store.prepareRestore(target, store.revisions(target).single()))
        assertEquals("old", preview.historicalText)
        file.writeText("new")
        assertFalse(store.restore(preview).success)
        assertEquals("current", target.readText())
        assertEquals(1, store.revisions(target).size)
    }

    @Test fun previewRejectsTargetReplacedWithIdenticalBytes() = sandbox { dir ->
        val target = File(dir, "target").apply { writeText("current") }
        val store = HistoryStore(File(dir, "history"))
        val saved = checkNotNull(store.snapshot(target, "restored"))
        val preview = checkNotNull(store.prepareRestore(target, saved))
        val swap = File(dir, "swap").apply { writeText("current"); setLastModified(target.lastModified()) }
        Files.move(swap.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertFalse(store.restore(preview).success)
        assertEquals("current", target.readText())
    }

    @Test fun previewRestoresAndPreservesPosixPermissionsWhenSupported() = sandbox { dir ->
        val target = File(dir, "target").apply { writeText("current") }.toPath()
        val expected = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----")
        val supported = Files.getFileAttributeView(target, java.nio.file.attribute.PosixFileAttributeView::class.java) != null
        if (supported) Files.setPosixFilePermissions(target, expected)
        val store = HistoryStore(File(dir, "history"))
        val saved = checkNotNull(store.snapshot(target.toFile(), "saved"))
        val preview = checkNotNull(store.prepareRestore(target.toFile(), saved))
        assertEquals("current", preview.currentText)
        val result = store.restore(preview)
        assertTrue(result.reason, result.success)
        assertEquals("saved", target.toFile().readText())
        if (supported) assertEquals(expected, Files.getPosixFilePermissions(target))
    }

    @Test fun clearDoesNotFollowLinksOutOfHistory() = sandbox { dir ->
        val target = File(dir, "target").apply { writeText("current") }
        val outside = File(dir, "outside").apply { mkdir() }
        val sentinel = File(outside, "keep").apply { writeText("safe") }
        val store = HistoryStore(File(dir, "history"))
        val saved = checkNotNull(store.snapshot(target, "saved"))
        Files.createSymbolicLink(File(saved.snapshot.parentFile, "link").toPath(), outside.toPath())
        store.clear(target)
        assertEquals("safe", sentinel.readText())
        assertTrue(store.revisions(target).isEmpty())
    }
}
