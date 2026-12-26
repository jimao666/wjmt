package com.suibian.sunfile.ui.editor

/**
 * 全文选区。anchor 是拖动起点，caret 是当前光标端；不限制在一个分页窗口内，
 * 因此“全选”始终是全文件。
 */
data class VirtualSelection(val anchor: Int, val caret: Int) {
    val start: Int get() = minOf(anchor, caret)
    val end: Int get() = maxOf(anchor, caret)
    val collapsed: Boolean get() = anchor == caret

    fun clamped(length: Int): VirtualSelection {
        val a = anchor.coerceIn(0, length)
        val c = caret.coerceIn(0, length)
        return if (a == anchor && c == caret) this else VirtualSelection(a, c)
    }
}

/**
 * 分块文本 + 行级块索引的高性能文档内核。
 *
 * 每个块都在换行边界结束（最后一块除外），块内保存相对行首偏移；
 * 块保存自己的 baseOffset / startLine。编辑只改命中的块并重算后续块的
 * 元数据，不再移动整篇 30MB 字符串，也不再平移百万行数组。
 *
 * 百万行文件通常只有几百个块，普通字符输入成本与文件总行数基本无关。
 */
class VirtualDocument(initialText: String = "") {
    private class Chunk(
        var text: StringBuilder,
        var baseOffset: Int,
        var startLine: Int
    ) {
        var lineStarts: IntArray = intArrayOf(0)
        var maxLineLen: Int = 0

        val lines: Int get() = lineStarts.size

        fun rebuildLines() {
            val len = text.length
            if (len == 0) {
                lineStarts = intArrayOf(0)
                maxLineLen = 0
                return
            }
            var count = 1
            var max = 0
            var lineStart = 0
            var i = 0
            while (i < len) {
                if (text[i] == '\n') {
                    val lineLen = i - lineStart
                    if (lineLen > max) max = lineLen
                    if (i + 1 < len) count++
                    lineStart = i + 1
                }
                i++
            }
            if (lineStart < len) {
                val lineLen = len - lineStart
                if (lineLen > max) max = lineLen
            }
            val out = IntArray(count)
            var n = 1
            i = 0
            while (i < len - 1) {
                if (text[i] == '\n') out[n++] = i + 1
                i++
            }
            lineStarts = out
            maxLineLen = max
        }

        fun recomputeMaxLineLen() {
            val len = text.length
            var max = 0
            var lineStart = 0
            var i = 0
            while (i < len) {
                if (text[i] == '\n') {
                    val l = i - lineStart
                    if (l > max) max = l
                    lineStart = i + 1
                }
                i++
            }
            if (lineStart < len) {
                val l = len - lineStart
                if (l > max) max = l
            }
            maxLineLen = max
        }

        fun endsWithNewline(): Boolean =
            text.isNotEmpty() && text[text.length - 1] == '\n'

        fun rebaseLinesAfter(localStart: Int, delta: Int) {
            var i = 1
            while (i < lineStarts.size) {
                if (lineStarts[i] > localStart) lineStarts[i] += delta
                i++
            }
        }
    }

    private val chunks = ArrayList<Chunk>()
    private val undoStack = ArrayList<EditRecord>()
    private val redoStack = ArrayList<EditRecord>()
    private var undoChars = 0L

    var revision: Long = 0L
        private set

    /** 只随文本变化递增；仅移动光标/选区时不变。 */
    var textRevision: Long = 0L
        private set

    var selection: VirtualSelection = VirtualSelection(0, 0)
        private set

    private data class EditRecord(
        val at: Int,
        val before: String,
        val after: String,
        val selectionBefore: VirtualSelection,
        val selectionAfter: VirtualSelection
    )

    init {
        buildChunks(initialText)
    }

    val length: Int
        get() {
            val last = chunks.last()
            return last.baseOffset + last.text.length
        }

    val lineCount: Int
        get() {
            val last = chunks.last()
            return last.startLine + last.lines + if (last.endsWithNewline()) 1 else 0
        }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun snapshotText(): String {
        val out = StringBuilder(length)
        for (c in chunks) out.append(c.text)
        return out.toString()
    }

    /** 打开文件/历史恢复时整体替换，不属于用户可撤销编辑。 */
    fun setContent(value: String) {
        buildChunks(value)
        selection = VirtualSelection(0, 0)
        undoStack.clear()
        redoStack.clear()
        undoChars = 0L
        revision++
        textRevision++
    }

