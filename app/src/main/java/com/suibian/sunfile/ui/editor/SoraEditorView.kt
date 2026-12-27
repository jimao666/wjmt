package com.suibian.sunfile.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentLine
import io.github.rosemoe.sora.text.ContentListener
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorRenderer
import io.github.rosemoe.sora.widget.layout.Layout
import io.github.rosemoe.sora.widget.layout.Row
import io.github.rosemoe.sora.widget.layout.RowIterator
import io.github.rosemoe.sora.widget.layout.WordwrapLayout
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import android.util.SparseArray

/**
 * 官方 Sora Editor（LGPL-2.1）的 Android View。
 * 只在这里做滚动边缘监听，不复制 MP-Manager 的 GPL 代码。
 */
class SoraCodeEditor(context: Context) : CodeEditor(context) {
    var onScrollEdge: ((Int) -> Unit)? = null
    private var awayFromEdge = false
    private var lastEdge = 0

    override fun onCreateRenderer(): EditorRenderer = WrapGuideRenderer(this)

    override fun createLayout(clearWordwrap: Boolean) {
        if (!isWordwrap || width <= 0) {
            super.createLayout(clearWordwrap)
            return
        }
        try {
            val previous = layout
            val next = HangingIndentLayout(
                this, text, isAntiWordBreaking, isWordwrapRtlDisplaySupport,
                previous as? WordwrapLayout, clearWordwrap
            )
            if (installLayout(next)) {
                runCatching { previous?.destroyLayout() }
            } else {
                runCatching { next.destroyLayout() }
                super.createLayout(clearWordwrap)
            }
        } catch (_: Throwable) {
            super.createLayout(clearWordwrap)
        }
    }

    private fun installLayout(next: Layout): Boolean = runCatching {
        val field = CodeEditor::class.java.getDeclaredField("layout")
        field.isAccessible = true
        field.set(this, next)
        true
    }.getOrDefault(false)

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        val maxY = getScrollMaxY()
        val y = getOffsetY()
        val atTop = y <= 0
        val atBottom = maxY > 0 && y >= maxY - 1
        if (!atTop && !atBottom) {
            awayFromEdge = true
            lastEdge = 0
        } else if (awayFromEdge) {
            val dir = if (atBottom) 1 else -1
            if (lastEdge != dir) {
                lastEdge = dir
                awayFromEdge = false
                onScrollEdge?.invoke(dir)
            }
        }
    }

    fun resetScrollEdge() {
        awayFromEdge = false
        lastEdge = 0
    }
}

/**
 * Compose 与 Sora CodeEditor 的桥接。
 *
 * 我们的 VirtualEditorState 仍是会话文本/保存/查找的统一模型；Sora 负责排版、
 * 文本输入、系统选区手柄、放大镜、滚动和 IME。ContentListener 把 Sora 的增删
 * 增量同步到模型，模型外部修改（翻页、查找替换、撤销）再回写 Sora。
 */
@Composable
fun SoraCodeEditorView(
    state: VirtualEditorState,
    modifier: Modifier = Modifier,
    fontSizeSp: Int = 13,
    wrap: Boolean = true,
    lineNumbers: Boolean = true,
    initialLine: Int = 0,
    focusRequest: Int = 0,
    plugin: SyntaxPlugin? = null,
    codeColors: CodeColors? = null,
    lang: Lang = Lang.PLAIN,
    onScrollEdge: (Int) -> Unit = {}
) {
    // 读取文档版本，驱动 AndroidView 的 update 在每次文本/选区变化后执行
    val textRevision = state.textRevision
    // 读取 revision/selection 让外层重组，具体值由 binding 从 state 中读取
    state.revision
    state.document.selection
    val binding = remember { SoraBinding() }

    DisposableEffect(binding) {
        onDispose { binding.dispose() }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SoraCodeEditor(context).also { view ->
                binding.attachView(view)
                view.onScrollEdge = { dir -> onScrollEdge(dir) }
            }
        },
        update = { view ->
            binding.bind(
                view = view,
                state = state,
                fontSizeSp = fontSizeSp,
                wrap = wrap,
                lineNumbers = lineNumbers,
                initialLine = initialLine,
                focusRequest = focusRequest,
                textRevision = textRevision,
                plugin = plugin,
                codeColors = codeColors,
                lang = lang
            )
            view.onScrollEdge = { dir -> onScrollEdge(dir) }
        }
    )
}

