package com.suibian.sunfile.data

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import net.lingala.zip4j.ZipFile as Z4File

/**
 * 解压/添加时遇到同名条目的处理方式。
 *
 * 以前各条解压通路都直接覆盖，用户既不知道发生了什么，也没法保留两份。
 * 现在压缩包浏览与压缩包编辑共用同一套判定。
 */
enum class ConflictPolicy(val label: String) {
    OVERWRITE("覆盖"),
    SKIP("跳过"),
    RENAME("重命名")
}

/**
 * 压缩包更新的三种方式（添加弹窗里的「更新方式」）。
 *
 * 和 [ConflictPolicy] 的区别：这里说的是「已经存在的同名条目怎么更新」，
 * 通常一次选择作用于整个批次，所以三个选项都要能一眼看懂后果。
 */
enum class UpdateMode(val label: String, val policy: ConflictPolicy) {
    /** 全部替换：同名条目用新文件覆盖 */
    REPLACE_ALL("全部替换", ConflictPolicy.OVERWRITE),
    /** 更新替换：只替换内容变化的，大小/时间相同的不动 */
    UPDATE("更新替换", ConflictPolicy.RENAME),
    /** 全部跳过：同名条目一律保留旧内容 */
    SKIP_ALL("全部跳过", ConflictPolicy.SKIP)
}

/** 一条操作日志；[ok] 为 false 表示这一条失败了，界面上标红。 */
data class OpLogLine(val text: String, val ok: Boolean = true)

/**
 * 压缩包相关操作的执行引擎。
 *
 * 双面板里的「解压到当前/对面」「把另一栏选中的文件加进这个压缩包」都要
 * 逐条给出进度与结果，所以这里统一成：一个进度回调 + 一份日志 + 统计计数。
 * 所有落盘都经过路径穿越检查，解压与添加都不会跑出目标目录。
 */
object ArchiveJobs {

    /** 压缩包说明用的短标签：`a.zip（ZIP）`。 */
    fun label(file: File): String = "${file.name}（${Archives.kindOf(file).name}）"

    /**
     * 按冲突策略算出条目最终落盘的路径。
     * 返回 null 表示跳过这一条。
     */
    fun resolve(destDir: File, entryName: String, policy: ConflictPolicy): File? {
        val target = Archives.safeTarget(destDir, entryName) ?: return null
        if (!target.exists()) return target
        return when (policy) {
            ConflictPolicy.OVERWRITE -> target
            ConflictPolicy.SKIP -> null
            ConflictPolicy.RENAME -> suffixFree(target)
        }
    }

