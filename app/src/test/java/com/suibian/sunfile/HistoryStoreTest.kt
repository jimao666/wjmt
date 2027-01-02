package com.suibian.sunfile

import com.suibian.sunfile.data.HistoryStore
import com.suibian.sunfile.data.appHistoryRoot
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class HistoryStoreTest {
    private fun clean(file: File) { if (file.exists()) Files.walk(file.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }

    @Test fun appHistoryRootCanonicalizesFilesDirAlias() {
        val root = Files.createTempDirectory("history-files-dir").toFile()
        try {
            val real = File(root, "real-files").apply { mkdir() }
            val alias = File(root, "files-alias")
            Files.createSymbolicLink(alias.toPath(), real.toPath())
            assertEquals(File(real.canonicalFile, "history"), appHistoryRoot(alias))
            val target = File(alias, "note.txt").apply { writeText("current") }
            val revision = HistoryStore(appHistoryRoot(alias)).snapshot(target, "previous")
            assertNotNull("history writes must work when filesDir is a canonical-path alias", revision)
            assertEquals("previous", revision?.let { HistoryStore(appHistoryRoot(alias)).readOrNull(it) })
        } finally { clean(root) }
    }

    @Test fun deltaChainSurvivesRetentionAndBasePromotion() {
        val root = Files.createTempDirectory("history-delta").toFile()
        try {
            val target = File(root, "document.txt").apply { writeText("") }
            val store = HistoryStore(File(root, "history"))
            val revisions = ArrayList<com.suibian.sunfile.data.Revision>()
            var text = "line-0000\n" + "unchanged common payload ".repeat(1000)
            repeat(38) { i ->
                text = text.replace("line-${i.toString().padStart(4, '0')}", "line-${(i + 1).toString().padStart(4, '0')}")
                val rev = store.snapshot(target, text, if (i == 3) "pin" else "") ?: error("snapshot $i failed")
                revisions += rev
            }
            assertTrue(revisions.any { it.isDelta })
            val retained = store.revisions(target)
            assertTrue(retained.size <= 31) // 30 unpinned plus one explicitly labelled revision
            assertTrue(retained.size >= 30)
            retained.forEach { revision ->
                assertEquals(textForLine(revision.id, revisions), store.readOrNull(revision))
            }
            assertTrue(revisions.take(38).all { store.readOrNull(it) == null || store.readOrNull(it) == textForLine(it.id, revisions) })
        } finally { clean(root) }
    }

    @Test fun labelsPinHistoryOutsideNormalRetention() {
        val root = Files.createTempDirectory("history-label").toFile()
        try {
            val target = File(root, "note.txt").apply { writeText("") }
            val store = HistoryStore(File(root, "history"))
            val pinned = store.snapshot(target, "important baseline", "") ?: error("first snapshot failed")
            assertTrue(store.setLabel(pinned, "pin"))
            repeat(34) { i -> assertNotNull(store.snapshot(target, "version $i")) }
            val retained = store.revisions(target)
            assertTrue(retained.any { it.id == pinned.id && it.label == "pin" })
            assertEquals("important baseline", store.readOrNull(retained.first { it.id == pinned.id }))
            assertTrue(store.setLabel(retained.first { it.id == pinned.id }, ""))
            assertFalse(store.revisions(target).any { it.id == pinned.id })
        } finally { clean(root) }
    }

    @Test fun directRestoreIsAtomicAndCreatesRestorePoint() {
        val root = Files.createTempDirectory("history-restore").toFile()
        try {
            val target = File(root, "note.txt").apply { writeText("before") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(target, "chosen version") ?: error("snapshot failed")
            target.writeText("current version")
            val currentHash = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
            val result = store.restore(target, revision, currentHash)
            assertTrue("$result", result.success)
            assertEquals("chosen version", target.readText())
            assertTrue(store.revisions(target).any { store.readOrNull(it) == "current version" })
        } finally { clean(root) }
    }

    @Test fun directRestoreRejectsStaleCurrentRevisionAndPreservesConcurrentEdit() {
        val root = Files.createTempDirectory("history-restore-stale").toFile()
        try {
            val target = File(root, "note.txt").apply { writeText("one") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(target, "old") ?: error("snapshot failed")
            val expected = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
            target.writeText("concurrent")
            val result = store.restore(target, revision, expected)
            assertFalse(result.success)
            assertEquals("concurrent", target.readText())
        } finally { clean(root) }
    }

    @Test fun directRestoreRejectsRevisionFromAnotherFile() {
        val root = Files.createTempDirectory("history-restore-owner").toFile()
        try {
            val one = File(root, "one.txt").apply { writeText("one-current") }
            val two = File(root, "two.txt").apply { writeText("two-current") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(one, "one-old") ?: error("snapshot failed")
            val currentHash = MessageDigest.getInstance("SHA-256").digest(two.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
            val result = store.restore(two, revision, currentHash)
            assertFalse(result.success)
            assertEquals("two-current", two.readText())
        } finally { clean(root) }
    }

    @Test fun directRestoreRejectsCorruptSnapshot() {
        val root = Files.createTempDirectory("history-restore-corrupt").toFile()
        try {
            val target = File(root, "note.txt").apply { writeText("current") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(target, "old") ?: error("snapshot failed")
            revision.snapshot.writeBytes(byteArrayOf(1, 2, 3))
            val currentHash = MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it.toInt() and 255) }
            val result = store.restore(target, revision, currentHash)
            assertFalse(result.success)
            assertEquals("current", target.readText())
        } finally { clean(root) }
    }

    @Test fun corruptedSnapshotIsReportedAsUnreadable() {
        val root = Files.createTempDirectory("history-corrupt").toFile()
        try {
            val target = File(root, "note.txt").apply { writeText("") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(target, "saved") ?: error("snapshot failed")
            revision.snapshot.writeBytes(byteArrayOf(1, 2, 3))
            assertNull(store.readOrNull(revision))
        } finally { clean(root) }
    }

    @Test fun snapshotWorksThroughSymlinkedParentAliasLikeSdcard() {
        val root = Files.createTempDirectory("history-alias").toFile()
        try {
            val real = File(root, "real").apply { mkdir() }
            val alias = File(root, "alias")
            Files.createSymbolicLink(alias.toPath(), real.toPath())
            val target = File(alias, "note.txt").apply { writeText("current") }
            val store = HistoryStore(File(root, "history"))
            val revision = store.snapshot(target, "previous") ?: error("alias snapshot failed")
            assertEquals("previous", store.readOrNull(revision))
        } finally { clean(root) }
    }

    private fun textForLine(id: Long, revisions: List<com.suibian.sunfile.data.Revision>): String {
        val index = revisions.indexOfFirst { it.id == id }
        var text = "line-0000\n" + "unchanged common payload ".repeat(1000)
        repeat(index + 1) { i -> text = text.replace("line-${i.toString().padStart(4, '0')}", "line-${(i + 1).toString().padStart(4, '0')}") }
        return text
    }
}
