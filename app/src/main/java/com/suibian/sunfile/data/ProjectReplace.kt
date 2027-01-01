package com.suibian.sunfile.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** 工程字面量替换预览；严格 UTF-8、有限扫描，不写文件。 */
object ProjectReplace {
    const val MAX_FILE_BYTES = 1024 * 1024
    const val MAX_SCAN_BYTES = 32L * 1024 * 1024
    const val MAX_MATCHES = 10000
    const val MAX_REPLACED_FILE_BYTES = 2 * 1024 * 1024
    data class Hit(
        val path: String, val count: Int, val before: String, val after: String,
        val expectedSha256: String, val replacement: ByteArray,
        val newline: String, val oldSize: Long, val newSize: Long
    )
    data class ApplyResult(val result: FileTransactions.Result, val revisionFailures: List<String>)
    data class Preview(val hits: List<Hit>, val warnings: List<String>, val filesRead: Int, val matches: Int)
    private val excluded = setOf(".git", ".gradle", "node_modules", "build")

    fun applySelected(root: File, selected: List<Hit>, history: HistoryStore, cancelled: () -> Boolean = { false }): ApplyResult {
        require(selected.isNotEmpty()) { "请至少选择一个文件" }
        val base = root.canonicalFile
        val edits = selected.map { hit ->
            if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("事务已取消")
            val file = File(base, hit.path).absoluteFile.normalize()
            require(file.canonicalFile == file && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) { "文件不存在、含链接或不再是普通文件：${hit.path}" }
            require(hit.replacement.size <= MAX_REPLACED_FILE_BYTES && hit.oldSize <= MAX_FILE_BYTES && hit.newSize == hit.replacement.size.toLong()) { "替换结果无效或超过 2 MiB：${hit.path}" }
            FileTransactions.Edit(file, hit.expectedSha256, hit.replacement)
        }
        require(edits.all { it.path.toPath().startsWith(base.toPath()) }) { "目标越出项目目录" }
        require(edits.map { it.path }.distinct().size == edits.size) { "包含重复目标" }
        val originals = selected.zip(edits).associate { (hit, edit) ->
            val bytes = Files.readAllBytes(edit.path.toPath())
            require(FileTransactions.sha256(bytes) == hit.expectedSha256) { "文件已变化：${hit.path}" }
            hit.path to String(bytes, Charsets.UTF_8)
        }
        val committed = FileTransactions.commitWithJournal(edits, File(base, ".sunfile-transactions")) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("事务已取消")
        }
        val historyFailures = ArrayList<String>()
        if (committed.complete) for ((hit, edit) in selected.zip(edits)) {
            val file = edit.path
            try {
                val revision = history.snapshot(file, originals.getValue(hit.path), "工程替换")
                if (revision == null) historyFailures += hit.path
            } catch (_: Exception) { historyFailures += hit.path }
        }
        return ApplyResult(committed, historyFailures)
    }

    fun preview(root: File, query: String, replacement: String, cancelled: () -> Boolean = { false }): Preview {
        require(query.isNotEmpty()) { "搜索内容不能为空" }
        require(query.length <= 4096 && replacement.length <= 4096) { "搜索或替换内容超过 4096 字符" }
        val base = root.absoluteFile.normalize()
        require(base.canonicalFile == base && Files.isDirectory(base.toPath(), NOFOLLOW_LINKS)) { "请选择不含链接的本地真实目录" }
        val hits = ArrayList<Hit>()
        val warnings = ArrayList<String>()
        var visited = 0
        var filesRead = 0
        var bytesRead = 0L
        var matches = 0
        var stopped = false
        fun checkCancelled() {
            if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("预览已取消")
        }
        fun scan(dir: File, depth: Int) {
            checkCancelled()
            if (depth > 64) { warnings.add("跳过过深目录：${dir.relativeTo(base)}"); return }
            val children = dir.listFiles() ?: run { warnings.add("无法列出目录：${dir.path}"); return }
            for (file in children.sortedBy { it.name }) {
                if (stopped) return
                checkCancelled()
                if (++visited > 10000) { warnings.add("达到 10000 项扫描上限，结果不完整"); stopped = true; return }
                val path = file.relativeTo(base).path
                if (file.canonicalFile != file.absoluteFile.normalize() || Files.isSymbolicLink(file.toPath())) {
                    warnings.add("跳过链接：$path"); continue
                }
                if (file.isDirectory) {
                    if (file.name in excluded) warnings.add("排除目录：$path") else scan(file, depth + 1)
                    continue
                }
                if (!file.isFile) { warnings.add("跳过特殊文件：$path"); continue }
                if (file.length() > MAX_FILE_BYTES) { warnings.add("跳过大于 1 MiB：$path"); continue }
                try {
                    val data = file.inputStream().use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            checkCancelled()
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (output.size() + n > MAX_FILE_BYTES) error("读取期间文件超过 1 MiB")
                            bytesRead += n
                            if (bytesRead > MAX_SCAN_BYTES) { stopped = true; error("达到 32 MiB 总读取上限，结果不完整") }
                            output.write(buffer, 0, n)
                        }
                        output.toByteArray()
                    }
                    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString()
                    if ('\u0000' in text) { warnings.add("跳过含 NUL 文件：$path"); continue }
                    filesRead++
                    var offset = 0
                    var first = -1
                    var count = 0
                    while (offset <= text.length - query.length) {
                        val at = text.indexOf(query, offset)
                        if (at < 0) break
                        if (first < 0) first = at
                        count++
                        matches++
                        offset = at + query.length
                        if (matches >= MAX_MATCHES) { stopped = true; warnings.add("达到 10000 次匹配上限，结果不完整"); break }
                    }
                    if (count > 0) {
                        val newSize = text.length.toLong() + count.toLong() * (replacement.length - query.length)
                        require(newSize >= 0 && newSize * 3 <= MAX_REPLACED_FILE_BYTES) { "替换结果估算超过 2 MiB：$path" }
                        // Only the first context is retained for UI, but the complete replacement bytes are frozen and hashed-guarded.
                        val start = (first - 80).coerceAtLeast(0)
                        val end = (first + query.length + 80).coerceAtMost(text.length)
                        val before = text.substring(start, end)
                        val after = text.substring(start, first) + replacement + text.substring(first + query.length, end)
                        val updated = StringBuilder(newSize.toInt()).apply { 
                            var pos = 0
                            while (pos <= text.length - query.length) {
                                val at = text.indexOf(query, pos)
                                if (at < 0) break
                                append(text, pos, at).append(replacement)
                                pos = at + query.length
                            }
                            append(text, pos, text.length)
                        }.toString()
                        val updatedBytes = updated.toByteArray(Charsets.UTF_8)
                        require(updatedBytes.size <= MAX_REPLACED_FILE_BYTES) { "替换结果超过 2 MiB：$path" }
                        hits.add(Hit(path, count, before, after, FileTransactions.sha256(data),
                            updatedBytes, if ("\\r\\n" in text) "CRLF" else "LF", data.size.toLong(), updatedBytes.size.toLong()))
                    }
                } catch (e: java.util.concurrent.CancellationException) { throw e }
                catch (e: Exception) { warnings.add("跳过 $path：${e.message}") }
            }
        }
        scan(base, 0)
        return Preview(hits, warnings, filesRead, matches)
    }
}
