package com.suibian.sunfile.data

import android.content.Context
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32

data class Revision @JvmOverloads constructor(
    val id: Long,
    val time: Long,
    val size: Long,
    /** 存储文件，可能为增量；对比请使用 readOrNull 或 exportSnapshot。 */
    val snapshot: File,
    val label: String = "",
    val isDelta: Boolean = false,
    val storedSize: Long = snapshot.length()
)

/**
 * 在旧的路径目录内保留 UTF-8 .rev；新 .hst 使用字节前后缀增量和周期性完整检查点。
 * 每条记录独立提交，删除基线前先原子提升直接子版本，进程中断最多多保留版本。
 * 所有实例共享进程锁；磁盘操作请放在 IO 线程。
 */
// Android may report filesDir through /data/user/0, an alias of /data/data.
// Resolve only the trusted framework directory, never the history subtree.
internal fun appHistoryRoot(filesDir: File): File = File(
    try { filesDir.canonicalFile } catch (_: java.io.IOException) { filesDir.absoluteFile },
    "history"
)

class HistoryStore internal constructor(private val root: File) {
    constructor(context: Context) : this(appHistoryRoot(context.filesDir))

    private companion object {
        val lock = Any()
        const val LIMIT = 30
        const val MAX_DEPTH = 7
        const val MAX_SNAPSHOT_BYTES = 64 * 1024 * 1024
        const val MAX_LABEL_BYTES = 256
        const val MAGIC = 0x48535431 // HST1
        const val HEADER_SIZE = 68 // magic, id, base, size, prefix, suffix, SHA-256, CRC32
        const val LEGACY = "rev"
        const val CURRENT = "hst"
    }

    private fun dirFor(target: File): File {
        val digest = MessageDigest.getInstance("SHA-1").digest(target.absolutePath.toByteArray(Charsets.UTF_8))
        val key = digest.take(12).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        return File(root, key)
    }

    private data class Header(val base: Long, val size: Int, val prefix: Int, val suffix: Int, val hash: ByteArray)
    private data class Decoded(val bytes: ByteArray, val depth: Int)

    private fun checksum(data: ByteArray) = CRC32().apply { update(data, 0, HEADER_SIZE - 4) }.value.toInt()

