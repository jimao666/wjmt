package com.suibian.sunfile

import com.suibian.sunfile.data.PathState
import com.suibian.sunfile.data.SafPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 本地存储「目录不存在」那一类问题的回归测试。
 *
 * 关键是两件事：tree URI 的 docId 不能一律当成 /storage/<docId>，
 * 以及「没权限」不能报成「不存在」。
 */
class SafPathTest {

    @Test
    fun `内部存储按卷名映射`() {
        val a = SafPath.EXTERNAL_AUTHORITY
        assertEquals("/storage/emulated/0/Download", SafPath.toRealPath(a, "primary:Download"))
        assertEquals("/storage/emulated/0", SafPath.toRealPath(a, "primary:"))
        assertEquals("/storage/emulated/0", SafPath.toRealPath(a, "primary"))
        assertEquals("/storage/1A2B-3C4D/Movies", SafPath.toRealPath(a, "1A2B-3C4D:Movies"))
    }

    @Test
    fun `第三方提供者的docId就是真实路径`() {
        // Termux：以前被拼成 /storage/data/data/com.termux/files/home，点开就是「目录不存在」
        assertEquals(
            "/data/data/com.termux/files/home",
            SafPath.toRealPath("com.termux.documents", "data/data/com.termux/files/home")
        )
        assertEquals(
            "/data/data/com.termux/files/usr",
            SafPath.toRealPath("com.termux.documents", "/data/data/com.termux/files/usr")
        )
    }

    @Test
    fun `认不出的提供者宁可不给路径`() {
        // 网盘的文件 ID 是编号，不是路径；硬拼只会得到一条不存在的路径
        assertNull(SafPath.toRealPath("com.google.android.apps.docs.storage", "1AbCdEf_xyz"))
        assertNull(SafPath.toRealPath("com.android.providers.downloads.documents", "raw:/storage/emulated/0/Download"))
        assertNull(SafPath.toRealPath(SafPath.EXTERNAL_AUTHORITY, "   "))
    }

    @Test
    fun `路径归一化`() {
        assertEquals("/storage/emulated/0", SafPath.normalize("//storage//emulated/0/"))
        assertEquals("/", SafPath.normalize("/"))
        assertEquals("/", SafPath.normalize("   "))
        assertEquals("/", SafPath.normalize("//"))
        assertEquals(
            "/data/data/com.termux/files/home",
            SafPath.normalize("/data/data/com.termux/files/home/")
        )
    }

    @Test
    fun `没权限不能报成不存在`() {
        assertEquals(PathState.DENIED, SafPath.parseProbe("stat: 'x': Permission denied"))
        assertEquals(PathState.MISSING, SafPath.parseProbe("stat: 'x': No such file or directory"))
        assertEquals(PathState.DIR, SafPath.parseProbe("D"))
        assertEquals(PathState.FILE, SafPath.parseProbe("F"))
        assertEquals(PathState.DIR, SafPath.parseProbe("directory"))
        assertEquals(PathState.FILE, SafPath.parseProbe("regular file"))
        // shell 完全没跑通：不确定就不下结论，交给上层说「没权限」而不是「不存在」
        assertEquals(PathState.DENIED, SafPath.parseProbe(""))
    }
}