/**
 * 折行续行缩进：只对续行设置官方 Row.renderTranslateX，首行不动。
 * 行以 { / ( / [ 结尾时，续行对齐下一行（块体）的缩进，否则对齐当前行缩进。
 */
private class HangingIndentLayout(
    editor: CodeEditor,
    text: Content,
    antiWordBreaking: Boolean,
    supportRtl: Boolean,
    oldLayout: WordwrapLayout?,
    clearCache: Boolean
) : WordwrapLayout(editor, text, antiWordBreaking, supportRtl, oldLayout, clearCache) {

    private fun leadingColumns(line: Int): Int {
        if (line < 0 || line >= text.lineCount) return 0
        val s = runCatching { text.getLineString(line) }.getOrNull() ?: return 0
        var cols = 0
        var i = 0
        while (i < s.length && (s[i] == ' ' || s[i] == '\t')) {
            cols += if (s[i] == '\t') editor.tabWidth.coerceAtLeast(1) else 1
            i++
        }
        return cols
    }

    fun indentForLine(line: Int): Float {
        val s = runCatching { text.getLineString(line) }.getOrNull() ?: return 0f
        var cols = leadingColumns(line)
        val trimmed = s.trimStart()
        if (trimmed.endsWith("{") || trimmed.endsWith("(") || trimmed.endsWith("[")) {
            var next = line + 1
            while (next < text.lineCount && next <= line + 4) {
                val nextText = runCatching { text.getLineString(next) }.getOrNull() ?: break
                if (nextText.isNotBlank()) {
                    cols = maxOf(cols, leadingColumns(next))
                    break
                }
                next++
            }
        }
        if (cols <= 0) return 0f
        val maxIndent = (editor.width * 0.5f).coerceAtLeast(0f)
        return (cols * editor.textPaint.spaceWidth).coerceAtMost(maxIndent)
    }

    fun isContinuationRow(row: Row): Boolean = !row.isLeadingRow

    private fun applyIndent(row: Row) {
        if (isContinuationRow(row)) row.renderTranslateX += indentForLine(row.lineIndex)
    }

    override fun getRowAt(rowIndex: Int): Row {
        val row = super.getRowAt(rowIndex)
        return row.also { applyIndent(it) }
    }

    override fun obtainRowIterator(initialRow: Int, preloadedLines: SparseArray<ContentLine>?): RowIterator {
        val delegate = super.obtainRowIterator(initialRow, preloadedLines)
        return object : RowIterator {
            override fun next(): Row = delegate.next().also { applyIndent(it) }
            override fun hasNext(): Boolean = delegate.hasNext()
            override fun reset() = delegate.reset()
        }
    }

    private fun isContinuation(line: Int, column: Int): Boolean {
        if (rowCount <= 0 || line < 0 || line >= text.lineCount) return false
        val safeCol = column.coerceIn(0, text.getColumnCount(line))
        val firstRow = getRowIndexForPosition(text.getCharIndex(line, 0))
        val targetRow = getRowIndexForPosition(text.getCharIndex(line, safeCol))
        return targetRow > firstRow
    }

    override fun getCharLayoutOffset(line: Int, column: Int, dest: FloatArray?): FloatArray {
        val out = super.getCharLayoutOffset(line, column, dest)
        if (isContinuation(line, column)) out[1] += indentForLine(line)
        return out
    }

    override fun getVisualPositionForLayoutOffset(offsetX: Float, offsetY: Float): Layout.VisualLocation {
        val rowH = editor.rowHeight.coerceAtLeast(1).toFloat()
        val rowIndex = (offsetY / rowH).toInt().coerceIn(0, (rowCount - 1).coerceAtLeast(0))
        val row = runCatching { super.getRowAt(rowIndex) }.getOrNull()
        if (row != null && isContinuationRow(row)) {
            val indent = indentForLine(row.lineIndex)
            return super.getVisualPositionForLayoutOffset((offsetX - indent).coerceAtLeast(0f), offsetY)
        }
        return super.getVisualPositionForLayoutOffset(offsetX, offsetY)
    }
}

