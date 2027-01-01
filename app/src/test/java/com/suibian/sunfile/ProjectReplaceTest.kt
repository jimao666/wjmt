package com.suibian.sunfile

import com.suibian.sunfile.data.ProjectReplace
import com.suibian.sunfile.data.HistoryStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectReplaceTest {
    private fun clean(root: File) { Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) } } }

    @Test fun matchLimitIsReportedAsIncomplete() {
        val root = Files.createTempDirectory("project-limit").toFile()
        try {
            File(root, "many").writeText("x".repeat(10001))
            val result = ProjectReplace.preview(root, "x", "")
            assertEquals(10000, result.matches)
            assertTrue(result.warnings.any { it.contains("结果不完整") })
        } finally {
            Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }
    @Test fun allMatchesPreviewUsesOnlyOriginalTextAndSupportsEmptyReplacement() {
        val root = Files.createTempDirectory("project-all-matches").toFile()
        try {
            val file = File(root, "all.txt").apply { writeText("foo foo") }
            val result = ProjectReplace.preview(root, "foo", "fooX")
            val hit = result.hits.single()
            assertEquals(2, hit.count)
            assertEquals("fooX fooX", String(hit.replacement, Charsets.UTF_8))
            assertEquals(hit.replacement.size.toLong(), hit.newSize)
            val empty = ProjectReplace.preview(root, "foo", "").hits.single()
            assertEquals(" ", String(empty.replacement, Charsets.UTF_8))
            assertEquals("foo foo", file.readText()) // preview remains read-only
        } finally { clean(root) }
    }

    @Test fun applySelectedUsesSharedEditorHistoryStoreAndCapturesPreReplaceText() {
        val root = Files.createTempDirectory("project-history").toFile()
        val historyRoot = File(root, "shared-history")
        try {
            val target = File(root, "src.txt").apply { writeText("before foo after") }
            val sharedHistory = HistoryStore(historyRoot)
            val hit = ProjectReplace.preview(root, "foo", "bar").hits.single()
            val applied = ProjectReplace.applySelected(root, listOf(hit), sharedHistory)
            assertTrue(applied.result.complete)
            assertTrue(applied.revisionFailures.isEmpty())
            assertEquals("before bar after", target.readText())
            val revision = sharedHistory.latest(target)
            assertNotNull(revision)
            assertEquals("before foo after", sharedHistory.readOrNull(revision!!))
        } finally { clean(root) }
    }

    @Test fun strictUtf8LiteralPreviewNeverWrites() {
        val root = Files.createTempDirectory("project-replace").toFile()
        try {
            val text = File(root, "text.txt").apply { writeText("你好 foo.foo\r\nfoo") }
            File(root, "binary").writeBytes(byteArrayOf(0, 102, 111, 111))
            File(root, "bad").writeBytes(byteArrayOf(0xc0.toByte(), 0xaf.toByte()))
            File(root, "build").mkdir()
            File(root, "build/skip").writeText("foo")
            Files.createSymbolicLink(File(root, "link").toPath(), text.toPath())
            val result = ProjectReplace.preview(root, "foo", "\$1\\")
            assertEquals(1, result.hits.size)
            assertEquals(3, result.matches)
            assertEquals("你好 $1\\.foo\r\nfoo", result.hits.single().after)
            assertEquals("你好 foo.foo\r\nfoo", text.readText())
            assertTrue(result.warnings.any { it.contains("链接") })
            assertTrue(result.warnings.any { it.contains("排除目录") })
            assertTrue(runCatching { ProjectReplace.preview(root, "", "") }.isFailure)
            assertTrue(runCatching { ProjectReplace.preview(root, "foo", "") { true } }.exceptionOrNull() is java.util.concurrent.CancellationException)
            val exact = ProjectReplace.preview(root, "foo.foo", "")
            assertEquals(1, exact.matches)
            assertEquals("你好 \r\nfoo", exact.hits.single().after)
        } finally {
            Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
        }
    }
}
