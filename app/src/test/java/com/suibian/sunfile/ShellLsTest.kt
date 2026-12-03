package com.suibian.sunfile

import com.suibian.sunfile.data.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `ls -la` 输出解析。
 *
 * 根目录的文件列表现在直接来自这条命令（Android 的 File.list 在 / 上常常返回 null），
 * 所以解析必须扛住：文件名带空格、符号链接、日期两种写法、total 行。
 */
class ShellLsTest {

    @Test
    fun `普通行带空格文件名`() {
        val line = "drwxrwx--x  4 root   sdcard_rw    4096 2024-05-17 09:12 My Documents"
        val e = Shell.parseLine("/", line)
        assertTrue(e != null && e.isDir)
        assertEquals("My Documents", e!!.name)
    }

    @Test
    fun `英文月份日期`() {
        val line = "-rw-r--r--  1 root   root       10240 Dec  3 22:04 build.prop"
        val e = Shell.parseLine("/system", line)
        assertTrue(e != null && !e!!.isDir)
        assertEquals("build.prop", e!!.name)
        assertEquals(10240L, e!!.size)
    }

    @Test
    fun `符号链接取名字不取目标`() {
        val line = "lrwxrwxrwx  1 root   root          21 2024-01-01 00:00 sdcard -> /storage/self/primary"
        val e = Shell.parseLine("/", line)
        assertEquals("sdcard", e!!.name)
    }

    @Test
    fun `total 行被忽略`() {
        assertNull(Shell.parseLine("/", "total 128"))
        assertNull(Shell.parseLine("/", "总共 128"))
    }
}
