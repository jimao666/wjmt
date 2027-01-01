package com.suibian.sunfile.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

internal class SpaceEntry(
    val path: Path, val bytes: Long, val format: String?, val children: List<SpaceEntry>? = null,
    var sha256: String? = null, val signature: BasicFileAttributes? = null,
    val formatEvidence: FormatEvidence? = null
) {
    val name: String get() = path.fileName.toString()
}

internal class SpaceReport(
    val root: SpaceEntry, val files: List<SpaceEntry>, val duplicates: List<List<SpaceEntry>>,
    val skipped: Int, val unreadable: Int,
    /** Sorted, verified per-file manifest for later audit/export. */
    val manifest: List<ManifestEntry> = emptyList()
)

internal data class ManifestEntry(val path: String, val bytes: Long, val sha256: String, val format: String, val confidence: String)

internal data class FormatEvidence(val signature: String, val confidence: String, val basis: String)

internal fun storageEvidence(header: ByteArray, length: Int = header.size): FormatEvidence {
    val signature = storageSignature(header, length)
    val basis = when (signature) {
        "PNG", "JPEG", "GIF", "PDF", "SQLite" -> "标准magic前缀"
        "ZIP 容器" -> "ZIP local/empty/spanned标记；只识别容器，不确认内部格式"
        "MP4 / ISO BMFF" -> "ftyp容器标记；codec与具体媒体内容未确认"
        "未识别" -> "头部不匹配已知magic"
        "空文件" -> "零长度文件"
        else -> "magic前缀匹配"
    }
    val confidence = when (signature) {
        "未识别" -> "未知"
        "ZIP 容器", "MP4 / ISO BMFF", "Matroska / WebM", "Ogg", "ID3 音频", "GZip", "XZ", "BZip2" -> "容器/家族候选"
        "PNG", "JPEG", "GIF", "PDF", "SQLite", "ELF", "DEX" -> "强前缀匹配"
        else -> "签名候选"
    }
    return FormatEvidence(signature, confidence, basis)
}

internal fun storageSignature(header: ByteArray, length: Int = header.size): String {
    // The scan may report a declared length separately from the fixed-size header buffer.
    // Never trust that length to index past bytes actually supplied by the caller.
    val available = length.coerceIn(0, header.size)
    fun isAt(offset: Int, magic: String): Boolean = offset >= 0 && offset.toLong() + magic.length <= available.toLong() &&
        magic.indices.all { (header[offset + it].toInt() and 255) == magic[it].code }
    fun starts(magic: String) = isAt(0, magic)
    return when {
        starts("\u0089PNG\r\n\u001a\n") -> "PNG"
        starts("ÿØÿ") -> "JPEG"
        starts("GIF87a") || starts("GIF89a") -> "GIF"
        starts("BM") -> "BMP"
        starts("II*\u0000") || starts("MM\u0000*") -> "TIFF"
        starts("RIFF") && isAt(8, "WEBP") -> "WebP"
        starts("RIFF") && isAt(8, "WAVE") -> "WAV"
        starts("RIFF") && isAt(8, "AVI ") -> "AVI"
        starts("OggS") -> "Ogg"
        starts("fLaC") -> "FLAC"
        starts("ID3") -> "ID3 音频"
        isAt(4, "ftypavif") || isAt(4, "ftypavis") -> "AVIF"
        isAt(4, "ftypheic") || isAt(4, "ftypmif1") -> "HEIF"
        isAt(4, "ftyp") -> "MP4 / ISO BMFF"
        starts("\u001aEß£") -> "Matroska / WebM"
        starts("%PDF-") -> "PDF"
        starts("PK\u0003\u0004") || starts("PK\u0005\u0006") || starts("PK\u0007\b") || starts("PK00PK\u0003\u0004") -> "ZIP 容器"
        starts("Rar!\u001a\u0007") -> "RAR"
        starts("7z¼¯'\u001c") -> "7z"
        starts("\u001f\u008b\b") -> "GZip"
        starts("ý7zXZ\u0000") -> "XZ"
        starts("BZh") -> "BZip2"
        starts("SQLite format 3\u0000") -> "SQLite"
        starts("\u007fELF") -> "ELF"
        starts("dex\n") -> "DEX"
        isAt(257, "ustar") -> "TAR"
        length == 0 -> "空文件"
        else -> "未识别"
    }
}

/** Logical byte sizes. Skip symlinks, special files, mount boundaries and repeated inode aliases. */
internal suspend fun inspectStorage(root: File, progress: (String) -> Unit = {}): SpaceReport = withContext(Dispatchers.IO) {
    require(root.isAbsolute && root.toPath().normalize() == root.toPath()) { "请选择本地绝对目录" }
    SpaceScan(root.toPath(), coroutineContext, progress).run()
}

