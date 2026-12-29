package com.suibian.sunfile.ui.editor

import android.util.SparseArray
import io.github.rosemoe.sora.graphics.Paint as SoraPaint
import io.github.rosemoe.sora.graphics.TextRow
import io.github.rosemoe.sora.graphics.TextRowParams
import io.github.rosemoe.sora.lang.analysis.StyleUpdateRange
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHint
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentLine
import io.github.rosemoe.sora.text.bidi.Directions
import io.github.rosemoe.sora.util.IntPair
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.layout.AbstractLayout
import io.github.rosemoe.sora.widget.layout.Layout
import io.github.rosemoe.sora.widget.layout.Row
import io.github.rosemoe.sora.widget.layout.RowIterator
import io.github.rosemoe.sora.widget.layout.WordwrapLayout
import java.util.Collections
import java.util.NoSuchElementException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 自动换行 + 悬挂续行缩进。
 *
 * 仅压缩行首空白的显示宽度，参考线对齐首个非空白字符。
 * 续行在该缩进基础上多留一个空格，深层嵌套时保留最小可读宽度。
 *
 * 实现方式：独立编写，仅使用官方 Sora 0.24.7 的公开/受保护扩展点：
 * 继承 WordwrapLayout 以满足 CodeEditor 内部的类型断言，重写行表相关方法；
 * 平移通过 Row.renderTranslateX 表达，不改文档文本。
 */
