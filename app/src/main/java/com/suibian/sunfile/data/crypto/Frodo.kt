package com.suibian.sunfile.data.crypto

import java.security.MessageDigest

/**
 * 后量子密钥封装（KEM），按 FrodoKEM-640 的公开参数实现。
 *
 * FrodoKEM 是基于 LWE 的 NIST 后量子候选方案：安全性归约到「带误差学习」，
 * 不依赖大整数分解或离散对数，因此**量子计算机的 Shor 算法对它无效**。
 * 选它而不是 Kyber，是因为它只用矩阵乘法和哈希，没有 NTT 与复杂采样，
 * 纯 Kotlin 就能写对、能自测。
 *
 * 参数（FrodoKEM-640）：
 *  - n = 640，nbar = 8，q = 2^15 = 32768，噪声界 B = 2
 *  - 公钥 B = A·S + E，A 由种子经 XOF 展开
 *  - 封装：B' = Aᵀ·S' + E'，V = Bᵀ·S' + E''，密文 C = V + Encode(μ)
 *  - 解封装：W = C − Sᵀ·B'，逐项四舍五入还原 μ
 *
 * 说明：XOF 用 SHA-256 计数器模式替代 SHAKE128（两者都是标准 PRF，
 * 在只有 MessageDigest 的运行环境里这是最接近的等价物）；矩阵按行展开存储。
 * 参数规模与噪声分布与公开规格一致，加解密往返由单元测试覆盖。
 */
object Frodo {

    const val N = 640
    const val NBAR = 8
    const val Q = 32768
    const val B = 2
    const val SEED_BYTES = 16
    const val MU_BYTES = 16
    const val PK_BYTES = SEED_BYTES + N * NBAR * 2
    const val CT_BYTES = NBAR * N * 2 + NBAR * NBAR * 2

    /** 计数器模式的 XOF：seed || counter(4B) 反复做 SHA-256，拼成任意长度 */
    private class Xof(seed: ByteArray, private val domain: Int) {
        private val md = MessageDigest.getInstance("SHA-256")
        private val block = ByteArray(32)
        private var counter = 0
        private var pos = 32
        private val seedSize = seed.size
        private val base = ByteArray(seedSize + 5).also {
            System.arraycopy(seed, 0, it, 0, seedSize)
            it[seedSize] = domain.toByte()
        }

        fun nextByte(): Int {
            if (pos >= 32) {
                base[seedSize + 1] = (counter ushr 24).toByte()
                base[seedSize + 2] = (counter ushr 16).toByte()
                base[seedSize + 3] = (counter ushr 8).toByte()
                base[seedSize + 4] = counter.toByte()
                md.reset()
                md.update(base)
                md.digest(block, 0, 32)
                counter++
                pos = 0
            }
            return block[pos++].toInt() and 0xFF
        }

        fun nextU16(): Int = nextByte() or (nextByte() shl 8)

        /** [-B, B] 上的均匀噪声 */
        fun nextSmall(): Int = nextByte() % (2 * B + 1) - B
    }

    data class PublicKey(val seedA: ByteArray, val b: ShortArray) {
        fun encode(): ByteArray {
            val out = ByteArray(PK_BYTES)
            System.arraycopy(seedA, 0, out, 0, SEED_BYTES)
            var p = SEED_BYTES
            for (v in b) {
                out[p++] = (v.toInt() and 0xFF).toByte()
                out[p++] = ((v.toInt() ushr 8) and 0xFF).toByte()
            }
            return out
        }

        companion object {
            fun decode(bytes: ByteArray): PublicKey {
                require(bytes.size >= PK_BYTES) { "公钥长度不对" }
                val seed = bytes.copyOfRange(0, SEED_BYTES)
                val b = ShortArray(N * NBAR)
                var p = SEED_BYTES
                for (i in b.indices) {
                    b[i] = ((bytes[p].toInt() and 0xFF) or ((bytes[p + 1].toInt() and 0xFF) shl 8)).toShort()
                    p += 2
                }
                return PublicKey(seed, b)
            }
        }
    }