private fun Path.attributes() = Files.readAttributes(this, BasicFileAttributes::class.java, NOFOLLOW_LINKS)

private class SpaceScan(val base: Path, val context: CoroutineContext, val progress: (String) -> Unit) {
    private val files = ArrayList<SpaceEntry>()
    private val snapshots = HashMap<Path, BasicFileAttributes>()
    private var baseFileKey: Any? = null
    private val seen = HashSet<Any>()
    private val header = ByteBuffer.allocate(512)
    private val first = ByteBuffer.allocate(65536)
    private val second = ByteBuffer.allocate(65536)
    private var skipped = 0
    private var unreadable = 0
    private val directories = HashSet<Path>()
    private var lastUpdate = 0L

    private fun tick(stage: String) {
        context.ensureActive()
        val now = System.nanoTime()
        if (lastUpdate == 0L || now - lastUpdate > 150_000_000L) {
            lastUpdate = now
            progress("$stage · ${files.size} 个文件")
        }
    }

    private fun verifyDirectory(path: Path) {
        require(path.isAbsolute && path.normalize() == path) { "目录路径无效" }
        var current: Path? = path.root
        for (part in path) {
            val next = requireNotNull(current).resolve(part)
            val attrs = next.attributes()
            val prior = snapshots[next]
            if (!attrs.isDirectory || (prior != null && (prior.fileKey() != attrs.fileKey() || prior.lastModifiedTime() != attrs.lastModifiedTime())) ||
                (next == base && baseFileKey != null && attrs.fileKey() != baseFileKey))
                throw IOException("目录无效、包含链接或已变化")
            current = next
        }
    }

    private fun verifyFile(path: Path) {
        require(path.startsWith(base) && path != base && path == path.normalize())
        verifyDirectory(path.parent)
        val before = snapshots.getValue(path)
        val now = path.attributes()
        if (!now.isRegularFile || before.fileKey() != now.fileKey() || before.size() != now.size() ||
            before.lastModifiedTime() != now.lastModifiedTime()) throw IOException("文件已变化")
    }

    private fun <T> read(path: Path, block: (SeekableByteChannel) -> T): T {
        verifyFile(path)
        return Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use {
            verifyFile(path)
            val result = block(it)
            verifyFile(path)
            result
        }
    }

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
      catch (_: IOException) { unreadable++; null }
      catch (_: SecurityException) { unreadable++; null }
      catch (_: DirectoryIteratorException) { unreadable++; null }

    private fun chunk(channel: SeekableByteChannel, buffer: ByteBuffer, size: Int) {
        buffer.clear()
        buffer.limit(size)
        while (buffer.hasRemaining()) {
            context.ensureActive()
            if (channel.read(buffer) <= 0) throw IOException("文件读取不完整")
        }
        buffer.flip()
    }

    private fun inspectFile(path: Path, size: Long): SpaceEntry {
        val evidence = attempt {
            read(path) {
                val n = minOf(size, header.capacity().toLong()).toInt()
                chunk(it, header, n)
                storageEvidence(header.array(), n)
            }
        }
        val format = evidence?.signature ?: "无法读取"
        return SpaceEntry(path, size, format, formatEvidence = evidence).also { files.add(it) }
    }

    private fun digest(file: SpaceEntry): ByteArray? = read(file.path) { channel ->
        val digest = MessageDigest.getInstance("SHA-256")
        var left = file.bytes
        while (left > 0) {
            tick("筛选重复内容")
            val n = minOf(left, first.capacity().toLong()).toInt()
            chunk(channel, first, n)
            digest.update(first)
            left -= n
        }
        digest.digest()
    }

    private fun identical(a: SpaceEntry, b: SpaceEntry): Boolean = read(a.path) { x ->
        read(b.path) { y ->
            var left = a.bytes
            var same = true
            while (left > 0 && same) {
                tick("逐字节核对")
                val n = minOf(left, first.capacity().toLong()).toInt()
                chunk(x, first, n)
                chunk(y, second, n)
                same = first == second
                left -= n
            }
            same && x.size() == a.bytes && y.size() == a.bytes
        }
    }

