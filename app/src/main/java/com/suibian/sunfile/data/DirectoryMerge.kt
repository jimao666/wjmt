package com.suibian.sunfile.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Conservative three-way directory merge preview. It never writes files. */
object DirectoryMerge {
    enum class State { SAME, LEFT_ONLY, RIGHT_ONLY, AUTO_MERGED, CONFLICT, BINARY_OR_LARGE, CHANGED_DURING_SCAN }
    enum class Choice { AUTO, LEFT, RIGHT }
    /** Half-open zero-based base range; an insertion has equal start and end. */
    data class ConflictBlock(val id: String, val startLine: Int, val endLine: Int, val left: List<String>, val right: List<String>) {
        fun choiceKey(path: String): String = "$path#$id"
    }
    data class Entry(val path: String, val state: State, val baseHash: String?, val leftHash: String?, val rightHash: String?, val mergedText: String?, val reason: String = "",
        val conflictBlocks: List<ConflictBlock> = emptyList()) {
        fun hasAllConflictChoices(choices: Map<String, Choice>): Boolean =
            conflictBlocks.isNotEmpty() && conflictBlocks.all {
                val choice = choices[it.choiceKey(path)]
                choice == Choice.LEFT || choice == Choice.RIGHT
            }
    }
    data class Plan(val base: File, val left: File, val right: File, val entries: List<Entry>, val complete: Boolean, val warnings: List<String>,
        internal val baseSnapshot: Map<String, String>, internal val leftSnapshot: Map<String, String>, internal val rightSnapshot: Map<String, String>) {
        val conflicts get() = entries.count { it.state == State.CONFLICT || it.state == State.BINARY_OR_LARGE || it.state == State.CHANGED_DURING_SCAN }
        val autoMerged get() = entries.count { it.state == State.AUTO_MERGED }
    }
    data class ApplyResult(val transaction: FileTransactions.Result, val skipped: List<String>)
    private data class MergeOutcome(val text: String?, val conflicts: List<ConflictBlock> = emptyList())
    private data class Snapshot(val file: File, val bytes: ByteArray, val stamp: Stamp)
    private data class Stamp(val size: Long, val modified: Long, val key: Any?)
    private data class SideEdit(val hunk: Diff.Hunk, val left: Boolean)
    private const val MAX_FILES = 20_000
    private const val MAX_DIFF_CELLS = 1_000_000L
    private const val MAX_FILE_BYTES = 256 * 1024
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024

    private fun root(file: File): File {
        val path = file.absoluteFile.normalize()
        require(path == path.canonicalFile && Files.isDirectory(path.toPath(), NOFOLLOW_LINKS)) { "请选择不含符号链接的真实目录" }
        return path
    }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun stamp(file: File): Stamp {
        val a = Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(a.isRegularFile && !a.isSymbolicLink) { "不是普通文件" }
        return Stamp(a.size(), a.lastModifiedTime().toMillis(), a.fileKey())
    }
    private fun scan(base: File, warnings: MutableList<String>, budget: LongArray): Map<String, Snapshot> {
        val out = sortedMapOf<String, Snapshot>()
        fun walk(dir: File, depth: Int) {
            check(!Thread.currentThread().isInterrupted) { "合并预览已取消" }
            require(depth <= 64) { "目录超过 64 层" }
            for (f in (dir.listFiles() ?: error("无法列出 $dir")).sortedBy { it.name }) {
                require(out.size < MAX_FILES) { "文件超过 20000 项" }
                if (Files.isSymbolicLink(f.toPath()) || f.canonicalFile != f.absoluteFile.normalize()) { warnings += "跳过链接：${f.path}"; continue }
                val rel = base.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/')
                if (f.isDirectory) walk(f, depth + 1)
                else if (f.isFile) {
                    val before = stamp(f)
                    require(before.size <= MAX_FILE_BYTES) { "单文件超过 256 KiB：$rel" }
                    budget[0] += before.size
                    require(budget[0] <= MAX_TOTAL_BYTES) { "扫描总量超过 64 MiB" }
                    val bytes = f.readBytes()
                    require(stamp(f) == before && bytes.size.toLong() == before.size) { "扫描期间文件变化：$rel" }
                    out[rel] = Snapshot(f, bytes, before)
                }
            }
        }
        walk(base, 0)
        return out
    }

    /** Apply only auto-merged outputs to left, with source revision guards and bounded transaction rollback. */
    fun applyAutoMerged(plan: Plan, cancelled: () -> Boolean = { false }): ApplyResult = applyChoices(plan, emptyMap(), cancelled)

