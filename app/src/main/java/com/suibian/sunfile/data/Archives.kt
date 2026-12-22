package com.suibian.sunfile.data

import net.lingala.zip4j.ZipFile as Z4File
import net.lingala.zip4j.model.FileHeader as Z4Header
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.SequenceInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import me.zhanghai.android.libarchive.Archive as LibArchive
import me.zhanghai.android.libarchive.ArchiveEntry as LibEntry
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream

/**
 * 统一的压缩包读写层。
 *
 * zip 走 zip4j：它同时支持传统 ZipCrypto 与 WinZip AES-256，
 * 因此「带密码压缩」「打开别人的加密包」这两条路径用的是同一套代码。
 * 7z / tar / bz2 / xz 走 commons-compress，rar（RAR4/RAR5）走 libarchive。
 */
object Archives {

    enum class Kind {
        ZIP, RAR, SEVEN_Z, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, TAR_SPLIT, GZIP, BZIP2, XZ, UNSUPPORTED
    }

    // ZIP 条目读取不设人为上限；其他格式仍保留保护阈值，避免损坏包无限枚举。
    private const val MAX_ENTRIES = 60_000

    /** .tar.partaa / .tar.part01 这类分卷 */
    private val SPLIT_NAME = Regex(""".+\.tar\.part[a-z0-9]{1,3}$""")

    fun kindOf(file: File): Kind {
        val name = file.name.lowercase()
        val ext = FileKinds.extensionOf(file)
        return when {
            SPLIT_NAME.matches(name) -> Kind.TAR_SPLIT
            // .tgz / .tbz2 / .txz 是 .tar.gz / .tar.bz2 / .tar.xz 的别名，一律按 tar 族处理
            name.endsWith(".tar.gz") || ext == "tgz" || ext == "tar.gz" -> Kind.TAR_GZ
            name.endsWith(".tar.bz2") || ext == "tbz" || ext == "tbz2" || ext == "tar.bz2" -> Kind.TAR_BZ2
            name.endsWith(".tar.xz") || ext == "txz" || ext == "tar.xz" -> Kind.TAR_XZ
            ext in setOf("zip", "jar", "aar", "war", "ear", "whl", "epub", "apk", "xapk", "apks",
                "docx", "xlsx", "pptx", "odt", "ods", "odp", "wps", "et", "dps", "kmz", "ipa") -> Kind.ZIP
            ext == "rar" -> Kind.RAR
            ext == "7z" -> Kind.SEVEN_Z
            ext == "tar" -> Kind.TAR
            ext == "gz" -> Kind.GZIP
            ext == "bz2" -> Kind.BZIP2
            ext == "xz" -> Kind.XZ
            else -> Kind.UNSUPPORTED
        }
    }

    fun supported(file: File): Boolean = kindOf(file) != Kind.UNSUPPORTED

    /**
     * 该包是否需要密码才能列出内容。
     *
     * 7z 有两种加密方式：只加密数据（文件名仍可列出）和加密头（连文件名都要密码）。
     * 只看「能不能列出条目」会漏掉第一种，所以再加一步：试着读出第一个条目的一个字节，
     * 抛密码异常就说明确实需要口令。
     */
    fun needsPassword(file: File): Boolean = runCatching {
        when (kindOf(file)) {
            Kind.SEVEN_Z -> sevenZNeedsPassword(file)
            Kind.RAR -> rarNeedsPassword(file)
            Kind.ZIP -> zipNeedsPassword(file)
            else -> false
        }
    }.getOrDefault(false)

    private fun sevenZNeedsPassword(file: File): Boolean {
        // 加密头：无密码构造就会失败；只有确实是密码类错误才算「需要密码」，
        // 损坏的包不应该被误报成加密。
        val listed = runCatching { SevenZFile(file).use { it.entries.count() } }
        listed.exceptionOrNull()?.let { err ->
            return isPasswordError(err)
        }
        // 只加密数据：文件名能列出，但开流读取时加密解码器会在读数据前报「缺密码」。
        // 只读一个字节即可触发，不必为了探测把大文件整份解开。
        return runCatching {
            SevenZFile(file).use { z ->
                val probe = z.entries
                    .filter { !it.isDirectory && it.size > 0 }
                    .minByOrNull { it.size } ?: return@use false
                z.getInputStream(probe).use { it.read() }
                false
            }
        }.getOrElse { err -> isPasswordError(err) }
    }