    private fun header(file: File): Header {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() >= HEADER_SIZE)
        val namedId = file.nameWithoutExtension.toLongOrNull() ?: error("历史版本 ID 无效")
        val bytes = ByteArray(HEADER_SIZE)
        DataInputStream(Files.newInputStream(file.toPath(), READ, NOFOLLOW_LINKS)).use { it.readFully(bytes) }
        val b = ByteBuffer.wrap(bytes)
        require(b.int == MAGIC && b.long == namedId)
        val h = Header(b.long, b.int, b.int, b.int, ByteArray(32).also { b.get(it) })
        require(b.int == checksum(bytes))
        require(h.base >= 0 && h.base < namedId)
        require(h.size in 0..MAX_SNAPSHOT_BYTES && h.prefix >= 0 && h.suffix >= 0)
        require(h.base != 0L || (h.prefix == 0 && h.suffix == 0))
        require(h.prefix.toLong() + h.suffix <= h.size)
        require(file.length() == HEADER_SIZE.toLong() + h.size - h.prefix - h.suffix)
        return h
    }

    private fun decode(file: File, remaining: Int = MAX_DEPTH): Decoded {
        require(remaining >= 0 && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        val beforeAttrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (file.extension == LEGACY) {
            return Decoded(readStable(file).bytes, 0)
        }
        require(file.extension == CURRENT)
        val h = header(file)
        val base = if (h.base == 0L) null else decode(File(file.parentFile, "${h.base}.$CURRENT"), remaining - 1)
        require(h.prefix.toLong() + h.suffix <= (base?.bytes?.size ?: 0))
        val result = ByteArray(h.size)
        if (base != null) {
            base.bytes.copyInto(result, 0, 0, h.prefix)
            base.bytes.copyInto(result, h.size - h.suffix, base.bytes.size - h.suffix)
        }
        DataInputStream(Files.newInputStream(file.toPath(), READ, NOFOLLOW_LINKS)).use {
            require(it.skipBytes(HEADER_SIZE) == HEADER_SIZE)
            it.readFully(result, h.prefix, h.size - h.prefix - h.suffix)
        }
        val after = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(beforeAttrs.fileKey() == after.fileKey() && beforeAttrs.size() == after.size() && MessageDigest.isEqual(h.hash, sha256(result)))
        return Decoded(result, if (base == null) 0 else base.depth + 1)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun atomic(file: File, write: (FileOutputStream) -> Unit) {
        require(file.parentFile.isDirectory || file.parentFile.mkdirs())
        require(file.parentFile.canonicalFile == file.parentFile.absoluteFile.normalize()) { "历史目录包含符号链接" }
        require(!Files.isSymbolicLink(file.toPath())) { "拒绝替换历史符号链接" }
        val temp = File.createTempFile(".history-", ".tmp", file.parentFile)
        try {
            temp.outputStream().use { out -> write(out); out.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun writeVersion(file: File, bytes: ByteArray, previous: Revision? = null) {
        require(bytes.size <= MAX_SNAPSHOT_BYTES) { "历史快照超过64MiB" }
        var baseId = 0L
        var prefix = 0
        var suffix = 0
        if (previous != null && previous.snapshot.extension == CURRENT) {
            val base = runCatching { decode(previous.snapshot) }.getOrNull()
            if (base != null && base.depth < MAX_DEPTH) {
                val old = base.bytes
                val common = minOf(bytes.size, old.size)
                while (prefix < common && bytes[prefix] == old[prefix]) prefix++
                while (suffix < common - prefix && bytes[bytes.lastIndex - suffix] == old[old.lastIndex - suffix]) suffix++
                if (prefix + suffix > 0) baseId = previous.id
            }
        }
        val b = ByteBuffer.allocate(HEADER_SIZE)
        b.putInt(MAGIC).putLong(file.nameWithoutExtension.toLong()).putLong(baseId)
            .putInt(bytes.size).putInt(prefix).putInt(suffix).put(sha256(bytes))
        b.putInt(checksum(b.array()))
        atomic(file) { out ->
            out.write(b.array())
            out.write(bytes, prefix, bytes.size - prefix - suffix)
        }
    }

    private fun tag(file: File) = File(file.parentFile, "${file.nameWithoutExtension}.label")

    private fun readLabel(file: File): String = runCatching {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() <= MAX_LABEL_BYTES)
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(file.readBytes())).toString().trim().also { require(it.length <= 64) }
    }.getOrDefault("")

    private fun describe(file: File): Revision {
        val id = file.nameWithoutExtension.toLong()
        val h = if (file.extension == CURRENT) runCatching { header(file) }.getOrNull() else null
        val label = readLabel(tag(file))
        return Revision(id, id, h?.size?.toLong() ?: file.length(), file, label, h != null && h.base != 0L)
    }

    private fun isVersion(file: File) = file.nameWithoutExtension.toLongOrNull() != null &&
        (file.extension == CURRENT || file.extension == LEGACY) &&
        Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)

    private fun list(dir: File) = dir.listFiles()?.filter(::isVersion)?.map(::describe)?.sortedByDescending { it.id }.orEmpty()

    private fun nextId(dir: File): Long {
        val maxId = dir.listFiles()?.mapNotNull { it.nameWithoutExtension.toLongOrNull() }?.maxOrNull() ?: 0L
        return maxOf(System.currentTimeMillis(), Math.addExact(maxId, 1L))
    }

    /** Lists fully decodable snapshots; ordinary revisions() intentionally preserves legacy listing behavior. */
    fun readableRevisions(target: File): List<Revision> = synchronized(lock) {
        revisions(target).filter { readOrNull(it) != null }
    }

    fun setLabel(target: File, revisionId: Long, label: String): Boolean = synchronized(lock) {
        val revision = revisions(target).firstOrNull { it.id == revisionId } ?: return@synchronized false
        setLabel(revision, label)
    }

    /** Delete a revision only after promoting its direct children to standalone checkpoints. */
    fun deleteRevision(target: File, revisionId: Long): Boolean = synchronized(lock) {
        val entries = revisions(target)
        val revision = entries.firstOrNull { it.id == revisionId } ?: return@synchronized false
        runCatching {
            val children = entries.filter { it.snapshot.extension == CURRENT && header(it.snapshot).base == revisionId }
            children.forEach { child -> writeVersion(child.snapshot, decode(child.snapshot).bytes) }
            Files.deleteIfExists(revision.snapshot.toPath())
            Files.deleteIfExists(tag(revision.snapshot).toPath())
            true
        }.getOrDefault(false)
    }

    private fun safeDirectory(dir: File): Boolean = runCatching {
        dir.canonicalFile == dir.absoluteFile.normalize()
    }.getOrDefault(false)

    // Some older directories have no _path. Their original path-derived key still identifies them.
    private fun ownerMatches(dir: File, target: File): Boolean = safeDirectory(dir) && runCatching {
        val marker = File(dir, "_path")
        Files.notExists(marker.toPath(), NOFOLLOW_LINKS) ||
            (Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS) && marker.readText() == target.absolutePath)
    }.getOrDefault(false)

    fun revisions(target: File): List<Revision> = synchronized(lock) {
        val dir = dirFor(target)
        if (ownerMatches(dir, target)) list(dir) else emptyList()
    }
    fun latest(target: File): Revision? = revisions(target).firstOrNull()

    /** Retention policy applies to unlabelled revisions only; labels pin snapshots until cleared. */
    fun retentionLimit(): Int = LIMIT

    fun snapshot(target: File, content: String): Revision? = snapshot(target, content, "")

    fun snapshot(target: File, content: String, label: String): Revision? =
        runCatching { snapshotOrThrow(target, content, label) }.getOrNull()

    /** Keep the filesystem/validation error available to the interactive save flow. */
    fun snapshotOrThrow(target: File, content: String, label: String = ""): Revision {
        require(content.length <= MAX_SNAPSHOT_BYTES) { "历史快照超过 64 MiB" }
        require(Charsets.UTF_8.newEncoder().canEncode(CharBuffer.wrap(content))) { "原文件内容无法编码为 UTF-8 历史快照" }
        return writeSnapshot(target, content.toByteArray(Charsets.UTF_8), label)
    }

    private fun snapshotBytes(target: File, bytes: ByteArray, label: String): Revision? =
        runCatching { writeSnapshot(target, bytes, label) }.getOrNull()

    private fun writeSnapshot(target: File, bytes: ByteArray, label: String): Revision = synchronized(lock) {
        require(bytes.size <= MAX_SNAPSHOT_BYTES) { "历史快照超过 64 MiB" }
        require(Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) { "目标必须是无链接普通文件" }
        val text = label.trim()
        require(text.length <= 64 && '\u0000' !in text && Charsets.UTF_8.newEncoder().canEncode(text))
        val dir = dirFor(target)
        require(dir.isDirectory || dir.mkdirs()) { "无法创建历史目录：${dir.path}" }
        require(dir.canonicalFile == dir.absoluteFile.normalize()) { "历史目录不能包含符号链接" }
        val path = File(dir, "_path")
        require(!Files.isSymbolicLink(path.toPath())) { "历史路径标记不能是符号链接" }
        if (!path.exists()) atomic(path) { it.write(target.absolutePath.toByteArray(Charsets.UTF_8)) }
        else require(path.isFile && path.readText() == target.absolutePath) { "历史目录属于另一个文件" }
        val previous = list(dir).firstOrNull()
        val stamp = nextId(dir)
        val file = File(dir, "$stamp.$CURRENT")
        val marker = tag(file)
        try {
            // Publish the pin first: interruption cannot leave a labelled version unpinned.
            if (text.isNotEmpty()) atomic(marker) { it.write(text.toByteArray(Charsets.UTF_8)) }
            writeVersion(file, bytes, previous)
        } catch (error: Exception) {
            Files.deleteIfExists(file.toPath())
            Files.deleteIfExists(marker.toPath())
            throw error
        }
        runCatching { trim(dir) }
        describe(file)
    }

    private fun trim(dir: File) {
        val entries = list(dir)
        // Even an unreadable label marker protects a revision until explicitly cleared.
        val unpinned = entries.filter { Files.notExists(tag(it.snapshot).toPath(), NOFOLLOW_LINKS) }
        val expired = unpinned.drop(LIMIT)
        if (expired.isEmpty()) return
        // 先规划并落盘所有依赖提升。失败则不删除任何基线；中断后最多留下额外文件。
        val children = entries.filter { it.snapshot.extension == CURRENT }.groupBy { header(it.snapshot).base }
        for (old in expired) for (child in children[old.id].orEmpty()) {
            writeVersion(child.snapshot, decode(child.snapshot).bytes)
        }
        expired.forEach { Files.deleteIfExists(it.snapshot.toPath()); Files.deleteIfExists(tag(it.snapshot).toPath()) }
    }

    private fun belongs(rev: Revision): Boolean {
        val file = rev.snapshot
        val historyDir = file.parentFile ?: return false
        return historyDir.parentFile?.absoluteFile?.normalize() == root.absoluteFile.normalize() &&
            safeDirectory(historyDir) && historyDir.name.matches(Regex("[0-9a-f]{24}")) &&
            file.nameWithoutExtension == rev.id.toString() && isVersion(file)
    }

    /** 标签锁定版本；置空解除锁定，立即应用保留策略。 */
    fun setLabel(rev: Revision, label: String): Boolean = synchronized(lock) {
        runCatching {
            val text = label.trim()
            require(text.length <= 64 && '\u0000' !in text && Charsets.UTF_8.newEncoder().canEncode(text) && belongs(rev))
            val dir = rev.snapshot.parentFile!!
            val marker = tag(rev.snapshot)
            if (text.isEmpty()) Files.deleteIfExists(marker.toPath()) else atomic(marker) { it.write(text.toByteArray(Charsets.UTF_8)) }
            runCatching { trim(dir) }
            true
        }.getOrDefault(false)
    }

    /** 严格区分合法空内容和恢复失败；旧版纯文本没有历史校验值，只能验证 UTF-8。 */
    fun readOrNull(rev: Revision): String? = synchronized(lock) {
        runCatching {
            require(belongs(rev))
            val bytes = decode(rev.snapshot).bytes
            require(bytes.size.toLong() == rev.size)
            Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    fun read(rev: Revision): String = readOrNull(rev).orEmpty()

    data class RestoreResult(val success: Boolean, val reason: String = "")

    class RestorePreview internal constructor(
        val currentText: String,
        val historicalText: String,
        val currentSha256: String,
        internal val target: File,
        internal val revision: Revision,
        internal val historicalSha256: String,
        internal val stamp: BasicFileAttributes
    )

    private data class StableFile(val bytes: ByteArray, val attrs: BasicFileAttributes)

    private fun sameFile(a: BasicFileAttributes, b: BasicFileAttributes) =
        a.isRegularFile && b.isRegularFile && a.fileKey() == b.fileKey() && a.size() == b.size() &&
            a.lastModifiedTime() == b.lastModifiedTime() && a.creationTime() == b.creationTime()

    private fun readStable(file: File): StableFile {
        val path = file.toPath()
        val before = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(before.isRegularFile && before.size() in 0L..MAX_SNAPSHOT_BYTES.toLong()) { "仅支持不超过 64 MiB 的普通文件" }
        val bytes = ByteArray(before.size().toInt())
        Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) check(channel.read(buffer) > 0) { "文件读取期间发生变化" }
            check(channel.size() == before.size()) { "文件大小发生变化" }
        }
        val after = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        check(sameFile(before, after)) { "文件读取期间发生变化" }
        return StableFile(bytes, after)
    }

    private fun restorePath(target: File, revision: Revision): File {
        val path = target.absoluteFile.normalize()
        require(path == target.canonicalFile) { "目标路径包含符号链接" }
        val dir = dirFor(target)
        require(belongs(revision) && revision.snapshot.parentFile.absoluteFile.normalize() == dir.absoluteFile.normalize() &&
            ownerMatches(dir, target)) { "所选版本不属于当前文件" }
        return path
    }

    private fun digestHex(bytes: ByteArray) = sha256(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun utf8(bytes: ByteArray) = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()

    /** Bind confirmation to both displayed texts and the identity of the current file. */
    fun prepareRestore(target: File, revision: Revision): RestorePreview? = synchronized(lock) {
        runCatching {
            val current = readStable(restorePath(target, revision))
            val historical = readOrNull(revision) ?: error("历史快照缺失或损坏")
            RestorePreview(utf8(current.bytes), historical, digestHex(current.bytes), target.absoluteFile, revision,
                digestHex(historical.toByteArray(Charsets.UTF_8)), current.attrs)
        }.getOrNull()
    }

    fun restore(preview: RestorePreview): RestoreResult = restoreChecked(
        preview.target, preview.revision, preview.currentSha256, preview
    )

    /** Compatibility entry point: guards the current bytes, but has no preview identity or history digest. */
    fun restore(target: File, revision: Revision, expectedCurrentSha256: String): RestoreResult =
        restoreChecked(target, revision, expectedCurrentSha256, null)

    private fun restoreChecked(target: File, revision: Revision, expected: String, preview: RestorePreview?): RestoreResult = synchronized(lock) {
        var temporary: File? = null
        try {
            require(expected.matches(Regex("[0-9a-f]{64}"))) { "当前文件修订值无效" }
            val path = restorePath(target, revision)
            val current = readStable(path)
            require(digestHex(current.bytes) == expected && (preview == null || sameFile(preview.stamp, current.attrs))) {
                "当前文件已变化，请重新预览"
            }
            val restored = (readOrNull(revision) ?: error("历史快照缺失或损坏")).toByteArray(Charsets.UTF_8)
            require(preview == null || digestHex(restored) == preview.historicalSha256) { "历史快照已变化，请重新预览" }
            utf8(current.bytes) // Reject a restore if its undo point would not be readable as text.
            if (current.bytes.contentEquals(restored)) return@synchronized RestoreResult(true)

            val staged = File.createTempFile(".history-restore-", ".tmp", path.parentFile)
            temporary = staged
            val permissions = Files.getFileAttributeView(path.toPath(), PosixFileAttributeView::class.java, NOFOLLOW_LINKS)
                ?.readAttributes()?.permissions()
            FileOutputStream(staged).use { out ->
                out.write(restored)
                if (permissions != null) Files.setPosixFilePermissions(staged.toPath(), permissions)
                out.fd.sync()
            }
            snapshotBytes(target, current.bytes, "恢复前快照") ?: error("无法保存恢复前快照")
            require(restorePath(target, revision) == path) { "恢复目标路径已变化" }
            val final = readStable(path)
            require(sameFile(current.attrs, final.attrs) && current.bytes.contentEquals(final.bytes)) { "恢复前文件已变化，拒绝覆盖" }
            Files.move(staged.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            temporary = null
            RestoreResult(true)
        } catch (error: Exception) { RestoreResult(false, error.message ?: error.javaClass.simpleName) }
        finally { temporary?.let { runCatching { Files.deleteIfExists(it.toPath()) } } }
    }

    /** 调用方负责在对比结束后删除明文缓存。 */
    fun exportSnapshot(rev: Revision, cacheDir: File): File? {
        val text = readOrNull(rev) ?: return null
        return runCatching {
            require(cacheDir.isDirectory || cacheDir.mkdirs())
            val out = File.createTempFile("revision-${rev.id}-", ".txt", cacheDir)
            try { out.writeText(text); out } catch (error: Exception) { out.delete(); throw error }
        }.getOrNull()
    }

    private fun historyDirectories() = if (safeDirectory(root)) {
        root.listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }
    } else emptyList()

    // Files.walk does not follow directory links by default.
    private fun deleteTree(directory: File) {
        if (!Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS)) return
        Files.walk(directory.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    fun clear(target: File) {
        synchronized(lock) {
            val dir = dirFor(target)
            if (ownerMatches(dir, target)) runCatching { deleteTree(dir) }
        }
    }

    fun clearAll() {
        synchronized(lock) { historyDirectories().forEach { runCatching { deleteTree(it) } } }
    }

    fun totalSize(): Long = synchronized(lock) {
        historyDirectories().sumOf { dir ->
            dir.listFiles().orEmpty().filter { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }.sumOf { it.length() }
        }
    }
    fun totalCount(): Int = synchronized(lock) {
        historyDirectories().sumOf { dir -> dir.listFiles().orEmpty().count(::isVersion) }
    }
}