/**
 * 缩进参考线：每 4 空格一级，缩进 2 级画 1 条（列 4），3 级画 2 条（列 4、8）。
 * 自动换行时官方只画当前块侧边线，这里按行补画逐级参考线。
 */
private class WrapGuideRenderer(private val owner: SoraCodeEditor) : EditorRenderer(owner) {
    private val rect = RectF()

    override fun drawSideBlockLine(canvas: Canvas) {
        if (!owner.props.drawSideBlockLine) return
        val textOffset = -owner.offsetX + owner.measureTextRegionOffset()
        drawIndentGuides(canvas, textOffset)
    }

    override fun drawBlockLines(canvas: Canvas, textOffset: Float) {
        drawIndentGuides(canvas, textOffset)
    }

    private fun drawIndentGuides(canvas: Canvas, textOffset: Float) {
        val layout = owner.layout ?: return
        val firstRow = owner.firstVisibleRow
        val lastRow = owner.lastVisibleRow
        if (lastRow < firstRow) return
        val spaceWidth = owner.textPaint.spaceWidth
        if (spaceWidth <= 0f) return
        val half = (owner.dpUnit * 1.0f).coerceAtLeast(1f) * 0.5f
        val color = owner.colorScheme.getColor(EditorColorScheme.BLOCK_LINE)
        var lastLine = -1
        var guideLevels = 0
        for (r in firstRow..lastRow) {
            val row = runCatching { layout.getRowAt(r) }.getOrNull() ?: continue
            val line = row.lineIndex
            if (line != lastLine) {
                lastLine = line
                val text = runCatching { owner.text.getLineString(line) }.getOrNull() ?: ""
                var cols = 0
                var i = 0
                while (i < text.length && (text[i] == ' ' || text[i] == '\t')) {
                    cols += if (text[i] == '\t') owner.tabWidth.coerceAtLeast(1) else 1
                    i++
                }
                // 缩进 2 级(8列)只在列4画1条；缩进3级(12列)在列4、8画2条
                guideLevels = (cols / 4) - 1
            }
            if (guideLevels <= 0) continue
            val top = (owner.getRowTop(r) - owner.offsetY).toFloat()
            val bottom = (owner.getRowBottom(r) - owner.offsetY).toFloat()
            if (bottom <= top) continue
            for (level in 1..guideLevels) {
                val x = textOffset + level * 4 * spaceWidth
                rect.set(x - half, top.coerceAtLeast(0f), x + half, bottom.coerceAtMost(owner.height.toFloat()))
                drawColor(canvas, color, rect)
            }
        }
    }
}

private class SoraBinding {
    private var view: SoraCodeEditor? = null
    private var state: VirtualEditorState? = null
    private var lastTextRevision = -1L
    private var lastFocusRequest = 0
    private var suppress = false
    private var selectionReceipt: SubscriptionReceipt<SelectionChangeEvent>? = null
    private var colorScheme: EditorColorScheme? = null
    private var currentPluginKey: String? = null
    private var lastWrap: Boolean? = null
    private var lastLineNumbers: Boolean? = null