    /** 从磁盘追加尚未载入的尾段；保留当前光标和撤销栈，不把加载当成用户编辑。 */
    fun appendLoaded(extra: String) {
        if (extra.isEmpty()) return
        val lastIndex = chunks.lastIndex
        val last = chunks[lastIndex]
        last.text.append(extra)
        last.rebuildLines()
        splitOversizedChunk(lastIndex)
        rebaseFrom(lastIndex)
        selection = selection.clamped(length)
        revision++
        textRevision++
    }

    fun substring(start: Int, end: Int): String {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(s, length)
        if (s == e) return ""
        var ci = chunkIndexForOffset(s)
        var local = s - chunks[ci].baseOffset
        val sb = StringBuilder(e - s)
        var remaining = e - s
        while (remaining > 0) {
            val c = chunks[ci]
            val take = minOf(remaining, c.text.length - local)
            if (take > 0) {
                sb.append(c.text, local, local + take)
                remaining -= take
            }
            ci++
            local = 0
            if (remaining > 0 && ci >= chunks.size) break
        }
        return sb.toString()
    }

    fun rangeEquals(start: Int, value: String): Boolean {
        if (start < 0 || start + value.length > length) return false
        var ci = chunkIndexForOffset(start)
        var local = start - chunks[ci].baseOffset
        var vi = 0
        val n = value.length
        while (vi < n) {
            val c = chunks[ci]
            val take = minOf(n - vi, c.text.length - local)
            var j = 0
            while (j < take) {
                if (c.text[local + j] != value[vi + j]) return false
                j++
            }
            vi += take
            ci++
            local = 0
            if (vi < n && ci >= chunks.size) return false
        }
        return true
    }

    fun charAt(index: Int): Char {
        val ci = chunkIndexForOffset(index)
        return chunks[ci].text[index - chunks[ci].baseOffset]
    }

    fun lineStart(line: Int): Int {
        val count = lineCount
        val safe = line.coerceIn(0, (count - 1).coerceAtLeast(0))
        if (length == 0) return 0
        val ci = chunkIndexForLine(safe)
        val c = chunks[ci]
        val localLine = safe - c.startLine
        if (localLine < c.lines) return c.baseOffset + c.lineStarts[localLine]
        // 最后一行是末尾换行后的虚拟空行
        return c.baseOffset + c.text.length
    }

    fun lineEnd(line: Int): Int {
        val count = lineCount
        val safe = line.coerceIn(0, (count - 1).coerceAtLeast(0))
        val start = lineStart(safe)
        val next = if (safe + 1 < count) lineStart(safe + 1) else length
        return if (next > start && charAt(next - 1) == '\n') next - 1 else next
    }

    fun lineText(line: Int): String = substring(lineStart(line), lineEnd(line))

    fun lineLength(line: Int): Int {
        val s = lineStart(line)
        val e = lineEnd(line)
        return (e - s).coerceAtLeast(0)
    }

    fun maxLineLength(): Int {
        var max = 0
        var i = 0
        while (i < chunks.size) {
            val m = chunks[i].maxLineLen
            if (m > max) max = m
            i++
        }
        return max
    }

