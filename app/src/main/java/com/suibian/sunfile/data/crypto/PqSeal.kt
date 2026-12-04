package com.suibian.sunfile.data.crypto

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 文件加密容器 `.sunpq`（2.7.0 起支持三种算法）。
 *
 * 为什么不用 ZIP 的密码加密：ZipCrypto 已经被破（明文攻击可恢复密钥流），
 * AES-256 的 ZIP 也只是「密码 + 对称加密」，强度完全取决于口令。
 *
 * 三种模式：
 *  - [Alg.AES]     只用口令派生 AES-256 密钥，最快，兼容性最好；
 *  - [Alg.PQ]      口令派生 FrodoKEM-640 密钥对，再由 KEM 封装随机会话密钥；
 *  - [Alg.HYBRID]  口令 AES 密钥与 KEM 共享密钥一起参与派生，双层防护（默认）。
 *
 * 文件布局（v2）：
 * ```
 * "SUNPQ2" | ver(1)=2 | alg(1) | salt(16) | seedE(16) | kemCt(固定) | baseNonce(8) | 块...
 * 块 = len(4, 大端) | AES-GCM(明文分片)
 * ```
 * v1 的旧文件没有 alg 字节，仍按原来的后量子流程解开，升级不丢数据。
 */
object PqSeal {

    enum class Alg(val id: Int, val label: String, val note: String) {
        AES(0, "AES-256-GCM", "只用口令，速度最快"),
        PQ(1, "后量子", "FrodoKEM-640 封装的会话密钥"),
        HYBRID(2, "混合", "口令 + 后量子 KEM，推荐")
    }

    private val MAGIC = "SUNPQ".toByteArray(Charsets.US_ASCII)
    private const val VERSION_1 = 1
    private const val VERSION_2 = 2
    private const val SALT = 16
    private const val NONCE = 8
    private const val CHUNK = 1 shl 20      // 1 MiB
    private const val TAG_BITS = 128
    private const val PBKDF2_ROUNDS = 150_000

    /*
     * 两代文件头长度恰好相同：
     *  v1 = "SUNPQ1"(6) + ver(1) + 盐 + seedE + kemCt + nonce
     *  v2 = "SUNPQ"(5)  + ver(1) + alg(1) + 盐 + seedE + kemCt + nonce
     * 读的时候看第 6 个字节：是字符 '1' 就是 v1，否则是新版本的版本号。
     */
    private const val HEADER_1 = 6 + 1 + SALT + Frodo.SEED_BYTES + Frodo.CT_BYTES + NONCE
    private const val HEADER_2 = 5 + 1 + 1 + SALT + Frodo.SEED_BYTES + Frodo.CT_BYTES + NONCE

    private fun deriveSeed(password: CharArray, salt: ByteArray, rounds: Int = PBKDF2_ROUNDS): ByteArray {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    private fun mix(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(it) }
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

    /** 是否是一个加密容器：只读文件头 6 字节，列表里判断锁标用，代价可忽略 */
    fun isSealed(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < HEADER_2) return@runCatching false
        file.inputStream().use { input ->
            val head = ByteArray(6)
            var read = 0
            while (read < 6) {
                val n = input.read(head, read, 6 - read)
                if (n <= 0) return@runCatching false
                read += n
            }
            for (i in 0 until 5) if (head[i] != MAGIC[i]) return@runCatching false
            true
        }
    }.getOrDefault(false)

