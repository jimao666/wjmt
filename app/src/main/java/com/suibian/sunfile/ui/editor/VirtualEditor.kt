package com.suibian.sunfile.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/**
 * Compose 侧状态包装：文档本身不依赖 Compose，方便做纯 JVM 测试。
 * 编辑区现在由官方 Sora CodeEditor 渲染，这里只保留会话文本/选区/撤销状态，
 * 供文件保存、分页、查找和 Sora 双向同步使用。
 */
@Stable
class VirtualEditorState(initialText: String = "") {
    val document = VirtualDocument(initialText)

    var revision by mutableLongStateOf(0L)
        private set

    var textRevision by mutableLongStateOf(0L)
        private set

    var multiCursorOffsets by androidx.compose.runtime.mutableStateOf<List<Int>>(emptyList())
    var multiCursorLength by mutableLongStateOf(0L)
    private val multiCursorSet = MultiCursorSet()
    private val multiUndoStack = ArrayList<MultiCursorEditRecord>()
    private val multiRedoStack = ArrayList<MultiCursorEditRecord>()

    private data class MultiCursorEditRecord(
        val before: String, val after: String, val selection: VirtualSelection,
        val cursorsBefore: List<Int>, val cursorsAfter: List<Int>
    )
    private var multiApplying = false
    var onMultiCursorApply: (() -> Unit)? = null
    private fun sync() {
        revision = document.revision
        textRevision = document.textRevision
    }

    fun deleteMultiCursor(backward: Boolean): Int {
        val offsets = multiCursorSet.copy(offsets = multiCursorOffsets).normalized(document.length).offsets
        if (offsets.isEmpty()) return 0
        val before = document.substring(0, document.length)
        val oldSelection = document.selection
        val edits = offsets.map { at ->
            val cursor = at.coerceIn(0, before.length)
            val end = if (multiCursorLength > 0L) (cursor + multiCursorLength.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).coerceAtMost(before.length)
                else cursor
            val start = if (multiCursorLength > 0L) cursor else if (backward) previousCodePoint(before, cursor) else cursor
            val stop = if (multiCursorLength > 0L) end else if (backward) cursor else nextCodePoint(before, cursor)
            MultiEdit(start, stop, "")
        }
        val sorted = edits.sortedBy { it.start }
        val accepted = ArrayList<MultiEdit>()
        var priorEnd = -1
        for (edit in sorted) {
            if (edit.end <= edit.start || edit.start < priorEnd) continue
            accepted += edit
            priorEnd = edit.end
        }
        if (accepted.isEmpty()) return 0
        val out = StringBuilder(before.length)
        var pos = 0
        var delta = 0
        val next = ArrayList<Int>(accepted.size)
        for (edit in accepted) {
            out.append(before, pos, edit.start)
            next += (edit.start + delta).coerceAtLeast(0)
            delta -= edit.end - edit.start
            pos = edit.end
        }
        out.append(before, pos, before.length)
        if (out.toString() == before) return 0
        document.replaceRange(0, before.length, out.toString(), VirtualSelection(next.firstOrNull() ?: 0, next.firstOrNull() ?: 0))
        multiUndoStack += MultiCursorEditRecord(before, document.substring(0, document.length), oldSelection, offsets, next)
        if (multiUndoStack.size > 100) multiUndoStack.removeAt(0)
        multiRedoStack.clear()
        multiCursorOffsets = next
        multiCursorLength = 0L
        sync()
        onMultiCursorApply?.invoke()
        return accepted.size
    }

    private fun previousCodePoint(text: String, offset: Int): Int {
        if (offset <= 0) return 0
        return if (offset >= 2 && Character.isLowSurrogate(text[offset - 1]) && Character.isHighSurrogate(text[offset - 2])) offset - 2 else offset - 1
    }

    private fun nextCodePoint(text: String, offset: Int): Int {
        if (offset >= text.length) return offset
        return if (offset + 1 < text.length && Character.isHighSurrogate(text[offset]) && Character.isLowSurrogate(text[offset + 1])) offset + 2 else offset + 1
    }

    fun replaceMultiCursor(replacement: String): Int {
        val offsets = multiCursorSet.copy(offsets = multiCursorOffsets).normalized(document.length).offsets
        if (offsets.isEmpty() || offsets.size * replacement.length.toLong() > 4_000_000L) return 0
        val before = document.substring(0, document.length)
        val oldSelection = document.selection
        val edits = offsets.map { at ->
            val start = at.coerceIn(0, document.length)
            val end = (start + multiCursorLength.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).coerceIn(start, document.length)
            MultiEdit(start, end, replacement)
        }
        multiApplying = true
        val count = try { applyMultiEdits(document, edits) } finally { multiApplying = false }
        if (count > 0) {
            var delta = 0
            val next = ArrayList<Int>(offsets.size)
            offsets.forEach { at ->
                val start = at.coerceIn(0, before.length)
                val end = (start + multiCursorLength.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).coerceIn(start, before.length)
                val mapped = start + delta + replacement.length
                if (next.lastOrNull() != mapped) next += mapped
                delta += replacement.length - (end - start)
            }
            val after = document.substring(0, document.length)
            multiUndoStack += MultiCursorEditRecord(before, after, oldSelection, offsets, next)
            if (multiUndoStack.size > 100) multiUndoStack.removeAt(0)
            multiRedoStack.clear()
            multiCursorOffsets = next
            multiCursorLength = 0L
            sync()
            onMultiCursorApply?.invoke()
        }
        return count
    }

