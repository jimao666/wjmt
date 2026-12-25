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
 * 高性能编辑器的文档内核。它不依赖 Compose 的 BasicTextField，也不做分页；
 * 光标、选区和撤销记录都使用全文绝对偏移。
 *
 * 文本目前用 StringBuilder 保存，普通字符输入只移动一次缓冲区；行索引在
 * 不增删换行时只调整后缀偏移，插入/删除换行时才重建。后续如需支持超大文件，
 * 可把这里替换成 piece table，而不影响上层视口和输入层。
 */
class VirtualDocument(initialText: String = "") {
    private val text = StringBuilder(initialText)
    private val lineStarts = ArrayList<Int>()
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
        rebuildLineStarts()
    }

    val length: Int get() = text.length
    val lineCount: Int get() = lineStarts.size
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun snapshotText(): String = text.toString()

    /** 打开文件/历史恢复时整体替换，不属于用户可撤销编辑。 */
    fun setContent(value: String) {
        text.setLength(0)
        text.append(value)
        rebuildLineStarts()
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
        val base = text.length
        text.append(extra)
        // 只扫描新增块，避免大文件分块加载时每块都重扫全文。
        var i = 0
        while (i < extra.length) {
            if (extra[i] == '\n') lineStarts.add(base + i + 1)
            i++
        }
        selection = selection.clamped(text.length)
        revision++
        textRevision++
    }

    fun substring(start: Int, end: Int): String {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        return text.substring(s, e)
    }

    fun rangeEquals(start: Int, value: String): Boolean {
        if (start < 0 || start + value.length > text.length) return false
        for (i in value.indices) {
            if (text[start + i] != value[i]) return false
        }
        return true
    }

    fun charAt(index: Int): Char = text[index]

    fun lineStart(line: Int): Int {
        if (lineStarts.isEmpty()) return 0
        return lineStarts[line.coerceIn(0, lineStarts.lastIndex)]
    }

    fun lineEnd(line: Int): Int {
        if (lineStarts.isEmpty()) return 0
        val safe = line.coerceIn(0, lineStarts.lastIndex)
        val start = lineStarts[safe]
        val next = if (safe + 1 < lineStarts.size) lineStarts[safe + 1] else text.length
        return if (next > start && text[next - 1] == '\n') next - 1 else next
    }

    fun lineText(line: Int): String {
        if (lineStarts.isEmpty()) return ""
        val safe = line.coerceIn(0, lineStarts.lastIndex)
        return text.substring(lineStart(safe), lineEnd(safe))
    }

    fun lineLength(line: Int): Int {
        val s = lineStart(line)
        val e = lineEnd(line)
        return (e - s).coerceAtLeast(0)
    }

    /** 返回 0-based 行号。 */
    fun lineOfOffset(offset: Int): Int {
        val off = offset.coerceIn(0, text.length)
        var lo = 0
        var hi = lineStarts.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lineStarts[mid] <= off) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun lineStartsSnapshot(): IntArray = lineStarts.toIntArray()

    fun setSelection(anchor: Int, caret: Int) {
        val next = VirtualSelection(anchor, caret).clamped(text.length)
        if (next == selection) return
        selection = next
        revision++
    }

    fun selectAll() {
        setSelection(0, text.length)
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
     * 替换 [start, end) 为 [insert]。这是所有编辑操作的统一入口，负责行索引、
     * 撤销栈、重做栈和 revision 的维护。
     */
    fun replaceRange(
        startIn: Int,
        endIn: Int,
        insert: String,
        selectionAfter: VirtualSelection? = null
    ): Boolean {
        val start = startIn.coerceIn(0, text.length)
        val end = endIn.coerceIn(start, text.length)
        val before = text.substring(start, end)
        if (before == insert) {
            if (selectionAfter != null) setSelection(selectionAfter.anchor, selectionAfter.caret)
            return false
        }
        val selectionBefore = selection
        val newSelection = (selectionAfter ?: VirtualSelection(start + insert.length, start + insert.length))
            .clamped(text.length - before.length + insert.length)
        applyRawChange(start, end, insert, before, insert)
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
        val from = if (sel.caret >= 2 && Character.isLowSurrogate(text[sel.caret - 1]) &&
            Character.isHighSurrogate(text[sel.caret - 2])
        ) sel.caret - 2 else sel.caret - 1
        return replaceRange(from, sel.caret, "", VirtualSelection(from, from))
    }

    fun deleteForward(): Boolean {
        val sel = selection
        if (!sel.collapsed) return replaceSelection("")
        if (sel.caret >= text.length) return false
        val to = if (sel.caret + 1 < text.length && Character.isHighSurrogate(text[sel.caret]) &&
            Character.isLowSurrogate(text[sel.caret + 1])
        ) sel.caret + 2 else sel.caret + 1
        return replaceRange(sel.caret, to, "", VirtualSelection(sel.caret, sel.caret))
    }

    fun undo(): Boolean {
        val record = undoStack.removeLastOrNull() ?: return false
        undoChars -= record.before.length + record.after.length
        applyRawChange(record.at, record.at + record.after.length, record.before, record.after, record.before)
        selection = record.selectionBefore.clamped(text.length)
        redoStack.add(record)
        revision++
        textRevision++
        return true
    }

    fun redo(): Boolean {
        val record = redoStack.removeLastOrNull() ?: return false
        applyRawChange(record.at, record.at + record.before.length, record.after, record.before, record.after)
        selection = record.selectionAfter.clamped(text.length)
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

    private fun applyRawChange(start: Int, end: Int, insert: String, removed: String, inserted: String) {
        val firstLine = lineOfOffset(start)
        val structural = removed.indexOf('\n') >= 0 || inserted.indexOf('\n') >= 0
        val delta = insert.length - (end - start)
        text.replace(start, end, insert)
        if (structural) {
            rebuildLineStarts()
        } else {
            // 不增删换行：受影响行之后的行首统一平移一个增量。当前行的行首不变。
            var i = firstLine + 1
            while (i < lineStarts.size) {
                lineStarts[i] += delta
                i++
            }
        }
    }

    private fun rebuildLineStarts() {
        lineStarts.clear()
        lineStarts.add(0)
        var i = 0
        while (i < text.length) {
            if (text[i] == '\n') lineStarts.add(i + 1)
            i++
        }
    }
}
