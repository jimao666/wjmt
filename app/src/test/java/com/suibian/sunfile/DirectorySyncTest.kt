package com.suibian.sunfile

import com.suibian.sunfile.data.DirectorySync
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DirectorySyncTest {
    private fun clean(root: File) {
        Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    @Test fun failedLaterFileRollsBackEarlierPublishedFiles() {
        val root = Files.createTempDirectory("sun-sync-rollback").toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            File(source, "a.txt").writeText("first")
            File(source, "b.txt").writeText("second")
            val plan = DirectorySync.preview(source, target)
            // Alter the second source after preview, forcing failure after the first item published.
            File(source, "b.txt").writeText("changed")
            val result = DirectorySync.execute(plan)
            assertTrue(result.errors.isNotEmpty())
            assertTrue("$result", result.rolledBack)
            assertFalse(File(target, "a.txt").exists())
            assertFalse(File(target, "b.txt").exists())
        } finally { clean(root) }
    }

    @Test fun executeRejectsPlanWhenEitherTreeChangesAfterPreview() {
        val root = Files.createTempDirectory("sun-sync-plan-stale").toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            File(source, "planned").writeText("one")
            val plan = DirectorySync.preview(source, target)
            File(source, "unexpected").writeText("two")
            val result = DirectorySync.execute(plan)
            assertTrue(result.errors.toString(), result.errors.isNotEmpty())
            assertFalse(File(target, "planned").exists())
            assertFalse(File(target, "unexpected").exists())
        } finally { clean(root) }
    }

    @Test fun rollbackRefusesToDeleteConcurrentTargetChange() {
        val root = Files.createTempDirectory("sun-sync-rollback-race").toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            File(source, "a.txt").writeText("first")
            File(source, "b.txt").writeText("second")
            val plan = DirectorySync.preview(source, target)
            // A target collision at the later item stops execution; earlier file should be safely removed.
            File(target, "b.txt").writeText("external")
            val result = DirectorySync.execute(plan)
            assertTrue(result.errors.toString(), result.errors.isNotEmpty())
            assertTrue(result.rolledBack)
            assertFalse(File(target, "a.txt").exists())
            assertEquals("external", File(target, "b.txt").readText())
        } finally { clean(root) }
    }

    @Test fun linkPublicationNeverReplacesAConcurrentDestination() {
        val root = Files.createTempDirectory("sun-sync-no-replace").toFile()
        try {
            val source = File(root, "source").apply { mkdir() }
            val target = File(root, "target").apply { mkdir() }
            File(source, "new.txt").writeText("source")
            val plan = DirectorySync.preview(source, target)
            val blocker = File(target, "new.txt").apply { writeText("external") }
            val result = DirectorySync.execute(plan)
            assertTrue(result.errors.isNotEmpty())
            assertEquals("external", blocker.readText())
        } finally { clean(root) }
    }

    @Test fun bidirectionalRejectsDestinationAppearingDuringExecution() {
        val root = Files.createTempDirectory("sun-sync-live-collision").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "a").writeText("a")
            File(left, "b").writeText("b")
            val plan = DirectorySync.previewBidirectional(left, right)
            val result = DirectorySync.executeBidirectional(plan, emptyMap()) {
                if (File(right, "a").isFile) File(right, "b").writeText("external")
            }
            assertTrue(result.errors.isNotEmpty())
            assertTrue(result.rolledBack)
            assertEquals(0, result.created)
            assertFalse(File(right, "a").exists())
            assertEquals("external", File(right, "b").readText())
        } finally { clean(root) }
    }

    @Test fun bidirectionalDoesNotHideBlockedJournalRollback() {
        val root = Files.createTempDirectory("sun-sync-blocked-rollback").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "added/file").apply { requireNotNull(parentFile).mkdir(); writeText("new") }
            File(left, "conflict").writeText("left")
            val target = File(right, "conflict").apply { writeText("right") }
            val plan = DirectorySync.previewBidirectional(left, right)
            val result = DirectorySync.executeBidirectional(plan, mapOf("conflict" to DirectorySync.Side.LEFT)) {
                if (target.readText() == "left") {
                    target.writeText("external")
                    error("injected failure after overwrite")
                }
            }
            assertFalse(result.rolledBack)
            assertTrue(result.errors.isNotEmpty())
            assertEquals("external", target.readText())
            assertFalse(File(right, "added").exists())
            assertNotNull(com.suibian.sunfile.data.FileTransactions.pendingRecovery(File(left, ".sunfile-sync-journal")))
        } finally { clean(root) }
    }

    @Test fun syncRecoveryUsesReviewedJournalAndVerifiedBackup() {
        val root = Files.createTempDirectory("sun-sync-reviewed-recovery").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            val journal = File(left, ".sunfile-sync-journal").apply { mkdir() }
            val target = File(right, "note").apply { writeText("after") }
            val outside = File(root, "outside").apply { writeText("after") }
            val backup = File(journal, "test.undo").apply { writeText("before") }
            val intent = File(journal, "test.txn")
            fun hex(value: String) = value.toByteArray().joinToString("") { "%02x".format(it.toInt() and 255) }
            fun sha(value: String) = com.suibian.sunfile.data.FileTransactions.sha256(value.toByteArray())
            fun record(file: File) = intent.writeText("TXN2\n${hex(file.path)}\n${hex(backup.name)}\n${sha("before")}\n${sha("after")}\n")
            record(outside)
            val wrong = checkNotNull(DirectorySync.pendingRecovery(left, right))
            assertFalse(DirectorySync.recover(left, right, wrong).rolledBack)
            assertEquals("after", outside.readText())
            record(target)
            assertFalse(DirectorySync.recover(left, right, wrong).rolledBack)
            val reviewed = checkNotNull(DirectorySync.pendingRecovery(left, right))
            backup.writeText("tampered")
            assertFalse(DirectorySync.recover(left, right, reviewed).rolledBack)
            assertEquals("after", target.readText())
            assertTrue(intent.exists())
            backup.writeText("before")
            assertTrue(DirectorySync.recover(left, right, reviewed).rolledBack)
            assertEquals("before", target.readText())
            assertNull(DirectorySync.pendingRecovery(left, right))
        } finally { clean(root) }
    }

    @Test fun bidirectionalRejectsSymlinkAndOversizedTreeBeforeCopy() {
        val root = Files.createTempDirectory("sun-sync-bi-limit").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            val outside = File(root, "outside").apply { writeText("outside") }
            Files.createSymbolicLink(File(left, "link").toPath(), outside.toPath())
            assertTrue(runCatching { DirectorySync.previewBidirectional(left, right) }.isFailure)
            Files.delete(File(left, "link").toPath())
            java.io.RandomAccessFile(File(left, "large").also { it.createNewFile() }, "rw").use { it.setLength(513L * 1024 * 1024) }
            val error = runCatching { DirectorySync.previewBidirectional(left, right) }.exceptionOrNull()
            assertTrue("$error", error?.message?.contains("512 MiB") == true)
            assertFalse(File(right, "large").exists())
        } finally { clean(root) }
    }

    @Test fun bidirectionalCopiesUniqueFilesFromBothSides() {
        val root = Files.createTempDirectory("sun-sync-bidirectional").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "left.txt").writeText("L")
            File(right, "right.txt").writeText("R")
            val plan = DirectorySync.previewBidirectional(left, right)
            assertEquals(listOf("left.txt"), plan.leftOnly.map { it.path })
            assertEquals(listOf("right.txt"), plan.rightOnly.map { it.path })
            assertTrue(plan.conflicts.isEmpty())
            val result = DirectorySync.executeBidirectional(plan, emptyMap())
            assertTrue("$result", result.errors.isEmpty())
            assertEquals("L", File(right, "left.txt").readText())
            assertEquals("R", File(left, "right.txt").readText())
        } finally { clean(root) }
    }

    @Test fun bidirectionalCreatesNestedDirectoriesOnOppositeSide() {
        val root = Files.createTempDirectory("sun-sync-bi-nested").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "a/b").mkdirs()
            File(left, "a/b/c.txt").writeText("nested")
            File(right, "x/y").mkdirs()
            File(right, "x/y/z.txt").writeText("reverse")
            val plan = DirectorySync.previewBidirectional(left, right)
            val result = DirectorySync.executeBidirectional(plan, emptyMap())
            assertTrue("$result", result.errors.isEmpty())
            assertEquals("nested", File(right, "a/b/c.txt").readText())
            assertEquals("reverse", File(left, "x/y/z.txt").readText())
        } finally { clean(root) }
    }

    @Test fun bidirectionalRequiresExplicitConflictChoiceAndAppliesChosenSide() {
        val root = Files.createTempDirectory("sun-sync-bi-conflict").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "same.txt").writeText("LEFT")
            File(right, "same.txt").writeText("RIGHT")
            val plan = DirectorySync.previewBidirectional(left, right)
            assertEquals(1, plan.conflicts.size)
            val rejected = DirectorySync.executeBidirectional(plan, emptyMap())
            assertTrue(rejected.errors.any { it.contains("明确选择") })
            assertEquals("LEFT", File(left, "same.txt").readText())
            assertEquals("RIGHT", File(right, "same.txt").readText())
            val result = DirectorySync.executeBidirectional(plan, mapOf("same.txt" to DirectorySync.Side.LEFT))
            assertTrue("$result", result.errors.isEmpty())
            assertEquals("LEFT", File(right, "same.txt").readText())

            File(left, "same.txt").writeText("LEFT-2")
            File(right, "same.txt").writeText("RIGHT-2")
            val reverse = DirectorySync.previewBidirectional(left, right)
            val reverseResult = DirectorySync.executeBidirectional(reverse, mapOf("same.txt" to DirectorySync.Side.RIGHT))
            assertTrue("$reverseResult", reverseResult.errors.isEmpty())
            assertEquals("RIGHT-2", File(left, "same.txt").readText())
        } finally { clean(root) }
    }

    @Test fun bidirectionalRejectsStalePlanAndTypeConflicts() {
        val root = Files.createTempDirectory("sun-sync-bi-stale").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "new.txt").writeText("L")
            val stale = DirectorySync.previewBidirectional(left, right)
            File(right, "race.txt").writeText("external")
            assertTrue(DirectorySync.executeBidirectional(stale, emptyMap()).errors.isNotEmpty())
            assertFalse(File(right, "new.txt").exists())

            val typeLeft = File(root, "type-left").apply { mkdir() }
            val typeRight = File(root, "type-right").apply { mkdir() }
            File(typeLeft, "item").writeText("file")
            File(typeRight, "item").mkdir()
            val types = DirectorySync.previewBidirectional(typeLeft, typeRight)
            assertEquals(listOf("item（目录/文件类型不同）"), types.typeConflicts)
            assertTrue(DirectorySync.executeBidirectional(types, emptyMap()).errors.isNotEmpty())
            assertTrue(File(typeLeft, "item").isFile)
            assertTrue(File(typeRight, "item").isDirectory)
        } finally { clean(root) }
    }

    @Test fun addOnlyAndRejectStaleTargets() {
        val root = Files.createTempDirectory("sun-sync-test").toFile()
        try {
            val a = File(root, "a").apply { mkdir() }
            val b = File(root, "b").apply { mkdir() }
            File(a, "existing").writeText("source")
            File(b, "existing").writeText("keep")
            File(a, "sub").mkdir()
            File(a, "sub/new").writeText("new")
            val plan = DirectorySync.preview(a, b)
            assertEquals(2, plan.additions.size)
            assertEquals(1, plan.conflicts.size)
            val result = DirectorySync.execute(plan)
            assertTrue(result.errors.toString(), result.errors.isEmpty())
            assertEquals(2, result.created)
            assertEquals("keep", File(b, "existing").readText())
            assertEquals("new", File(b, "sub/new").readText())
            File(a, "race").writeText("original")
            val stale = DirectorySync.preview(a, b)
            File(b, "race").writeText("concurrent")
            assertTrue(DirectorySync.execute(stale).errors.isNotEmpty())
            assertEquals("concurrent", File(b, "race").readText())
            assertTrue(runCatching { DirectorySync.preview(a, a) }.isFailure)
            File(a, "changed").writeText("old")
            val changed = DirectorySync.preview(a, b)
            val oldTime = File(a, "changed").lastModified()
            File(a, "changed").writeText("NEW")
            assertTrue(File(a, "changed").setLastModified(oldTime))
            assertTrue(DirectorySync.execute(changed).errors.isNotEmpty())
            assertFalse(File(b, "changed").exists())
        } finally {
            Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }
}