    /** 完整读完 7z 条目并自行校验 CRC；错误密码可能只产出乱码而不抛异常。 */
    private fun sevenZEntryCrcValid(input: InputStream, entry: SevenZArchiveEntry, maxBytes: Long): Boolean {
        val crc = CRC32()
        var total = 0L
        val buf = ByteArray(64 * 1024)
        input.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) return false
                crc.update(buf, 0, n)
            }
        }
        return total == entry.size && (!entry.hasCrc || crc.value == entry.crcValue)
    }

    private fun zipNeedsPassword(file: File): Boolean = runCatching {
        Z4File(file).fileHeaders.any { it.isEncrypted }
    }.getOrDefault(false)

    /** 用 libarchive 打开 RAR/RAR5；[password] 为 null 时不提供口令。 */
    private inline fun <T> withRarArchive(file: File, password: String?, block: (Long) -> T): T {
        val handle = LibArchive.readNew()
        try {
            LibArchive.setCharset(handle, Charsets.UTF_8.name().toByteArray())
            // RAR4 与 RAR5 是两个独立的 reader；显式都打开，RAR5 签名（Rar!\x1a\x07\x01\x00）
            // 才会被识别并交给 rar5 解码，而不是报「不支持的格式」。
            LibArchive.readSupportFormatRar(handle)
            LibArchive.readSupportFormatRar5(handle)
            if (!password.isNullOrEmpty()) {
                LibArchive.readAddPassphrase(handle, password.toByteArray(Charsets.UTF_8))
            }
            LibArchive.readOpenFileName(handle, file.absolutePath.toByteArray(Charsets.UTF_8), 64 * 1024)
            return block(handle)
        } finally {
            runCatching { LibArchive.free(handle) }
        }
    }

    /** libarchive 的错误消息（也用于判断是否缺/错口令）。 */
    private fun libarchiveMessage(e: Throwable): String = buildString {
        append(e.message.orEmpty())
        var c = e.cause
        while (c != null) {
            append(' ').append(c.message.orEmpty())
            c = c.cause
        }
    }.lowercase()

    private fun isLibarchivePasswordError(e: Throwable): Boolean {
        val t = libarchiveMessage(e)
        return t.contains("passphrase") || t.contains("password") || t.contains("encrypted") ||
            t.contains("encrypted file") || t.contains("decrypt") || t.contains("bad password") ||
            t.contains("checksum") || t.contains("corrupted") && t.contains("passphrase")
    }

    private fun rarNeedsPassword(file: File): Boolean {
        return try {
            withRarArchive(file, null) { archive ->
                // 加密头：读第一个头就会报需要口令
                var entry = LibArchive.readNextHeader(archive)
                if (entry == 0L) {
                    // 有些包只有在读完/autodetect 后才能知道是否有加密条目
                    return@withRarArchive LibArchive.readHasEncryptedEntries(archive) > 0
                }
                while (entry != 0L) {
                    if (LibEntry.isEncrypted(entry) || LibEntry.isDataEncrypted(entry) ||
                        LibEntry.isMetadataEncrypted(entry)
                    ) {
                        return@withRarArchive true
                    }
                    entry = LibArchive.readNextHeader(archive)
                }
                LibArchive.readHasEncryptedEntries(archive) > 0
            }
        } catch (e: Exception) {
            isLibarchivePasswordError(e)
        } catch (e: LinkageError) {
            // JVM 单元测试环境没有 Android 原生库，按「不是加密包」处理
            false
        }
    }

    /** 只接收不保存的输出流，用于探测能否解密而不占内存。 */
    private fun discardStream(): OutputStream = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(buffer: ByteArray, offset: Int, length: Int) = Unit
    }

    /** 校验口令。7z 完整读最小非空文件并校验 CRC；RAR（RAR4/RAR5）完整解出首个非空文件并验 CRC。 */
    fun verifyPassword(file: File, password: String): Boolean = runCatching {
        when (kindOf(file)) {
            Kind.ZIP -> ZipArchive.verifyPassword(file, password)
            Kind.SEVEN_Z -> SevenZFile(file, password.toCharArray()).use { z ->
                val probe = z.entries
                    .filter { !it.isDirectory && it.size > 0 }
                    .minByOrNull { it.size } ?: return@use true
                sevenZEntryCrcValid(z.getInputStream(probe), probe, maxBytes = Long.MAX_VALUE)
            }
            Kind.RAR -> {
                withRarArchive(file, password) { archive ->
                    // 逐个读到首个非空文件，完整解出由 libarchive 校验 CRC/口令；
                    // 读不出来说明密码不对或文件损坏。
                    while (true) {
                        val entry = LibArchive.readNextHeader(archive)
                        if (entry == 0L) return@withRarArchive true
                        val isDir = LibEntry.filetype(entry) == LibEntry.AE_IFDIR
                        val size = LibEntry.size(entry)
                        if (!isDir && size > 0) {
                            readLibarchiveEntry(archive, discardStream())
                            return@withRarArchive true
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                }
            }
            else -> true
        }
    }.getOrElse { false }

    /** 各种库的「需要密码」异常文案不一样，统一按关键字判断；界面也用来决定是否弹密码框。 */
    fun isPasswordError(err: Throwable): Boolean {
        var e: Throwable? = err
        while (e != null) {
            val text = (e.message ?: "") + " " + e.javaClass.simpleName
            if (text.contains("password", true) || text.contains("passphrase", true) ||
                text.contains("密码") ||
                text.contains("encrypt", true) || text.contains("crypt", true) ||
                text.contains("PasswordRequired", true)
            ) {
                return true
            }
            e = e.cause
        }
        return false
    }

    // ---------------- 列表 ----------------

    /**
     * 列出压缩包条目。
     *
     * [onProgress] 是「已读字节 / 压缩包总字节」，用于读取时的进度条。
     * tar 族与 rar 没有中央目录（或代价很高），是一边解流一边列，
     * 所以这是唯一能反映真实读取位置的进度；zip / 7z 很快，读完直接报满。
     */
    fun entries(
        file: File,
        password: String? = null,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<FileRepo.ZipItem> {
        val kind = kindOf(file)
        val total = file.length().coerceAtLeast(1L)
        onProgress(0, total)
        val items = when (kind) {
            Kind.ZIP -> zipEntries(file, password)
            Kind.RAR -> rarEntries(file, password, onProgress)
            Kind.SEVEN_Z -> sevenZEntries(file, password)
            Kind.TAR, Kind.TAR_GZ, Kind.TAR_BZ2, Kind.TAR_XZ, Kind.TAR_SPLIT ->
                tarEntries(file, onProgress)
            Kind.GZIP, Kind.BZIP2, Kind.XZ -> listOf(
                FileRepo.ZipItem(
                    name = singleName(file),
                    isDir = false,
                    size = file.length(),
                    compressed = file.length(),
                    time = file.lastModified()
                )
            )
            Kind.UNSUPPORTED -> throw IOException("暂不支持这种压缩格式")
        }
        // 读完不一定正好读满（zip 只读中央目录），统一收尾到 100%
        onProgress(total, total)
        return items
    }

    private fun zipEntries(file: File, password: String?): List<FileRepo.ZipItem> {
        // Always use zip4j here. java.util.zip silently fails on some large/Zip64 and
        // non-UTF8 archives, which used to make a valid archive look empty.
        val pw = password?.takeIf { it.isNotEmpty() }
        val zf = if (pw == null) Z4File(file) else Z4File(file, pw.toCharArray())
        return zf.fileHeaders.map { h ->
            FileRepo.ZipItem(
                name = h.fileName.replace('\\', '/'),
                isDir = h.isDirectory,
                size = h.uncompressedSize.coerceAtLeast(0),
                compressed = h.compressedSize.coerceAtLeast(0),
                time = runCatching { h.lastModifiedTimeEpoch }.getOrDefault(0L),
                encrypted = runCatching { h.isEncrypted }.getOrDefault(false)
            )
        }
    }

    private fun readLibarchiveEntry(archive: Long, out: OutputStream) {
        val buffer = ByteBuffer.allocateDirect(128 * 1024)
        val bytes = ByteArray(buffer.capacity())
        while (true) {
            buffer.clear()
            LibArchive.readData(archive, buffer)
            val count = buffer.position()
            if (count == 0) break
            buffer.flip()
            buffer.get(bytes, 0, count)
            out.write(bytes, 0, count)
        }
        out.flush()
    }

    private fun rarEntries(
        file: File,
        password: String?,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<FileRepo.ZipItem> = withRarArchive(file, password) { archive ->
        val list = ArrayList<FileRepo.ZipItem>()
        val total = file.length().coerceAtLeast(1L)
        while (list.size < MAX_ENTRIES) {
            val entry = LibArchive.readNextHeader(archive)
            if (entry == 0L) break
            val rawName = LibEntry.pathnameUtf8(entry)
                ?: LibEntry.pathname(entry)?.toString(Charsets.UTF_8)
                ?: continue
            val name = rawName.replace('\\', '/')
            val isDir = LibEntry.filetype(entry) == LibEntry.AE_IFDIR || name.endsWith('/')
            list.add(
                FileRepo.ZipItem(
                    name = if (isDir && !name.endsWith('/')) "$name/" else name,
                    isDir = isDir,
                    size = if (LibEntry.sizeIsSet(entry)) LibEntry.size(entry).coerceAtLeast(0) else 0,
                    compressed = 0,
                    time = if (LibEntry.mtimeIsSet(entry)) LibEntry.mtime(entry) * 1000L else 0L,
                    encrypted = LibEntry.isEncrypted(entry) || LibEntry.isDataEncrypted(entry) ||
                        LibEntry.isMetadataEncrypted(entry)
                )
            )
            val position = runCatching { LibArchive.readHeaderPosition(archive) }.getOrDefault(0L)
            onProgress(position.coerceIn(0, total), total)
            LibArchive.readDataSkip(archive)
        }
        list
    }

    private fun sevenZEntries(file: File, password: String?): List<FileRepo.ZipItem> {
        val zf = if (password.isNullOrEmpty()) SevenZFile(file) else SevenZFile(file, password.toCharArray())
        return zf.use { z ->
            val list = ArrayList<FileRepo.ZipItem>()
            for (e in z.entries) {
                if (list.size >= MAX_ENTRIES) break
                list.add(
                    FileRepo.ZipItem(
                        name = e.name,
                        isDir = e.isDirectory,
                        size = e.size.coerceAtLeast(0),
                        compressed = 0,
                        time = runCatching { e.lastModifiedDate?.time ?: 0L }.getOrDefault(0L)
                    )
                )
            }
            list
        }
    }

    private fun tarEntries(
        file: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<FileRepo.ZipItem> = openTar(file, onProgress).use { input ->
        val list = ArrayList<FileRepo.ZipItem>()
        val tin = TarArchiveInputStream(input)
        while (list.size < MAX_ENTRIES) {
            val e = tin.nextEntry ?: break
            val raw = e.name
            val name = if (e.isDirectory && !raw.endsWith("/")) "$raw/" else raw
            list.add(
                FileRepo.ZipItem(
                    name = name,
                    isDir = e.isDirectory,
                    size = if (e.isDirectory) 0 else e.size.coerceAtLeast(0),
                    compressed = 0,
                    time = runCatching { e.lastModifiedDate?.time ?: 0L }.getOrDefault(0L)
                )
            )
        }
        list
    }

    // ---------------- 解压 ----------------

    fun extractEntry(file: File, entryName: String, destDir: File, password: String? = null): File =
        extractEntry(file, entryName, destDir, password, ConflictPolicy.RENAME)
            ?: throw IOException("同名文件已跳过")

    /** [policy] 控制同名条目的处理：覆盖 / 跳过 / 重命名（默认重命名，不静默覆盖数据） */
    fun extractEntry(
        file: File,
        entryName: String,
        destDir: File,
        password: String?,
        policy: ConflictPolicy
    ): File? =
        when (kindOf(file)) {
            Kind.ZIP -> extractZip(file, entryName, destDir, password, policy)
            Kind.RAR -> extractRar(file, entryName, destDir, password, policy)
            Kind.SEVEN_Z -> extractSevenZ(file, entryName, destDir, password, policy)
            Kind.TAR, Kind.TAR_GZ, Kind.TAR_BZ2, Kind.TAR_XZ, Kind.TAR_SPLIT ->
                extractTar(file, entryName, destDir, policy)
            Kind.GZIP, Kind.BZIP2, Kind.XZ -> {
                val out = targetFor(destDir, singleName(file), policy) ?: throw IOException("已跳过同名文件")
                decompressSingle(file).use { input ->
                    BufferedOutputStream(FileOutputStream(out), 128 * 1024).use { o -> input.copyTo(o, 128 * 1024) }
                }
                out
            }
            Kind.UNSUPPORTED -> throw IOException("暂不支持这种压缩格式")
        }

    /**
     * 按冲突策略给出落盘路径；null 表示跳过。
     *
     * 目标目录不存在时先建出来：解压一个条目到「还不存在的目录」是很常见的调用方式，
     * 不能要求调用方自己 mkdirs —— 否则 Linux 上会抛一个只提到文件名、
     * 看不出是「目录不存在」的 FileNotFoundException。
     */
    fun targetFor(destDir: File, name: String, policy: ConflictPolicy): File? {
        val clean = name.replace('\\', '/').trimStart('/').ifEmpty { "entry" }
        if (!destDir.isDirectory) destDir.mkdirs()
        val out = safeTarget(destDir, clean) ?: throw IOException("非法条目路径：$name")
        if (!out.exists()) return out
        return when (policy) {
            ConflictPolicy.OVERWRITE -> out
            ConflictPolicy.SKIP -> null
            ConflictPolicy.RENAME -> unique(destDir, clean.substringAfterLast('/'))
        }
    }

    fun extractAll(
        file: File,
        destDir: File,
        password: String? = null,
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> }
    ): Int = when (kindOf(file)) {
        Kind.ZIP -> extractZipAll(file, destDir, password, onProgress)
        Kind.RAR -> extractRarAll(file, destDir, password, onProgress)
        Kind.SEVEN_Z -> extractSevenZAll(file, destDir, password, onProgress)
        Kind.TAR, Kind.TAR_GZ, Kind.TAR_BZ2, Kind.TAR_XZ, Kind.TAR_SPLIT -> extractTarAll(file, destDir, onProgress)
        Kind.GZIP, Kind.BZIP2, Kind.XZ -> {
            val out = extractEntry(file, singleName(file), destDir, password)
            onProgress(out.name, 1, 1)
            1
        }
        Kind.UNSUPPORTED -> throw IOException("暂不支持这种压缩格式")
    }

    /** 读出单个条目的全部字节；[maxBytes] 为保护上限，超过则截断 */
    fun readEntry(file: File, entryName: String, maxBytes: Long = 512 * 1024, password: String? = null): ByteArray {
        return when (kindOf(file)) {
            Kind.ZIP -> readZipEntry(file, entryName, maxBytes, password)
            Kind.SEVEN_Z -> {
                val zf = if (password.isNullOrEmpty()) SevenZFile(file) else SevenZFile(file, password.toCharArray())
                zf.use { z ->
                    for (e in z.entries) {
                        if (e.name == entryName && !e.isDirectory) {
                            return readLimited(z.getInputStream(e), maxBytes)
                        }
                    }
                }
                throw IOException("压缩包内不存在该文件")
            }
            else -> {
                val tmpDir = File(file.parentFile ?: File("/tmp"), ".sunread").apply { mkdirs() }
                extractEntry(file, entryName, tmpDir, password).readBytes()
            }
        }
    }

    private fun readLimited(input: InputStream, maxBytes: Long): ByteArray = input.use {
        require(maxBytes > 0) { "读取上限必须大于 0" }
        // Do not impose an unrelated 16 MiB ceiling. Grow in chunks so a caller can
        // request a larger preview without allocating the entire limit up front.
        val limit = maxBytes.coerceAtMost(Int.MAX_VALUE.toLong())
        val out = ByteArrayOutputStream(minOf(limit, 64L * 1024).toInt())
        val buf = ByteArray(128 * 1024)
        var remaining = limit
        while (remaining > 0) {
            val n = it.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        out.toByteArray()
    }

    private fun readZipEntry(file: File, entryName: String, maxBytes: Long, password: String?): ByteArray {
        if (!password.isNullOrEmpty()) {
            val zf = Z4File(file, password.toCharArray())
            val header = zf.getFileHeader(entryName) ?: throw IOException("压缩包内不存在该文件")
            return readLimited(zf.getInputStream(header), maxBytes)
        }
        return runCatching { FileRepo.readZipEntry(file, entryName, maxBytes) }.getOrElse {
            val zf = Z4File(file)
            val header = zf.getFileHeader(entryName) ?: throw it
            readLimited(zf.getInputStream(header), maxBytes)
        }
    }

    private fun extractZip(
        file: File,
        entryName: String,
        destDir: File,
        password: String?,
        policy: ConflictPolicy
    ): File? {
        if (!password.isNullOrEmpty()) {
            val zf = Z4File(file, password.toCharArray())
            val header = zf.getFileHeader(entryName) ?: throw IOException("压缩包内不存在该文件")
            val out = targetFor(destDir, header.fileName.replace('\\', '/').substringAfterLast('/').ifEmpty { "entry" }, policy)
                ?: return null
            out.parentFile?.mkdirs()
            zf.getInputStream(header).use { input ->
                BufferedOutputStream(FileOutputStream(out), 128 * 1024).use { o -> input.copyTo(o, 128 * 1024) }
            }
            return out
        }
        return runCatching {
            FileRepo.extractZipEntry(file, entryName, destDir)
        }.getOrElse { e ->
            val zf = Z4File(file)
            val normalized = entryName.replace('\\', '/').trimStart('/')
            val header = zf.fileHeaders.firstOrNull { it.fileName.replace('\\', '/').trimStart('/') == normalized }
                ?: throw e
            val out = targetFor(destDir, normalized.substringAfterLast('/').ifEmpty { "entry" }, policy) ?: return null
            out.parentFile?.mkdirs()
            zf.getInputStream(header).use { input ->
                BufferedOutputStream(FileOutputStream(out), 128 * 1024).use { output -> input.copyTo(output, 128 * 1024) }
            }
            out
        }
    }

    private fun extractZipAll(
        file: File,
        destDir: File,
        password: String?,
        onProgress: (String, Int, Int) -> Unit
    ): Int {
        val zf = if (password.isNullOrEmpty()) Z4File(file) else Z4File(file, password.toCharArray())
        val headers = zf.fileHeaders
        val total = headers.count { !it.isDirectory }
        var done = 0
        for (h in headers) {
            val name = h.fileName
            val target = safeTarget(destDir, name) ?: continue
            if (h.isDirectory) {
                target.mkdirs()
                continue
            }
            target.parentFile?.mkdirs()
            zf.getInputStream(h).use { input ->
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o -> input.copyTo(o, 128 * 1024) }
            }
            onProgress(name, ++done, total)
        }
        return done
    }

    private fun extractRar(
        file: File,
        entryName: String,
        destDir: File,
        password: String?,
        policy: ConflictPolicy
    ): File? = withRarArchive(file, password) { archive ->
        val wanted = entryName.replace('\\', '/').trimStart('/')
        while (true) {
            val entry = LibArchive.readNextHeader(archive)
            if (entry == 0L) break
            val rawName = LibEntry.pathnameUtf8(entry) ?: LibEntry.pathname(entry)?.toString(Charsets.UTF_8) ?: continue
            val name = rawName.replace('\\', '/').trimStart('/')
            val isDir = LibEntry.filetype(entry) == LibEntry.AE_IFDIR
            if (isDir || name != wanted) {
                LibArchive.readDataSkip(archive)
                continue
            }
            val target = targetFor(destDir, name.substringAfterLast('/').ifEmpty { "entry" }, policy)
                ?: return@withRarArchive null
            target.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { out ->
                readLibarchiveEntry(archive, out)
            }
            return@withRarArchive target
        }
        throw IOException("压缩包内不存在该文件")
    }

    private fun extractRarAll(
        file: File,
        destDir: File,
        password: String?,
        onProgress: (String, Int, Int) -> Unit
    ): Int = withRarArchive(file, password) { archive ->
        var count = 0
        while (true) {
            val entry = LibArchive.readNextHeader(archive)
            if (entry == 0L) break
            val rawName = LibEntry.pathnameUtf8(entry) ?: LibEntry.pathname(entry)?.toString(Charsets.UTF_8) ?: continue
            val name = rawName.replace('\\', '/')
            val target = safeTarget(destDir, name)
            if (target == null) {
                LibArchive.readDataSkip(archive)
                continue
            }
            if (LibEntry.filetype(entry) == LibEntry.AE_IFDIR) {
                target.mkdirs()
                continue
            }
            target.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { out ->
                readLibarchiveEntry(archive, out)
            }
            onProgress(name, ++count, 0)
        }
        count
    }

    private fun extractSevenZ(
        file: File,
        entryName: String,
        destDir: File,
        password: String?,
        policy: ConflictPolicy
    ): File? {
        val zf = if (password.isNullOrEmpty()) SevenZFile(file) else SevenZFile(file, password.toCharArray())
        return zf.use { z ->
            for (e in z.entries) {
                if (e.name != entryName || e.isDirectory) continue
                val target = targetFor(destDir, entryName.substringAfterLast('/').ifEmpty { "entry" }, policy)
                    ?: return null
                target.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o ->
                    z.getInputStream(e).copyTo(o, 128 * 1024)
                }
                return target
            }
            throw IOException("压缩包内不存在该文件")
        }
    }

    private fun extractSevenZAll(
        file: File,
        destDir: File,
        password: String?,
        onProgress: (String, Int, Int) -> Unit
    ): Int {
        val zf = if (password.isNullOrEmpty()) SevenZFile(file) else SevenZFile(file, password.toCharArray())
        return zf.use { z ->
            var count = 0
            var entry: SevenZArchiveEntry? = z.nextEntry
            while (entry != null) {
                val e = entry
                val target = safeTarget(destDir, e.name)
                if (target != null) {
                    if (e.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o ->
                            z.getInputStream(e).copyTo(o, 128 * 1024)
                        }
                        onProgress(e.name, ++count, 0)
                    }
                }
                entry = z.nextEntry
            }
            count
        }
    }

    private fun extractTar(file: File, entryName: String, destDir: File, policy: ConflictPolicy): File? {
        openTar(file).use { input ->
            val tin = TarArchiveInputStream(input)
            while (true) {
                val e = tin.nextEntry ?: break
                if (e.name != entryName || e.isDirectory) continue
                val out = targetFor(destDir, entryName.substringAfterLast('/').ifEmpty { "entry" }, policy)
                    ?: return null
                out.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(out), 128 * 1024).use { o -> tin.copyTo(o, 128 * 1024) }
                return out
            }
        }
        throw IOException("压缩包内不存在该文件")
    }

    private fun extractTarAll(file: File, destDir: File, onProgress: (String, Int, Int) -> Unit): Int {
        var count = 0
        openTar(file).use { input ->
            val tin = TarArchiveInputStream(input)
            while (true) {
                val e = tin.nextEntry ?: break
                val target = safeTarget(destDir, e.name)
                if (target != null) {
                    if (e.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o -> tin.copyTo(o, 128 * 1024) }
                        onProgress(e.name, ++count, 0)
                    }
                }
            }
        }
        return count
    }

    // ---------------- 创建 ----------------

    enum class Format(val label: String, val ext: String) {
        ZIP("ZIP", "zip"),
        SEVEN_Z("7Z", "7z"),
        TAR("TAR", "tar"),
        TAR_GZ("TAR.GZ", "tar.gz")
    }

    fun formatOf(name: String): Format = when {
        name.endsWith(".7z", true) -> Format.SEVEN_Z
        name.endsWith(".tar.gz", true) || name.endsWith(".tgz", true) -> Format.TAR_GZ
        name.endsWith(".tar", true) -> Format.TAR
        else -> Format.ZIP
    }

    /**
     * [level] 0 仅存储、1 快速、6 标准、9 极限。
     * [password] 仅对 ZIP 生效（AES-256）；7z 写入侧暂不支持加密。
     */
    fun create(
        sources: List<File>,
        dest: File,
        format: Format,
        level: Int = 6,
        password: String? = null,
        onProgress: (String, Int, Int) -> Unit = { _, _, _ -> }
    ): Int {
        val destPath = runCatching { dest.canonicalPath }.getOrDefault(dest.absolutePath)
        val entries = ArrayList<Triple<String, File, Boolean>>()
        for (src in sources) collect(src, src.name, entries, destPath, 0)
        if (entries.isEmpty()) return 0
        val total = entries.size
        var done = 0
        val lv = level.coerceIn(0, 9)
        when (format) {
            Format.ZIP -> {
                val pw = password?.takeIf { it.isNotEmpty() }
                val zf = if (pw != null) Z4File(dest, pw.toCharArray()) else Z4File(dest)
                for ((name, file, isDir) in entries) {
                    if (isDir) {
                        // 只保留空目录：有子项的目录会由子项的路径隐式创建
                        if ((file.listFiles()?.size ?: 0) == 0) {
                            runCatching {
                                zf.addStream(
                                    java.io.ByteArrayInputStream(ByteArray(0)),
                                    zipParams("${name.trimEnd('/')}/", lv, pw != null)
                                )
                            }
                        }
                    } else {
                        BufferedInputStream(FileInputStream(file), 128 * 1024).use { input ->
                            val params = zipParams(name, lv, pw != null)
                            params.setEntrySize(file.length())
                            zf.addStream(input, params)
                        }
                    }
                    onProgress(name, ++done, total)
                }
            }
            Format.SEVEN_Z -> {
                SevenZOutputFile(dest).use { out ->
                    out.setContentCompression(if (lv == 0) SevenZMethod.COPY else SevenZMethod.LZMA2)
                    for ((name, file, isDir) in entries) {
                        val entry = if (isDir) {
                            SevenZArchiveEntry().apply {
                                this.name = "$name/"
                                isDirectory = true
                            }
                        } else {
                            out.createArchiveEntry(file, name)
                        }
                        out.putArchiveEntry(entry)
                        if (!isDir) file.inputStream().use { input -> out.write(input) }
                        out.closeArchiveEntry()
                        onProgress(name, ++done, total)
                    }
                }
            }
            Format.TAR, Format.TAR_GZ -> {
                val raw = BufferedOutputStream(FileOutputStream(dest), 128 * 1024)
                val out: OutputStream = if (format == Format.TAR_GZ) {
                    val params = GzipParameters()
                    params.compressionLevel = lv.coerceIn(0, 9)
                    org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream(raw, params)
                } else raw
                out.use { stream ->
                    val tout = org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(stream)
                    tout.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_GNU)
                    for ((name, file, isDir) in entries) {
                        val entry = TarArchiveEntry(file, if (isDir) "$name/" else name)
                        tout.putArchiveEntry(entry)
                        if (!isDir) file.inputStream().use { input -> input.copyTo(tout, 128 * 1024) }
                        tout.closeArchiveEntry()
                        onProgress(name, ++done, total)
                    }
                    tout.finish()
                }
            }
        }
        return done
    }

    private fun zipParams(name: String, level: Int, encrypt: Boolean): ZipParameters {
        val p = ZipParameters()
        p.fileNameInZip = name
        p.compressionMethod = if (level == 0) CompressionMethod.STORE else CompressionMethod.DEFLATE
        if (level > 0) p.compressionLevel = levelEnum(level)
        p.setEncryptFiles(encrypt)
        if (encrypt) {
            p.setEncryptionMethod(EncryptionMethod.AES)
            p.setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256)
            p.setAesVersion(net.lingala.zip4j.model.enums.AesVersion.TWO)
        }
        return p
    }

    private fun levelEnum(level: Int): CompressionLevel = when {
        level <= 1 -> CompressionLevel.FASTEST
        level <= 3 -> CompressionLevel.FAST
        level <= 5 -> CompressionLevel.NORMAL
        level <= 7 -> CompressionLevel.HIGHER
        level <= 8 -> CompressionLevel.MAXIMUM
        else -> CompressionLevel.ULTRA
    }

    private fun collect(
        file: File,
        entryName: String,
        out: MutableList<Triple<String, File, Boolean>>,
        skipPath: String,
        depth: Int
    ) {
        if (depth > 32) return
        val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (path == skipPath) return
        if (file.isDirectory) {
            out.add(Triple(entryName, file, true))
            file.listFiles()?.sortedBy { it.name }?.forEach { child ->
                collect(child, "$entryName/${child.name}", out, skipPath, depth + 1)
            }
        } else {
            out.add(Triple(entryName, file, false))
        }
    }

    // ---------------- 工具 ----------------

    /** 分卷按文件名排序：partaa, partab … part01, part02 */
    private fun splitParts(file: File): List<File> {
        val base = file.name.substringBefore(".part")
        val dir = file.parentFile ?: return listOf(file)
        val parts = dir.listFiles { f -> f.name.startsWith("$base.part") }
            ?.sortedBy { it.name }
            .orEmpty()
        return if (parts.isEmpty()) listOf(file) else parts
    }

    private fun openTar(
        file: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): InputStream {
        // 用压缩文件本身的字节数当进度参考：tgz / tbz2 / txz 读的是解压后的流，
        // 但底层原始输入流的读取位置能反映压缩包读到哪儿了。
        val total = file.length().coerceAtLeast(1L)
        val rawBase = BufferedInputStream(FileInputStream(file), 128 * 1024)
        val raw = ProgressInputStream(rawBase, total, onProgress)
        return when (kindOf(file)) {
            Kind.TAR -> raw
            Kind.TAR_SPLIT -> BufferedInputStream(
                SequenceInputStream(java.util.Collections.enumeration(splitParts(file).map { FileInputStream(it) })),
                256 * 1024
            )
            Kind.TAR_GZ -> GzipCompressorInputStream(raw, true)
            Kind.TAR_BZ2 -> BZip2CompressorInputStream(raw, true)
            Kind.TAR_XZ -> XZCompressorInputStream(raw, true)
            else -> raw
        }
    }

    /** 读多少字节就回报一次，供读取大包的进度条使用。 */
    private class ProgressInputStream(
        input: InputStream,
        private val total: Long,
        private val onProgress: (Long, Long) -> Unit
    ) : java.io.FilterInputStream(input) {
        private var readBytes = 0L
        private fun advance(n: Int) {
            if (n <= 0) return
            readBytes += n
            onProgress(readBytes.coerceAtMost(total), total)
        }
        override fun read(): Int {
            val b = super.read()
            if (b >= 0) advance(1)
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) advance(n)
            return n
        }
    }

    private fun decompressSingle(file: File): InputStream {
        val raw = BufferedInputStream(FileInputStream(file), 128 * 1024)
        return when (kindOf(file)) {
            Kind.GZIP -> GzipCompressorInputStream(raw, true)
            Kind.BZIP2 -> BZip2CompressorInputStream(raw, true)
            Kind.XZ -> XZCompressorInputStream(raw, true)
            else -> raw
        }
    }

    private fun singleName(file: File): String {
        val n = file.name
        val cut = when {
            n.endsWith(".gz", true) -> n.dropLast(3)
            n.endsWith(".bz2", true) -> n.dropLast(4)
            n.endsWith(".xz", true) -> n.dropLast(3)
            else -> ""
        }
        return cut.ifEmpty { "content" }
    }

    /** 把压缩包条目名映射到目标目录内的安全路径；越界或非法名返回 null。 */
    fun safeTarget(destDir: File, rawName: String): File? {
        val name = rawName.replace('\\', '/').trimStart('/')
        if (name.isEmpty()) return null
        if (name.split('/').any { it == ".." }) return null
        val root = runCatching { destDir.canonicalFile }.getOrDefault(destDir)
        val out = File(root, name)
        val path = runCatching { out.canonicalPath }.getOrDefault(out.absolutePath)
        if (!path.startsWith(root.path + File.separator) && path != root.path) return null
        return out
    }

    private fun unique(dir: File, name: String): File {
        dir.mkdirs()
        var target = File(dir, name)
        if (!target.exists()) return target
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (target.exists() && i < 9999) {
            val n = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
            target = File(dir, n)
            i++
        }
        return target
    }
}