    fun replaceRange(
        start: Int,
        end: Int,
        insert: String,
        selectionAfter: VirtualSelection? = null
    ): Boolean {
        val changed = document.replaceRange(start, end, insert, selectionAfter)
        if (changed) {
            multiUndoStack.clear(); multiRedoStack.clear()
            // A primary-cursor edit cannot be reconciled with the previous fan-out history.
            // Exit multi-cursor mode instead of leaving stale offsets that could edit wrong text.
            multiCursorOffsets = emptyList()
            multiCursorLength = 0L
        }
        sync()
        return changed
    }

    fun replaceAllOccurrences(query: String, replacement: String, ignoreCase: Boolean = false): Int {
        if (query.isEmpty()) return 0
        val source = document.snapshotText()
        val output = StringBuilder(source.length)
        var at = 0
        var count = 0
        while (at <= source.length - query.length) {
            val hit = source.indexOf(query, at, ignoreCase)
            if (hit < 0) break
            output.append(source, at, hit).append(replacement)
            at = hit + query.length
            count++
        }
        if (count == 0) return 0
        output.append(source, at, source.length)
        val caret = source.indexOf(query, 0, ignoreCase).coerceAtLeast(0) + replacement.length
        val changed = document.replaceRange(0, document.length, output.toString(), VirtualSelection(caret, caret))
        sync()
        if (changed) {
            multiUndoStack.clear()
            multiRedoStack.clear()
            multiCursorOffsets = emptyList()
            multiCursorLength = 0L
        }
        return if (changed) count else 0
    }

    fun replaceSelection(value: String): Boolean {
        val sel = document.selection
        return replaceRange(sel.start, sel.end, value, VirtualSelection(sel.start + value.length, sel.start + value.length))
    }

    fun insertAtCaret(value: String): Boolean {
        val caret = document.selection.caret
        return replaceRange(caret, caret, value, VirtualSelection(caret + value.length, caret + value.length))
    }

    fun backspace(): Boolean {
        val sel = document.selection
        if (!sel.collapsed) return replaceSelection("")
        if (sel.caret <= 0) return false
        val before = document.substring(0, document.length)
        val start = previousCodePoint(before, sel.caret)
        return replaceRange(start, sel.caret, "", VirtualSelection(start, start))
    }

    fun deleteForward(): Boolean {
        val sel = document.selection
        if (!sel.collapsed) return replaceSelection("")
        if (sel.caret >= document.length) return false
        val before = document.substring(0, document.length)
        val end = nextCodePoint(before, sel.caret)
        return replaceRange(sel.caret, end, "", VirtualSelection(sel.caret, sel.caret))
    }

    fun undo(): Boolean {
        val batch = multiUndoStack.lastOrNull()
        if (batch != null && document.substring(0, document.length) == batch.after) {
            val changed = document.undo()
            if (changed) {
                multiUndoStack.removeAt(multiUndoStack.lastIndex)
                multiRedoStack += batch
                multiCursorOffsets = batch.cursorsBefore
                multiCursorLength = 0L
                sync(); onMultiCursorApply?.invoke(); return true
            }
        }
        val changed = document.undo()
        sync()
        return changed
    }

    fun redo(): Boolean {
        val batch = multiRedoStack.lastOrNull()
        if (batch != null && document.substring(0, document.length) == batch.before) {
            val changed = document.redo()
            if (changed) {
                multiRedoStack.removeAt(multiRedoStack.lastIndex)
                multiUndoStack += batch
                multiCursorOffsets = batch.cursorsAfter
                multiCursorLength = 0L
                sync(); onMultiCursorApply?.invoke(); return true
            }
        }
        val changed = document.redo()
        sync()
        return changed
    }

    fun setSelection(anchor: Int, caret: Int) {
        document.setSelection(anchor, caret)
        sync()
    }

    fun selectAll() {
        document.selectAll()
        sync()
    }

    fun clearSelection() {
        document.clearSelection()
        sync()
    }

    fun setContent(value: String) {
        document.setContent(value)
        sync()
    }

    fun appendLoaded(extra: String) {
        document.appendLoaded(extra)
        sync()
    }
}