    /** 返回 0-based 行号。 */
    fun lineOfOffset(offset: Int): Int {
        val len = length
        val off = offset.coerceIn(0, len)
        val ci = chunkIndexForOffset(off)
        val c = chunks[ci]
        val local = off - c.baseOffset
        if (local >= c.text.length && c === chunks.last() && c.endsWithNewline()) {
            return c.startLine + c.lines
        }
        val starts = c.lineStarts
        var lo = 0
        var hi = starts.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= local) lo = mid else hi = mid - 1
        }
        return c.startLine + lo
    }

    fun lineStartsSnapshot(): IntArray {
        val n = lineCount
        return IntArray(n) { lineStart(it) }
    }

    fun setSelection(anchor: Int, caret: Int) {
        val next = VirtualSelection(anchor, caret).clamped(length)
        if (next == selection) return
        selection = next
        revision++
    }

    fun selectAll() {
        setSelection(0, length)
    }

    fun clearSelection() {
        setSelection(selection.caret, selection.caret)
    }

    fun insertAtCaret(value: String): Boolean {
        val sel = selection
        return replaceRange(sel.start, sel.end, value, VirtualSelection(sel.start + value.length, sel.start + value.length))
    }

    fun replaceSelection(value: String): Boolean {
        val sel = selection
        return replaceRange(sel.start, sel.end, value, VirtualSelection(sel.start + value.length, sel.start + value.length))
    }

    /**
     * 替换 [start, end) 为 [insert]。这是所有编辑操作的统一入口，负责块文本、
     * 行索引、撤销栈、重做栈和 revision 的维护。
     */
    fun replaceRange(
        startIn: Int,
        endIn: Int,
        insert: String,
        selectionAfter: VirtualSelection? = null
    ): Boolean {
        val oldLength = length
        val start = startIn.coerceIn(0, oldLength)
        val end = endIn.coerceIn(start, oldLength)
        val before = substring(start, end)
        if (before == insert) {
            if (selectionAfter != null) setSelection(selectionAfter.anchor, selectionAfter.caret)
            return false
        }
        val selectionBefore = selection
        val newSelection = (selectionAfter ?: VirtualSelection(start + insert.length, start + insert.length))
            .clamped(oldLength - before.length + insert.length)
        applyRawChange(start, end, insert)
        selection = newSelection
        pushUndo(
            EditRecord(
                at = start,
                before = before,
                after = insert,
                selectionBefore = selectionBefore,
                selectionAfter = newSelection
            )
        )
        redoStack.clear()
        revision++
        textRevision++
        return true
    }

    fun backspace(): Boolean {
        val sel = selection
        if (!sel.collapsed) return replaceSelection("")
        if (sel.caret <= 0) return false
        val from = if (sel.caret >= 2 && Character.isLowSurrogate(charAt(sel.caret - 1)) &&
            Character.isHighSurrogate(charAt(sel.caret - 2))
        ) sel.caret - 2 else sel.caret - 1
        return replaceRange(from, sel.caret, "", VirtualSelection(from, from))
    }

    fun deleteForward(): Boolean {
        val sel = selection
        if (!sel.collapsed) return replaceSelection("")
        val len = length
        if (sel.caret >= len) return false
        val to = if (sel.caret + 1 < len && Character.isHighSurrogate(charAt(sel.caret)) &&
            Character.isLowSurrogate(charAt(sel.caret + 1))
        ) sel.caret + 2 else sel.caret + 1
        return replaceRange(sel.caret, to, "", VirtualSelection(sel.caret, sel.caret))
    }

    fun undo(): Boolean {
        val record = undoStack.removeLastOrNull() ?: return false
        undoChars -= record.before.length + record.after.length
        applyRawChange(record.at, record.at + record.after.length, record.before)
        selection = record.selectionBefore.clamped(length)
        redoStack.add(record)
        revision++
        textRevision++
        return true
    }

    fun redo(): Boolean {
        val record = redoStack.removeLastOrNull() ?: return false
        applyRawChange(record.at, record.at + record.before.length, record.after)
        selection = record.selectionAfter.clamped(length)
        undoStack.add(record)
        undoChars += record.before.length + record.after.length
        revision++
        textRevision++
        return true
    }

    private fun pushUndo(record: EditRecord) {
        undoStack.add(record)
        undoChars += record.before.length + record.after.length
        while (undoStack.size > 500 || (undoChars > 4_000_000L && undoStack.size > 1)) {
            val removed = undoStack.removeAt(0)
            undoChars -= removed.before.length + removed.after.length
        }
    }

    private fun applyRawChange(start: Int, end: Int, insert: String) {
        var startChunk = chunkIndexForOffset(start)
        var startLocal = start - chunks[startChunk].baseOffset
        var endChunk = chunkIndexForOffset(end)
        var endLocal = end - chunks[endChunk].baseOffset
        // end 正好落在块边界时归属前一块，避免无意义跨块
        if (endLocal == 0 && endChunk > 0) {
            endChunk--
            endLocal = chunks[endChunk].text.length
        }
        if (start == end && startLocal == 0 && startChunk > 0 && start == chunks[startChunk].baseOffset) {
            // 边界处的插入留在新行所在块，前面的块保持完整
        }

        if (startChunk == endChunk) {
            val c = chunks[startChunk]
            c.text.replace(startLocal, endLocal, insert)
            // 即使没有插入换行，末尾换行后的虚拟空行也可能变成真实行：
            // 直接重建被命中的 64KB 块行索引，成本有界且不会漏行。
            c.rebuildLines()
            normalizeAfterEdit(startChunk)
        } else {
            val first = chunks[startChunk]
            val last = chunks[endChunk]
            val prefix = first.text.substring(0, startLocal)
            val suffix = last.text.substring(endLocal)
            val combined = StringBuilder(prefix.length + insert.length + suffix.length)
                .append(prefix).append(insert).append(suffix)
            first.text = combined
            first.rebuildLines()
            // 删除中间被替换掉的块
            var removeIndex = endChunk
            while (removeIndex > startChunk) {
                chunks.removeAt(removeIndex)
                removeIndex--
            }
            normalizeAfterEdit(startChunk)
        }
    }

    /** 合并跨行边界后的相邻块、拆分过大块，并重算后续块元数据。 */
    private fun normalizeAfterEdit(indexIn: Int) {
        var index = indexIn.coerceIn(0, chunks.lastIndex)
        // 如果块不以换行结束但后面还有块，说明边界换行被删掉了，必须和下一块合并。
        while (index + 1 < chunks.size && !chunks[index].endsWithNewline()) {
            val next = chunks[index + 1]
            chunks[index].text.append(next.text)
            chunks.removeAt(index + 1)
            chunks[index].rebuildLines()
        }
        splitOversizedChunk(index)
        rebaseFrom(index)
    }

    private fun splitOversizedChunk(index: Int) {
        var i = index
        while (i < chunks.size) {
            val c = chunks[i]
            if (c.text.length <= MAX_CHUNK_CHARS || c.lineStarts.size <= 1) {
                i++
                continue
            }
            // 大段粘贴会在一个块里塞入数万行。按行边界一次切成多个块，
            // 避免旧实现对剩余后缀反复 substring 造成的 O(n^2)。
            val text = c.text.toString()
            val starts = c.lineStarts
            val replacement = ArrayList<Chunk>()
            var lineIndex = 0
            while (lineIndex < starts.size) {
                val startPos = starts[lineIndex]
                var endLine = lineIndex + 1
                while (endLine < starts.size && starts[endLine] - startPos <= MAX_CHUNK_CHARS) {
                    endLine++
                }
                if (endLine < starts.size) {
                    // 当前行的下一行会超过阈值；若当前行本身超过阈值，
                    // 仍保留当前行，单个超长行不在这里拆。
                    if (endLine == lineIndex + 1 && starts[endLine] - startPos <= MAX_CHUNK_CHARS) {
                        endLine++
                    }
                }
                val endPos = if (endLine < starts.size) starts[endLine] else text.length
                val part = text.substring(startPos, endPos)
                val ch = Chunk(StringBuilder(part), 0, 0)
                ch.rebuildLines()
                replacement.add(ch)
                lineIndex = endLine
            }
            if (replacement.isEmpty()) {
                i++
                continue
            }
            replacement[0].baseOffset = c.baseOffset
            replacement[0].startLine = c.startLine
            chunks.removeAt(i)
            chunks.addAll(i, replacement)
            i += replacement.size
        }
    }

    private fun rebaseFrom(index: Int) {
        if (chunks.isEmpty()) return
        var ci = index.coerceIn(0, chunks.lastIndex)
        // 起点块的 baseOffset/startLine 保持原值（编辑发生在块内）；若前面块被移除，
        // 调用方已确保 index 是新的受影响块。
        var base = chunks[ci].baseOffset
        var line = chunks[ci].startLine
        while (ci < chunks.size) {
            val c = chunks[ci]
            c.baseOffset = base
            c.startLine = line
            base += c.text.length
            line += c.lines
            ci++
        }
    }

    private fun buildChunks(value: String) {
        chunks.clear()
        if (value.isEmpty()) {
            val c = Chunk(StringBuilder(), 0, 0)
            c.lineStarts = intArrayOf(0)
            chunks.add(c)
            return
        }
        var start = 0
        var startLine = 0
        while (start < value.length) {
            var end = minOf(value.length, start + MAX_CHUNK_CHARS)
            if (end < value.length) {
                val nl = value.lastIndexOf('\n', end - 1)
                if (nl >= start) {
                    end = nl + 1
                } else {
                    val next = value.indexOf('\n', end)
                    end = if (next >= 0) next + 1 else value.length
                }
            }
            val c = Chunk(StringBuilder(value.substring(start, end)), start, startLine)
            c.rebuildLines()
            chunks.add(c)
            startLine += c.lines
            start = end
        }
    }

    private fun chunkIndexForOffset(offset: Int): Int {
        if (chunks.size == 1) return 0
        val off = offset.coerceIn(0, length)
        var lo = 0
        var hi = chunks.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (chunks[mid].baseOffset <= off) lo = mid else hi = mid - 1
        }
        // 如果落在块末尾且下一块正好从这里开始，归到下一块更自然
        val c = chunks[lo]
        if (off >= c.baseOffset + c.text.length && lo < chunks.lastIndex) return lo + 1
        return lo
    }

    private fun chunkIndexForLine(line: Int): Int {
        if (chunks.size == 1) return 0
        var lo = 0
        var hi = chunks.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (chunks[mid].startLine <= line) lo = mid else hi = mid - 1
        }
        return lo
    }

    companion object {
        private const val MAX_CHUNK_CHARS = 64 * 1024
    }
}