internal class HangingWrapLayout(
    host: CodeEditor,
    content: Content,
    private val antiWordBreaking: Boolean,
    private val supportRtlRow: Boolean,
    private val wrapEnabled: Boolean
) : WordwrapLayout(host, content, antiWordBreaking, supportRtlRow, null, false) {

    private val viewportWidth: Int = computeViewport(host)
    private val miniGraphWidth: Float = miniGraphWidthOf(host)
    private val fontSizePx: Float = host.textPaint.textSize
    private val spaceWidthPx: Float = host.textPaint.spaceWidth
    private val tabWidth: Int = host.tabWidth
    private val helperPaint: SoraPaint = newWorkerPaint(host)
    private val rowParams: TextRowParams = host.renderer.createTextRowParams()

    private var rows: ArrayList<RowRec>? = null
    @Volatile
    private var nonWrapWidthDirty = true
    private var nonWrapMaxWidth = 0
    private var initialized = false
    @Volatile
    private var buildToken = 0
    @Volatile
    private var destroyed = false

    init {
        initialized = true
        rebuildAllRows()
    }

    override fun submitTask(task: AbstractLayout.LayoutTask<*>) {
        // WordwrapLayout 的构造器会提交它自己的完整重排行任务；这里只要属于
        // 当前布局的悬挂换行行表，不运行父类那份会被丢弃的结果。
        if (!initialized) return
        super.submitTask(task)
    }

    fun canReuse(currentText: Content?, expectedWidth: Int): Boolean {
        if (destroyed || currentText == null || currentText !== text) return false
        val ed = editor ?: return false
        if (wrapEnabled != ed.isWordwrap()) return false
        if (viewportWidth != expectedWidth) return false
        val paint = ed.textPaint
        return paint.textSize == fontSizePx &&
            paint.spaceWidth == spaceWidthPx &&
            miniGraphWidthOf(ed) == miniGraphWidth &&
            ed.tabWidth == tabWidth &&
            antiWordBreaking == ed.isAntiWordBreaking() &&
            supportRtlRow == ed.isWordwrapRtlDisplaySupport()
    }

    private fun rebuildAllRows() {
        val host = editor ?: return
        val content = text ?: return
        if (destroyed) return
        val token = ++buildToken
        if (content.lineCount <= 0) {
            rows = null
            nonWrapWidthDirty = true
            host.setLayoutBusy(false)
            return
        }
        val lineCount = content.lineCount
        if (lineCount <= SYNC_LINE_LIMIT && content.length <= SYNC_CHAR_LIMIT) {
            rows = buildRowsSync(host)
            nonWrapWidthDirty = true
            host.setLayoutBusy(false)
            if (token == buildToken) host.invalidate()
            return
        }
        val paint = newWorkerPaint(host)
        val params = rowParams
        host.setLayoutBusy(true)
        backgroundPool.execute {
            val built = buildRowsBackground(content, lineCount, paint, params, token)
            if (built == null || destroyed || token != buildToken) return@execute
            host.postInLifecycle {
                if (destroyed || token != buildToken) return@postInLifecycle
                rows = built
                nonWrapWidthDirty = true
                host.setLayoutBusy(false)
                host.invalidate()
            }
        }
    }

    private fun buildRowsSync(host: CodeEditor): ArrayList<RowRec> {
        val content = text ?: return ArrayList()
        val out = ArrayList<RowRec>(content.lineCount + 8)
        val paint = newWorkerPaint(host)
        val params = host.renderer.createTextRowParams()
        for (line in 0 until content.lineCount) {
            val lineText = content.getLine(line)
            val dirs = content.getLineDirections(line)
            splitLine(line, lineText, dirs, paint, params, out)
        }
        return out
    }

    private fun buildRowsBackground(
        content: Content,
        lineCount: Int,
        paint: SoraPaint,
        params: TextRowParams,
        token: Int
    ): ArrayList<RowRec>? {
        val out = ArrayList<RowRec>(lineCount + 8)
        var start = 0
        try {
            while (start < lineCount && !destroyed && token == buildToken) {
                val end = minOf(lineCount - 1, start + BACKGROUND_CHUNK_LINES - 1)
                var aborted = false
                content.runReadActionsOnLines(start, end, Content.ContentLineConsumer { index, line, dirs ->
                    if (aborted) return@ContentLineConsumer
                    if (destroyed || token != buildToken) {
                        aborted = true
                        return@ContentLineConsumer
                    }
                    try {
                        splitLine(index, line, dirs, paint, params, out)
                    } catch (_: RuntimeException) {
                        // 内容可能在读取期间被外部改动；放弃这次构建，等新的重排。
                        aborted = true
                    }
                })
                if (aborted) return null
                start = end + 1
            }
        } catch (_: RuntimeException) {
            return null
        } finally {
            resetPaintStyle(paint)
        }
        return if (destroyed || token != buildToken) null else out
    }

    private fun splitLine(
        lineIndex: Int,
        line: ContentLine,
        directions: Directions,
        paint: SoraPaint,
        params: TextRowParams,
        out: MutableList<RowRec>
    ) {
        val len = line.length
        if (len <= 0) {
            out.add(RowRec(lineIndex, 0, 0, 0f))
            return
        }
        // 前导空白只参与视觉缩进，不再按原宽计入折行，否则深层会产生整行空白。
        val start = firstNonWhitespace(line, 0, len)
        val indent = indentWidth(line, start)
        if (start == len) {
            out.add(RowRec(lineIndex, len, len, indent, indent.toInt()))
            return
        }
        val textRow = TextRow()
        if (!wrapEnabled || viewportWidth <= 0) {
            val width = if (wrapEnabled) 0 else measureRowWidth(textRow, line, start, len, directions, paint, params)
            out.add(RowRec(lineIndex, start, len, indent, width + indent.toInt()))
            return
        }
        val firstWidth = (viewportWidth - indent).toInt().coerceAtLeast(1)
        val full = breakRange(textRow, line, start, len, directions, paint, params, firstWidth)
        val firstEnd = full.firstOrNull()?.endColumn ?: len
        if (full.size <= 1 || firstEnd <= start || firstEnd >= len) {
            out.add(RowRec(lineIndex, start, len, indent))
            return
        }
        val hanging = minOf(indent + spaceWidthPx, (viewportWidth / 3f - miniGraphWidth).coerceAtLeast(0f))
        val contWidth = (viewportWidth - hanging - miniGraphWidth).toInt().coerceAtLeast(1)
        out.add(RowRec(lineIndex, start, firstEnd, indent))
        val rest = breakRange(textRow, line, firstEnd, len, directions, paint, params, contWidth)
        if (rest.isEmpty()) out.add(RowRec(lineIndex, firstEnd, len, hanging))
        for (r in rest) {
            out.add(RowRec(lineIndex, r.startColumn, r.endColumn, hanging))
        }
    }

    private fun indentWidth(line: ContentLine, end: Int): Float {
        var columns = 0
        for (i in 0 until end) columns += if (line[i] == '\t') tabWidth else 1
        return compactIndent(columns, spaceWidthPx, viewportWidth, miniGraphWidth)
    }

    fun clearWidth(lineIndex: Int): Float {
        val line = text.getLine(lineIndex)
        val start = firstNonWhitespace(line, 0, line.length)
        return if (start == line.length) Float.POSITIVE_INFINITY else indentWidth(line, start)
    }

    fun guideOffset(lineIndex: Int): Float? {
        val line = text.getLine(lineIndex)
        val x = indentWidth(line, firstNonWhitespace(line, 0, line.length))
        // 达到上限时子行不再右移，停画该层，避免竖线压住正文。
        return x.takeIf { it + spaceWidthPx + miniGraphWidth + 2f < viewportWidth / 3f }
    }

    private fun measureRowWidth(
        textRow: TextRow,
        line: ContentLine,
        start: Int,
        end: Int,
        directions: Directions,
        paint: SoraPaint,
        params: TextRowParams
    ): Int {
        return try {
            textRow.set(line, start, end, wrapSpans, noInlayHints, directions, paint, null, params)
            textRow.getCursorOffsetForIndex(end).toInt().coerceAtLeast(0)
        } finally {
            resetPaintStyle(paint)
        }
    }

    private fun breakRange(
        textRow: TextRow,
        line: ContentLine,
        start: Int,
        end: Int,
        directions: Directions,
        paint: SoraPaint,
        params: TextRowParams,
        maxWidth: Int
    ): List<TextRow.WordwrapRow> {
        return try {
            textRow.set(line, start, end, wrapSpans, noInlayHints, directions, paint, null, params)
            textRow.breakText(maxWidth, antiWordBreaking)
        } finally {
            resetPaintStyle(paint)
        }
    }

    private fun firstNonWhitespace(line: ContentLine, from: Int, to: Int): Int {
        var i = from.coerceAtLeast(0)
        val end = to.coerceAtMost(line.length)
        while (i < end) {
            val c = line[i]
            if (c != ' ' && c != '\t') return i
            i++
        }
        return end
    }

    private fun rebuildRange(startLine: Int, endLine: Int) {
        val host = editor ?: return
        val content = text ?: return
        val list = rows ?: return
        if (destroyed) return
        val safeStart = startLine.coerceIn(0, maxOf(0, content.lineCount - 1))
        val safeEnd = endLine.coerceIn(safeStart, maxOf(0, content.lineCount - 1))
        val at = firstRowForLine(list, safeStart)
        var removeEnd = at
        while (removeEnd < list.size && list[removeEnd].line <= safeEnd) removeEnd++
        if (removeEnd > at) list.subList(at, removeEnd).clear()
        val paint = newWorkerPaint(host)
        val params = host.renderer.createTextRowParams()
        val added = ArrayList<RowRec>()
        for (line in safeStart..safeEnd) {
            val lineText = content.getLine(line)
            val dirs = content.getLineDirections(line)
            splitLine(line, lineText, dirs, paint, params, added)
        }
        list.addAll(at, added)
        nonWrapWidthDirty = true
    }

    override fun afterInsert(
        content: Content,
        startLine: Int,
        startColumn: Int,
        endLine: Int,
        endColumn: Int,
        insertedContent: CharSequence
    ) {
        if (destroyed) return
        ++buildToken
        val list = rows
        if (list == null) {
            rebuildAllRows()
            return
        }
        val delta = endLine - startLine
        if (delta != 0) {
            val at = firstRowForLine(list, startLine + 1)
            for (i in at until list.size) list[i].line += delta
        }
        rebuildRange(startLine, endLine)
    }

    override fun afterDelete(
        content: Content,
        startLine: Int,
        startColumn: Int,
        endLine: Int,
        endColumn: Int,
        deletedContent: CharSequence
    ) {
        if (destroyed) return
        ++buildToken
        val list = rows
        if (list == null) {
            rebuildAllRows()
            return
        }
        val delta = endLine - startLine
        val at = firstRowForLine(list, startLine)
        var removeEnd = at
        while (removeEnd < list.size && list[removeEnd].line <= endLine) removeEnd++
        if (removeEnd > at) list.subList(at, removeEnd).clear()
        if (delta != 0) {
            for (i in at until list.size) list[i].line -= delta
        }
        rebuildRange(startLine, startLine)
    }

    override fun beforeReplace(content: Content) = Unit

    override fun invalidateLines(range: StyleUpdateRange) {
        // 语法样式在本应用中只改变颜色；换行测量始终使用最宽的粗斜体占位样式，
        // 因此样式变更不会改变折行位置或悬挂缩进，无需重建行表。
    }

    override fun destroyLayout() {
        destroyed = true
        ++buildToken
        rows?.clear()
        rows = null
        super.destroyLayout()
    }

    override fun findRow(line: Int, column: Int): Int {
        val list = rows ?: return line.coerceAtLeast(0)
        if (list.isEmpty()) return 0
        var row = firstRowForLine(list, line)
        if (row >= list.size) return list.size - 1
        while (row + 1 < list.size && list[row].endColumn <= column && list[row + 1].line == line) {
            row++
        }
        return row
    }

    override fun getRowAt(rowIndex: Int): Row {
        val row = Row()
        val list = rows
        if (list == null || list.isEmpty()) {
            val line = rowIndex.coerceIn(0, maxOf(0, (text?.lineCount ?: 1) - 1))
            val cl = text?.getLine(line)
            val len = cl?.length ?: 0
            row.lineIndex = line
            row.isLeadingRow = true
            row.isTrailingRow = true
            row.startColumn = if (cl == null) 0 else firstNonWhitespace(cl, 0, len)
            row.endColumn = len
            row.inlayHints = Collections.emptyList()
            row.renderTranslateX = if (cl == null) 0f else indentWidth(cl, row.startColumn)
            return row
        }
        val safe = rowIndex.coerceIn(0, list.size - 1)
        val rec = list[safe]
        row.lineIndex = rec.line
        row.startColumn = rec.startColumn
        row.endColumn = rec.endColumn
        row.isLeadingRow = safe == 0 || list[safe - 1].line != rec.line
        row.isTrailingRow = safe + 1 >= list.size || list[safe + 1].line != rec.line
        row.inlayHints = Collections.emptyList()
        row.renderTranslateX = rec.translateX
        return row
    }

    override fun getLineNumberForRow(row: Int): Int {
        val list = rows
        if (list == null || list.isEmpty()) {
            val count = text?.lineCount ?: 1
            return row.coerceIn(0, maxOf(0, count - 1))
        }
        return list[row.coerceIn(0, list.size - 1)].line
    }

    override fun obtainRowIterator(initialRow: Int, preloadedLines: SparseArray<ContentLine>?): RowIterator {
        return HangingRowIterator(initialRow)
    }

    override fun getRowCount(): Int {
        val list = rows
        return list?.size ?: (text?.lineCount ?: 0)
    }

    override fun getRowCountForLine(line: Int): Int {
        val list = rows
        if (list == null) return 1
        var row = firstRowForLine(list, line)
        var count = 0
        while (row < list.size && list[row].line == line) {
            count++
            row++
        }
        return maxOf(1, count)
    }

    override fun getLayoutHeight(): Int {
        val host = editor ?: return 0
        return getRowCount() * host.rowHeight
    }

    /** 某逻辑行所有折行中第一行的顶部 Y（布局坐标）。 */
    fun lineTopY(line: Int): Float {
        val host = editor ?: return 0f
        val content = text
        val maxLine = maxOf(0, (content?.lineCount ?: 1) - 1)
        val safeLine = line.coerceIn(0, maxLine)
        val list = rows
        if (list == null || list.isEmpty()) return host.getRowTop(safeLine).toFloat()
        val first = firstRowForLine(list, safeLine)
        if (first >= list.size || list[first].line != safeLine) return host.getRowTop(safeLine).toFloat()
        return host.getRowTop(first).toFloat()
    }

    /** 某逻辑行所有折行中最后一行的底部 Y（布局坐标）。 */
    fun lineBottomY(line: Int): Float {
        val host = editor ?: return 0f
        val content = text
        val maxLine = maxOf(0, (content?.lineCount ?: 1) - 1)
        val safeLine = line.coerceIn(0, maxLine)
        val list = rows
        if (list == null || list.isEmpty()) return host.getRowBottom(safeLine).toFloat()
        val first = firstRowForLine(list, safeLine)
        if (first >= list.size || list[first].line != safeLine) return host.getRowBottom(safeLine).toFloat()
        val next = firstRowForLine(list, safeLine + 1)
        val last = (next - 1).coerceAtLeast(first)
        return host.getRowBottom(last.coerceAtMost(list.size - 1)).toFloat()
    }

    override fun getLayoutWidth(): Int {
        if (wrapEnabled) return 0
        val list = rows ?: return 0
        if (list.isEmpty()) return 0
        if (nonWrapWidthDirty) {
            var max = 0
            for (i in list.indices) {
                val w = list[i].width
                if (w > max) max = w
            }
            nonWrapMaxWidth = max
            nonWrapWidthDirty = false
        }
        return nonWrapMaxWidth
    }

    override fun getSoftBreaksForLine(line: Int): List<Int> {
        val list = rows ?: return Collections.emptyList()
        val first = firstRowForLine(list, line)
        var row = first
        val out = ArrayList<Int>()
        while (row < list.size && list[row].line == line) {
            if (row > first) out.add(list[row].startColumn)
            row++
        }
        return out
    }

    override fun getRowIndexForPosition(index: Int): Int {
        val content = text ?: return 0
        val pos = content.indexer.getCharPosition(index.coerceIn(0, content.length))
        val list = rows ?: return pos.line.coerceAtLeast(0)
        if (list.isEmpty()) return pos.line
        return findRow(pos.line, pos.column)
    }

    override fun getUpPosition(line: Int, column: Int): Long {
        val list = rows
        if (list == null) {
            if (line <= 0) return IntPair.pack(0, 0)
            val max = text?.getColumnCount(line - 1) ?: 0
            return IntPair.pack(line - 1, minOf(column, max))
        }
        val cur = findRow(line, column)
        if (cur <= 0 || cur >= list.size) return IntPair.pack(0, 0)
        return moveToRow(line, column, cur - 1)
    }

    override fun getDownPosition(line: Int, column: Int): Long {
        val list = rows
        if (list == null) {
            val count = text?.lineCount ?: 0
            if (line + 1 >= count) return IntPair.pack(line, text?.getColumnCount(line) ?: 0)
            val max = text?.getColumnCount(line + 1) ?: 0
            return IntPair.pack(line + 1, minOf(column, max))
        }
        val cur = findRow(line, column)
        if (cur + 1 >= list.size) return IntPair.pack(line, text?.getColumnCount(line) ?: 0)
        return moveToRow(line, column, cur + 1)
    }

    private fun moveToRow(line: Int, column: Int, targetRow: Int): Long {
        val list = rows ?: return IntPair.pack(line, column)
        val host = editor ?: return IntPair.pack(line, column)
        val target = list[targetRow]
        val currentX = getCharLayoutOffset(line, column, FloatArray(2))[1]
        val targetLeading = targetRow == 0 || list[targetRow - 1].line != target.line
        val localX = currentX -
            (if (targetLeading) 0f else miniGraphWidth) -
            target.translateX
        val tr = host.renderer.createTextRow(targetRow)
        val pos = tr.getElementPositionForCursorOffset(localX)
        val col = pos.textOffset.coerceIn(target.startColumn, target.endColumn)
        return IntPair.pack(target.line, col)
    }

    override fun getVisualPositionForLayoutOffset(offsetX: Float, offsetY: Float): Layout.VisualLocation {
        val host = editor ?: return Layout.VisualLocation(0, 0, null, false)
        val list = rows
        val rowHeight = maxOf(1, host.rowHeight)
        if (list == null || list.isEmpty()) {
            val lineCount = maxOf(1, text?.lineCount ?: 1)
            val line = (offsetY / rowHeight).toInt().coerceIn(0, lineCount - 1)
            val tr = host.renderer.createTextRow(line)
            val pos = tr.getElementPositionForCursorOffset(offsetX - getRowAt(line).renderTranslateX)
            return Layout.VisualLocation(line, pos.textOffset, pos.element, pos.isInElementBounds)
        }
        val row = (offsetY / rowHeight).toInt().coerceIn(0, list.size - 1)
        val rec = list[row]
        val leading = row == 0 || list[row - 1].line != rec.line
        val localX = offsetX -
            (if (leading) 0f else miniGraphWidth) -
            rec.translateX
        val tr = host.renderer.createTextRow(row)
        val pos = tr.getElementPositionForCursorOffset(localX)
        return Layout.VisualLocation(rec.line, pos.textOffset, pos.element, pos.isInElementBounds)
    }

    override fun getCharLayoutOffset(line: Int, column: Int, dest: FloatArray?): FloatArray {
        val out = dest ?: FloatArray(2)
        if (out.size < 2) return FloatArray(2)
        val host = editor ?: run { out[0] = 0f; out[1] = 0f; return out }
        val content = text ?: run { out[0] = 0f; out[1] = 0f; return out }
        val safeLine = line.coerceIn(0, maxOf(0, content.lineCount - 1))
        val maxCol = content.getColumnCount(safeLine)
        val safeCol = column.coerceIn(0, maxCol)
        val list = rows
        if (list == null || list.isEmpty()) {
            val row = getRowAt(safeLine)
            val col = safeCol.coerceIn(row.startColumn, row.endColumn)
            out[0] = host.getRowBottom(safeLine).toFloat()
            out[1] = row.renderTranslateX + host.renderer.createTextRow(safeLine).getCursorOffsetForIndex(col)
            return out
        }
        var row = firstRowForLine(list, safeLine)
        if (row >= list.size || list[row].line != safeLine) {
            out[0] = 0f
            out[1] = 0f
            return out
        }
        while (row + 1 < list.size && list[row].line == safeLine && list[row + 1].line == safeLine &&
            list[row].endColumn <= safeCol
        ) {
            row++
        }
        val rec = list[row]
        val leading = row == 0 || list[row - 1].line != safeLine
        val col = safeCol.coerceIn(rec.startColumn, rec.endColumn)
        out[0] = host.getRowBottom(row).toFloat()
        var x = host.renderer.createTextRow(row).getCursorOffsetForIndex(col)
        if (!leading) x += miniGraphWidth
        x += rec.translateX
        out[1] = x
        return out
    }

    private fun firstRowForLine(list: List<RowRec>, line: Int): Int {
        var lo = 0
        var hi = list.size - 1
        var ans = list.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].line >= line) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return ans
    }

    private inner class HangingRowIterator(initialRow: Int) : RowIterator {
        private val initial = initialRow
        private var current = initialRow
        private val reusable = Row()

        override fun hasNext(): Boolean {
            val list = rows
            return if (list == null) {
                val count = text?.lineCount ?: 0
                current in 0 until count
            } else {
                current in list.indices
            }
        }

        override fun next(): Row {
            val list = rows
            if (list == null) {
                val count = text?.lineCount ?: 0
                if (current !in 0 until count) throw NoSuchElementException()
                val line = current
                val cl = text?.getLine(line)
                val len = cl?.length ?: 0
                reusable.lineIndex = line
                reusable.startColumn = if (cl == null) 0 else firstNonWhitespace(cl, 0, len)
                reusable.endColumn = len
                reusable.isLeadingRow = true
                reusable.isTrailingRow = true
                reusable.inlayHints = Collections.emptyList()
                reusable.renderTranslateX = if (cl == null) 0f else indentWidth(cl, reusable.startColumn)
                current++
                return reusable
            }
            if (current !in list.indices) throw NoSuchElementException()
            val rec = list[current]
            reusable.lineIndex = rec.line
            reusable.startColumn = rec.startColumn
            reusable.endColumn = rec.endColumn
            reusable.isLeadingRow = current == 0 || list[current - 1].line != rec.line
            reusable.isTrailingRow = current + 1 >= list.size || list[current + 1].line != rec.line
            reusable.inlayHints = Collections.emptyList()
            reusable.renderTranslateX = rec.translateX
            current++
            return reusable
        }

        override fun reset() {
            current = initial
        }
    }

    private class RowRec(
        var line: Int,
        val startColumn: Int,
        val endColumn: Int,
        val translateX: Float,
        val width: Int = 0
    )

    companion object {
        private const val SYNC_LINE_LIMIT = 1200
        private const val SYNC_CHAR_LIMIT = 400_000
        private const val BACKGROUND_CHUNK_LINES = 200

        private val backgroundPool = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "HangingWrapBuild").apply { isDaemon = true }
        }

        private val noInlayHints: List<InlayHint> = Collections.emptyList()
        private val wrapSpans: List<Span> = Collections.singletonList(
            SpanFactory.obtainNoExt(0, TextStyle.makeStyle(0, 0, true, true, false))
        )

        fun computeViewport(host: CodeEditor): Int {
            val paint = host.textPaint
            return host.width -
                (host.measureTextRegionOffset() + paint.measureText("a")).toInt() -
                miniGraphWidthOf(host).toInt() * 2
        }

        private fun miniGraphWidthOf(host: CodeEditor): Float {
            if ((host.nonPrintablePaintingFlags and CodeEditor.FLAG_DRAW_SOFT_WRAP) == 0) return 0f
            return host.renderer?.miniGraphWidth ?: 0f
        }

        private fun newWorkerPaint(host: CodeEditor): SoraPaint {
            val paint = SoraPaint(host.isRenderFunctionCharacters())
            paint.set(host.textPaint)
            paint.onAttributeUpdate()
            return paint
        }

        private fun resetPaintStyle(paint: SoraPaint) {
            paint.setFakeBoldText(false)
            paint.setTextSkewX(0f)
        }
    }
}
// 4 列原始缩进显示为 1.4 个字宽。为续行预留一个字符，深层缩进不超过视口的三分之一。
internal fun compactIndent(columns: Int, space: Float, viewport: Int, marker: Float): Float {
    val natural = columns * space * 0.35f
    if (viewport <= 0) return natural
    val limit = (viewport / 3f - marker - space).coerceAtLeast(0f)
    return minOf(natural, limit)
}
