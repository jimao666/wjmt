package com.suibian.sunfile.data

import net.lingala.zip4j.ZipFile as Z4File
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.AesVersion
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/** 用户取消压缩/解压流程。 */
class ArchiveCancelled : Exception("已取消")

/**
 * ZIP 专用读写层。密码只在调用方会话内传递，不落盘。
 */
object ZipArchive {

    data class Item(
        val name: String,
        val isDir: Boolean,
        val size: Long,
        val compressed: Long,
        val time: Long,
        val encrypted: Boolean
    )

    data class Meta(
        val encrypted: Boolean,
        val readOnly: Boolean,
        val corrupt: Boolean,
        val error: String = ""
    ) {
        val writable: Boolean get() = !encrypted && !readOnly && !corrupt

        /** 不可写时的原因，用于菜单置灰提示与弹窗标题。 */
        val blockedReason: String? get() = when {
            encrypted -> "压缩包已加密，需先解密才能修改"
            corrupt -> error.ifBlank { "压缩包已损坏，无法修改" }
            readOnly -> "压缩包所在位置只读，无法修改"
            else -> null
        }
    }

    data class Progress(
        val currentFile: String,
        val done: Int,
        val total: Int,
        val doneBytes: Long,
        val totalBytes: Long
    )

    private fun headers(file: File, password: String?): List<net.lingala.zip4j.model.FileHeader> {
        val zf = if (password.isNullOrEmpty()) Z4File(file) else Z4File(file, password.toCharArray())
        return zf.fileHeaders
    }

    private fun normalizeEntryName(name: String): String = name.replace('\\', '/').trimStart('/')

    /** 去掉上层目录：`iapp/mm/wj/a.txt` + `iapp/mm` -> `wj/a.txt`。 */
    private fun stripEntryPrefix(name: String, prefix: String): String {
        val clean = normalizeEntryName(prefix).trim('/')
        if (clean.isEmpty()) return name
        return when {
            name.trimEnd('/') == clean -> name.substringAfterLast('/')
            name.startsWith("$clean/") -> name.removePrefix("$clean/")
            else -> name
        }
    }

    fun items(file: File, password: String? = null): List<Item> = headers(file, password).map { h ->
        Item(
            name = normalizeEntryName(h.fileName),
            isDir = h.isDirectory,
            size = h.uncompressedSize.coerceAtLeast(0),
            compressed = h.compressedSize.coerceAtLeast(0),
            time = runCatching { h.lastModifiedTimeEpoch }.getOrDefault(0L),
            encrypted = runCatching { h.isEncrypted }.getOrDefault(false)
        )
    }

    /**
     * 只读、加密、损坏状态；加密包不尝试解压。
     *
     * 只用于 ZIP：7z / rar 必须走 [Archives.metaOf]，否则会把「不是 ZIP」
     * 误判成「损坏」，连带着把加密判断也吃掉。
     */
    fun meta(file: File, password: String? = null): Meta {
        if (!isZipLike(file)) {
            return Meta(encrypted = false, readOnly = !file.canWrite(), corrupt = false)
        }
        val readOnly = !file.canWrite() || file.parentFile?.canWrite() == false
        val listed = runCatching { headers(file, password) }
        if (listed.isSuccess) {
            val encrypted = listed.getOrNull().orEmpty().any { runCatching { it.isEncrypted }.getOrDefault(false) }
            return Meta(encrypted = encrypted, readOnly = readOnly, corrupt = false)
        }
        val err = listed.exceptionOrNull()
        val text = err?.message.orEmpty()
        val looksPassword = text.contains("password", true) || text.contains("密码") ||
            text.contains("encrypted", true) || text.contains("encrypt", true)
        if (looksPassword || Archives.needsPassword(file)) {
            return Meta(encrypted = true, readOnly = readOnly, corrupt = false)
        }
        return Meta(encrypted = false, readOnly = readOnly, corrupt = true, error = text.ifBlank { "压缩包已损坏" })
    }

