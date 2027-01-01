package com.suibian.sunfile

import com.suibian.sunfile.data.GitOverview
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.DeflaterOutputStream

class GitOverviewTest {
    private val sha1 = "SHA-1"
    private fun oid(data: ByteArray, type: String): String {
        val body = "$type ${data.size}\u0000".toByteArray(Charsets.US_ASCII) + data
        return MessageDigest.getInstance(sha1).digest(body).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun objectFile(git: File, id: String, type: String, body: ByteArray) {
        val data = "$type ${body.size}\u0000".toByteArray(Charsets.US_ASCII) + body
        val path = File(File(git, "objects/${id.take(2)}"), id.drop(2))
        path.parentFile.mkdirs()
        DeflaterOutputStream(path.outputStream()).use { it.write(data) }
    }
    private fun writeTree(git: File, entries: List<Triple<String, String, String>>): String {
        val out = java.io.ByteArrayOutputStream()
        entries.forEach { (mode, name, id) ->
            out.write("$mode $name\u0000".toByteArray(Charsets.UTF_8))
            out.write(id.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
        val body = out.toByteArray()
        val id = oid(body, "tree")
        objectFile(git, id, "tree", body)
        return id
    }
    private fun writeCommit(git: File, tree: String, parent: String? = null, subject: String): String {
        val body = buildString {
            append("tree $tree\n")
            if (parent != null) append("parent $parent\n")
            append("author Test Person <t@example.com> 1700000000 +0000\n")
            append("committer Test Person <t@example.com> 1700000000 +0000\n\n")
            append(subject).append('\n')
        }.toByteArray()
        val id = oid(body, "commit")
        objectFile(git, id, "commit", body)
        return id
    }
    private fun makeRepo(): Pair<File, File> {
        val root = Files.createTempDirectory("git-object-read").toFile()
        val git = File(root, ".git").apply { mkdir() }
        File(git, "HEAD").writeText("ref: refs/heads/main\n")
        return root to git
    }

    @Test fun looseCommitLogAndTreeFilesAreReadable() {
        val (root, git) = makeRepo()
        try {
            val blobBody = "tracked body".toByteArray()
            val blobId = oid(blobBody, "blob")
            objectFile(git, blobId, "blob", blobBody)
            val treeId = writeTree(git, listOf(Triple("100644", "src.txt", blobId)))
            val first = writeCommit(git, treeId, subject = "initial")
            val second = writeCommit(git, treeId, first, "update")
            File(File(git, "refs/heads").apply { mkdirs() }, "main").writeText("$second\n")
            val result = GitOverview.inspect(root)
            assertEquals(2, result.commits.size)
            assertEquals(listOf("update", "initial"), result.commits.map { it.subject })
            assertEquals("src.txt", result.headTree.single().path)
            assertEquals(blobId, result.headTree.single().objectId)
        } finally { clean(root) }
    }

    @Test fun annotatedTagResolvesAndMissingPackedTreeIsWarned() {
        val (root, git) = makeRepo()
        try {
            val blobId = "a".repeat(40)
            val treeId = writeTree(git, listOf(Triple("100644", "inside.txt", blobId)))
            val commit = writeCommit(git, treeId, subject = "tagged commit")
            val tagBody = "object $commit\ntype commit\ntag v1\ntagger Test <t@example.com> 1700000000 +0000\n\nv1 release\n".toByteArray()
            val tagId = oid(tagBody, "tag")
            objectFile(git, tagId, "tag", tagBody)
            File(File(git, "refs/heads").apply { mkdirs() }, "main").writeText("$tagId\n")
            val result = GitOverview.inspect(root)
            assertEquals("tagged commit", result.commits.first().subject)
            assertEquals("inside.txt", result.headTree.single().path)
            assertTrue("${result.warnings}", result.headTree.isNotEmpty())
        } finally { clean(root) }
    }

    @Test fun gitGcPackedDeltaChainIsReadable() {
        val root = Files.createTempDirectory("git-packed-delta").toFile()
        try {
            val git = File(root, ".git").apply { mkdirs() }
            fun runGit(vararg args: String) {
                val process = ProcessBuilder(listOf("git", "-C", root.path) + args).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals("$args: $output", 0, process.waitFor())
            }
            runGit("init", "-q")
            runGit("config", "user.name", "Test")
            runGit("config", "user.email", "test@example.com")
            repeat(12) { version ->
                val base = buildString { repeat(3000) { append("repeated line $it fixed body abcdefghijklmnopqrstuvwxyz\\n") }; append("version=$version\\n") }
                File(root, "data.txt").writeText(base)
                runGit("add", "data.txt")
                runGit("commit", "-qm", "version $version")
            }
            runGit("gc", "--aggressive", "--prune=now")
            val packFiles = File(git, "objects/pack").listFiles().orEmpty().filter { it.extension == "pack" }
            assertTrue("pack fixture missing", packFiles.isNotEmpty())
            val verify = ProcessBuilder("git", "-C", root.path, "verify-pack", "-v", packFiles.single().absolutePath.removeSuffix(".pack") + ".idx")
                .redirectErrorStream(true).start()
            val verifyOutput = verify.inputStream.bufferedReader().readText()
            assertEquals(0, verify.waitFor())
            assertTrue("no delta chains in fixture", verifyOutput.contains("chain length ="))
            val result = GitOverview.inspect(root)
            assertEquals(12, result.commits.size)
            assertEquals("version 11", result.commits.first().subject)
            assertEquals("data.txt", result.headTree.single().path)
            assertTrue(result.headTree.single().kind == "blob")
        } finally { clean(root) }
    }

    @Test fun stagedModeChangeAndCleanAreDistinguished() {
        val (root, git) = makeRepo()
        try {
            val blob = "file body".toByteArray()
            val blobId = oid(blob, "blob"); objectFile(git, blobId, "blob", blob)
            val tree = writeTree(git, listOf(Triple("100644", "mode.txt", blobId), Triple("100644", "clean.txt", blobId)))
            val commit = writeCommit(git, tree, subject = "base")
            File(File(git, "refs/heads").apply { mkdirs() }, "main").writeText("$commit\n")
            val index = GitIndexFixture.createModes(listOf(GitIndexFixture.Quad("mode.txt", blobId, 0, 0x81ed), GitIndexFixture.Quad("clean.txt", blobId, 0, 0x81a4)))
            File(git, "index").writeBytes(index)
            File(root, "mode.txt").writeBytes(blob)
            File(root, "clean.txt").writeBytes(blob)
            val entries = GitOverview.inspect(root).worktree.entries.associateBy { it.path }
            assertEquals("staged mode-changed", entries.getValue("mode.txt").staged)
            assertEquals("staged clean", entries.getValue("clean.txt").staged)
        } finally { clean(root) }
    }

    @Test fun realGitV4IndexWithUnicodePathsIsReadable() {
        val root = Files.createTempDirectory("git-real-v4").toFile()
        try {
            fun runGit(vararg args: String) {
                val process = ProcessBuilder(listOf("git", "-C", root.path) + args).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals("$args: $output", 0, process.waitFor())
            }
            runGit("init", "-q")
            runGit("config", "index.version", "4")
            val paths = listOf("目录/甲.txt", "目录/乙.txt", "目录/子/丙.txt")
            paths.forEach { path -> File(root, path).apply { parentFile.mkdirs(); writeText("real v4") } }
            runGit("add", ".")
            val index = File(root, ".git/index").readBytes()
            assertEquals(4, java.nio.ByteBuffer.wrap(index, 4, 4).int)
            val result = GitOverview.inspect(root)
            assertTrue("${result.warnings}", result.worktree.complete)
            assertTrue("${result.worktree}", paths.all { path -> result.worktree.entries.any { it.path == path && it.staged == "staged added" } })
        } finally { clean(root) }
    }

    @Test fun indexV4PrefixCompressionPreservesUtf8PathBytes() {
        val (root, git) = makeRepo()
        try {
            val paths = listOf("目录/甲.txt", "目录/乙.txt", "目录/子/丙.txt")
            File(git, "index").writeBytes(GitIndexFixture.createV4(paths.map { Triple(it, "a".repeat(40), 0) }))
            paths.forEach { File(root, it).apply { parentFile.mkdirs(); writeText("v4") } }
            val result = GitOverview.inspect(root)
            assertTrue("${result.warnings}", result.worktree.complete)
            assertTrue("${result.worktree}", paths.all { path -> result.worktree.entries.any { it.path == path && it.staged == "staged added" } })
        } finally { clean(root) }
    }

    @Test fun stagedAddModifyDeleteAreComparedAgainstHeadTree() {
        val (root, git) = makeRepo()
        try {
            val old = "old content".toByteArray(); val new = "new content".toByteArray()
            val oldBlob = oid(old, "blob"); objectFile(git, oldBlob, "blob", old)
            val newBlob = oid(new, "blob"); objectFile(git, newBlob, "blob", new)
            val baseTree = writeTree(git, listOf(Triple("100644", "modify.txt", oldBlob), Triple("100644", "delete.txt", oldBlob)))
            val head = writeCommit(git, baseTree, subject = "base")
            File(File(git, "refs/heads").apply { mkdirs() }, "main").writeText("$head\n")
            val index = GitIndexFixture.create(listOf(Triple("modify.txt", newBlob, 0), Triple("add.txt", newBlob, 0)))
            File(git, "index").writeBytes(index)
            File(root, "modify.txt").writeBytes(new)
            File(root, "add.txt").writeBytes(new)
            val result = GitOverview.inspect(root)
            val entries = result.worktree.entries.associateBy { it.path }
            assertEquals("staged modified", entries.getValue("modify.txt").staged)
            assertEquals("staged added", entries.getValue("add.txt").staged)
            assertEquals("staged deleted", entries.getValue("delete.txt").staged)
        } finally { clean(root) }
    }

    @Test fun workspaceGitignoreSuppressesCommonUntrackedCandidates() {
        val (root, git) = makeRepo()
        try {
            File(root, ".gitignore").writeText("*.log\nbuild/\n!keep.log\n")
            File(root, "debug.log").writeText("ignored")
            File(root, "keep.log").writeText("kept")
            File(root, "build/generated.txt").apply { parentFile.mkdirs(); writeText("ignored") }
            File(root, "source.txt").writeText("tracked candidate")
            val entries = GitOverview.inspect(root).worktree.entries.associateBy { it.path }
            assertTrue(entries.getValue("debug.log").worktree.contains("已忽略"))
            assertTrue(entries.getValue("keep.log").worktree.contains("未跟踪候选"))
            assertFalse(entries.keys.any { it.startsWith("build/") })
            assertTrue(entries.getValue("source.txt").worktree.contains("未跟踪候选"))
        } finally { clean(root) }
    }

    @Test fun packedRefsAndWorktreeIndexStatus() {
        val (root, git) = makeRepo()
        try {
            File(git, "packed-refs").writeText("# pack-refs\n${"b".repeat(40)} refs/heads/packed\n${"b".repeat(40)} refs/tags/v1\n")
            val index = GitIndexFixture.createModes(listOf(
                GitIndexFixture.Quad("tracked.txt", "c".repeat(40), 0, 0x81a4, extendedFlags = 0x4000),
                GitIndexFixture.Quad("missing.txt", "d".repeat(40), 0, 0x81a4),
                GitIndexFixture.Quad("conflict.txt", "e".repeat(40), 1, 0x81a4),
                GitIndexFixture.Quad("conflict.txt", "f".repeat(40), 2, 0x81a4),
                GitIndexFixture.Quad("conflict.txt", "a".repeat(40), 3, 0x81a4)))
            File(git, "index").writeBytes(index)
            File(root, "tracked.txt").writeText("modified")
            File(root, "conflict.txt").writeText("merge")
            File(root, "untracked.txt").writeText("new")
            val result = GitOverview.inspect(root)
            assertTrue(result.branches.any { it.name == "packed" })
            assertTrue(result.worktree.entries.any { it.path == "tracked.txt" && it.staged == "staged added" })
            assertTrue("${result.worktree} ${result.warnings}", result.worktree.entries.any { it.path == "tracked.txt" && it.worktree.contains("skip-worktree") })
            assertTrue(result.warnings.any { it.contains("skip-worktree") })
            assertTrue(result.worktree.entries.any { it.path == "conflict.txt" && it.stage == 1 && it.staged == "unmerged stages 1,2,3" })
            assertTrue("${result.worktree} ${result.warnings}", result.worktree.entries.any { it.path == "tracked.txt" && it.worktree.contains("skip-worktree") })
            assertTrue(result.worktree.entries.any { it.path == "missing.txt" && it.worktree.contains("删除候选") })
            assertTrue(result.worktree.entries.any { it.path == "untracked.txt" && it.worktree.contains("未跟踪候选") })
        } finally { clean(root) }
    }

    private fun clean(root: File) { Files.walk(root.toPath()).use { it.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) } }
}

private object GitIndexFixture {
    fun create(entries: List<Triple<String, String, Int>>, sha256: Boolean = false): ByteArray =
        createModes(entries.map { Triple(it.first, it.second, it.third) }.map { Quad(it.first, it.second, it.third, 0x81a4) }, sha256)

    data class Quad(val path: String, val oid: String, val stage: Int, val mode: Int, val extendedFlags: Int = 0)
    fun createV4(entries: List<Triple<String, String, Int>>, sha256: Boolean = false): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val hash = if (sha256) 32 else 20
        fun int(v: Int) { out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())) }
        fun short(v: Int) { out.write(byteArrayOf((v ushr 8).toByte(), v.toByte())) }
        fun varInt(value0: Int) {
            var value = value0
            var bytes = intArrayOf(value and 0x7f)
            value = value ushr 7
            while (value > 0) { value--; bytes = intArrayOf((value and 0x7f) or 0x80) + bytes; value = value ushr 7 }
            bytes.forEach { out.write(it) }
        }
        out.write("DIRC".toByteArray()); int(4); int(entries.size)
        var previous = ByteArray(0)
        entries.forEach { (path, oid, stage) ->
            repeat(6) { int(0) }
            int(0x81a4); repeat(3) { int(0) }
            out.write(oid.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            short(stage shl 12)
            val current = path.toByteArray(Charsets.UTF_8)
            var common = 0
            while (common < previous.size && common < current.size && previous[common] == current[common]) common++
            varInt(previous.size - common)
            out.write(current, common, current.size - common)
            out.write(0)
            previous = current
        }
        val body = out.toByteArray()
        out.write(MessageDigest.getInstance(if (sha256) "SHA-256" else "SHA-1").digest(body))
        return out.toByteArray()
    }

    fun createModes(entries: List<Quad>, sha256: Boolean = false): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun int(v: Int) { out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())) }
        fun short(v: Int) { out.write(byteArrayOf((v ushr 8).toByte(), v.toByte())) }
        out.write("DIRC".toByteArray()); int(2); int(entries.size)
        entries.forEach { entry ->
            val (path, id, stage, mode) = entry
            val extendedFlags = entry.extendedFlags
            val start = out.size()
            repeat(6) { int(0) }
            int(mode)
            repeat(3) { int(0) }
            out.write(id.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            val name = path.toByteArray()
            short((stage shl 12) or (if (extendedFlags != 0) 0x4000 else 0) or name.size)
            if (extendedFlags != 0) short(extendedFlags)
            out.write(name); out.write(0)
            while ((out.size() - start) % 8 != 0) out.write(0)
        }
        val body = out.toByteArray()
        out.write(MessageDigest.getInstance(if (sha256) "SHA-256" else "SHA-1").digest(body))
        return out.toByteArray()
    }
}
