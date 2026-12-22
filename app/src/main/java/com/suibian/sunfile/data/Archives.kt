package com.suibian.sunfile.data

import com.github.junrar.Archive as RarArchive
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
import java.util.zip.GZIPOutputStream

/**
 * 统一的压缩包读写层。
 *
 * zip 走 zip4j：它同时支持传统 ZipCrypto 与 WinZip AES-256，
 * 因此「带密码压缩」「打开别人的加密包」这两条路径用的是同一套代码。
 * 7z / tar / bz2 / xz 走 commons-compress，rar 走 junrar。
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
        // 列出条目就失败 → 加密头
        val listed = runCatching { SevenZFile(file).use { z -> z.entries.count() } }
        if (listed.isFailure) return true
        // 能列出，但读文件时报密码错误 → 只加密了数据。
        // 有的包首个文件是空的或未加密，所以多试几个；一旦读到内容就说明不用口令。
        return runCatching {
            SevenZFile(file).use { z ->
                var checked = 0
                var needs = false
                for (e in z.entries) {
                    if (e.isDirectory) continue
                    if (checked++ >= 8) break
                    try {
                        z.getInputStream(e).use { it.read() }
                        break
                    } catch (err: Exception) {
                        if (isPasswordError(err)) {
                            needs = true
                            break
                        }
                    }
                }
                needs
            }
        }.getOrElse { err -> isPasswordError(err) }
    }

    private fun zipNeedsPassword(file: File): Boolean = runCatching {
        Z4File(file).fileHeaders.any { it.isEncrypted }
    }.getOrDefault(false)

    /**
     * RAR 是否需要密码。
     *
     * 两种情形都要算：文件头标记了加密（isEncrypted），
     * 以及打开时直接抛密码类异常（RAR5 的加密头会这样）。
     */
    private fun rarNeedsPassword(file: File): Boolean {
        // 无密码打开失败（RAR5 加密头会让构造直接抛异常）→ 需要密码。
        // 不按异常文案过滤：junrar 的密码/加密头异常类型和文案随版本变化；
        // 对 RAR 来说「无密码读不出来」最常见的原因就是需要口令。
        val archive = try {
            RarArchive(file)
        } catch (_: Exception) {
            return true
        }
        return try {
            archive.use { a ->
                if (a.isEncrypted) return@use true
                val headers = try {
                    a.fileHeaders
                } catch (_: Exception) {
                    return@use true
                }
                // 头部能列但内容为空，通常也是加密头（文件名被隐藏）
                if (headers.isEmpty()) return@use file.length() > 0
                // 只试最小的那个文件：既验证数据是否加密，又不至于为了检测去解压最大的文件
                val probe = headers
                    .filter { !it.isDirectory && it.fullUnpackSize > 0 }
                    .minByOrNull { it.fullUnpackSize }
                    ?: return@use false
                try {
                    // 真正解一个文件：数据加密的 RAR 在这一步才报错；输出丢掉不占内存
                    a.extractFile(probe, discardStream())
                    false
                } catch (_: Exception) {
                    true
                }
            }
        } catch (_: Exception) {
            true
        }
    }

    /** 只接收不保存的输出流，用于探测能否解密而不占内存。 */
    private fun discardStream(): OutputStream = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(buffer: ByteArray, offset: Int, length: Int) = Unit
    }

    /** 校验口令是否正确：真正解开第一个文件，失败即认为密码不对。 */
    fun verifyPassword(file: File, password: String): Boolean = runCatching {
        when (kindOf(file)) {
            Kind.ZIP -> ZipArchive.verifyPassword(file, password)
            Kind.SEVEN_Z -> {
                SevenZFile(file, password.toCharArray()).use { z ->
                    val first = z.entries.firstOrNull { !it.isDirectory } ?: return@use true
                    z.getInputStream(first).use { it.read() }
                    true
                }
            }
            Kind.RAR -> {
                RarArchive(file, password).use { a ->
                    val first = a.fileHeaders.firstOrNull { !it.isDirectory } ?: return@use true
                    a.extractFile(first, discardStream())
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
            if (text.contains("password", true) || text.contains("密码") ||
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

    private fun rarEntries(
        file: File,
        password: String?,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): List<FileRepo.ZipItem> {
        val archive = if (password.isNullOrEmpty()) RarArchive(file) else RarArchive(file, password)
        return archive.use { a ->
            val list = ArrayList<FileRepo.ZipItem>()
            val headers = a.fileHeaders
            // 条目头里的「压缩后字节」累加可以当作读取位置：RAR 的索引在文件里是分散的，
            // 逐个累加 packSize 是最接近真实读取量的估计，比按条目数更贴合进度条。
            val packedTotal = headers.sumOf { it.fullPackSize.coerceAtLeast(0) }
                .coerceAtLeast(1L)
            var packed = 0L
            for (h in headers) {
                if (list.size >= MAX_ENTRIES) break
                val name = h.fileNameString ?: continue
                list.add(
                    FileRepo.ZipItem(
                        name = if (h.isDirectory && !name.endsWith("/")) "$name/" else name,
                        isDir = h.isDirectory,
                        size = h.fullUnpackSize.coerceAtLeast(0),
                        compressed = h.fullPackSize.coerceAtLeast(0),
                        time = runCatching { h.mTime?.time ?: 0L }.getOrDefault(0L)
                    )
                )
                packed += h.fullPackSize.coerceAtLeast(0)
                onProgress(packed.coerceAtMost(packedTotal), packedTotal)
            }
            list
        }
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
    ): File? {
        val archive = if (password.isNullOrEmpty()) RarArchive(file) else RarArchive(file, password)
        return archive.use { a ->
            for (h in a.fileHeaders) {
                if (h.fileNameString != entryName || h.isDirectory) continue
                val target = targetFor(destDir, entryName.substringAfterLast('/').ifEmpty { "entry" }, policy)
                    ?: return null
                target.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o -> a.extractFile(h, o) }
                return target
            }
            throw IOException("压缩包内不存在该文件")
        }
    }

    private fun extractRarAll(
        file: File,
        destDir: File,
        password: String?,
        onProgress: (String, Int, Int) -> Unit
    ): Int {
        val archive = if (password.isNullOrEmpty()) RarArchive(file) else RarArchive(file, password)
        return archive.use { a ->
            var count = 0
            for (h in a.fileHeaders) {
                val name = h.fileNameString ?: continue
                val target = safeTarget(destDir, name) ?: continue
                if (h.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { o -> a.extractFile(h, o) }
                onProgress(name, ++count, 0)
            }
            count
        }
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
