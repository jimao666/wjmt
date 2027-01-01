package com.suibian.sunfile

import com.suibian.sunfile.data.FileTransactions
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileTransactionsTest {
    @Test fun commitAndRejectStale() {
        val root = Files.createTempDirectory("txn").toFile()
        try {
            val a = File(root, "a").apply { writeText("oldA") }
            val b = File(root, "b").apply { writeText("oldB") }
            fun edit(f: File, value: String) = FileTransactions.Edit(f, FileTransactions.sha256(f.readBytes()), value.toByteArray())
            val done = FileTransactions.commit(listOf(edit(a, "newA"), edit(b, "newB")))
            assertTrue(done.complete); assertEquals(2, done.written)
            val stale = listOf(edit(a, "xA"), edit(b, "xB"))
            b.writeText("raced")
            val refused = FileTransactions.commit(stale)
            assertFalse(refused.complete); assertTrue(refused.rolledBack)
            assertEquals("newA", a.readText()); assertEquals("raced", b.readText())
        } finally { clean(root) }
    }

    @Test fun commitWithDurableJournalRecoversWhenPublishIsInterrupted() {
        val root = Files.createTempDirectory("txn-journal").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val a = File(root, "a").apply { writeText("before") }
            val edit = FileTransactions.Edit(a, FileTransactions.sha256(a.readBytes()), "after".toByteArray())
            var calls = 0
            val result = FileTransactions.commitWithJournal(listOf(edit), journals) {
                if (++calls == 3) error("power failure after publish")
            }
            assertFalse(result.complete); assertTrue(result.rolledBack)
            assertEquals("before", a.readText())
            assertNull(FileTransactions.pendingRecovery(journals))
        } finally { clean(root) }
    }

    @Test fun completedJournalIsRemovedAndLaterUserEditIsUntouched() {
        val root = Files.createTempDirectory("txn-recovery").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val a = File(root, "a").apply { writeText("original") }
            val edit = FileTransactions.Edit(a, FileTransactions.sha256(a.readBytes()), "replacement".toByteArray())
            assertTrue(FileTransactions.commitWithJournal(listOf(edit), journals).complete)
            a.writeText("user-edit")
            assertNull(FileTransactions.pendingRecovery(journals))
            assertEquals("user-edit", a.readText())
        } finally { clean(root) }
    }

    @Test fun abortedPreparationLeavesNoOrphanJournalOrBackups() {
        val root = Files.createTempDirectory("txn-abort").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val a = File(root, "a").apply { writeText("before") }
            val edit = FileTransactions.Edit(a, FileTransactions.sha256(a.readBytes()), "after".toByteArray())
            var calls = 0
            val result = FileTransactions.commitWithJournal(listOf(edit), journals) {
                if (++calls == 2) error("interrupt during prepare")
            }
            assertFalse(result.complete)
            assertEquals("before", a.readText())
            assertTrue(journals.listFiles().orEmpty().isEmpty())
        } finally { clean(root) }
    }

    @Test fun journalRecoveryRestoresSafeTargetsWhileRetainingConflicts() {
        val root = Files.createTempDirectory("txn-partial-recovery").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val a = File(root, "a").apply { writeText("old-a") }
            val b = File(root, "b").apply { writeText("old-b") }
            val edits = listOf(a, b).map { FileTransactions.Edit(it, FileTransactions.sha256(it.readBytes()), "new-${it.name}".toByteArray()) }
            var checkpoints = 0
            val interrupted = FileTransactions.commitWithJournal(edits, journals) {
                checkpoints++
                if (checkpoints == 4) {
                    b.writeText("outside edit")
                    error("interrupted after first publish")
                }
            }
            assertFalse(interrupted.complete)
            assertEquals("old-a", a.readText())
            assertEquals("outside edit", b.readText())
            assertNotNull(FileTransactions.pendingRecovery(journals))
            b.writeText("new-b") // resolve the explicit conflict by restoring the expected post-image
            val recovered = FileTransactions.recoverPending(journals)
            assertTrue(recovered?.rolledBack == true)
            assertEquals("old-b", b.readText())
            assertNull(FileTransactions.pendingRecovery(journals))
        } finally { clean(root) }
    }

    @Test fun reviewedRecoveryRejectsJournalAndTargetChanges() {
        val root = Files.createTempDirectory("txn-review-guard").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val inside = File(root, "inside").apply { writeText("after") }
            val outside = File(root.parentFile, "outside-${System.nanoTime()}").apply { writeText("after") }
            val backup = File(journals, "item.undo").apply { writeText("before") }
            fun hex(text: String) = text.toByteArray().joinToString("") { "%02x".format(it.toInt() and 255) }
            val before = FileTransactions.sha256("before".toByteArray())
            val after = FileTransactions.sha256("after".toByteArray())
            val journal = File(journals, "manual.txn")
            fun record(target: File) { journal.writeText("TXN2\n${hex(target.absolutePath)}\n${hex(backup.name)}\n$before\n$after\n") }
            record(outside)
            val previewOutside = checkNotNull(FileTransactions.pendingRecovery(journals))
            val denied = FileTransactions.recoverReviewed(journals, previewOutside) { it.startsWith(root) }
            assertFalse(denied.rolledBack)
            assertEquals("after", outside.readText())
            record(inside)
            val preview = checkNotNull(FileTransactions.pendingRecovery(journals))
            journal.appendText("tamper")
            val stale = FileTransactions.recoverReviewed(journals, preview) { it == inside }
            assertFalse(stale.rolledBack)
            assertEquals("after", inside.readText())
            journal.delete()
            backup.delete()
            outside.delete()
        } finally { clean(root) }
    }

    @Test fun journalBudgetIncludesInverseAndReplacementBytes() {
        val root = Files.createTempDirectory("txn-journal-budget").toFile()
        val journals = File(root, "journal").apply { mkdir() }
        try {
            val edits = (0 until 9).map { index ->
                val file = File(root, "f$index").apply { writeBytes(ByteArray(1024 * 1024)) }
                FileTransactions.Edit(file, FileTransactions.sha256(file.readBytes()), ByteArray(1024 * 1024) { 1 })
            }
            val result = FileTransactions.commitWithJournal(edits, journals)
            assertFalse(result.complete)
            assertTrue(edits.all { it.path.length() == 1024L * 1024 })
            assertTrue(journals.listFiles().orEmpty().isEmpty())
        } finally { clean(root) }
    }

    @Test fun invalidTargetsNeverWrite() {
        val root = Files.createTempDirectory("txn-boundary").toFile()
        try {
            val file = File(root, "normal").apply { writeText("safe") }
            val edit = FileTransactions.Edit(file, FileTransactions.sha256(file.readBytes()), byteArrayOf(1))
            assertTrue(runCatching { FileTransactions.commit(emptyList()) }.isFailure)
            assertTrue(runCatching { FileTransactions.commit(listOf(edit, edit)) }.isFailure)
            val outside = File(root, "outside").apply { writeText("safe") }
            val link = File(root, "link"); Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertFalse(FileTransactions.commit(listOf(FileTransactions.Edit(link, FileTransactions.sha256(outside.readBytes()), byteArrayOf(9)))).complete)
            assertEquals("safe", outside.readText())
        } finally { clean(root) }
    }
    private fun clean(root: File) { Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
}
