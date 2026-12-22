package com.suibian.sunfile.data

import net.lingala.zip4j.ZipFile as Z4File
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * ZIP 包内的增、删、改名、移动。
 *
 * 写入规则：
 * 1. 加密包一律拒绝写入（密码只用于读取与解压）。
 * 2. 优先尝试 zip4j 的增量写入（只改动目标条目）；失败则回退到
 *    「逐条流式重写到临时文件 → 原子替换」，原包在替换前不会被破坏。
 * 3. 大文件全程流式复制，不一次性读进内存。
 * 4. 可选生成 `.bak` 备份。
 */
object ArchiveEdit {

    /** 递归统计文件/目录体积，用于压缩前后对比。上限 2 万项。 */
    fun treeSize(file: File, budget: IntArray = intArrayOf(20000)): Long {
        if (budget[0] <= 0) return 0L
        budget[0]--
        if (file.isFile) return file.length()
        val children = runCatching { file.listFiles() }.getOrNull() ?: return 0L
        var sum = 0L
        children.forEach { sum += treeSize(it, budget) }
        return sum
    }

    fun isEncrypted(zip: File): Boolean = runCatching {
        Z4File(zip).fileHeaders.any { it.isEncrypted }
    }.getOrDefault(false)

    /** 生成/覆盖同名 .bak 备份，返回是否成功（没有原包时返回 true）。 */
    fun backup(zip: File): Boolean {
        if (!zip.isFile) return true
        return runCatching {
            val bak = File(zip.parentFile, "${zip.name}.bak")
            zip.copyTo(bak, overwrite = true)
            true
        }.getOrDefault(false)
    }