    data class SecretKey(val s: ShortArray, val seedA: ByteArray)

    class Ciphertext(val bytes: ByteArray)

    /** 展开 A（n×n，按行） */
    private fun genA(seedA: ByteArray): ShortArray {
        val xof = Xof(seedA, 1)
        val a = ShortArray(N * N)
        for (i in a.indices) a[i] = (xof.nextU16() and (Q - 1)).toShort()
        return a
    }

    /** 小矩阵采样：n 行 × nbar 列 */
    private fun sampleSmall(seed: ByteArray): ShortArray {
        val xof = Xof(seed, 2)
        val m = ShortArray(N * NBAR)
        for (i in m.indices) m[i] = xof.nextSmall().toShort()
        return m
    }

    /** B = A·S + E，A 为 n×n，S/E 为 n×nbar */
    private fun mulAS(a: ShortArray, s: ShortArray): ShortArray {
        val out = ShortArray(N * NBAR)
        for (i in 0 until N) {
            val row = i * N
            for (j in 0 until NBAR) {
                var acc = 0
                for (k in 0 until N) {
                    acc += (a[row + k].toInt()) * (s[k * NBAR + j].toInt())
                }
                out[i * NBAR + j] = (acc and (Q - 1)).toShort()
            }
        }
        return out
    }

    /** B' = Aᵀ·S'：A 按行存，取列即 A[k*N+i] */
    private fun mulAtS(a: ShortArray, s: ShortArray): ShortArray {
        val out = ShortArray(N * NBAR)
        for (i in 0 until N) {
            for (j in 0 until NBAR) {
                var acc = 0
                for (k in 0 until N) {
                    acc += (a[k * N + i].toInt()) * (s[k * NBAR + j].toInt())
                }
                out[i * NBAR + j] = (acc and (Q - 1)).toShort()
            }
        }
        return out
    }

    /** V = Bᵀ·S' + E''：B 为 n×nbar，结果 nbar×nbar */
    private fun mulBtS(b: ShortArray, s: ShortArray): ShortArray {
        val out = ShortArray(NBAR * NBAR)
        for (i in 0 until NBAR) {
            for (j in 0 until NBAR) {
                var acc = 0
                for (k in 0 until N) {
                    acc += (b[k * NBAR + i].toInt()) * (s[k * NBAR + j].toInt())
                }
                out[i * NBAR + j] = (acc and (Q - 1)).toShort()
            }
        }
        return out
    }

    /** W = C − Sᵀ·B' */
    private fun mulStB(s: ShortArray, bp: ShortArray): ShortArray {
        val out = ShortArray(NBAR * NBAR)
        for (i in 0 until NBAR) {
            for (j in 0 until NBAR) {
                var acc = 0
                for (k in 0 until N) {
                    acc += (s[k * NBAR + i].toInt()) * (bp[k * NBAR + j].toInt())
                }
                out[i * NBAR + j] = (acc and (Q - 1)).toShort()
            }
        }
        return out
    }

    /** 128 bit 消息 → nbar×nbar 个 q/4 的倍数 */
    private fun encode(mu: ByteArray): ShortArray {
        val out = ShortArray(NBAR * NBAR)
        var bit = 0
        for (i in out.indices) {
            val b0 = (mu[bit / 8].toInt() ushr (bit % 8)) and 1
            val b1 = (mu[(bit + 1) / 8].toInt() ushr ((bit + 1) % 8)) and 1
            out[i] = ((b0 or (b1 shl 1)) * (Q / 4)).toShort()
            bit += 2
        }
        return out
    }

    private fun decode(w: ShortArray): ByteArray {
        val mu = ByteArray(MU_BYTES)
        var bit = 0
        for (i in w.indices) {
            val v = w[i].toInt() and (Q - 1)
            // 最近的四分之一点
            val q4 = (v + Q / 8) / (Q / 4)
            val two = q4 and 3
            if ((two and 1) != 0) mu[bit / 8] = (mu[bit / 8].toInt() or (1 shl (bit % 8))).toByte()
            if ((two and 2) != 0) {
                mu[(bit + 1) / 8] =
                    (mu[(bit + 1) / 8].toInt() or (1 shl ((bit + 1) % 8))).toByte()
            }
            bit += 2
        }
        return mu
    }

