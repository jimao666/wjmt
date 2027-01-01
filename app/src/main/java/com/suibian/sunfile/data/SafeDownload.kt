package com.suibian.sunfile.data

import java.io.File
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

/** 本地下载边界；不覆盖已有条目。并非对恶意并发替换父目录的沙箱。 */
object SafeDownload {
    fun validateName(name: String): String {
        require(name.isNotBlank() && name != "." && name != ".." && name.length <= 240 &&
            name.none { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }) { "非法下载名称" }
        return name
    }

    fun directory(parent: File, name: String): File {
        validateName(name)
        // 系统提供的 cacheDir / Download 可能包含 /sdcard 等系统别名；先固定可信父目录。
        val base = parent.canonicalFile
        Files.createDirectories(base.toPath())
        val child = File(base, name)
        require(child.canonicalFile == child) { "下载子目录不能是链接" }
        Files.createDirectories(child.toPath())
        require(Files.isDirectory(child.toPath(), NOFOLLOW_LINKS) && child.canonicalFile == child) { "下载目录无效" }
        return child
    }

    fun writeUnique(dir: File, name: String, write: (OutputStream) -> Unit): File {
        validateName(name)
        val base = dir.absoluteFile.normalize()
        require(base.canonicalFile == base && Files.isDirectory(base.toPath(), NOFOLLOW_LINKS)) { "下载目录无效或包含链接" }
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot)
        val extension = name.substring(dot)
        for (index in 0..9999) {
            val candidate = File(base, if (index == 0) name else "$stem ($index)$extension")
            val channel = try {
                Files.newByteChannel(candidate.toPath(), setOf(CREATE_NEW, WRITE, NOFOLLOW_LINKS))
            } catch (_: java.nio.file.FileAlreadyExistsException) { continue }
            try {
                Channels.newOutputStream(channel).use(write)
                return candidate
            } catch (failure: Throwable) {
                runCatching { channel.close() }.exceptionOrNull()?.let { failure.addSuppressed(it) }
                runCatching { Files.deleteIfExists(candidate.toPath()) }.exceptionOrNull()?.let { failure.addSuppressed(it) }
                throw failure
            }
        }
        error("同名下载过多，请整理目录后重试")
    }
}