    /**
     * 删除若干条目。
     *
     * [names] 里的目录会连同其下所有条目一起删掉（`assets` 连同它下面的全部条目），
     * 否则删完目录还会剩下半截内容。调用方传进来的名字不带结尾斜杠。
     */
    fun zipDelete(
        zip: File,
        names: Set<String>,
        backup: Boolean = false,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> }
    ): Boolean {
        if (names.isEmpty()) return false
        // 目录名同时按「目录条目」和「前缀」两种形式投递，rewriteZip 两边都能命中
        val drop = LinkedHashSet<String>()
        for (raw in names) {
            val name = raw.replace('\\', '/').trim('/')
            if (name.isEmpty()) continue
            drop.add(name)
            drop.add("$name/")
        }
        return rewriteZip(
            zip, drop = drop, rename = emptyMap(), replaced = emptyMap(),
            additions = emptyList(), backup = backup, onProgress = onProgress
        )
    }

    fun zipRename(zip: File, oldName: String, newName: String, backup: Boolean = false): Boolean {
        if (newName.isBlank() || newName == oldName) return false
        return moveOrRename(zip, oldName, newName, backup)
    }

    fun zipMove(zip: File, oldName: String, newName: String, backup: Boolean = false): Boolean =
        moveOrRename(zip, oldName, newName, backup)

    private fun moveOrRename(zip: File, oldName: String, newName: String, backup: Boolean): Boolean {
        if (isEncrypted(zip)) return false
        val headers = runCatching { Z4File(zip).fileHeaders }.getOrDefault(emptyList())
        val isDir = headers.any { it.fileName == oldName && it.isDirectory } ||
            headers.any { it.fileName == oldName.trimEnd('/') + "/" }
        val rename = LinkedHashMap<String, String>()
        if (isDir) {
            val oldPrefix = oldName.trimEnd('/') + "/"
            val newPrefix = newName.trimEnd('/') + "/"
            headers.forEach { h ->
                if (h.fileName == oldPrefix || h.fileName.startsWith(oldPrefix)) {
                    rename[h.fileName] = newPrefix + h.fileName.removePrefix(oldPrefix)
                }
            }
        } else {
            rename[oldName] = newName
        }
        if (rename.isEmpty()) return false
        return rewriteZip(zip, drop = emptySet(), rename = rename, replaced = emptyMap(), additions = emptyList(), backup = backup)
    }

    /**
     * 写入单个条目。优先增量更新；增量失败回退到全量重写。
     * 增量更新在临时副本上进行，失败不会破坏原包。
     */
    fun zipPut(
        zip: File,
        entryName: String,
        bytes: ByteArray,
        backup: Boolean = false,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> }
    ): Boolean {
        if (isEncrypted(zip)) return false
        if (backup) backup(zip)
        if (tryIncrementalPut(zip, entryName, bytes)) return true
        return rewriteZip(
            zip, drop = emptySet(), rename = emptyMap(),
            replaced = mapOf(entryName to bytes), additions = emptyList(),
            backup = false, onProgress = onProgress
        )
    }

    /** 用流写入单个条目（供编辑器/大文件用），不受内存限制。 */
    fun zipPutFile(zip: File, entryName: String, source: File, backup: Boolean = false): Boolean {
        if (isEncrypted(zip) || !source.isFile) return false
        if (backup) backup(zip)
        val incremental = runCatching {
            val parent = zip.parentFile ?: return@runCatching false
            val temp = File(parent, ".${zip.name}.inc${System.nanoTime() % 1000}")
            try {
                linkOrCopy(zip, temp)
                val zf = Z4File(temp)
                val headers = zf.fileHeaders
                if (headers.any { it.isEncrypted }) return@runCatching false
                val existing = headers.firstOrNull { it.fileName == entryName }
                if (existing?.isDirectory == true) return@runCatching false
                if (existing != null) zf.removeFile(entryName)
                val params = ZipParameters().apply {
                    fileNameInZip = entryName
                    compressionMethod = CompressionMethod.DEFLATE
                    compressionLevel = CompressionLevel.NORMAL
                    setEncryptFiles(false)
                }
                params.setEntrySize(source.length())
                BufferedInputStream(FileInputStream(source), 128 * 1024).use { input ->
                    zf.addStream(input, params)
                }
                temp.renameTo(zip)
            } finally {
                if (temp.exists()) temp.delete()
            }
        }.getOrDefault(false)
        if (incremental) return true
        return rewriteZipStream(
            zip, drop = emptySet(), rename = emptyMap(),
            replaced = emptyMap(), additions = listOf(entryName to source),
            backup = false
        )
    }

    private fun tryIncrementalPut(zip: File, entryName: String, bytes: ByteArray): Boolean {
        val parent = zip.parentFile ?: return false
        val temp = File(parent, ".${zip.name}.inc${System.nanoTime() % 1000}")
        return try {
            linkOrCopy(zip, temp)
            val zf = Z4File(temp)
            val headers = zf.fileHeaders
            if (headers.any { it.isEncrypted }) {
                temp.delete()
                return false
            }
            val existing = headers.firstOrNull { it.fileName == entryName }
            if (existing?.isDirectory == true) {
                temp.delete()
                return false
            }
            if (existing != null) zf.removeFile(entryName)
            val params = ZipParameters().apply {
                fileNameInZip = entryName
                compressionMethod = CompressionMethod.DEFLATE
                compressionLevel = CompressionLevel.NORMAL
                setEncryptFiles(false)
            }
            params.setEntrySize(bytes.size.toLong())
            zf.addStream(bytes.inputStream(), params)
            val ok = temp.renameTo(zip)
            if (!ok) temp.delete()
            ok
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    fun zipAdd(
        zip: File,
        sources: List<File>,
        targetPrefix: String = "",
        backup: Boolean = false,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> },
        level: Int = 6
    ): Int {
        if (sources.isEmpty() || isEncrypted(zip)) return 0
        val destPath = runCatching { zip.canonicalPath }.getOrDefault(zip.absolutePath)
        val entries = ArrayList<Pair<String, File>>()
        val prefix = if (targetPrefix.isBlank()) "" else targetPrefix.trimEnd('/') + "/"
        for (src in sources) collect(src, prefix + src.name, entries, destPath, 0)
        if (entries.isEmpty()) return 0
        val ok = zipAddEntries(zip, entries, backup = backup, onProgress = onProgress, level = level)
        return if (ok) entries.size else 0
    }

    /**
     * 按已确定的条目表写入压缩包。
     *
     * [drop] 是要先移除的同名旧条目（包括 `dir/` 这种目录前缀），
     * [entries] 里的新条目会覆盖压缩包内同名的旧条目 —— 「全部替换」就是靠这个生效的。
     */
    fun zipAddEntries(
        zip: File,
        entries: List<Pair<String, File>>,
        drop: Set<String> = emptySet(),
        backup: Boolean = false,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> },
        level: Int = 6
    ): Boolean {
        if (entries.isEmpty() || isEncrypted(zip)) return false
        return rewriteZipStream(
            zip, drop = drop, rename = emptyMap(),
            replaced = emptyMap(), additions = entries, backup = backup,
            onProgress = onProgress, level = level
        )
    }

    /** 直接按压缩包内路径添加字节条目。 */
    fun zipAddBytes(zip: File, entries: List<Pair<String, ByteArray>>, backup: Boolean = false): Boolean {
        if (entries.isEmpty() || isEncrypted(zip)) return false
        return rewriteZip(
            zip, drop = emptySet(), rename = emptyMap(),
            replaced = emptyMap(), additions = entries, backup = backup
        )
    }

    private fun collect(
        file: File,
        entryName: String,
        out: MutableList<Pair<String, File>>,
        skipPath: String,
        depth: Int
    ) {
        if (depth > 32) return
        val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (path == skipPath) return
        if (file.isDirectory) {
            file.listFiles()?.sortedBy { it.name }?.forEach { child ->
                collect(child, "$entryName/${child.name}", out, skipPath, depth + 1)
            }
        } else {
            out.add(entryName to file)
        }
    }

    private fun rewriteZip(
        zip: File,
        drop: Set<String>,
        rename: Map<String, String>,
        replaced: Map<String, ByteArray>,
        additions: List<Pair<String, ByteArray>>,
        backup: Boolean,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> }
    ): Boolean {
        if (isEncrypted(zip)) return false
        val parent = zip.parentFile ?: return false
        val temp = File(parent, ".${zip.name}.tmp${System.nanoTime() % 1000}")
        if (backup) this.backup(zip)
        var ok = true
        runCatching {
            ZipFile(zip).use { zf ->
                ZipOutputStream(BufferedOutputStream(FileOutputStream(temp), 64 * 1024)).use { out ->
                    val used = HashSet<String>()
                    val droppedPrefixes = drop.filter { it.endsWith("/") }.toHashSet()
                    val total = zf.size().toLong() + replaced.size + additions.size
                    var done = 0L
                    var lastProgressTs = 0L
                    fun progress(name: String) {
                        done++
                        val now = System.currentTimeMillis()
                        if (done == total || now - lastProgressTs >= 60) {
                            lastProgressTs = now
                            onProgress(name, done, total.coerceAtLeast(1L))
                        }
                    }
                    for (entry in zf.entries()) {
                        val name = entry.name
                        if (name in drop) { progress(name); continue }
                        if (underDroppedPrefix(name, droppedPrefixes)) { progress(name); continue }
                        val target = rename[name] ?: name
                        if (!used.add(target)) { progress(name); continue }
                        val newEntry = ZipEntry(target).apply { time = entry.time }
                        out.putNextEntry(newEntry)
                        if (!entry.isDirectory) {
                            val swap = replaced[target]
                            if (swap != null) {
                                out.write(swap)
                            } else {
                                zf.getInputStream(entry).use { copy(it, out) }
                            }
                        }
                        out.closeEntry()
                        progress(target)
                    }
                    for ((name, bytes) in replaced) {
                        if (used.contains(name)) { progress(name); continue }
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                        used.add(name)
                        progress(name)
                    }
                    for ((name, bytes) in additions) {
                        if (!used.add(name)) { progress(name); continue }
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                        progress(name)
                    }
                }
            }
            ok = temp.length() > 0 && temp.renameTo(zip)
        }.onFailure { ok = false }
        if (!ok) temp.delete()
        return ok
    }

    /** 流式重写：新增大文件直接拷贝输入流，不读入内存。 */
    private fun rewriteZipStream(
        zip: File,
        drop: Set<String>,
        rename: Map<String, String>,
        replaced: Map<String, ByteArray>,
        additions: List<Pair<String, File>>,
        backup: Boolean,
        onProgress: (name: String, done: Long, total: Long) -> Unit = { _, _, _ -> },
        level: Int = 6
    ): Boolean {
        if (isEncrypted(zip)) return false
        val parent = zip.parentFile ?: return false
        val temp = File(parent, ".${zip.name}.tmp${System.nanoTime() % 1000}")
        if (backup) this.backup(zip)
        var ok = true
        runCatching {
            ZipFile(zip).use { zf ->
                ZipOutputStream(BufferedOutputStream(FileOutputStream(temp), 64 * 1024)).use { out ->
                    // 压缩级别：0 存储 / 1 快速 / 6 标准 / 9 极限（与弹窗里的四档对应）
                    runCatching { out.setLevel(level.coerceIn(0, 9)) }
                    val used = HashSet<String>()
                    val droppedPrefixes = drop.filter { it.endsWith("/") }.toHashSet()
                    // 新条目里已经包含的同名旧条目直接跳过，后面统一写入新内容
                    val replacing = HashSet<String>()
                    for ((name, _) in additions) replacing.add(name)
                    val total = zf.size().toLong() + additions.size
                    var done = 0L
                    var lastProgressTs = 0L
                    fun progress(name: String) {
                        done++
                        val now = System.currentTimeMillis()
                        if (done == total || now - lastProgressTs >= 60) {
                            lastProgressTs = now
                            onProgress(name, done, total.coerceAtLeast(1L))
                        }
                    }
                    for (entry in zf.entries()) {
                        val name = entry.name
                        if (name in drop) { progress(name); continue }
                        if (underDroppedPrefix(name, droppedPrefixes)) { progress(name); continue }
                        if (name in replacing) { progress(name); continue }
                        val target = rename[name] ?: name
                        if (!used.add(target)) { progress(name); continue }
                        val newEntry = ZipEntry(target).apply { time = entry.time }
                        out.putNextEntry(newEntry)
                        if (!entry.isDirectory) {
                            val swap = replaced[target]
                            if (swap != null) out.write(swap)
                            else zf.getInputStream(entry).use { copy(it, out) }
                        }
                        out.closeEntry()
                        progress(target)
                    }
                    for ((name, file) in additions) {
                        if (!used.add(name) || !file.isFile) { progress(name); continue }
                        out.putNextEntry(ZipEntry(name).apply { time = file.lastModified() })
                        BufferedInputStream(FileInputStream(file), 128 * 1024).use { input -> copy(input, out) }
                        out.closeEntry()
                        progress(name)
                    }
                }
            }
            ok = temp.length() > 0 && temp.renameTo(zip)
        }.onFailure { ok = false }
        if (!ok) temp.delete()
        return ok
    }

    /**
     * 条目是否落在要删除的目录下。
     *
     * 逐级取父路径查哈希表（`a/b/c.txt` 依次查 `a/b/`、`a/`），
     * 而不是每个条目都和所有前缀线性比较 —— 大压缩包里删除/更新的主要耗时就在这里。
     */
    private fun underDroppedPrefix(name: String, prefixes: Set<String>): Boolean {
        if (prefixes.isEmpty()) return false
        var idx = name.lastIndexOf('/')
        while (idx > 0) {
            if (name.substring(0, idx + 1) in prefixes) return true
            idx = name.lastIndexOf('/', idx - 1)
        }
        return false
    }

    /**
     * 在临时副本上做增量写入时先「复制」原包。
     *
     * zip4j 是原地修改的，所以副本不能和原包共享 inode（不能硬链接），
     * 否则写坏副本就等于写坏原包。这里是必要的安全成本。
     */
    private fun linkOrCopy(source: File, target: File) {
        target.delete()
        // 注意：zip4j 会「原地修改」副本，硬链接会连原包一起改，因此这里不能用硬链接；
        // 直接复制是必要的。性能优化放在别处：减少重复列目录和进度回调。
        source.copyTo(target, overwrite = true)
    }

    private fun copy(input: InputStream, out: OutputStream) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
    }
}
