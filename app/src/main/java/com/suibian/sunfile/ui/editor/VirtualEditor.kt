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

    private fun sync() {
        revision = document.revision
        textRevision = document.textRevision
    }

    fun replaceRange(
        start: Int,
        end: Int,
        insert: String,
        selectionAfter: VirtualSelection? = null
    ): Boolean {
        val changed = document.replaceRange(start, end, insert, selectionAfter)
        sync()
        return changed
    }

    fun replaceSelection(value: String): Boolean {
        val changed = document.replaceSelection(value)
        sync()
        return changed
    }

    fun insertAtCaret(value: String): Boolean {
        val changed = document.insertAtCaret(value)
        sync()
        return changed
    }

    fun backspace(): Boolean {
        val changed = document.backspace()
        sync()
        return changed
    }

    fun deleteForward(): Boolean {
        val changed = document.deleteForward()
        sync()
        return changed
    }

    fun undo(): Boolean {
        val changed = document.undo()
        sync()
        return changed
    }

    fun redo(): Boolean {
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
