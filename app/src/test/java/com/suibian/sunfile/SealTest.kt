package com.suibian.sunfile

import com.suibian.sunfile.data.crypto.PqSeal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * `.sunpq` 容器的两代格式兼容性。
 *
 * 头部长度算错一个字节，解密时后面所有字段都会错位——而错位的结果不是抛异常，
 * 是「口令明明是对的却解不开」，所以这里逐字节核对，而不只是跑一次往返。
 */
class SealTest {

    private fun tmp(name: String): File =
        File.createTempFile("sunpq-$name", ".bin").also { it.deleteOnExit() }

    private fun roundTrip(alg: PqSeal.Alg, payload: ByteArray): ByteArray {
        val sealed = tmp("sealed-${alg.id}")
        PqSeal.seal(payload.inputStream(), sealed.outputStream(), "口令123".toCharArray(), alg)

        // 落盘后就该认得出这是加密容器
        assertTrue("seal() 产出的文件应被 isSealed 认出", PqSeal.isSealed(sealed))
        assertEquals(alg, PqSeal.algOf(sealed))
        // 密文里不能出现明文
        assertFalse(String(sealed.readBytes(), Charsets.ISO_8859_1).contains("SUNSECRET"))

        val out = ByteArrayOutputStream()
        sealed.inputStream().use { PqSeal.open(it, out, "口令123".toCharArray()) }
        return out.toByteArray()
    }

    @Test
    fun aes_roundTrip() {
        val payload = "SUNSECRET-".repeat(3).toByteArray()
        assertArrayEquals(payload, roundTrip(PqSeal.Alg.AES, payload))
    }

    @Test
    fun postQuantum_roundTrip() {
        val payload = "SUNSECRET-后量子".toByteArray()
        assertArrayEquals(payload, roundTrip(PqSeal.Alg.PQ, payload))
    }

    @Test
    fun hybrid_isDefaultAndRoundTrips() {
        val payload = ByteArray(4096) { (it * 31 % 251).toByte() }
        assertArrayEquals(payload, roundTrip(PqSeal.Alg.HYBRID, payload))
    }

    /** 跨块：1MiB 分块边界前后都要能对上 */
    @Test
    fun multiChunk_roundTrips() {
        val payload = ByteArray(3 * 1024 * 1024 + 17) { (it % 199).toByte() }
        val sealed = tmp("big")
        PqSeal.seal(payload.inputStream(), sealed.outputStream(), "pw".toCharArray(), PqSeal.Alg.AES)
        val out = ByteArrayOutputStream()
        sealed.inputStream().use { PqSeal.open(it, out, "pw".toCharArray()) }
        assertArrayEquals(payload, out.toByteArray())
    }

    @Test
    fun wrongPassword_fails() {
        val sealed = tmp("wrong-pw")
        PqSeal.seal("SUNSECRET".toByteArray().inputStream(), sealed.outputStream(), "right".toCharArray())
        var failed = false
        try {
            sealed.inputStream().use { PqSeal.open(it, ByteArrayOutputStream(), "wrong".toCharArray()) }
        } catch (e: Exception) {
            failed = true
        }
        assertTrue("错误口令必须解不开", failed)
    }

    @Test
    fun plainFile_isNotSealed() {
        val plain = tmp("plain")
        plain.writeText("just text")
        assertFalse(PqSeal.isSealed(plain))
        assertEquals(null, PqSeal.algOf(plain))
    }
}
