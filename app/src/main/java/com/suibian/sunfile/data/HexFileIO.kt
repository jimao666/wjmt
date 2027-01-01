package com.suibian.sunfile.data

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Bounded safe write: preserves the original until a complete temp file is available. */
object HexFileIO {
    fun sha256(file: File, maxBytes: Long = Long.MAX_VALUE): String? = runCatching {
        if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() > maxBytes) return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) return null
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }.getOrNull()

    fun save(file: File, bytes: ByteArray, maxBytes: Int = HexBuffer.MAX_BYTES * 2, expectedSha256: String? = null): Boolean {
        if (bytes.size > maxBytes) return false
        val target = file.absoluteFile.normalize()
        if (expectedSha256 != null && sha256(target, maxBytes.toLong()) != expectedSha256) return false
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory || target.canonicalFile != target) return false
        val temp = runCatching { File.createTempFile(".hex-edit-", ".tmp", parent) }.getOrNull() ?: return false
        return try {
            RandomAccessFile(temp, "rw").use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            // Refuse to replace a symlink discovered after the caller opened the file.
            if (target.exists() && (Files.isSymbolicLink(target.toPath()) || target.canonicalFile != target)) return false
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { Files.deleteIfExists(temp.toPath()) }
        }
    }
}
