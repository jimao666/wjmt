package com.suibian.sunfile

import com.suibian.sunfile.data.DirectoryMerge
import com.suibian.sunfile.data.Compare
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DirectoryMergeTest {
    @Test fun ordinaryCompareCanGuardedlyCopyLeftIntoRight() {
        val root = Files.createTempDirectory("compare-copy").toFile()
        try {
            val left = File(root, "left.txt").apply { writeText("left version\\n") }
            val right = File(root, "right.txt").apply { writeText("right version\\n") }
            val result = Compare.copyLeftToRight(left, right)
            assertTrue("$result", result.complete)
            assertEquals("left version\\n", right.readText())
        } finally { clean(root) }
    }

    @Test fun ordinaryCompareCopyRejectsOversizedFilesWithoutChangingTarget() {
        val root = Files.createTempDirectory("compare-copy-limit").toFile()
        try {
            val left = File(root, "left.txt").apply { writeBytes(ByteArray(2 * 1024 * 1024 + 1)) }
            val right = File(root, "right.txt").apply { writeText("keep") }
            assertFalse(runCatching { Compare.copyLeftToRight(left, right) }.isSuccess)
            assertEquals("keep", right.readText())
        } finally { clean(root) }
    }
    @Test fun disjointTextEditsAutoMergeAndOverlapConflicts() {
        val root = Files.createTempDirectory("merge3").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "file.txt").writeText("a\nb\nc\n")
            File(left, "file.txt").writeText("A\nb\nc\n")
            File(right, "file.txt").writeText("a\nb\nC\n")
            val clean = DirectoryMerge.preview(base, left, right)
            assertEquals(1, clean.autoMerged)
            assertEquals("A\nb\nC\n", clean.entries.single().mergedText)
            File(right, "file.txt").writeText("R\nb\nc\n")
            val conflict = DirectoryMerge.preview(base, left, right)
            assertEquals(1, conflict.conflicts)
            assertEquals(DirectoryMerge.State.CONFLICT, conflict.entries.single().state)
            assertEquals(1, conflict.entries.single().conflictBlocks.size)
            val chooseRight = DirectoryMerge.applyChoices(conflict, mapOf("file.txt#0:1" to DirectoryMerge.Choice.RIGHT))
            assertTrue(chooseRight.transaction.complete)
            assertEquals("R\nb\nc\n", File(left, "file.txt").readText())
        } finally { clean(root) }
    }

    @Test fun boundaryInsertionsAtEditedRangeAreConservativelyConflicted() {
        val root = Files.createTempDirectory("merge3-boundary").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "f.txt").writeText("a\nb\n")
            File(left, "f.txt").writeText("a\nB\n")
            File(right, "f.txt").writeText("a\nx\nb\n")
            val result = DirectoryMerge.preview(base, left, right).entries.single()
            assertEquals(DirectoryMerge.State.CONFLICT, result.state)
        } finally { clean(root) }
    }

    @Test fun preservesCrLfAndMissingFinalNewlineAcrossDisjointEdits() {
        val root = Files.createTempDirectory("merge3-eol").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "eol.txt").writeText("one\r\ntwo\r\nthree")
            File(left, "eol.txt").writeText("ONE\r\ntwo\r\nthree")
            File(right, "eol.txt").writeText("one\r\ntwo\r\nTHREE")
            val merged = DirectoryMerge.preview(base, left, right).entries.single()
            assertEquals(DirectoryMerge.State.AUTO_MERGED, merged.state)
            assertEquals("ONE\r\ntwo\r\nTHREE", merged.mergedText)
        } finally { clean(root) }
    }

    @Test fun multipleDisjointHunksMergeIndependently() {
        val root = Files.createTempDirectory("merge3-multihunk").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            val original = "a\nb\nc\nd\ne\n"
            File(base, "f.txt").writeText(original)
            File(left, "f.txt").writeText("A\nb\nc\nd\nE\n")
            File(right, "f.txt").writeText("a\nb\nC\nd\ne\n")
            val result = DirectoryMerge.preview(base, left, right).entries.single()
            assertEquals(DirectoryMerge.State.AUTO_MERGED, result.state)
            assertEquals("A\nb\nC\nd\nE\n", result.mergedText)
        } finally { clean(root) }
    }

    @Test fun insertionsAndDeletionModificationAreManualConflicts() {
        val root = Files.createTempDirectory("merge3-conflict").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "a.txt").writeText("same\n")
            File(left, "a.txt").writeText("left\n")
            File(right, "a.txt").writeText("right\n")
            File(left, "new.txt").writeText("left new\n")
            File(right, "new.txt").writeText("right new\n")
            assertEquals(2, DirectoryMerge.preview(base, left, right).conflicts)
            File(right, "a.txt").delete()
            val plan = DirectoryMerge.preview(base, left, right)
            assertTrue(plan.entries.any { it.path == "a.txt" && it.state == DirectoryMerge.State.CONFLICT })
        } finally { clean(root) }
    }

    @Test fun appliesOnlyAutoMergedFilesAndRejectsStaleLeftRevision() {
        val root = Files.createTempDirectory("merge3-apply").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "a.txt").writeText("one\ntwo\nthree\n")
            File(left, "a.txt").writeText("ONE\ntwo\nthree\n")
            File(right, "a.txt").writeText("one\ntwo\nTHREE\n")
            File(base, "conflict.txt").writeText("same\n")
            File(left, "conflict.txt").writeText("left\n")
            File(right, "conflict.txt").writeText("right\n")
            val plan = DirectoryMerge.preview(base, left, right)
            val result = DirectoryMerge.applyAutoMerged(plan)
            assertTrue("${result.transaction}", result.transaction.complete)
            assertEquals("ONE\ntwo\nTHREE\n", File(left, "a.txt").readText())
            assertEquals("left\n", File(left, "conflict.txt").readText())

            val stale = DirectoryMerge.preview(base, left, right)
            File(left, "a.txt").writeText("concurrent\n")
            val refused = DirectoryMerge.applyAutoMerged(stale)
            assertTrue(refused.transaction.errors.isNotEmpty() || refused.skipped.isNotEmpty())
            assertEquals("concurrent\n", File(left, "a.txt").readText())
        } finally { clean(root) }
    }

    @Test fun applyRejectsChangesToAnyOfThreeRootsNotOnlyMergedFiles() {
        val root = Files.createTempDirectory("merge3-all-root-guard").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "merge.txt").writeText("a\nb\nc\n")
            File(left, "merge.txt").writeText("A\nb\nc\n")
            File(right, "merge.txt").writeText("a\nb\nC\n")
            File(base, "stable.txt").writeText("same\n")
            File(left, "stable.txt").writeText("same\n")
            File(right, "stable.txt").writeText("same\n")
            val plan = DirectoryMerge.preview(base, left, right)
            File(right, "stable.txt").writeText("changed elsewhere\n")
            val result = DirectoryMerge.applyAutoMerged(plan)
            assertFalse(result.transaction.complete)
            assertEquals("A\nb\nc\n", File(left, "merge.txt").readText())
        } finally { clean(root) }
    }

    @Test fun refusesLinksAndLargeOrBinaryMergeCandidates() {
        val root = Files.createTempDirectory("merge3-safe").toFile()
        try {
            val base = File(root, "base").apply { mkdir() }
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(base, "b.bin").writeBytes(byteArrayOf(0, 1))
            File(left, "b.bin").writeBytes(byteArrayOf(0, 2))
            File(right, "b.bin").writeBytes(byteArrayOf(0, 3))
            assertEquals(DirectoryMerge.State.BINARY_OR_LARGE, DirectoryMerge.preview(base, left, right).entries.single().state)
            Files.createSymbolicLink(File(left, "escape").toPath(), File(root, "outside").toPath())
            assertTrue(DirectoryMerge.preview(base, left, right).warnings.any { it.contains("链接") })
        } finally { clean(root) }
    }

    @Test fun mixedBlockChoicesPreserveIndependentEditsAndRequireEveryChoice() = withVersions(
        "one\r\ntwo\r\nthree\r\nfour\r\nfive\r\nsix\r\nseven",
        "L1\r\ntwo\r\nL3\r\nfour\r\nL5\r\nsix\r\nseven",
        "R1\r\ntwo\r\nthree\r\nfour\r\nR5\r\nsix\r\nR7"
    ) { base, left, right ->
        val plan = DirectoryMerge.preview(base, left, right)
        val entry = plan.entries.single()
        assertEquals(listOf("0:1", "4:5"), entry.conflictBlocks.map { it.id })
        val first = entry.conflictBlocks[0].choiceKey(entry.path)
        val second = entry.conflictBlocks[1].choiceKey(entry.path)
        val partial = DirectoryMerge.applyChoices(plan, mapOf(first to DirectoryMerge.Choice.RIGHT, second to DirectoryMerge.Choice.AUTO))
        assertTrue(partial.transaction.complete)
        assertEquals(0, partial.transaction.written)
        assertTrue(partial.skipped.single().startsWith("f.txt"))
        assertEquals("L1\r\ntwo\r\nL3\r\nfour\r\nL5\r\nsix\r\nseven", File(left, "f.txt").readText())
        val applied = DirectoryMerge.applyChoices(plan, mapOf(first to DirectoryMerge.Choice.RIGHT, second to DirectoryMerge.Choice.LEFT))
        assertTrue("${applied.transaction}", applied.transaction.complete)
        assertEquals(1, applied.transaction.written)
        assertEquals("R1\r\ntwo\r\nL3\r\nfour\r\nL5\r\nsix\r\nR7", File(left, "f.txt").readText())
    }

    @Test fun transitiveOverlapProducesOneCompleteCandidatePerSide() = withVersions(
        "a\nb\nc\nd\ne\nf\ng\n", "a\nLB\nc\nLD\ne\nLF\ng\n", "a\nRBCD\ne\nf\nRG\n"
    ) { base, left, right ->
        val plan = DirectoryMerge.preview(base, left, right)
        val entry = plan.entries.single()
        val block = entry.conflictBlocks.single()
        assertEquals("1:4", block.id)
        assertEquals(listOf("LB\n", "c\n", "LD\n"), block.left)
        assertEquals(listOf("RBCD\n"), block.right)
        assertTrue(DirectoryMerge.applyChoices(plan, mapOf(block.choiceKey(entry.path) to DirectoryMerge.Choice.RIGHT)).transaction.complete)
        assertEquals("a\nRBCD\ne\nLF\nRG\n", File(left, "f.txt").readText())
    }

    @Test fun commonEditsAreEmittedOnceAndCompetingInsertionsAreSelectable() = withVersions(
        "a\nb\nkeep\nc\nd\n", "L\na\nB\nkeep\nc\nD\n", "R\na\nB\nkeep\nC\nd\n"
    ) { base, left, right ->
        val plan = DirectoryMerge.preview(base, left, right)
        val entry = plan.entries.single()
        val block = entry.conflictBlocks.single()
        assertEquals("0:0", block.id)
        assertEquals(listOf("L\n"), block.left)
        assertEquals(listOf("R\n"), block.right)
        assertTrue(DirectoryMerge.applyChoices(plan, mapOf(block.choiceKey(entry.path) to DirectoryMerge.Choice.RIGHT)).transaction.complete)
        assertEquals("R\na\nB\nkeep\nC\nD\n", File(left, "f.txt").readText())
    }

    @Test fun largeCommonContextDoesNotConsumeDiffBudget() {
        val common = (1..1100).joinToString("") { "common$it\n" }
        withVersions("a\n${common}z", "A\n${common}z", "a\n${common}Z") { base, left, right ->
            assertEquals("A\n${common}Z", DirectoryMerge.preview(base, left, right).entries.single().mergedText)
        }
    }

    @Test fun refusesOverBudgetUnalignedTextInsteadOfOfferingWholeFileChoice() {
        fun version(prefix: String) = (1..1050).joinToString("") { "$prefix$it\n" }
        withVersions(version("b"), version("l"), version("r")) { base, left, right ->
            val entry = DirectoryMerge.preview(base, left, right).entries.single()
            assertEquals(DirectoryMerge.State.CONFLICT, entry.state)
            assertTrue(entry.conflictBlocks.isEmpty())
            assertNull(entry.mergedText)
        }
    }

    private fun withVersions(baseText: String, leftText: String, rightText: String, test: (File, File, File) -> Unit) {
        val root = Files.createTempDirectory("merge3-versions").toFile()
        try {
            fun version(name: String, text: String) = File(root, name).apply {
                mkdir()
                File(this, "f.txt").writeText(text)
            }
            test(version("base", baseText), version("left", leftText), version("right", rightText))
        } finally { clean(root) }
    }

    private fun clean(root: File) { Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
}