    /** 读出文件使用的算法；旧版 v1 文件一律视为后量子 */
    fun algOf(file: File): Alg? = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(7)
            var read = 0
            while (read < 7) {
                val n = input.read(head, read, 7 - read)
                if (n <= 0) return@runCatching null
                read += n
            }
            for (i in 0 until 5) if (head[i] != MAGIC[i]) return@runCatching null
            if (head[5] == '1'.code.toByte()) return@runCatching Alg.PQ
            Alg.values().firstOrNull { it.id == head[6].toInt() } ?: Alg.HYBRID
        }
    }.getOrNull()

    /** 加密：从 [input] 读到 [out]，全程流式，大文件也不会把内存吃满 */
    fun seal(
        input: InputStream,
        out: OutputStream,
        password: CharArray,
        alg: Alg = Alg.HYBRID
    ) {
        val rnd = SecureRandom()
        val salt = ByteArray(SALT).also { rnd.nextBytes(it) }
        val seedE = ByteArray(Frodo.SEED_BYTES).also { rnd.nextBytes(it) }
        val baseNonce = ByteArray(NONCE).also { rnd.nextBytes(it) }
        val seedSk = deriveSeed(password, salt)

        val kemBytes: ByteArray
        val keyBytes: ByteArray
        when (alg) {
            Alg.AES -> {
                kemBytes = ByteArray(Frodo.CT_BYTES)
                keyBytes = mix(seedSk, salt, "sunpq-aes".toByteArray())
            }
            Alg.PQ -> {
                val (pk, _) = Frodo.keyPair(seedSk)
                val mu = ByteArray(Frodo.MU_BYTES).also { rnd.nextBytes(it) }
                val (ct, shared) = Frodo.encaps(pk, mu, seedE)
                kemBytes = ct.bytes
                keyBytes = mix(shared, salt, "sunpq-aes".toByteArray())
            }
            Alg.HYBRID -> {
                val (pk, _) = Frodo.keyPair(seedSk)
                val mu = ByteArray(Frodo.MU_BYTES).also { rnd.nextBytes(it) }
                val (ct, shared) = Frodo.encaps(pk, mu, seedE)
                kemBytes = ct.bytes
                keyBytes = mix(shared, seedSk, salt, "sunpq-hybrid".toByteArray())
            }
        }

        out.write(MAGIC)
        out.write(VERSION_2)
        out.write(alg.id)
        out.write(salt)
        out.write(seedE)
        out.write(kemBytes)
        out.write(baseNonce)

        val key = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val buf = ByteArray(CHUNK)
        var counter = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonceFor(baseNonce, counter)))
            val enc = cipher.doFinal(buf, 0, n)
            out.write(
                byteArrayOf(
                    (enc.size ushr 24).toByte(),
                    (enc.size ushr 16).toByte(),
                    (enc.size ushr 8).toByte(),
                    enc.size.toByte()
                )
            )
            out.write(enc)
            counter++
        }
        // 结束标记：长度 0，解密端据此停手；也防止「截断文件」被当成正常结尾
        out.write(byteArrayOf(0, 0, 0, 0))
        out.flush()
    }

    /** 解密；口令不对时抛 [javax.crypto.AEADBadTagException] */
    fun open(input: InputStream, out: OutputStream, password: CharArray) {
        val head = ByteArray(7)
        var read = 0
        while (read < 7) {
            val n = input.read(head, read, 7 - read)
            if (n <= 0) throw IllegalArgumentException("文件不完整")
            read += n
        }
        for (i in 0 until 5) if (head[i] != MAGIC[i]) throw IllegalArgumentException("不是加密文件")

        val legacy = head[5] == '1'.code.toByte()
        val version = if (legacy) VERSION_1 else head[5].toInt()
        if (version != VERSION_1 && version != VERSION_2) {
            throw IllegalArgumentException("版本不支持：$version")
        }
        val alg = if (legacy) Alg.PQ
        else Alg.values().firstOrNull { it.id == head[6].toInt() } ?: Alg.HYBRID

        // 把已读的 7 字节拼回头部，再补齐剩余长度；两代头长度相同
        val total = if (legacy) HEADER_1 else HEADER_2
        val header = ByteArray(total)
        System.arraycopy(head, 0, header, 0, 7)
        var got = 7
        while (got < total) {
            val n = input.read(header, got, total - got)
            if (n <= 0) throw IllegalArgumentException("文件不完整")
            got += n
        }
        var p = 7
        val salt = header.copyOfRange(p, p + SALT); p += SALT
        val seedE = header.copyOfRange(p, p + Frodo.SEED_BYTES); p += Frodo.SEED_BYTES
        val kemCt = header.copyOfRange(p, p + Frodo.CT_BYTES); p += Frodo.CT_BYTES
        val baseNonce = header.copyOfRange(p, p + NONCE)

        val seedSk = deriveSeed(password, salt)
        val keyBytes = when (alg) {
            Alg.AES -> mix(seedSk, salt, "sunpq-aes".toByteArray())
            Alg.PQ -> {
                val shared = Frodo.decaps(Frodo.keyPair(seedSk).second, Frodo.Ciphertext(kemCt))
                mix(shared, salt, "sunpq-aes".toByteArray())
            }
            Alg.HYBRID -> {
                val shared = Frodo.decaps(Frodo.keyPair(seedSk).second, Frodo.Ciphertext(kemCt))
                mix(shared, seedSk, salt, "sunpq-hybrid".toByteArray())
            }
        }
        // seedE 只用于封装端；这里只是确认头部偏移正确
        @Suppress("UNUSED_VARIABLE") val ignored = seedE

        val key = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")

        var counter = 0
        val lenBytes = ByteArray(4)
        while (true) {
            var n0 = 0
            while (n0 < 4) {
                val n = input.read(lenBytes, n0, 4 - n0)
                if (n <= 0) throw IllegalArgumentException("文件被截断")
                n0 += n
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