    /** 名字上是不是 ZIP 家族（用于拦住 7z / rar 被当 ZIP 解析）。 */
    private fun isZipLike(file: File): Boolean =
        Archives.kindOf(file) == Archives.Kind.ZIP

    /** 校验密码：加密条目能读出第一个字节即认为正确。 */
    fun verifyPassword(file: File, password: String): Boolean {
        val headers = runCatching { headers(file, password) }.getOrElse { return false }
        val encrypted = headers.firstOrNull { !it.isDirectory && runCatching { it.isEncrypted }.getOrDefault(false) }
            ?: return true
        return runCatching {
            Z4File(file, password.toCharArray()).getInputStream(encrypted).use { it.read() }
            true
        }.getOrDefault(false)
    }

    fun read(file: File, name: String, password: String? = null, maxBytes: Long = 512 * 1024): ByteArray {
        val zf = if (password.isNullOrEmpty()) Z4File(file) else Z4File(file, password.toCharArray())
        val normalizedName = normalizeEntryName(name)
        val header = zf.getFileHeader(name) ?: zf.fileHeaders.firstOrNull {
            normalizeEntryName(it.fileName) == normalizedName
        } ?: throw IOException("压缩包内不存在该文件")
        if (header.isDirectory) throw IOException("这是一个文件夹")
        return zf.getInputStream(header).use { input ->
            require(maxBytes > 0) { "读取上限必须大于 0" }
            val limit = maxBytes.coerceAtMost(Int.MAX_VALUE.toLong())
            val out = ByteArrayOutputStream(minOf(limit, 64L * 1024).toInt())
            val buf = ByteArray(128 * 1024)
            var remaining = limit
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            out.toByteArray()
        }
    }

