package com.suibian.sunfile

import com.suibian.sunfile.data.DirectoryCompare
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DirectoryCompareTest {
    @Test fun comparesBytesAndReportsSkippedLinks() {
        val root = Files.createTempDirectory("directory-compare-test").toFile()
        try {
            val left = File(root, "left").apply { mkdir() }
            val right = File(root, "right").apply { mkdir() }
            File(left, "same-size").writeText("AB")
            File(right, "same-size").writeText("AC")
            File(left, "equal").writeBytes(ByteArray(150000) { (it % 253).toByte() })
            File(right, "equal").writeBytes(File(left, "equal").readBytes())
            File(left, "only-left").writeText("")
            File(right, "type").mkdir()
            File(left, "type").writeText("")
            Files.createSymbolicLink(File(left, "link").toPath(), right.toPath())
            val report = DirectoryCompare.report(left, right)
            assertTrue(report.contains("内容不同  same-size"))
            assertTrue(report.contains("类型不同  type"))
            assertTrue(report.contains("仅左侧  only-left"))
            assertTrue(report.contains("已确认相同文件 1 项"))
            assertTrue(report.contains("对比不完整"))
            assertTrue(report.contains("跳过链接或特殊文件"))
        } finally {
            Files.walk(root.toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