    private val listener = object : ContentListener {
        override fun beforeReplace(content: Content) = Unit

        override fun afterInsert(
            content: Content,
            startLine: Int,
            startColumn: Int,
            endLine: Int,
            endColumn: Int,
            insertedContent: CharSequence
        ) {
            if (suppress) return
            val s = state ?: return
            val doc = s.document
            val start = offsetFor(doc, startLine, startColumn)
            val text = insertedContent.toString()
            val caret = (start + text.length).coerceIn(0, doc.length + text.length)
            s.replaceRange(start, start, text, VirtualSelection(caret, caret))
            lastTextRevision = s.textRevision
            syncSelectionFromView()
        }

        override fun afterDelete(
            content: Content,
            startLine: Int,
            startColumn: Int,
            endLine: Int,
            endColumn: Int,
            deletedContent: CharSequence
        ) {
            if (suppress) return
            val s = state ?: return
            val doc = s.document
            val start = offsetFor(doc, startLine, startColumn)
            val end = (start + deletedContent.length).coerceIn(start, doc.length)
            s.replaceRange(start, end, "", VirtualSelection(start, start))
            lastTextRevision = s.textRevision
            syncSelectionFromView()
        }
    }

    fun attachView(v: SoraCodeEditor) {
        view = v
        v.setTypefaceText(Typeface.MONOSPACE)
        v.setTypefaceLineNumber(Typeface.MONOSPACE)
        v.setLineNumberAlign(Paint.Align.RIGHT)
        v.setTabWidth(4)
        v.setUndoEnabled(true)
        v.setScrollBarEnabled(true)
        v.setHighlightCurrentLine(true)
        v.setHighlightCurrentBlock(true)
        v.setLigatureEnabled(false)
        v.setHighlightBracketPair(true)
        v.setSoftKeyboardEnabled(true)
        selectionReceipt?.unsubscribe()
        selectionReceipt = v.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
            if (suppress) return@subscribeEvent
            val s = state ?: return@subscribeEvent
            val doc = s.document
            val cursor = v.cursor
            val left = cursor.left.coerceIn(0, doc.length)
            val right = cursor.right.coerceIn(0, doc.length)
            if (doc.selection.start != left || doc.selection.end != right) {
                s.setSelection(left, right)
            }
        }
        view = v
        colorScheme = EditorColorScheme().also { scheme ->
            scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, android.graphics.Color.WHITE)
            scheme.setColor(EditorColorScheme.TEXT_NORMAL, android.graphics.Color.BLACK)
            scheme.setColor(EditorColorScheme.LINE_NUMBER, 0xFF8A8A8A.toInt())
            scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, android.graphics.Color.WHITE)
            scheme.setColor(EditorColorScheme.CURRENT_LINE, 0x12000000)
            scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, 0x332F80FF)
            scheme.setColor(EditorColorScheme.SELECTION_HANDLE, 0xFF2F80FF.toInt())
            scheme.setColor(EditorColorScheme.SELECTION_INSERT, 0xFF2F80FF.toInt())
            scheme.setColor(EditorColorScheme.BLOCK_LINE, 0x55FF5A7A)
            scheme.setColor(EditorColorScheme.BLOCK_LINE_CURRENT, 0xAAFF5A7A.toInt())
            scheme.setColor(EditorColorScheme.SIDE_BLOCK_LINE, 0x55FF5A7A)
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB, 0x88000000.toInt())
            scheme.setColor(EditorColorScheme.SCROLL_BAR_TRACK, 0x22000000)
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB_PRESSED, 0xCC000000.toInt())
            scheme.setColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND, 0x55FFC107)
        }
    }

    fun bind(
        view: SoraCodeEditor,
        state: VirtualEditorState,
        fontSizeSp: Int,
        wrap: Boolean,
        lineNumbers: Boolean,
        @Suppress("UNUSED_PARAMETER") initialLine: Int,
        focusRequest: Int,
        textRevision: Long,
        plugin: SyntaxPlugin?,
        codeColors: CodeColors?,
        lang: Lang
    ) {
        val stateChanged = this.state !== state
        this.state = state
        colorScheme?.let { if (view.colorScheme !== it) view.colorScheme = it }

        val fallback = if (plugin != null && codeColors != null) syntaxFallbackColors(codeColors) else emptyMap()
        val pluginKey = plugin?.id ?: "none"
        if (pluginKey != currentPluginKey) {
            currentPluginKey = pluginKey
            if (plugin != null) {
                colorScheme?.let { MtSoraLanguage.installColors(it, plugin, fallback) }
            }
            // 即使没有语法插件，也保留括号配对/自动缩进/补全语言对象
            view.setEditorLanguage(MtSoraLanguage(plugin, fallback, lang))
        } else if (plugin != null) {
            colorScheme?.let { MtSoraLanguage.installColors(it, plugin, fallback) }
            runCatching { view.invalidate() }
        }

        val px = fontSizeSp * view.resources.displayMetrics.scaledDensity
        if (view.textSizePx != px) view.textSizePx = px
        if (lastWrap != wrap) {
            view.setWordwrap(wrap, false)
            lastWrap = wrap
        }
        if (lastLineNumbers != lineNumbers) {
            view.setLineNumberEnabled(lineNumbers)
            lastLineNumbers = lineNumbers
        }

        val doc = state.document
        if (stateChanged || textRevision != lastTextRevision) {
            // 新会话或模型被外部修改（翻页/查找替换/撤销）：回写 Sora。
            suppress = true
            try {
                view.setText(doc.snapshotText())
                attachContentListener(view)
                lastTextRevision = state.textRevision
                if (stateChanged) view.resetScrollEdge()
            } finally {
                suppress = false
            }
            syncSelection(force = stateChanged)
        } else {
            syncSelection(force = false)
        }

        if (focusRequest != lastFocusRequest) {
            lastFocusRequest = focusRequest
            if (focusRequest > 0) {
                view.requestFocus()
                view.post { view.ensureSelectionVisible() }
            }
        }
    }

    private fun attachContentListener(v: SoraCodeEditor) {
        // setText 会替换 Content，监听器必须重新挂到新 Content 上
        runCatching { v.text.removeContentListener(listener) }
        runCatching { v.text.addContentListener(listener) }
    }

    private fun syncSelection(force: Boolean) {
        val s = state ?: return
        val v = view ?: return
        val doc = s.document
        val sel = doc.selection
        val cursor = v.cursor
        if (!force && cursor.left == sel.start && cursor.right == sel.end) return
        val leftLine = doc.lineOfOffset(sel.start).coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
        val leftCol = (sel.start - doc.lineStart(leftLine)).coerceAtLeast(0)
        val rightLine = doc.lineOfOffset(sel.end).coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
        val rightCol = (sel.end - doc.lineStart(rightLine)).coerceAtLeast(0)
        suppress = true
        try {
            if (sel.collapsed) {
                v.setSelection(leftLine, leftCol, true)
            } else {
                v.setSelectionRegion(leftLine, leftCol, rightLine, rightCol, true)
            }
        } finally {
            suppress = false
        }
    }

    private fun syncSelectionFromView() {
        val s = state ?: return
        val v = view ?: return
        val doc = s.document
        val cursor = v.cursor
        val left = cursor.left.coerceIn(0, doc.length)
        val right = cursor.right.coerceIn(0, doc.length)
        if (doc.selection.start != left || doc.selection.end != right) {
            s.setSelection(left, right)
        }
    }

    private fun offsetFor(doc: VirtualDocument, line: Int, column: Int): Int {
        val safeLine = line.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
        return (doc.lineStart(safeLine) + column).coerceIn(0, doc.length)
    }

    fun dispose() {
        selectionReceipt?.unsubscribe()
        selectionReceipt = null
        view?.let { v ->
            runCatching { v.text.removeContentListener(listener) }
        }
        view = null
        state = null
    }
}
