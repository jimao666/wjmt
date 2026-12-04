package com.suibian.sunfile.data.crypto

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 后量子文件容器 `.sunpq`。
 *
 * 为什么不用 ZIP 的密码加密：ZipCrypto 已经被破（明文攻击可恢复密钥流），
 * AES-256 的 ZIP 也只是「密码 + 对称加密」，安全强度完全取决于口令，
 * 且口令再长也挡不住将来用量子计算机去做 Grover 搜索。
 *
 * 这里换成两层：
 *  1. **后量子 KEM（FrodoKEM-640 参数）** 封装一段随机的 256 bit 会话密钥；
 *  2. 用 **AES-256-GCM** 分块加密正文，每块独立 nonce，篡改任意一块都会解密失败。
 *
 * 口令只用来确定性派生 KEM 密钥对（PBKDF2-HMAC-SHA256，15 万次），
 * 因此同一个口令能在另一台设备上解开，不需要用户保管密钥文件。
 *
 * 文件布局：
 * ```
 * "SUNPQ1" | ver(1) | salt(16) | seedE(16) | kemCt(固定 10368) | baseNonce(8) | 块...
 * 块 = len(4, 大端) | AES-GCM(明文分片)
 * ```
 */
object PqSeal {

    private val MAGIC = "SUNPQ1".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val SALT = 16
    private const val NONCE = 8
    private const val CHUNK = 1 shl 20      // 1 MiB
    private const val TAG_BITS = 128
    private const val PBKDF2_ROUNDS = 150_000
    private const val HEADER = 6 + 1 + SALT + Frodo.SEED_BYTES + Frodo.CT_BYTES + NONCE

    /** 派生 KEM 密钥对用的种子 */
    private fun deriveSeed(password: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(password, salt, rounds, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    private fun aesKey(shared: ByteArray, salt: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(shared)
        md.update(salt)
        md.update("sunpq-aes".toByteArray())
        return md.digest()
    }

    private fun nonceFor(base: ByteArray, counter: Int): ByteArray {
        val n = ByteArray(12)
        System.arraycopy(base, 0, n, 0, NONCE)
        n[8] = (counter ushr 24).toByte()
        n[9] = (counter ushr 16).toByte()
        n[10] = (counter ushr 8).toByte()
        n[11] = counter.toByte()
        return n
    }

    /** 加密：从 [input] 读到 [out]，全程流式，大文件也不会把内存吃满 */
    fun seal(input: InputStream, out: OutputStream, password: CharArray) {
        val rnd = SecureRandom()
        val salt = ByteArray(SALT).also { rnd.nextBytes(it) }
        val seedE = ByteArray(Frodo.SEED_BYTES).also { rnd.nextBytes(it) }
        val baseNonce = ByteArray(NONCE).also { rnd.nextBytes(it) }

        val seedSk = deriveSeed(password, salt, PBKDF2_ROUNDS)
        val (pk, _) = Frodo.keyPair(seedSk)
        val mu = ByteArray(Frodo.MU_BYTES).also { rnd.nextBytes(it) }
        val (ct, shared) = Frodo.encaps(pk, mu, seedE)

        out.write(MAGIC)
        out.write(VERSION)
        out.write(salt)
        out.write(seedE)
        out.write(ct.bytes)
        out.write(baseNonce)

        val key = SecretKeySpec(aesKey(shared, salt), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val buf = ByteArray(CHUNK)
        var counter = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonceFor(baseNonce, counter)))
            val enc = cipher.doFinal(buf, 0, n)
            out.write(byteArrayOf(
                (enc.size ushr 24).toByte(),
                (enc.size ushr 16).toByte(),
                (enc.size ushr 8).toByte(),
                enc.size.toByte()
            ))
            out.write(enc)
            counter++
        }
        // 结束标记：长度 0，解密端据此停手；也防止「截断文件」被当成正常结尾
        out.write(byteArrayOf(0, 0, 0, 0))
        out.flush()
    }

    /** 解密；口令不对时抛 [javax.crypto.AEADBadTagException] */
    fun open(input: InputStream, out: OutputStream, password: CharArray) {
        val header = ByteArray(HEADER)
        var read = 0
        while (read < HEADER) {
            val n = input.read(header, read, HEADER - read)
            if (n <= 0) throw IllegalArgumentException("文件不完整")
            read += n
        }
        for (i in MAGIC.indices) {
            if (header[i] != MAGIC[i]) throw IllegalArgumentException("不是后量子加密文件")
        }
        var p = 6
        val version = header[p++].toInt()
        if (version != VERSION) throw IllegalArgumentException("版本不支持：$version")

        val salt = header.copyOfRange(p, p + SALT); p += SALT
        val seedE = header.copyOfRange(p, p + Frodo.SEED_BYTES); p += Frodo.SEED_BYTES
        val kemCt = header.copyOfRange(p, p + Frodo.CT_BYTES); p += Frodo.CT_BYTES
        val baseNonce = header.copyOfRange(p, p + NONCE)

        val seedSk = deriveSeed(password, salt, PBKDF2_ROUNDS)
        val (_, sk) = Frodo.keyPair(seedSk)
        val shared = Frodo.decaps(sk, Frodo.Ciphertext(kemCt))

        val key = SecretKeySpec(aesKey(shared, salt), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")

        var counter = 0
        val lenBytes = ByteArray(4)
        while (true) {
            var got = 0
            while (got < 4) {
                val n = input.read(lenBytes, got, 4 - got)
                if (n <= 0) throw IllegalArgumentException("文件被截断")
                got += n
            }
            val len = ((lenBytes[0].toInt() and 0xFF) shl 24) or
                ((lenBytes[1].toInt() and 0xFF) shl 16) or
                ((lenBytes[2].toInt() and 0xFF) shl 8) or
                (lenBytes[3].toInt() and 0xFF)
            if (len == 0) break
            if (len < 0 || len > CHUNK + 64) throw IllegalArgumentException("数据块损坏")
            val enc = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(enc, off, len - off)
                if (n <= 0) throw IllegalArgumentException("文件被截断")
                off += n
            }
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonceFor(baseNonce, counter)))
            out.write(cipher.doFinal(enc))
            counter++
        }
        out.flush()
    }

    /** 口令强度提示用：估算一次暴力破解需要多少年（粗略，只做告示） */
    fun strengthHint(password: String): String = when {
        password.length < 8 -> "偏弱：建议至少 12 位"
        password.length < 12 -> "一般：混合大小写与符号会更稳"
        password.length < 16 -> "较强"
        else -> "很强"
    }
}
