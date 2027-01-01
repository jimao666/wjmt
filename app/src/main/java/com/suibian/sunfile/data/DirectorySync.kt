package com.suibian.sunfile.data

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** 保守同步：仅新增，不覆盖、不删除；单文件原子发布，多项失败时尽力逆序回滚。 */
object DirectorySync {
    data class Stamp(val size: Long, val modified: Long)
    data class Item(val path: String, val directory: Boolean, val stamp: Stamp, val digest: String? = null)

    private fun digest(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                check(!Thread.currentThread().isInterrupted) { "已取消" }
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    data class Plan(val source: File, val target: File, val additions: List<Item>, val conflicts: List<String>)
    enum class Side { LEFT, RIGHT }
    data class BiConflict(val path: String, val left: Item, val right: Item)
    data class BidirectionalPlan(
        val left: File, val right: File,
        val leftOnly: List<Item>, val rightOnly: List<Item>, val conflicts: List<BiConflict>,
        val typeConflicts: List<String>, val warnings: List<String>,
        internal val leftSnapshot: Map<String, Item>, internal val rightSnapshot: Map<String, Item>
    )
    data class Result(val created: Int, val errors: List<String>, val rolledBack: Boolean = false)
    private const val MAX_BIDIRECTIONAL_BYTES = 512L * 1024 * 1024

    private fun safeRoot(file: File): File {
        val absolute = file.absoluteFile.normalize()
        require(absolute == absolute.canonicalFile && Files.isDirectory(absolute.toPath(), NOFOLLOW_LINKS)) {
            "只支持不含符号链接的本地真实目录：$file"
        }
        return absolute
    }
    private fun roots(source: File, target: File): Pair<File, File> {
        val a = safeRoot(source)
        val b = safeRoot(target)
        require(!a.toPath().startsWith(b.toPath()) && !b.toPath().startsWith(a.toPath())) { "两个目录不能相同或互相包含" }
        return a to b
    }
    private fun stamp(file: File) = Stamp(file.length(), file.lastModified())
    private fun checked(root: File, path: String): File {
        val file = File(root, path).absoluteFile.normalize()
        require(file.toPath().startsWith(root.toPath()) && file != root && file.canonicalFile == file) { "路径已变化或包含链接：$path" }
        return file
    }
    fun preview(source: File, target: File): Plan {
        val (a, b) = roots(source, target)
        val additions = ArrayList<Item>()
        val conflicts = ArrayList<String>()
        var visited = 0
        fun walk(dir: File, depth: Int) {
            check(!Thread.currentThread().isInterrupted) { "已取消" }
            require(depth <= 128) { "目录超过安全深度，预览已停止" }
            val list = dir.listFiles() ?: error("无法读取目录：$dir")
            for (file in list.sortedBy { it.name }) {
                require(++visited <= 100000) { "超过 100000 项，预览已停止" }
                val path = a.toPath().relativize(file.toPath()).toString()
                if (Files.isSymbolicLink(file.toPath()) || (!file.isFile && !file.isDirectory)) {
                    conflicts.add("跳过链接或特殊文件：$path"); continue
                }
                val dest = checked(b, path)
                if (Files.exists(dest.toPath(), NOFOLLOW_LINKS)) {
                    if (file.isDirectory && dest.isDirectory) walk(file, depth + 1)
                    else conflicts.add("已存在，不覆盖：$path")
                } else {
                    val before = stamp(file)
                    val directory = file.isDirectory
                    val hash = if (directory) null else digest(file)
                    require(stamp(file) == before) { "预览期间文件发生变化：$path" }
                    additions.add(Item(path, directory, before, hash))
                    if (file.isDirectory) walk(file, depth + 1)
                }
            }
        }
        walk(a, 0)
        return Plan(a, b, additions, conflicts)
    }

    private fun snapshot(root: File): Map<String, Item> {
        val result = sortedMapOf<String, Item>()
        var visited = 0
        var totalBytes = 0L
        fun walk(dir: File, depth: Int) {
            check(!Thread.currentThread().isInterrupted) { "已取消" }
            require(depth <= 128) { "目录超过安全深度" }
            for (file in dir.listFiles()?.sortedBy { it.name } ?: error("无法读取目录：$dir")) {
                require(++visited <= 100_000) { "超过 100000 项，预览已停止" }
                val path = root.toPath().relativize(file.toPath()).toString()
                if (Files.isSymbolicLink(file.toPath()) || (!file.isFile && !file.isDirectory)) error("拒绝链接或特殊文件：$path")
                val before = stamp(file)
                val directory = file.isDirectory
                if (!directory) {
                    totalBytes = Math.addExact(totalBytes, before.size)
                    require(totalBytes <= MAX_BIDIRECTIONAL_BYTES) { "双向预览总文件量超过512 MiB安全上限" }
                }
                val hash = if (directory) null else digest(file)
                require(stamp(file) == before) { "预览期间文件发生变化：$path" }
                result[path] = Item(path, directory, before, hash)
                if (directory) walk(file, depth + 1)
            }
        }
        walk(root, 0)
        return result
    }

    fun previewBidirectional(left: File, right: File): BidirectionalPlan {
        val (a, b) = roots(left, right)
        val leftTree = snapshot(a)
        val rightTree = snapshot(b)
        val leftOnly = ArrayList<Item>()
        val rightOnly = ArrayList<Item>()
        val conflicts = ArrayList<BiConflict>()
        val typeConflicts = ArrayList<String>()
        require(leftTree.size.toLong() + rightTree.size <= 200_000) { "双向扫描条目总量超限" }
        for (path in (leftTree.keys + rightTree.keys).toSortedSet()) {
            val l = leftTree[path]; val r = rightTree[path]
            when {
                l == null -> rightOnly += checkNotNull(r)
                r == null -> leftOnly += checkNotNull(l)
                l.directory != r.directory -> typeConflicts += "$path（目录/文件类型不同）"
                l.directory -> Unit
                l.digest == r.digest -> Unit
                else -> conflicts += BiConflict(path, l, r)
            }
        }
        val warnings = buildList {
            add("双向同步不会自动删除任何路径。")
            add("预览后会校验两侧完整快照；并发变化需要重新预览。")
            add("文件覆盖走事务journal；目录新增是单项原子创建，进程/断电中止可能留下新目录。")
        }
        return BidirectionalPlan(a, b, leftOnly, rightOnly, conflicts, typeConflicts, warnings, leftTree, rightTree)
    }

    private fun journalFor(left: File) = File(left, ".sunfile-sync-journal")

    fun pendingRecovery(left: File, right: File): FileTransactions.RecoveryPreview? {
        val (a, _) = roots(left, right)
        return FileTransactions.pendingRecovery(journalFor(a))
    }

    fun recover(left: File, right: File, preview: FileTransactions.RecoveryPreview): FileTransactions.Result {
        val (a, b) = roots(left, right)
        val journal = journalFor(a)
        return FileTransactions.recoverReviewed(journal, preview) { target ->
            val path = target.toPath()
            target != a && target != b && !path.startsWith(journal.toPath()) &&
                (path.startsWith(a.toPath()) || path.startsWith(b.toPath()))
        }
    }

    /** Copy missing paths in both directions and only overwrite conflicts explicitly assigned to a side. */
    fun executeBidirectional(plan: BidirectionalPlan, choices: Map<String, Side>): Result =
        executeBidirectional(plan, choices) {}

    internal fun executeBidirectional(plan: BidirectionalPlan, choices: Map<String, Side>, checkpoint: () -> Unit): Result {
        val (left, right) = roots(plan.left, plan.right)
        require(left == plan.left.absoluteFile.normalize() && right == plan.right.absoluteFile.normalize()) { "计划根目录变化，请重新预览" }
        val nowLeft: Map<String, Item>; val nowRight: Map<String, Item>
        try { nowLeft = snapshot(left); nowRight = snapshot(right) }
        catch (e: Exception) { return Result(0, listOf("预览后目录变化/无法读取：${e.message}"), true) }
        if (nowLeft != plan.leftSnapshot || nowRight != plan.rightSnapshot)
            return Result(0, listOf("预览后两侧内容发生变化，请重新预览"), true)
        if (plan.conflicts.any { choices[it.path] == null })
            return Result(0, listOf("所有内容冲突必须明确选择保留左侧或右侧版本"), true)
        if (plan.typeConflicts.isNotEmpty())
            return Result(0, listOf("存在文件/目录类型冲突；先手动处理类型冲突：${plan.typeConflicts.take(20).joinToString()}"), true)
        val leftToRight = plan.leftOnly.map { Triple(left, right, it) } +
            plan.conflicts.filter { choices[it.path] == Side.LEFT }.map { Triple(left, right, it.left) }
        val rightToLeft = plan.rightOnly.map { Triple(right, left, it) } +
            plan.conflicts.filter { choices[it.path] == Side.RIGHT }.map { Triple(right, left, it.right) }
        val pending = leftToRight + rightToLeft
        require(pending.size <= 512) { "单次双向同步最多512项" }
        val createdDirs = ArrayList<Pair<File, Any?>>()
        val createdFiles = ArrayList<Triple<File, String, Any?>>()
        val incompleteFiles = mutableListOf<String>()
        try {
            checkpoint()
            val directories = pending.filter { it.third.directory }
                .sortedBy { it.third.path.count { c -> c == File.separatorChar || c == '/' } }
            for ((_, destRoot, item) in directories) {
                val target = checked(destRoot, item.path)
                val source = checked(if (destRoot == right) left else right, item.path)
                require(source.isDirectory && !Files.isSymbolicLink(source.toPath())) { "目录源类型变化：${item.path}" }
                require(!Files.exists(target.toPath(), NOFOLLOW_LINKS)) { "目标目录已出现，请重新预览：${item.path}" }
                require(checkNotNull(target.parentFile).isDirectory) { "父目录不存在：${item.path}" }
                Files.createDirectory(target.toPath())
                val key = Files.readAttributes(target.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey()
                createdDirs += target to key
            }
            // Publish missing files first with CREATE_NEW so collisions cannot overwrite data; remember identity for rollback.
            val conflictPaths = plan.conflicts.mapTo(HashSet()) { it.path }
            for ((sourceRoot, destRoot, item) in pending.filter { !it.third.directory && it.third.path !in conflictPaths }) {
                checkpoint()
                if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("已取消")
                val source = checked(sourceRoot, item.path); val target = checked(destRoot, item.path)
                require(source.isFile && item.digest != null && digest(source) == item.digest) { "源文件变化：${item.path}" }
                require(checkNotNull(target.parentFile).isDirectory) { "父目录不存在：${item.path}" }
                val temp = File.createTempFile(".sun-bidir-", ".tmp", target.parentFile)
                var createdKey: Any? = null
                var reserved = false
                try {
                    source.inputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output); output.fd.sync() } }
                    require(digest(source) == item.digest && digest(temp) == item.digest) { "源在复制期间变化：${item.path}" }
                    checked(destRoot, item.path)
                    java.nio.channels.FileChannel.open(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { out ->
                        reserved = true
                        createdKey = Files.readAttributes(target.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey()
                        temp.inputStream().use { input ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                val bytes = java.nio.ByteBuffer.wrap(buffer, 0, n)
                                while (bytes.hasRemaining()) out.write(bytes)
                            }
                        }
                        out.force(true)
                    }
                    require(digest(target) == item.digest) { "发布后摘要不一致：${item.path}" }
                    createdFiles += Triple(target, item.digest, createdKey)
                } catch (error: Exception) {
                    if (reserved) incompleteFiles += "新建文件可能未完整写入，保留以免删除并发改动：${target.path}"
                    throw error
                } finally { Files.deleteIfExists(temp.toPath()) }
            }
            // Existing-file conflict overwrites are journaled together after all CREATE_NEW copies succeed.
            var editBytes = 0L
            val edits = pending.filter { it.third.path in conflictPaths }.map { (sourceRoot, destRoot, item) ->
                val source = checked(sourceRoot, item.path); val target = checked(destRoot, item.path)
                val before = checkNotNull((if (sourceRoot == left) plan.rightSnapshot else plan.leftSnapshot)[item.path])
                val limit = 2 * 1024 * 1024
                require(item.stamp.size <= limit && before.stamp.size <= limit) { "单个覆盖文件超过 2 MiB" }
                editBytes += item.stamp.size + before.stamp.size
                require(editBytes <= 16L * 1024 * 1024) { "覆盖事务数据超过 16 MiB" }
                require(Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS) && Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) { "覆盖路径变化：${item.path}" }
                val bytes = ByteArray(item.stamp.size.toInt())
                java.io.DataInputStream(Files.newInputStream(source.toPath(), NOFOLLOW_LINKS)).use {
                    it.readFully(bytes)
                    require(it.read() == -1) { "覆盖源大小变化：${item.path}" }
                }
                require(FileTransactions.sha256(bytes) == item.digest) { "覆盖源变化：${item.path}" }
                FileTransactions.Edit(target, checkNotNull(before.digest), bytes)
            }
            val result = if (edits.isEmpty()) Result(0, emptyList()) else {
                val journal = File(left, ".sunfile-sync-journal")
                require(journal.isDirectory || journal.mkdirs())
                require(FileTransactions.pendingRecovery(journal) == null) { "存在未完成的同步日志，请先恢复" }
                val tx = FileTransactions.commitWithJournal(edits, journal, checkpoint)
                if (tx.complete) Result(tx.written, emptyList()) else Result(tx.written, tx.errors, tx.rolledBack)
            }
            if (result.errors.isNotEmpty()) {
                val errors = result.errors.toMutableList()
                val filesOk = rollbackFiles(createdFiles, errors)
                val dirsOk = rollbackDirectories(createdDirs, errors)
                val rollbackOk = filesOk && dirsOk && result.rolledBack
                return Result((if (filesOk) 0 else createdFiles.size) + (if (dirsOk) 0 else createdDirs.size) + result.created, errors, rollbackOk)
            }
            return Result(createdFiles.size + createdDirs.size + result.created, emptyList())
        } catch (e: Exception) {
            val errors = mutableListOf("双向同步停止：${e.message}")
            errors += incompleteFiles
            val filesOk = rollbackFiles(createdFiles, errors)
            val dirsOk = rollbackDirectories(createdDirs, errors)
            return Result((if (filesOk) 0 else createdFiles.size) + (if (dirsOk) 0 else createdDirs.size) + incompleteFiles.size,
                errors, filesOk && dirsOk && incompleteFiles.isEmpty())
        }
    }

    private fun rollbackFiles(files: List<Triple<File, String, Any?>>, errors: MutableList<String>): Boolean {
        var ok = true
        for ((file, expected, key) in files.asReversed()) runCatching {
            val attrs = Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(file.canonicalFile == file && key != null && attrs.fileKey() == key && attrs.isRegularFile && digest(file) == expected) { "文件身份或内容变化，拒绝回滚" }
            Files.deleteIfExists(file.toPath())
        }.onFailure { ok = false; errors += "文件回滚失败：${file.path}（${it.message}）" }
        return ok
    }

    private fun rollbackDirectories(dirs: List<Pair<File, Any?>>, errors: MutableList<String>): Boolean {
        var ok = true
        for ((dir, key) in dirs.asReversed()) runCatching {
            val current = Files.readAttributes(dir.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(dir.canonicalFile == dir && key != null && current.fileKey() == key && current.isDirectory && dir.listFiles()?.isEmpty() == true)
            Files.deleteIfExists(dir.toPath())
        }.onFailure { ok = false; errors += "目录回滚未完成：${dir.path}（${it.message}）" }
        return ok
    }

    fun execute(plan: Plan): Result {
        val (sourceRoot, targetRoot) = roots(plan.source, plan.target)
        require(sourceRoot == plan.source.absoluteFile.normalize() && targetRoot == plan.target.absoluteFile.normalize()) { "计划根目录已变化，请重新预览" }
        // Reject any source or target additions/changes after preview before publishing anything.
        val current = try { preview(sourceRoot, targetRoot) } catch (error: Exception) {
            return Result(0, listOf("预览后目录变化或无法读取：${error.message}"), rolledBack = true)
        }
        if (current.additions != plan.additions || current.conflicts != plan.conflicts)
            return Result(0, listOf("预览后目录内容或冲突已变化，请重新预览"), rolledBack = true)
        var created = 0
        val errors = ArrayList<String>()
        val published = ArrayList<Pair<File, Pair<String, Any?>>>()
        for (item in plan.additions) {
            if (Thread.currentThread().isInterrupted) { errors.add("已取消，已完成项保留"); break }
            var temporary: File? = null
            try {
                val source = checked(plan.source, item.path)
                val target = checked(plan.target, item.path)
                require(stamp(source) == item.stamp && source.isDirectory == item.directory &&
                    (item.directory || source.isFile)) { "源文件已变化，请重新预览" }
                require(!Files.exists(target.toPath(), NOFOLLOW_LINKS)) { "目标已存在，不覆盖" }
                require(checkNotNull(target.parentFile).isDirectory) { "父目录不存在或创建失败" }
                if (item.directory) {
                    Files.createDirectory(target.toPath())
                    published += target to ("" to Files.readAttributes(
                        target.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS
                    ).fileKey())
                } else {
                    val staged = File.createTempFile(".sun-sync-", ".tmp", target.parentFile)
                    temporary = staged
                    source.inputStream().use { input -> staged.outputStream().use { output -> input.copyTo(output) } }
                    require(stamp(source) == item.stamp && item.digest != null && digest(staged) == item.digest) {
                        "源内容与预览不一致，请重新预览"
                    }
                    // CREATE_NEW reserves the final name without overwriting any racing destination.
                    // Copy occurs only after complete source verification; if it fails, delete only our inode.
                    checked(plan.target, item.path)
                    Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE).use { output ->
                        staged.inputStream().use { input -> input.copyTo(output) }
                    }
                    val publishedKey = Files.readAttributes(target.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey()
                    require(digest(target) == item.digest) { "发布后目标摘要不一致" }
                    published += target to (item.digest.orEmpty() to publishedKey)
                    Files.delete(staged.toPath())
                    temporary = null
                }
                created++
            } catch (e: Exception) {
                errors.add("${item.path}：${e.message}")
                // 出错后停止，避免在不确定的目录状态下继续写入。
                break
            } finally {
                temporary?.let { file ->
                    runCatching { Files.deleteIfExists(file.toPath()) }.onFailure {
                        errors.add("临时文件清理失败：${file.path}（${it.message}）")
                    }
                }
            }
        }
        if (errors.isNotEmpty()) {
            var rollbackOk = true
            for ((target, token) in published.asReversed()) {
                val (expected, expectedKey) = token
                try {
                    val currentKey = runCatching { Files.readAttributes(target.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey() }.getOrNull()
                    require(target.canonicalFile == target && currentKey == expectedKey) { "文件身份已变化，拒绝回滚删除" }
                    if (target.isDirectory) {
                        val empty = target.listFiles().isNullOrEmpty()
                        if (empty) Files.deleteIfExists(target.toPath()) else { rollbackOk = false; errors += "回滚跳过非空目录：${target.path}" }
                    } else if (target.isFile && digest(target) == expected) {
                        Files.deleteIfExists(target.toPath())
                    } else { rollbackOk = false; errors += "文件回滚冲突或已变化：${target.path}" }
                } catch (rollback: Exception) {
                    rollbackOk = false
                    errors += "回滚失败：${target.path}（${rollback.message}）"
                }
            }
            return Result(if (rollbackOk) 0 else published.size, errors, rolledBack = rollbackOk)
        }
        return Result(created, errors)
    }
}
