package com.suibian.sunfile

import com.suibian.sunfile.data.ZipArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveBrowseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `zip directory extraction matches normalized backslash entry names`() {
        val zip = File(tmp.root, "mixed-separators.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("folder\\child.txt"))
            out.write("contents".toByteArray())
            out.closeEntry()
        }

        val items = ZipArchive.items(zip)
        assertTrue(items.any { it.name == "folder/child.txt" })
        val dest = File(tmp.root, "out")
        val extracted = ZipArchive.extract(zip, listOf("folder/"), dest)

        assertEquals(listOf("child.txt"), extracted.map { it.name })
        assertEquals("contents", File(dest, "folder/child.txt").readText())
    }

    @Test
    fun `zip listing does not truncate archives beyond old archive entry cap`() {
        val zip = File(tmp.root, "many.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            repeat(60_005) { i ->
                out.putNextEntry(ZipEntry("dir/file-$i.txt"))
                out.write(1)
                out.closeEntry()
            }
        }

        val items = ZipArchive.items(zip)
        assertEquals(60_005, items.size)
        assertTrue(items.any { it.name == "dir/file-60004.txt" })
    }
}
