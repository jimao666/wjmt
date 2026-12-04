package com.suibian.sunfile

import com.suibian.sunfile.data.crypto.Frodo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * 后量子 KEM 的往返测试。
 *
 * 这里不测「安全性」（那要靠密码学审计），只测一件事：
 * 同一对密钥封装出来的共享密钥，解封装必须一字不差 —— 只要有一项还原错位，
 * 用户解出来的文件就是坏的，而且错得很安静。
 */
class FrodoTest {

    @Test
    fun sharedSecretSurvivesRoundTrip() {
        val rnd = SecureRandom()
        repeat(3) { round ->
            val seed = ByteArray(32).also { rnd.nextBytes(it) }
            val (pk, sk) = Frodo.keyPair(seed)
            val mu = ByteArray(Frodo.MU_BYTES).also { rnd.nextBytes(it) }
            val seedE = ByteArray(Frodo.SEED_BYTES).also { rnd.nextBytes(it) }
            val (ct, keyA) = Frodo.encaps(pk, mu, seedE)
            val keyB = Frodo.decaps(sk, ct)
            assertTrue("第 $round 轮共享密钥不一致", keyA.contentEquals(keyB))
        }
    }

    @Test
    fun publicKeySerializationIsStable() {
        val rnd = SecureRandom()
        val seed = ByteArray(32).also { rnd.nextBytes(it) }
        val (pk, _) = Frodo.keyPair(seed)
        val encoded = pk.encode()
        val back = Frodo.PublicKey.decode(encoded)
        assertArrayEquals(pk.seedA, back.seedA)
        assertArrayEquals(pk.b, back.b)
    }

    @Test
    fun wrongKeyProducesDifferentSecret() {
        val rnd = SecureRandom()
        val (pk, _) = Frodo.keyPair(ByteArray(32).also { rnd.nextBytes(it) })
        val (_, otherSk) = Frodo.keyPair(ByteArray(32).also { rnd.nextBytes(it) })
        val mu = ByteArray(Frodo.MU_BYTES).also { rnd.nextBytes(it) }
        val seedE = ByteArray(Frodo.SEED_BYTES).also { rnd.nextBytes(it) }
        val (ct, keyA) = Frodo.encaps(pk, mu, seedE)
        val keyB = Frodo.decaps(otherSk, ct)
        assertTrue("用错私钥不该解出同一个密钥", !keyA.contentEquals(keyB))
    }
}