    /** 重命名策略下，给已存在的文件找一个不冲突的新名字（保留原来的扩展名）。 */
    private fun suffixFree(target: File): File? {
        val dir = target.parentFile ?: return null
        val name = target.name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1 until 10_000) {
            val candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "$base (${System.currentTimeMillis()})$ext")
    }

    /**
     * 解压整个压缩包到 [destDir]。
     *
     * @param log 每写出一条（或跳过）就回调一次，供界面实时追加
     * @return 实际写出的文件列表，用于解压后自动滚动并高亮
     */
    fun extractAll(
        archive: File,
        destDir: File,
        policy: ConflictPolicy,
        password: String? = null,
        onProgress: (name: String, done: Int, total: Int) -> Unit = { _, _, _ -> },
        log: (OpLogLine) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<File> {
        ensureDir(destDir)
        header(archive, destDir, policy, log)
        if (Archives.kindOf(archive) == Archives.Kind.ZIP) {
            val zf = openZip(archive, password)
            val all = zf.fileHeaders
            val total = all.count { !it.isDirectory }
            var done = 0
            val written = ArrayList<File>()
            for (item in all) {
                if (isCancelled()) throw ArchiveCancelled()
                if (item.isDirectory) {
                    Archives.safeTarget(destDir, item.fileName)?.mkdirs()
                    continue
                }
                // 先递增再回传：进度条从 1/N 开始，不会停在 0 一整轮
                done++
                copyEntry(zf, item, destDir, policy, written, onProgress, log, done, total, isCancelled)
            }
            return written.also { finish(it.size, total, log) }
        }
        // 列不出条目（例如单流压缩）就整体导出一次，日志只给结论。
        val names = runCatching { Archives.entries(archive, password) }.getOrNull()
            ?.filterNot { it.isDir }?.map { it.name }
        val written = if (names == null) {
            val staged = extractByListing(archive, null, destDir, policy, password, onProgress, log, isCancelled)
            finish(staged.size, staged.size, log)
            staged
        } else {
            val staged = extractByListing(archive, names, destDir, policy, password, onProgress, log, isCancelled)
            finish(staged.size, names.size, log)
            staged
        }
        return written
    }

    /**
     * 只解压压缩包里的若干条目（文件或目录前缀）到 [destDir]。
     * ZIP 走流式逐条处理，其它格式逐条导出后按策略落盘。
     */
    fun extractEntries(
        archive: File,
        names: List<String>,
        destDir: File,
        policy: ConflictPolicy,
        password: String? = null,
        onProgress: (name: String, done: Int, total: Int) -> Unit = { _, _, _ -> },
        log: (OpLogLine) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): List<File> {
        if (names.isEmpty()) return emptyList()
        ensureDir(destDir)
        header(archive, destDir, policy, log)
        if (Archives.kindOf(archive) == Archives.Kind.ZIP) {
            val zf = openZip(archive, password)
            val all = zf.fileHeaders
            // 选中的可能是目录：按前缀展开，和列表里看到的层级一致。
            val wanted = LinkedHashSet<String>()
            for (raw in names) {
                val name = raw.replace('\\', '/').trim('/')
                if (name.isEmpty()) continue
                val prefix = "$name/"
                var hit = false
                for (item in all) {
                    val entry = item.fileName.replace('\\', '/').trimStart('/')
                    if (entry.trimEnd('/') == name || entry.startsWith(prefix)) {
                        hit = true
                        if (!item.isDirectory) wanted.add(item.fileName)
                    }
                }
                if (!hit) log(OpLogLine("压缩包内没有「$name」", ok = false))
            }
            val targets = all.filter { it.fileName in wanted && !it.isDirectory }
            var done = 0
            val written = ArrayList<File>()
            for (item in targets) {
                if (isCancelled()) throw ArchiveCancelled()
                done++
                copyEntry(zf, item, destDir, policy, written, onProgress, log, done, targets.size, isCancelled)
            }
            return written.also { finish(it.size, targets.size, log) }
        }
        val listed = runCatching { Archives.entries(archive, password) }.getOrNull().orEmpty()
        val wanted = LinkedHashSet<String>()
        for (raw in names) {
            val name = raw.replace('\\', '/').trim('/')
            if (name.isEmpty()) continue
            val prefix = "$name/"
            val matched = listed.filter {
                val entry = it.name.replace('\\', '/').trimStart('/')
                !it.isDir && (entry.trimEnd('/') == name || entry.startsWith(prefix))
            }
            if (matched.isEmpty()) log(OpLogLine("压缩包内没有「$name」", ok = false))
            matched.forEach { wanted.add(it.name) }
        }
        val written = extractByListing(archive, wanted.toList(), destDir, policy, password, onProgress, log, isCancelled)
        finish(written.size, wanted.size, log)
        return written
    }

    /**
     * 把本地文件/目录添加进 ZIP 压缩包（放在 [targetPrefix] 指定的包内目录下）。
     * 只接受真实存在的本地路径；压缩包内条目请先解压出来再添加。
     */
    fun addToZip(
        zip: File,
        sources: List<File>,
        targetPrefix: String,
        backup: Boolean,
        policy: ConflictPolicy = ConflictPolicy.OVERWRITE,
        log: (OpLogLine) -> Unit = {}
    ): Int {
        val files = sources.filter { it.exists() }
        if (files.isEmpty()) {
            log(OpLogLine("没有可添加的本地文件", ok = false))
            return 0
        }
        if (Archives.kindOf(zip) != Archives.Kind.ZIP) {
            log(OpLogLine("只能向 ZIP 压缩包添加文件", ok = false))
            return 0
        }
        val meta = zipMeta(zip)
        if (!meta.writable) {
            log(
                OpLogLine(
                    if (meta.encrypted) "压缩包已加密，不能添加" else "压缩包只读或已损坏，不能添加",
                    ok = false
                )
            )
            return 0
        }
        val inside = targetPrefix.trim('/')
        log(OpLogLine("→ 添加到 ${zip.name}${if (inside.isEmpty()) "（根目录）" else "/$inside"}"))
        // 全跳过：同名条目一个都不动，直接按现有条目表比对
        val existing = if (policy == ConflictPolicy.SKIP) {
            runCatching { Archives.entries(zip).map { it.name.replace('\\', '/').trimStart('/') }.toSet() }
                .getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val picked = files.filter { src ->
            val entryName = if (inside.isEmpty()) src.name else "$inside/${src.name}"
            val clash = existing.any { it == entryName || it.startsWith("$entryName/") || it.trimEnd('/') == entryName }
            if (clash) {
                log(OpLogLine("⤼ 跳过同名 ${src.name}"))
            } else {
                log(OpLogLine("· ${src.name}${if (src.isDirectory) "（文件夹）" else "（${com.suibian.sunfile.util.Fmt.size(src.length())}）"}"))
            }
            !clash
        }
        if (picked.isEmpty()) {
            log(OpLogLine("没有需要添加的条目", ok = true))
            return 0
        }
        val added = ArchiveEdit.zipAdd(zip, picked, inside, backup)
        if (added <= 0) {
            log(OpLogLine("写入失败，压缩包可能已损坏", ok = false))
        } else {
            log(OpLogLine("已添加 $added 个条目", ok = true))
        }
        return added
    }

    // ---------------- ZIP 流式实现 ----------------

    /** 解开一个 ZIP 条目；返回 true 表示写出了文件（而不是跳过/失败）。 */
    private fun copyEntry(
        zf: Z4File,
        item: net.lingala.zip4j.model.FileHeader,
        destDir: File,
        policy: ConflictPolicy,
        written: MutableList<File>,
        onProgress: (String, Int, Int) -> Unit,
        log: (OpLogLine) -> Unit,
        done: Int,
        total: Int,
        isCancelled: () -> Boolean
    ): Boolean {
        val name = item.fileName.replace('\\', '/').trimStart('/')
        if (name.split('/').any { it == ".." }) {
            log(OpLogLine("✗ $name：非法条目路径", ok = false))
            onProgress(name, done, total)
            return false
        }
        val target = resolve(destDir, name, policy)
        if (target == null) {
            log(OpLogLine("⤼ 跳过 $name"))
            onProgress(name, done, total)
            return false
        }
        return try {
            target.parentFile?.mkdirs()
            zf.getInputStream(item).use { input ->
                BufferedOutputStream(FileOutputStream(target), 128 * 1024).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw ArchiveCancelled()
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
            }
            written.add(target)
            log(OpLogLine("✓ ${target.name}"))
            onProgress(name, done, total)
            true
        } catch (e: ArchiveCancelled) {
            target.delete()
            throw e
        } catch (e: Exception) {
            target.delete()
            log(OpLogLine("✗ $name：${e.message ?: "解压失败"}", ok = false))
            onProgress(name, done, total)
            false
        }
    }

    // ---------------- 其它格式 ----------------

    /**
     * 非 ZIP 格式逐条导出。压缩包自身的解压接口只会「覆盖」或「自动改名」，
     * 所以先落盘到临时目录，再按策略搬到目标位置 —— 三种策略行为保持一致。
     */
    private fun extractByListing(
        archive: File,
        names: List<String>?,
        destDir: File,
        policy: ConflictPolicy,
        password: String?,
        onProgress: (String, Int, Int) -> Unit,
        log: (OpLogLine) -> Unit,
        isCancelled: () -> Boolean
    ): List<File> {
        val staging = File(destDir, ".sunstage-${System.nanoTime()}")
        if (!staging.mkdirs()) throw IOException("无法创建临时目录")
        val written = ArrayList<File>()
        val total = names?.size ?: 1
        var done = 0
        try {
            if (names == null) {
                if (isCancelled()) throw ArchiveCancelled()
                Archives.extractAll(archive, staging, password) { _, d, t -> onProgress(archive.name, d, t) }
                placeStaged(staging, destDir, policy, written, log)
            } else {
                for (name in names) {
                    if (isCancelled()) throw ArchiveCancelled()
                    // 每个条目单独一个小目录，避免同名文件在临时区里互相覆盖。
                    val slot = File(staging, "n$done")
                    slot.mkdirs()
                    try {
                        Archives.extractEntry(archive, name, slot, password, ConflictPolicy.RENAME)
                        placeStaged(slot, destDir, policy, written, log)
                    } catch (e: ArchiveCancelled) {
                        throw e
                    } catch (e: Exception) {
                        log(OpLogLine("✗ $name：${e.message ?: "解压失败"}", ok = false))
                    }
                    onProgress(name, ++done, total)
                }
            }
        } finally {
            staging.deleteRecursively()
        }
        return written
    }

    /** 把临时目录里的条目按冲突策略搬到 [destDir]。 */
    private fun placeStaged(
        staging: File,
        destDir: File,
        policy: ConflictPolicy,
        written: MutableList<File>,
        log: (OpLogLine) -> Unit
    ) {
        val stack = ArrayDeque<File>()
        staging.listFiles()?.sortedBy { it.name }?.forEach { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            val src = stack.removeFirst()
            if (src.isDirectory) {
                src.listFiles()?.sortedBy { it.name }?.forEach { stack.addLast(it) }
                continue
            }
            val target = resolve(destDir, src.name, policy)
            if (target == null) {
                log(OpLogLine("⤼ 跳过 ${src.name}"))
                continue
            }
            target.parentFile?.mkdirs()
            val moved = runCatching {
                if (src.renameTo(target)) true else {
                    target.outputStream().use { out -> FileInputStream(src).use { it.copyTo(out, 128 * 1024) } }
                    src.delete()
                    true
                }
            }.getOrDefault(false)
            if (moved) {
                written.add(target)
                log(OpLogLine("✓ ${target.name}"))
            } else {
                log(OpLogLine("✗ ${src.name}：写入失败", ok = false))
            }
        }
    }

    // ---------------- 小工具 ----------------

    private fun ensureDir(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建目标目录：${dir.absolutePath}")
    }

    private fun header(archive: File, destDir: File, policy: ConflictPolicy, log: (OpLogLine) -> Unit) {
        log(OpLogLine("→ ${label(archive)} → ${destDir.absolutePath}"))
        log(OpLogLine("冲突处理：${policy.label}"))
    }

    private fun finish(written: Int, total: Int, log: (OpLogLine) -> Unit) {
        val skipped = (total - written).coerceAtLeast(0)
        val text = if (skipped > 0) "完成：解压 $written 个文件，跳过或失败 $skipped 个" else "完成：解压 $written 个文件"
        log(OpLogLine(text, ok = written > 0))
    }

    private fun zipMeta(file: File): ZipArchive.Meta =
        runCatching { ZipArchive.meta(file) }.getOrDefault(ZipArchive.Meta(encrypted = false, readOnly = true, corrupt = true))

    private fun openZip(archive: File, password: String?): Z4File =
        if (password.isNullOrEmpty()) Z4File(archive) else Z4File(archive, password.toCharArray())
}