    /**
     * 提取条目：names 为 null 表示全部；文件夹按前缀展开。
     * 返回实际写出的文件，便于解压后自动跳转并高亮。
     */
    fun extract(
        file: File,
        names: List<String>?,
        destDir: File,
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
        onFile: (File) -> Unit = {},
        isCancelled: () -> Boolean = { false },
        /**
         * 去掉的上层目录：从包里复制 `iapp/mm/wj` 时传 `iapp/mm`，
         * 目标里得到的是 `wj/...`，而不是把整条父目录一起搬过去。
         */
        stripPrefix: String = ""
    ): List<File> {
        val zf = if (password.isNullOrEmpty()) Z4File(file) else Z4File(file, password.toCharArray())
        val all = zf.fileHeaders
        val wanted = LinkedHashSet<String>()
        if (names == null) {
            all.forEach { if (!it.isDirectory) wanted.add(it.fileName) }
        } else {
            names.forEach { raw ->
                val name = normalizeEntryName(raw).trimEnd('/')
                val exact = all.filter { normalizeEntryName(it.fileName).trimEnd('/') == name }
                if (exact.any { it.isDirectory }) {
                    val prefix = "$name/"
                    all.forEach {
                        if (normalizeEntryName(it.fileName).startsWith(prefix) && !it.isDirectory) wanted.add(it.fileName)
                    }
                } else if (exact.isNotEmpty()) {
                    exact.forEach { if (!it.isDirectory) wanted.add(it.fileName) }
                } else {
                    // 前缀匹配（多选目录时传入的就是目录名）；包内路径分隔符可能是反斜杠。
                    val prefix = "$name/"
                    all.forEach {
                        if (normalizeEntryName(it.fileName).startsWith(prefix) && !it.isDirectory) wanted.add(it.fileName)
                    }
                }
            }
        }
        val targets = all.filter { it.fileName in wanted && !it.isDirectory }
        val totalBytes = targets.sumOf { it.uncompressedSize.coerceAtLeast(0) }
        var doneBytes = 0L
        val out = ArrayList<File>()
        destDir.mkdirs()
        targets.forEachIndexed { index, header ->
            if (isCancelled()) throw ArchiveCancelled()
            // ZIP 条目有时使用反斜杠分隔符；统一后再落盘，确保目录浏览与解压路径一致。
            val normalizedName = normalizeEntryName(header.fileName)
            val rel = stripEntryPrefix(normalizedName, stripPrefix)
            val target = safeTarget(destDir, rel)
                ?: throw IOException("非法条目路径：${header.fileName}")
            target.parentFile?.mkdirs()
            onProgress(Progress(header.fileName, index, targets.size, doneBytes, totalBytes))
            zf.getInputStream(header).use { input ->
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw ArchiveCancelled()
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        doneBytes += n
                        onProgress(Progress(header.fileName, index, targets.size, doneBytes, totalBytes))
                    }
                }
            }
            out.add(target)
            onFile(target)
        }
        return out
    }

    /**
     * 流式创建 ZIP，支持压缩级别、AES 密码、进度和取消。
     * 取消或失败会删除半成品，不留下坏包。
     */
    fun create(
        sources: List<File>,
        dest: File,
        level: Int = 6,
        password: String? = null,
        onProgress: (Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Int {
        val destPath = runCatching { dest.canonicalPath }.getOrDefault(dest.absolutePath)
        val files = ArrayList<Pair<String, File>>()
        sources.forEach { collect(it, it.name, files, destPath, 0) }
        if (files.isEmpty()) return 0
        val totalBytes = files.sumOf { it.second.length() }
        val temp = File(dest.parentFile, ".${dest.name}.part")
        temp.delete()
        val passwordChars = password?.takeIf { it.isNotEmpty() }?.toCharArray()
        val zf = if (passwordChars != null) Z4File(temp, passwordChars) else Z4File(temp)
        var doneBytes = 0L
        try {
            files.forEachIndexed { index, (name, src) ->
                if (isCancelled()) throw ArchiveCancelled()
                onProgress(Progress(name, index, files.size, doneBytes, totalBytes))
                BufferedInputStream(FileInputStream(src), 128 * 1024).use { input ->
                    val params = ZipParameters().apply {
                        fileNameInZip = name
                        compressionMethod = if (level == 0) CompressionMethod.STORE else CompressionMethod.DEFLATE
                        if (level > 0) compressionLevel = levelEnum(level)
                        setEncryptFiles(passwordChars != null)
                        if (passwordChars != null) {
                            setEncryptionMethod(EncryptionMethod.AES)
                            setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256)
                            setAesVersion(AesVersion.TWO)
                        }
                    }
                    params.setEntrySize(src.length())
                    zf.addStream(input, params)
                }
                doneBytes += src.length()
                onProgress(Progress(name, index + 1, files.size, doneBytes, totalBytes))
            }
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            return files.size
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    private fun collect(file: File, name: String, out: MutableList<Pair<String, File>>, skipPath: String, depth: Int) {
        if (depth > 32) return
        val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (path == skipPath) return
        if (file.isDirectory) {
            file.listFiles()?.sortedBy { it.name }?.forEach { child -> collect(child, "$name/${child.name}", out, skipPath, depth + 1) }
        } else if (file.isFile) {
            out.add(name to file)
        }
    }

    private fun levelEnum(level: Int): CompressionLevel = when {
        level <= 1 -> CompressionLevel.FASTEST
        level <= 3 -> CompressionLevel.FAST
        level <= 5 -> CompressionLevel.NORMAL
        level <= 7 -> CompressionLevel.HIGHER
        level <= 8 -> CompressionLevel.MAXIMUM
        else -> CompressionLevel.ULTRA
    }

    /** 防 zip-slip：目标必须落在 destDir 内。 */
    private fun safeTarget(destDir: File, rawName: String): File? = runCatching {
        val root = destDir.canonicalFile
        val target = File(root, rawName.replace('\\', '/')).canonicalFile
        if (target.path == root.path || target.path.startsWith(root.path + File.separator)) target else null
    }.getOrNull()
}