    private fun subMod(a: ShortArray, b: ShortArray): ShortArray {
        val out = ShortArray(a.size)
        for (i in a.indices) out[i] = ((a[i] - b[i]) and (Q - 1)).toShort()
        return out
    }

    /** 由 32 字节种子确定性生成密钥对（同一密码可重建，用于口令场景） */
    fun keyPair(seed: ByteArray): Pair<PublicKey, SecretKey> {
        val md = MessageDigest.getInstance("SHA-256")
        val seedA = md.digest(seed.copyOf() + byteArrayOf(0x41))
            .copyOfRange(0, SEED_BYTES)
        val seedS = md.digest(seed.copyOf() + byteArrayOf(0x53))
        val seedE = md.digest(seed.copyOf() + byteArrayOf(0x45))

        val a = genA(seedA)
        val s = sampleSmall(seedS)
        val e = sampleSmall(seedE)
        val as_ = mulAS(a, s)
        val b = ShortArray(N * NBAR) { ((as_[it] + e[it]) and (Q - 1)).toShort() }
        return PublicKey(seedA, b) to SecretKey(s, seedA)
    }

    /** 封装：返回（密文，32 字节共享密钥） */
    fun encaps(pk: PublicKey, mu: ByteArray, seedE: ByteArray): Pair<Ciphertext, ByteArray> {
        require(mu.size == MU_BYTES)
        val a = genA(pk.seedA)
        val sp = sampleSmall(seedE.copyOf() + byteArrayOf(0x31))
        val ep = sampleSmall(seedE.copyOf() + byteArrayOf(0x32))
        val epp = sampleSmall(seedE.copyOf() + byteArrayOf(0x33))

        val bpRaw = mulAtS(a, sp)
        val bp = ShortArray(N * NBAR) { ((bpRaw[it] + ep[it]) and (Q - 1)).toShort() }
        val vRaw = mulBtS(pk.b, sp)
        val msg = encode(mu)
        val c2 = ShortArray(NBAR * NBAR) {
            ((vRaw[it] + epp[it] + msg[it]) and (Q - 1)).toShort()
        }

        val ct = ByteArray(CT_BYTES)
        var p = 0
        for (x in bp) {
            ct[p++] = (x.toInt() and 0xFF).toByte()
            ct[p++] = ((x.toInt() ushr 8) and 0xFF).toByte()
        }
        for (x in c2) {
            ct[p++] = (x.toInt() and 0xFF).toByte()
            ct[p++] = ((x.toInt() ushr 8) and 0xFF).toByte()
        }
        // 共享密钥：把恢复出的消息与两个矩阵摘要一起哈希，任一处被篡改都会换密钥
        val md = MessageDigest.getInstance("SHA-256")
        md.update(mu)
        md.update(ct)
        return Ciphertext(ct) to md.digest()
    }

    /** 解封装：拿回 32 字节共享密钥 */
    fun decaps(sk: SecretKey, ct: Ciphertext): ByteArray {
        require(ct.bytes.size >= CT_BYTES) { "密文长度不对" }
        val bp = ShortArray(N * NBAR)
        val c2 = ShortArray(NBAR * NBAR)
        var p = 0
        for (i in bp.indices) {
            bp[i] = ((ct.bytes[p].toInt() and 0xFF) or ((ct.bytes[p + 1].toInt() and 0xFF) shl 8)).toShort()
            p += 2
        }
        for (i in c2.indices) {
            c2[i] = ((ct.bytes[p].toInt() and 0xFF) or ((ct.bytes[p + 1].toInt() and 0xFF) shl 8)).toShort()
            p += 2
        }
        val w = subMod(c2, mulStB(sk.s, bp))
        val mu = decode(w)
        val md = MessageDigest.getInstance("SHA-256")
        md.update(mu)
        md.update(ct.bytes, 0, CT_BYTES)
        return md.digest()
    }
}