    private fun duplicates(): List<List<SpaceEntry>> {
        val result = mutableListOf<List<SpaceEntry>>()
        val sizes = files.groupBy { context.ensureActive(); it.bytes }
        for (group in sizes.values) {
            context.ensureActive()
            if (group.size < 2) continue
            val buckets = mutableMapOf<String, MutableList<Pair<SpaceEntry, ByteArray>>>()
            for (file in group) {
                context.ensureActive()
                val hash = attempt { digest(file) } ?: continue
                file.sha256 = hash.joinToString("") { "%02x".format(it.toInt() and 255) }
                buckets.getOrPut(hash.joinToString("") { "%02x".format(it.toInt() and 255) }) { mutableListOf() }.add(file to hash)
            }
            for (bucket in buckets.values) {
                if (bucket.size < 2) continue
                val confirmed = mutableListOf<MutableList<Pair<SpaceEntry, ByteArray>>>()
                for ((file, hash) in bucket) {
                    context.ensureActive()
                    val match = confirmed.firstOrNull { it.first().second.contentEquals(hash) && attempt { identical(it.first().first, file) } == true }
                    if (match != null) match.add(file to hash) else confirmed.add(mutableListOf(file to hash))
                }
                for (set in confirmed) {
                    val stable = set.map { it.first }.filter { context.ensureActive(); attempt { verifyFile(it.path); val now = digest(it); val saved = it.sha256?.chunked(2)?.map { part -> part.toInt(16).toByte() }?.toByteArray(); now != null && saved != null && now.contentEquals(saved) } == true }
                    if (stable.size > 1) result.add(stable)
                }
            }
        }
        return result.sortedByDescending { group ->
            val copies = group.size.toLong() - 1L
            if (copies > 0 && group.first().bytes > Long.MAX_VALUE / copies) Long.MAX_VALUE else group.first().bytes * copies
        }
    }

    fun run(): SpaceReport {
        context.ensureActive()
        require(base.parent != null) { "请选择具体目录，而不是文件系统根目录" }
        verifyDirectory(base)
        snapshots[base] = base.attributes()
        baseFileKey = snapshots.getValue(base).fileKey()
        directories.add(base)
        snapshots[base]?.fileKey()?.let { seen.add(it) }
        val pending = ArrayList<Path>()
        val contents = mutableMapOf<Path, MutableList<SpaceEntry>>()
        pending.add(base)
        var index = 0
        while (index < pending.size) {
            val dir = pending[index++]
            tick("扫描目录")
            val entries = mutableListOf<SpaceEntry>()
            contents[dir] = entries
            val scan = {
                verifyDirectory(dir)
                Files.newDirectoryStream(dir).use { stream ->
                    for (path in stream) {
                        tick("识别格式")
                        if (path.parent != dir || !path.startsWith(base) || path != path.normalize()) { skipped++; continue }
                        val attrs = attempt { path.attributes() } ?: continue
                        val key = attrs.fileKey()
                        if ((!attrs.isDirectory && !attrs.isRegularFile) || (key != null && !seen.add(key)) ||
                            (attrs.isDirectory && (path in directories || key == snapshots[base]?.fileKey()))) {
                            skipped++; continue
                        }
                        snapshots[path] = attrs
                        if (attrs.isDirectory) { directories.add(path); pending.add(path) } else {
                            val entry = attempt { inspectFile(path, attrs.size()) }
                            if (entry != null) entries.add(entry)
                        }
                    }
                }
            }
            if (dir == base) scan() else attempt(scan)
        }
        val order = compareByDescending<SpaceEntry> { context.ensureActive(); it.bytes }.thenBy { it.name.lowercase(java.util.Locale.ROOT) }.thenBy { it.name }
        var root: SpaceEntry? = null
        for (dir in pending.asReversed()) {
            context.ensureActive()
            val entries = contents.getValue(dir)
            entries.sortWith(order)
            val node = SpaceEntry(dir, entries.sumOf { it.bytes }, null, entries)
            if (dir == base) root = node else contents.getValue(dir.parent).add(node)
        }
        val copies = duplicates()
        files.sortWith(order)
        val manifest = files.mapNotNull { entry ->
            context.ensureActive()
            val hash = entry.sha256 ?: attempt {
                digest(entry)?.joinToString("") { "%02x".format(it.toInt() and 255) }
            }?.also { entry.sha256 = it }
            when {
                hash == null -> { unreadable++; null }
                attempt { verifyFile(entry.path) } == null -> { skipped++; null }
                else -> ManifestEntry(base.relativize(entry.path).toString(), entry.bytes, hash, entry.format ?: "未识别", entry.formatEvidence?.confidence ?: "不可用")
            }
        }.sortedBy { it.path }
        return SpaceReport(requireNotNull(root), files, copies, skipped, unreadable, manifest)
    }
}
