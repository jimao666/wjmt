package com.suibian.sunfile

import com.suibian.sunfile.data.ArchiveJobs
import com.suibian.sunfile.data.ArchivePath
import com.suibian.sunfile.data.ConflictPolicy
import com.suibian.sunfile.data.OpLogLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 双面板压缩包浏览的核心规则：路径解析、冲突策略、逐条解压与添加。
 * 这些是「在 A 栏解压到 B 栏」「把 A 栏的文件加进 B 栏的包」背后的判定。
 */
class ArchiveJobsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun makeZip(name: String, entries: Map<String, String>): File {
        val zip = File(tmp.root, name)
        ZipOutputStream(zip.outputStream()).use { out ->
            entries.forEach { (entryName, body) ->
                out.putNextEntry(ZipEntry(entryName))
                out.write(body.toByteArray())
                out.closeEntry()
            }
        }
        return zip
    }

    // ---------------- 虚拟路径 ----------------

    @Test
    fun `archive entry paths are real paths under the archive file`() {
        val zip = File(tmp.root, "a.zip")

        // 包根目录就是压缩包自身
        assertEquals(zip.absolutePath, ArchivePath.entryPath(zip, ""))
        // 包内目录 = 包文件路径 + 包内相对路径
        val css = ArchivePath.entryPath(zip, "assets/css")
        assertEquals("${zip.absolutePath}/assets/css", css)

        // 反解：从真实路径拿回包内相对路径
        assertEquals("assets/css", ArchivePath.insideOf(zip, css))
        assertEquals("", ArchivePath.insideOf(zip, zip.absolutePath))
        assertNull(ArchivePath.insideOf(zip, File(tmp.root, "Download").absolutePath))

        // 上一级 / 子路径
        assertEquals("", ArchivePath.parentOf("assets"))
        assertEquals("assets", ArchivePath.parentOf("assets/css"))
        assertEquals("assets/css", ArchivePath.childOf("assets", "css"))
        assertEquals("css", ArchivePath.childOf("", "css"))

        // 反斜杠与多余斜杠都能归一
        assertEquals("dir/file.txt", ArchivePath.insideOf(zip, "${zip.absolutePath}/dir\\file.txt/"))
    }

    // ---------------- 冲突策略 ----------------

    @Test
    fun `conflict policy decides whether an entry is written skipped or renamed`() {
        val dest = File(tmp.root, "dest").apply { mkdirs() }
        File(dest, "keep.txt").writeText("old")

        val overwrite = ArchiveJobs.resolve(dest, "keep.txt", ConflictPolicy.OVERWRITE)!!
        assertEquals("keep.txt", overwrite.name)

        assertNull(ArchiveJobs.resolve(dest, "keep.txt", ConflictPolicy.SKIP))

        val renamed = ArchiveJobs.resolve(dest, "keep.txt", ConflictPolicy.RENAME)!!
        assertEquals("keep (1).txt", renamed.name)

        // 新条目三种策略都写原名
        assertEquals("fresh.txt", ArchiveJobs.resolve(dest, "fresh.txt", ConflictPolicy.RENAME)!!.name)
    }

    @Test
    fun `entries escaping the destination are refused`() {
        val dest = File(tmp.root, "dest").apply { mkdirs() }
        assertNull(ArchiveJobs.resolve(dest, "../escape.txt", ConflictPolicy.OVERWRITE))
        assertNull(ArchiveJobs.resolve(dest, "a/../../escape.txt", ConflictPolicy.OVERWRITE))
    }

    // ---------------- 解压 ----------------

    @Test
    fun `extract all honours skip policy and reports written files`() {
        val zip = makeZip("pack.zip", mapOf("a.txt" to "A", "b.txt" to "B"))
        val dest = File(tmp.root, "out").apply { mkdirs() }
        File(dest, "a.txt").writeText("existing")

        val log = ArrayList<OpLogLine>()
        val written = ArchiveJobs.extractAll(zip, dest, ConflictPolicy.SKIP, log = { log.add(it) })

        assertEquals(listOf("b.txt"), written.map { it.name })
        assertEquals("existing", File(dest, "a.txt").readText())
        assertEquals("B", File(dest, "b.txt").readText())
        assertTrue(log.any { it.text.contains("跳过 a.txt") })
    }

    @Test
    fun `extract all overwrites when asked`() {
        val zip = makeZip("pack.zip", mapOf("a.txt" to "new"))
        val dest = File(tmp.root, "out").apply { mkdirs() }
        File(dest, "a.txt").writeText("old")

        ArchiveJobs.extractAll(zip, dest, ConflictPolicy.OVERWRITE)

        assertEquals("new", File(dest, "a.txt").readText())
    }

    @Test
    fun `extract selected directory expands by prefix`() {
        val zip = makeZip(
            "tree.zip",
            mapOf(
                "folder/one.txt" to "1",
                "folder/deep/two.txt" to "2",
                "other.txt" to "3"
            )
        )
        val dest = File(tmp.root, "out")

        val written = ArchiveJobs.extractEntries(zip, listOf("folder"), dest, ConflictPolicy.OVERWRITE)

        assertEquals(setOf("one.txt", "two.txt"), written.map { it.name }.toSet())
        assertEquals("2", File(dest, "folder/deep/two.txt").readText())
        assertFalse(File(dest, "other.txt").exists())
    }

    // ---------------- 添加 ----------------

    @Test
    fun `add local files into an existing zip under the current prefix`() {
        val zip = makeZip("target.zip", mapOf("keep.txt" to "keep"))
        val src = File(tmp.root, "incoming.txt").apply { writeText("added") }

        val added = ArchiveJobs.addToZip(zip, listOf(src), "sub", backup = false)

        assertEquals(1, added)
        val dest = File(tmp.root, "check")
        ArchiveJobs.extractAll(zip, dest, ConflictPolicy.OVERWRITE)
        assertEquals("added", File(dest, "sub/incoming.txt").readText())
        assertEquals("keep", File(dest, "keep.txt").readText())
    }
}
