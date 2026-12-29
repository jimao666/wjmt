package com.suibian.sunfile.ui.editor

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Properties

data class PagedMatch(
    val page: Int,
    val startOffset: Int,
    val endOffset: Int,
    val startLine: Int,
    val startColumn: Int,
    val endLine: Int,
    val endColumn: Int,
    val snippet: String
)

/**
 * 按 MP-Manager 的 PagedTextFile 思路实现的大文件分页存储。
 *
 * - 源文件只在首次打开时顺序读一遍，按字符数切成行对齐的页文件；
 * - 内存只保留当前页和相邻页的 LRU 缓存（默认 3 页）；
 * - 编辑只把当前页写回页文件，保存时再顺序拼接成目标文件；
 * - 原始文件在保存前绝不重写。
 */
class PagedTextStore private constructor(
    val sessionDir: File,
    private val pagesDir: File,
    val pageChars: Int,
    val encoding: String,
    var newline: String,
    var sourcePath: String,
    private val pageFiles: ArrayList<File>,
    private val pageLineCounts: ArrayList<Int>,
    private val pageStartLines: ArrayList<Int>
) {
    private val cache = object : LinkedHashMap<Int, String>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean =
            size > CACHE_PAGES
    }

    private val modifiedPages = HashSet<Int>()
    private var closed = false
    private var version = 0L
    private var history: Batch? = null
    private var usingTemporaryPages = false
    private val obsolete = HashSet<File>()

    // Only drop inactive versions, never the files used by a later batch.
    private fun dropHistory() {
        val old = history ?: return
        val inactive = if (old.applied) old.before else old.after
        for ((page, item) in inactive) {
            if (item.file != pageFiles[page] && item.file.name.startsWith("edit-")) obsolete.add(item.file)
        }
        history = null
    }

    internal fun cleanObsolete() {
        val files = synchronized(this) { obsolete.toList().also { obsolete.clear() } }
        for (file in files) file.delete()
    }

    internal data class PageVersion(val file: File, val lines: Int)
    internal class Batch(
        val before: Map<Int, PageVersion>, val after: Map<Int, PageVersion>,
        val page: Int, val offset: Int, val count: Int,
        var cleanSide: Boolean?, var applied: Boolean = false
    )
    internal class Prepared(
        val version: Long, val batch: Batch, val forward: Boolean, val text: String,
        val staged: List<File> = emptyList()
    ) {
        var committed = false
        fun discard() { if (!committed) staged.forEach { it.delete() } }
    }

    @Synchronized
    internal fun canReplay(redo: Boolean): Boolean = !closed && history?.applied == !redo

    // Stage only changed pages on disk. No editor-visible mutations until commit().
    internal fun prepareBatch(
        current: Int, live: String, checkActive: () -> Unit,
        replace: (String) -> Triple<String, Int, Int>
    ): Prepared? {
        val stamp = synchronized(this) { check(!closed); version }
        val staged = ArrayList<File>()
        fun stage(text: String): PageVersion {
            val file = File.createTempFile("edit-", ".txt", pagesDir)
            staged.add(file)
            file.writeText(text, Charsets.UTF_8)
            return PageVersion(file, text.count { it == '\n' })
        }
        val before = HashMap<Int, PageVersion>()
        val after = HashMap<Int, PageVersion>()
        var first = -1
        var offset = 0
        var firstText = ""
        var count = 0
        var dirty = isModified
        var ready = false
        try {
            for (page in 0 until pageCount) {
                checkActive()
                val original = synchronized(this) {
                    check(!closed && stamp == version)
                    PageVersion(pageFiles[page], pageLineCounts[page])
                }
                val disk = original.file.readText(Charsets.UTF_8)
                val text = if (page == current) live else disk
                val (result, hits, start) = replace(text)
                if (hits > 0 && first < 0) {
                    first = page
                    offset = start
                    firstText = result
                }
                count += hits
                if (text == disk && result == text) continue
                if (text != disk) dirty = true
                val old = if (text == disk) original else stage(text)
                before[page] = old
                after[page] = if (result == text) old else stage(result)
            }
            if (first < 0) return null
            val batch = Batch(before, after, first, offset, count, if (dirty) null else false)
            val prepared = Prepared(stamp, batch, true, firstText, staged)
            ready = true
            return prepared
        } finally {
            if (!ready) staged.forEach { it.delete() }
        }
    }

    @Synchronized
    internal fun prepareReplay(redo: Boolean, current: Int, live: String): Prepared? {
        val batch = history ?: return null
        if (!canReplay(redo) || live != readPage(current)) return null
        val target = if (redo) batch.after else batch.before
        val file = target[batch.page]?.file ?: pageFiles[batch.page]
        return Prepared(version, batch, redo, file.readText(Charsets.UTF_8))
    }

    @Synchronized
    internal fun commit(change: Prepared): Boolean {
        if (closed || version != change.version || change.committed) return false
        val batch = change.batch
        val target = if (change.forward) batch.after else batch.before
        if (history !== batch) {
            dropHistory()
            for ((page, old) in batch.before) {
                val replaced = pageFiles[page]
                if (replaced != old.file && replaced.name.startsWith("edit-")) obsolete.add(replaced)
            }
        }
        for ((page, replacement) in target) {
            pageFiles[page] = replacement.file
            pageLineCounts[page] = replacement.lines
        }
        cache.clear()
        cache[batch.page] = change.text
        for (page in 1 until pageCount) {
            pageStartLines[page] = pageStartLines[page - 1] + pageLineCounts[page - 1]
        }
        history = batch
        batch.applied = change.forward
        modifiedPages.clear()
        if (batch.cleanSide != batch.applied) modifiedPages.add(batch.page)
        change.committed = true
        usingTemporaryPages = true
        version++
        return true
    }

    val pageCount: Int get() = pageFiles.size
    val isModified: Boolean get() = modifiedPages.isNotEmpty()

    @Synchronized
    fun pageStartLine(index: Int): Int {
        val i = index.coerceIn(0, pageStartLines.lastIndex.coerceAtLeast(0))
        return pageStartLines.getOrElse(i) { 0 }
    }

    @Synchronized
    fun lineCountOfPage(index: Int): Int =
        pageLineCounts.getOrElse(index.coerceIn(0, pageLineCounts.lastIndex.coerceAtLeast(0))) { 0 }

    @Synchronized
    fun totalLineCount(): Int =
        if (pageCount == 0) 1 else pageStartLines.last() + pageLineCounts.last() + 1

    /** 全局行号 -> 页号与页内行号。 */
    @Synchronized
    fun locateLine(globalLine: Int): Pair<Int, Int> {
        if (pageCount <= 0) return 0 to 0
        var lo = 0
        var hi = pageCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (pageStartLines[mid] <= globalLine) lo = mid else hi = mid - 1
        }
        return lo to (globalLine - pageStartLines[lo]).coerceAtLeast(0)
    }

    @Synchronized
    fun readPage(index: Int): String {
        val i = index.coerceIn(0, pageCount - 1)
        cache[i]?.let { return it }
        val file = pageFiles[i]
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            .replace("\r\n", "\n")
        cache[i] = text
        return text
    }

    @Synchronized
    fun prefetch(index: Int) {
        if (index in 0 until pageCount && !cache.containsKey(index)) readPage(index)
    }

    @Synchronized
    fun writePage(index: Int, textIn: String) {
        val i = index.coerceIn(0, pageCount - 1)
        val text = textIn.replace("\r\n", "\n")
        check(!closed)
        if (readPage(i) == text) return
        dropHistory()
        version++
        val file = pageFiles[i]
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        file.writeText(text, Charsets.UTF_8)
        cache[i] = text
        val newLines = text.count { it == '\n' }
        val oldLines = pageLineCounts[i]
        if (newLines != oldLines) {
            val delta = newLines - oldLines
            pageLineCounts[i] = newLines
            var j = i + 1
            while (j < pageStartLines.size) {
                pageStartLines[j] += delta
                j++
            }
        }
        modifiedPages.add(i)
        runCatching { writeMetadata(File(sourcePath)) }
    }

    /** 保存为新文件：按原编码顺序拼接，保存完成前不覆盖源文件。 */
    fun saveTo(target: File, targetEncoding: String = encoding, targetNewline: String = newline) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val cs = runCatching { Charset.forName(targetEncoding) }.getOrDefault(Charsets.UTF_8)
        val crlf = targetNewline.equals("CRLF", ignoreCase = true)
        BufferedWriter(OutputStreamWriter(FileOutputStream(target), cs), 64 * 1024).use { out ->
            for (i in 0 until pageCount) {
                val text = synchronized(this) { readPage(i) }
                if (crlf) {
                    var i0 = 0
                    while (i0 < text.length) {
                        val c = text[i0]
                        if (c == '\n') out.write("\r\n") else out.write(c.code)
                        i0++
                    }
                } else {
                    out.write(text)
                }
            }
            out.flush()
        }
        synchronized(this) {
            version++
            history?.let { it.cleanSide = it.applied }
            modifiedPages.clear()
            sourcePath = target.absolutePath
            runCatching { writeMetadata(target) }
        }
    }

    /**
     * 全文件跨页搜索（对齐 MP-Manager 的 PagedSearch）：
     * 逐页扫描，返回页号、页内偏移、行/列和摘要；跨页边界的匹配不报告。
     * 当前页可以传 overridePage/overrideText，搜索未写回的编辑内容。
     */
    @Synchronized
    fun findAll(
        query: String,
        matchCase: Boolean = false,
        maxResults: Int = 500,
        overridePage: Int = -1,
        overrideText: String? = null
    ): List<PagedMatch> {
        if (query.isEmpty() || maxResults < 1) return emptyList()
        val out = ArrayList<PagedMatch>()
        val qlen = query.length
        for (page in 0 until pageCount) {
            if (out.size >= maxResults) break
            val text = if (page == overridePage && overrideText != null) {
                overrideText
            } else {
                readPage(page)
            }
            var line = 0
            var lineStart = 0
            var scanned = 0
            var index = 0
            while (index + qlen <= text.length && out.size < maxResults) {
                while (scanned < index) {
                    if (text[scanned] == '\n') {
                        line++
                        lineStart = scanned + 1
                    }
                    scanned++
                }
                if (text.regionMatches(index, query, 0, qlen, ignoreCase = !matchCase)) {
                    val startLine = line
                    val startCol = index - lineStart
                    var endLine = line
                    var endCol = startCol
                    var off = 0
                    while (off < qlen) {
                        if (text[index + off] == '\n') {
                            endLine++
                            endCol = 0
                        } else {
                            endCol++
                        }
                        off++
                    }
                    var lineEnd = text.indexOf('\n', index)
                    if (lineEnd < 0) lineEnd = text.length
                    val snStart = maxOf(lineStart, index - 30)
                    val snEnd = minOf(lineEnd, index + qlen + 60)
                    var snippet = text.substring(snStart, snEnd)
                        .replace('\t', ' ').replace('\r', ' ').trim()
                    if (snStart > lineStart) snippet = "…$snippet"
                    if (snEnd < lineEnd) snippet = "$snippet…"
                    out.add(
                        PagedMatch(
                            page = page,
                            startOffset = index,
                            endOffset = index + qlen,
                            startLine = startLine,
                            startColumn = startCol,
                            endLine = endLine,
                            endColumn = endCol,
                            snippet = snippet
                        )
                    )
                    index += qlen
                } else {
                    index++
                }
            }
        }
        return out
    }

    @Synchronized
    fun close(discardSession: Boolean = true) {
        if (closed) return
        closed = true
        cache.clear()
        if (discardSession || usingTemporaryPages) runCatching { sessionDir.deleteRecursively() }
    }

    @Synchronized
    private fun writeMetadata(source: File) {
        if (usingTemporaryPages) {
            File(sessionDir, "session.properties").delete()
            return
        }
        val props = Properties()
        props.setProperty("sourcePath", source.absolutePath)
        props.setProperty("sourceSize", source.length().toString())
        props.setProperty("sourceModified", source.lastModified().toString())
        props.setProperty("pageChars", pageChars.toString())
        props.setProperty("encoding", encoding)
        props.setProperty("newline", newline)
        props.setProperty("pageLines", pageLineCounts.joinToString(","))
        val meta = File(sessionDir, "session.properties")
        runCatching {
            if (!sessionDir.exists()) sessionDir.mkdirs()
            FileOutputStream(meta).use { props.store(it, "paged editor session") }
        }
    }

    private fun addPage(text: String): Int {
        val index = pageFiles.size
        val file = File(pagesDir, "p$index.txt")
        file.writeText(text, Charsets.UTF_8)
        pageFiles.add(file)
        val lines = text.count { it == '\n' }
        pageLineCounts.add(lines)
        val start = if (index == 0) 0 else pageStartLines[index - 1] + pageLineCounts[index - 1]
        pageStartLines.add(start)
        cache[index] = text
        return index
    }

    companion object {
        const val CACHE_PAGES = 3
        const val DEFAULT_PAGE_CHARS = 256 * 1024

        fun create(
            source: File,
            cacheRoot: File,
            encoding: String,
            pageChars: Int = DEFAULT_PAGE_CHARS
        ): PagedTextStore {
            require(source.isFile) { "源文件不存在" }
            val charset = runCatching { Charset.forName(encoding) }.getOrDefault(Charsets.UTF_8)
            val chars = pageChars.coerceAtLeast(4 * 1024)
            val sessionDir = File(
                File(cacheRoot, "paged_editor"),
                sessionKey(source.absolutePath, charset.name(), chars)
            )
            openExisting(source, sessionDir, charset, chars)?.let { return it }
            runCatching { sessionDir.deleteRecursively() }
            val pagesDir = File(sessionDir, "pages").apply { mkdirs() }
            val store = PagedTextStore(
                sessionDir = sessionDir,
                pagesDir = pagesDir,
                pageChars = chars,
                encoding = charset.name(),
                newline = "LF",
                sourcePath = source.absolutePath,
                pageFiles = ArrayList(),
                pageLineCounts = ArrayList(),
                pageStartLines = ArrayList()
            )
            store.splitSource(source, charset)
            store.writeMetadata(source)
            return store
        }

        private fun sessionKey(path: String, encoding: String, pageChars: Int): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest("$path|$encoding|$pageChars".toByteArray(Charsets.UTF_8))
            val sb = StringBuilder()
            for (i in 0 until 12) {
                val v = bytes[i].toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            return sb.toString()
        }

        private fun openExisting(
            source: File,
            sessionDir: File,
            charset: Charset,
            pageChars: Int
        ): PagedTextStore? {
            val meta = File(sessionDir, "session.properties")
            if (!meta.isFile) return null
            val props = Properties()
            runCatching { FileInputStream(meta).use { props.load(it) } }.onFailure { return null }
            if (props.getProperty("sourcePath") != source.absolutePath) return null
            if (props.getProperty("sourceSize")?.toLongOrNull() != source.length()) return null
            if (props.getProperty("sourceModified")?.toLongOrNull() != source.lastModified()) return null
            if (props.getProperty("pageChars")?.toIntOrNull() != pageChars) return null
            if (props.getProperty("encoding") != charset.name()) return null
            val lineCounts = props.getProperty("pageLines")
                ?.split(',')
                ?.mapNotNull { it.toIntOrNull() }
                ?: return null
            if (lineCounts.isEmpty()) return null
            val pagesDir = File(sessionDir, "pages")
            val pageFiles = ArrayList<File>()
            for (i in lineCounts.indices) {
                val f = File(pagesDir, "p$i.txt")
                if (!f.isFile) return null
                pageFiles.add(f)
            }
            val pageLineCounts = ArrayList(lineCounts)
            val pageStartLines = ArrayList<Int>()
            var start = 0
            for (n in lineCounts) {
                pageStartLines.add(start)
                start += n
            }
            return PagedTextStore(
                sessionDir = sessionDir,
                pagesDir = pagesDir,
                pageChars = pageChars,
                encoding = charset.name(),
                newline = props.getProperty("newline") ?: "LF",
                sourcePath = source.absolutePath,
                pageFiles = pageFiles,
                pageLineCounts = pageLineCounts,
                pageStartLines = pageStartLines
            )
        }
    }

    private fun splitSource(source: File, charset: Charset) {
        val page = StringBuilder()
        var crlf = false
        var pendingCR = false
        var first = true
        val reader = BufferedReader(InputStreamReader(FileInputStream(source), charset), 64 * 1024)
        val buf = CharArray(64 * 1024)
        fun flushFull() {
            while (page.length >= pageChars) {
                var split = -1
                var i = page.length - 1
                while (i >= 0) {
                    if (page[i] == '\n') {
                        // 尽量在页上限附近的行边界切，避免把一行切死
                        if (i + 1 <= pageChars + 4096) {
                            split = i + 1
                            break
                        }
                    }
                    i--
                }
                if (split <= 0) {
                    split = pageChars
                    if (split > 0 && split < page.length && page[split - 1].isHighSurrogate() &&
                        page[split].isLowSurrogate()
                    ) split--
                    if (split <= 0) split = pageChars
                }
                val part = page.substring(0, split)
                page.delete(0, split)
                addPage(part)
            }
        }
        reader.use { r ->
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                var idx = 0
                while (idx < n) {
                    var c = buf[idx]
                    idx++
                    if (first) {
                        first = false
                        if (c == '\uFEFF') continue
                    }
                    if (pendingCR) {
                        pendingCR = false
                        if (c == '\n') {
                            page.append('\n')
                            crlf = true
                            flushFull()
                            continue
                        } else {
                            page.append('\r')
                        }
                    }
                    if (c == '\r') {
                        pendingCR = true
                    } else if (c == '\n') {
                        page.append('\n')
                        flushFull()
                    } else {
                        page.append(c)
                    }
                    if (page.length >= pageChars) flushFull()
                }
            }
        }
        if (pendingCR) page.append('\r')
        if (page.isNotEmpty() || pageFiles.isEmpty()) addPage(page.toString())
        newline = if (crlf) "CRLF" else "LF"
    }
}