    /** Apply auto-merges and text conflicts whose every block has an explicit left/right choice. */
    fun applyChoices(plan: Plan, choices: Map<String, Choice>, cancelled: () -> Boolean = { false }): ApplyResult {
        require(plan.complete) { "三侧扫描不完整，拒绝应用" }
        val skipped = mutableListOf<String>()
        val base = root(plan.base); val left = root(plan.left); val right = root(plan.right)
        val budgets = longArrayOf(0)
        val currentBase = scan(base, mutableListOf(), budgets).mapValues { (_, value) -> sha(value.bytes) }
        val currentLeft = scan(left, mutableListOf(), budgets).mapValues { (_, value) -> sha(value.bytes) }
        val currentRight = scan(right, mutableListOf(), budgets).mapValues { (_, value) -> sha(value.bytes) }
        if (currentBase != plan.baseSnapshot || currentLeft != plan.leftSnapshot || currentRight != plan.rightSnapshot)
            return ApplyResult(FileTransactions.Result(0, false, false, listOf("三侧目录自预览后发生变化，请重新预览")), skipped)
        val edits = ArrayList<FileTransactions.Edit>()
        for (entry in plan.entries) {
            if (entry.state != State.AUTO_MERGED && !entry.hasAllConflictChoices(choices)) {
                val reason = if (entry.conflictBlocks.isNotEmpty()) "仍有未解决冲突" else entry.reason.ifEmpty { entry.state.toString() }
                skipped += "${entry.path}：$reason"
                continue
            }
            if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("目录合并已取消")
            val expected = entry.leftHash
            if (expected == null) { skipped += "${entry.path}：缺少左侧基线哈希"; continue }
            val file = File(left, entry.path).absoluteFile.normalize()
            if (!file.path.startsWith(left.path + File.separator) || file.canonicalFile != file || !file.isFile) {
                skipped += "${entry.path}：左侧目标变化或含链接"; continue
            }
            val leftBytes = file.readBytes()
            if (sha(leftBytes) != expected) { skipped += "${entry.path}：左侧文件自预览后改变"; continue }
            val baseFile = File(base, entry.path).absoluteFile.normalize()
            val rightFile = File(right, entry.path).absoluteFile.normalize()
            if (!baseFile.path.startsWith(base.path + File.separator) || !rightFile.path.startsWith(right.path + File.separator) ||
                baseFile.canonicalFile != baseFile || rightFile.canonicalFile != rightFile || !baseFile.isFile || !rightFile.isFile) {
                skipped += "${entry.path}：基准或右侧文件自预览后改变"; continue
            }
            val baseBytes = baseFile.readBytes()
            val rightBytes = rightFile.readBytes()
            if (sha(baseBytes) != entry.baseHash || sha(rightBytes) != entry.rightHash) {
                skipped += "${entry.path}：基准或右侧文件自预览后改变"; continue
            }
            // Resolve against the exact bytes guarded above, with the same grouping as preview.
            val output = entry.mergedText ?: mergeDetailed(
                baseBytes.toString(Charsets.UTF_8), leftBytes.toString(Charsets.UTF_8), rightBytes.toString(Charsets.UTF_8)
            ) { choices[it.choiceKey(entry.path)] }.text
            if (output == null) { skipped += "${entry.path}：仍有未解决冲突"; continue }
            edits += FileTransactions.Edit(file, expected, output.toByteArray(Charsets.UTF_8))
        }
        if (edits.isEmpty()) return ApplyResult(FileTransactions.Result(0, true, false, emptyList()), skipped)
        val journalRoot = File(base, ".sunfile-merge-journal")
        val result = FileTransactions.commitWithJournal(edits, journalRoot) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("目录合并已取消")
        }
        return ApplyResult(result, skipped)
    }

    fun preview(baseDir: File, leftDir: File, rightDir: File): Plan {
        val base = root(baseDir); val left = root(leftDir); val right = root(rightDir)
        require(base != left && base != right && left != right) { "基准、左侧和右侧必须是三个不同目录" }
        val roots = listOf(base.toPath(), left.toPath(), right.toPath())
        require(roots.none { a -> roots.any { b -> a != b && (a.startsWith(b) || b.startsWith(a)) } }) { "目录不能互相包含" }
        val warnings = mutableListOf<String>()
        val budget = longArrayOf(0)
        val b = scan(base, warnings, budget); val l = scan(left, warnings, budget); val r = scan(right, warnings, budget)
        val paths = (b.keys + l.keys + r.keys).toSortedSet()
        val entries = paths.map { path ->
            val bs = b[path]; val ls = l[path]; val rs = r[path]
            val bh = bs?.let { sha(it.bytes) }; val lh = ls?.let { sha(it.bytes) }; val rh = rs?.let { sha(it.bytes) }
            when {
                ls == null && rs == null -> Entry(path, State.SAME, bh, null, null, null)
                bs == null && ls != null && rs == null -> Entry(path, State.LEFT_ONLY, null, lh, null, decode(ls.bytes))
                bs == null && ls == null && rs != null -> Entry(path, State.RIGHT_ONLY, null, null, rh, decode(rs.bytes))
                bs == null && ls != null && rs != null -> if (lh == rh) Entry(path, State.SAME, null, lh, rh, decode(ls.bytes))
                    else Entry(path, State.CONFLICT, null, lh, rh, null, "双方新增了不同内容")
                ls == null && bs != null && rh == bh -> Entry(path, State.SAME, bh, null, rh, null)
                rs == null && bs != null && lh == bh -> Entry(path, State.SAME, bh, lh, null, null)
                ls == null || rs == null -> Entry(path, State.CONFLICT, bh, lh, rh, null, "一侧删除，另一侧修改")
                lh == rh -> Entry(path, State.SAME, bh, lh, rh, decode(ls.bytes))
                lh == bh -> Entry(path, State.RIGHT_ONLY, bh, lh, rh, decode(rs.bytes))
                rh == bh -> Entry(path, State.LEFT_ONLY, bh, lh, rh, decode(ls.bytes))
                else -> {
                    val bt = decode(bs!!.bytes); val lt = decode(ls.bytes); val rt = decode(rs.bytes)
                    if (bt == null || lt == null || rt == null || listOf(bt, lt, rt).any { '\u0000' in it })
                        Entry(path, State.BINARY_OR_LARGE, bh, lh, rh, null, "非严格 UTF-8 文本或含 NUL")
                    else mergeDetailed(bt, lt, rt).let { merged ->
                        if (merged.text != null) Entry(path, State.AUTO_MERGED, bh, lh, rh, merged.text)
                        else Entry(path, State.CONFLICT, bh, lh, rh, null,
                            if (merged.conflicts.isEmpty()) "编辑复杂度超过安全上限或存在冲突" else "修改区间重叠；请逐块选择左/右内容",
                            merged.conflicts)
                    }
                }
            }
        }
        return Plan(base, left, right, entries, complete = warnings.isEmpty(), warnings,
            baseSnapshot = b.mapValues { (_, value) -> sha(value.bytes) },
            leftSnapshot = l.mapValues { (_, value) -> sha(value.bytes) },
            rightSnapshot = r.mapValues { (_, value) -> sha(value.bytes) })
    }

    private fun decode(bytes: ByteArray): String? = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()

    private fun mergeDetailed(
        baseText: String,
        leftText: String,
        rightText: String,
        choose: (ConflictBlock) -> Choice? = { null }
    ): MergeOutcome {
        val base = Diff.textTokens(baseText)
        val left = Diff.hunks(base, Diff.textTokens(leftText), MAX_DIFF_CELLS) ?: return MergeOutcome(null)
        val right = Diff.hunks(base, Diff.textTokens(rightText), MAX_DIFF_CELLS) ?: return MergeOutcome(null)
        val edits = (left.map { SideEdit(it, true) } + right.map { SideEdit(it, false) })
            .sortedWith(compareBy<SideEdit> { it.hunk.start }.thenBy { it.hunk.end })
        val conflicts = ArrayList<ConflictBlock>()
        var unresolved = false
        val text = buildString {
            var cursor = 0
            var index = 0
            while (index < edits.size) {
                val first = edits[index].hunk
                val start = first.start
                var end = first.end
                var insertionAtEnd = start == end
                val groupStart = index++
                // Join the whole connected overlap component. Replacements are half-open;
                // insertions (zero width) conflict at either boundary, and can bridge groups.
                while (index < edits.size) {
                    val next = edits[index].hunk
                    val insertion = next.start == next.end
                    if (next.start > end || (next.start == end && !insertionAtEnd && !insertion)) break
                    if (next.end > end) {
                        end = next.end
                        insertionAtEnd = false
                    } else if (insertion && next.start == end) {
                        insertionAtEnd = true
                    }
                    index++
                }
                base.subList(cursor, start).forEach { append(it) }
                val group = edits.subList(groupStart, index)
                if (group.size == 1) {
                    first.replacement.forEach { append(it) }
                } else {
                    val fromLeft = candidate(base, start, end, group, left = true)
                    val fromRight = candidate(base, start, end, group, left = false)
                    if (fromLeft == fromRight) {
                        fromLeft.forEach { append(it) }
                    } else {
                        val block = ConflictBlock("$start:$end", start, end, fromLeft, fromRight)
                        conflicts += block
                        when (choose(block)) {
                            Choice.LEFT -> fromLeft.forEach { append(it) }
                            Choice.RIGHT -> fromRight.forEach { append(it) }
                            else -> unresolved = true
                        }
                    }
                }
                cursor = end
            }
            base.subList(cursor, base.size).forEach { append(it) }
        }
        return MergeOutcome(if (unresolved) null else text, conflicts)
    }

    /** Each candidate covers the whole group, including unchanged base lines on that side. */
    private fun candidate(base: List<String>, start: Int, end: Int, edits: List<SideEdit>, left: Boolean): List<String> = buildList {
        var cursor = start
        for (edit in edits) {
            if (edit.left != left) continue
            val hunk = edit.hunk
            addAll(base.subList(cursor, hunk.start))
            addAll(hunk.replacement)
            cursor = hunk.end
        }
        addAll(base.subList(cursor, end))
    }
}
