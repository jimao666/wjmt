package com.suibian.sunfile.ui.editor

import android.content.Context
import com.suibian.sunfile.ui.EditorSelectionAction
import com.suibian.sunfile.ui.installSelectionMore
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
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
import io.github.rosemoe.sora.text.ContentListener
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorRenderer
import io.github.rosemoe.sora.util.IntPair
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * 官方 Sora Editor（LGPL-2.1）的 Android View。
 * 接入滚动边缘监听、分页查找结果和自定义排版。
 */
class SoraCodeEditor(context: Context) : CodeEditor(context) {
    var onScrollEdge: ((Int) -> Unit)? = null
    internal var multiCursorOffsets: List<Int>
        get() = stateForCursor?.multiCursorOffsets.orEmpty()
        set(value) { stateForCursor?.multiCursorOffsets = value.distinct().sorted(); invalidate() }
    private var stateForCursor: VirtualEditorState? = null
    internal fun attachCursorState(state: VirtualEditorState) { stateForCursor = state }
    internal var searchRanges: List<IntRange> = emptyList()
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    override fun computeMatchedPositions(line: Int, positions: io.github.rosemoe.sora.util.LongArrayList) {
        positions.clear()
        if (searchRanges.isEmpty()) return
        val left = text.getCharIndex(line, 0)
        val right = left + text.getColumnCount(line)
        forEachLineMatch(searchRanges, left, right) { start, end ->
            positions.add(io.github.rosemoe.sora.util.IntPair.pack(start, end))
        }
    }
    private var findTick = 0
    private var pendingReveal = false
    private var activeMatch: IntRange? = null
    internal var activeFill = 0

    override fun computeHighlightPositions(line: Int, positions: androidx.collection.MutableLongLongMap) {
        super.computeHighlightPositions(line, positions)
        val hit = activeMatch ?: return
        val base = text.getCharIndex(line, 0)
        val start = maxOf(0, hit.first - base)
        val end = minOf(text.getColumnCount(line), hit.last + 1 - base)
        if (start < end) positions.put(IntPair.pack(start, end), IntPair.pack(activeFill, 0))
    }

    internal fun updateFindCursor(request: Int, match: IntRange?) {
        if (request == findTick && match == activeMatch) return
        findTick = request
        activeMatch = match
        pendingReveal = request != 0
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(w, h, oldWidth, oldHeight)
        if (findTick != 0) pendingReveal = true
    }

    override fun onDraw(canvas: Canvas) {
        if (pendingReveal && isEditable && width > 0 && height > 0) {
            pendingReveal = false
            val offset = (activeMatch?.first ?: cursor.left).coerceIn(0, text.length)
            val pos = text.indexer.getCharPosition(offset)
            scroller.forceFinished(true)
            val y = getCharOffsetY(pos.line, pos.column)
            val x = getCharOffsetX(pos.line, pos.column)
            val gutter = measureTextRegionOffset()
            val dx = if (!isWordwrap && (x < gutter + rowHeight || x > width - rowHeight))
                x - (gutter + (width - gutter) / 3f) else 0f
            eventHandler.scrollBy(dx, y - (height + rowHeight) / 2f)
        }
        super.onDraw(canvas)
    }

    private var awayFromEdge = false
    private var lastEdge = 0
    private var lastScrollNotifyAt = 0L
    internal val scrollbarHeld: Boolean
        get() = runCatching { eventHandler.holdVerticalScrollBar() || eventHandler.holdHorizontalScrollBar() }.getOrDefault(false)

    override fun onCreateRenderer(): EditorRenderer = WrapGuideRenderer(this)

    private fun installLayout(newLayout: io.github.rosemoe.sora.widget.layout.Layout): Boolean {
        try {
            val field = layoutField ?: CodeEditor::class.java.getDeclaredField("layout").also {
                it.isAccessible = true
                layoutField = it
            }
            field.set(this, newLayout)
            return true
        } catch (_: Throwable) {
            return false
        }
    }

    private fun syncCachedLineNumberWidth() {
        val r = renderer ?: return
        try {
            val m = cachedLineNumberWidthMethod ?: EditorRenderer::class.java
                .getDeclaredMethod("setCachedLineNumberWidth", Int::class.javaPrimitiveType)
                .also { it.isAccessible = true; cachedLineNumberWidthMethod = it }
            m.invoke(r, measureLineNumber().toInt())
        } catch (_: Throwable) {
        }
    }

    // 父类构造器会在 setText 之前调用 createLayout。此时 JVM 字段仍为 false，
    // 不能访问标注为 @NonNull、实际尚未初始化的 getText()。
    private var editorReady = false

    init {
        editorReady = true
    }

    override fun createLayout(clearWordwrapCache: Boolean) {
        if (!editorReady) {
            super.createLayout(clearWordwrapCache)
            return
        }
        val wrapEnabled = isWordwrap
        val content = text
        val expected = HangingWrapLayout.computeViewport(this)
        val previous = layout
        if (!clearWordwrapCache && previous is HangingWrapLayout && previous.canReuse(content, expected)) return
        syncCachedLineNumberWidth()
        val next = HangingWrapLayout(
            this,
            content,
            isAntiWordBreaking(),
            isWordwrapRtlDisplaySupport(),
            wrapEnabled
        )
        if (!installLayout(next)) {
            next.destroyLayout()
            super.createLayout(clearWordwrapCache)
            invalidate()
            return
        }
        previous?.destroyLayout()
        eventHandler?.scrollBy(0f, 0f)
        invalidate()
    }

    companion object {
        @JvmStatic
        private var layoutField: java.lang.reflect.Field? = null
        @JvmStatic
        private var cachedLineNumberWidthMethod: java.lang.reflect.Method? = null
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (!editorReady) return
        val now = SystemClock.uptimeMillis()
        if (now - lastScrollNotifyAt >= 250L) {
            lastScrollNotifyAt = now
            runCatching { eventHandler.notifyScrolled() }
            runCatching { invalidate() }
        }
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
    editorBackground: Color = Color(0xFFFFFFFF),
    editorText: Color = Color(0xFF111111),
    editorMuted: Color = Color(0xFF8A8A8A),
    editorAccent: Color = Color(0xFF2F80FF),
    searchRanges: List<IntRange> = emptyList(),
    activeMatch: IntRange? = null,
    findOpen: Boolean = false,
    findCursorRequest: Int = 0,
    onSelectionAction: (EditorSelectionAction) -> Unit = {},
    onScrollEdge: (Int) -> Unit = {}
) {
    // Subscribe to multi-cursor changes so the Android View invalidates even when text is unchanged.
    val observedMultiCursors = state.multiCursorOffsets
    val observedMultiCursorLength = state.multiCursorLength

    // 读取文档版本，驱动 AndroidView 的 update 在每次文本/选区变化后执行
    val textRevision = state.textRevision
    // 读取 revision/selection 让外层重组，具体值由 binding 从 state 中读取
    val binding = remember { SoraBinding() }
    val selectionAction = androidx.compose.runtime.rememberUpdatedState(onSelectionAction)

    DisposableEffect(binding) {
        onDispose { binding.dispose() }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SoraCodeEditor(context).also { view ->
                binding.attachView(view)
                view.installSelectionMore { selectionAction.value(it) }
                view.onScrollEdge = { dir -> onScrollEdge(dir) }
            }
        },
        update = { view ->
            // 让仅选区变化也触发 AndroidView 更新。
            state.revision
            observedMultiCursors
            observedMultiCursorLength
            view.searchRanges = searchRanges
            view.attachCursorState(state)
            binding.bind(
                view = view,
                state = state,
                fontSizeSp = fontSizeSp,
                wrap = wrap,
                lineNumbers = lineNumbers,
                initialLine = initialLine,
                focusRequest = focusRequest,
                findOpen = findOpen,
                textRevision = textRevision,
                plugin = plugin,
                codeColors = codeColors,
                lang = lang,
                editorBackground = editorBackground,
                editorText = editorText,
                editorMuted = editorMuted,
                editorAccent = editorAccent
            )
            view.invalidate()
            view.updateFindCursor(if (findOpen) findCursorRequest else 0, activeMatch)
            view.onScrollEdge = { dir -> onScrollEdge(dir) }
        }
    )
}

/**
 * 参考线：块首行下方到闭合行上方连续绘制，空行也不断开。
 * 自动换行与不换行都画；块的竖直范围按布局行坐标计算，续行缩进由布局负责。
 */
private class WrapGuideRenderer(private val owner: SoraCodeEditor) : EditorRenderer(owner) {
    override fun drawView(canvas: Canvas) {
        super.drawView(canvas)
        if (owner.multiCursorOffsets.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = owner.colorScheme.getColor(EditorColorScheme.SELECTION_INSERT)
            strokeWidth = owner.insertSelectionWidth
        }
        val scrollX = owner.offsetX.toFloat()
        val scrollY = owner.offsetY.toFloat()
        val textLeft = owner.measureTextRegionOffset().toFloat()
        val viewWidth = owner.width.toFloat()
        val viewHeight = owner.height.toFloat()
        val caretWidth = (owner.dpUnit * 2f).coerceAtLeast(2f)
        paint.strokeWidth = caretWidth
        paint.strokeCap = Paint.Cap.ROUND
        owner.multiCursorOffsets.forEach { offset ->
            // The Sora layout helpers return content coordinates. The canvas passed to
            // drawView is viewport-relative, so account for both scroll axes here.
            if (offset == owner.cursor.left && !owner.cursor.isSelected) return@forEach
            val position = owner.text.indexer.getCharPosition(offset.coerceIn(0, owner.text.length))
            val x = owner.getCharOffsetX(position.line, position.column) - scrollX
            val caretBottom = owner.getCharOffsetY(position.line, position.column) - scrollY
            val caretTop = caretBottom - owner.rowHeight
            if (x >= textLeft && x <= viewWidth && caretBottom > 0f && caretTop < viewHeight) {
                canvas.drawLine(x, caretTop.coerceAtLeast(0f), x, caretBottom.coerceAtMost(viewHeight), paint)
            }
        }
    }
    private val rect = RectF()
    private val offsetBuf = FloatArray(2)
    private val scrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun drawSideBlockLine(canvas: Canvas) {
        if (!owner.props.drawSideBlockLine) return
        drawBlockGuides(canvas)
    }

    override fun drawBlockLines(canvas: Canvas, textOffset: Float) {
        drawBlockGuides(canvas)
    }

    private fun lineTopY(line: Int): Float {
        val layout = owner.layout ?: return 0f
        if (layout is HangingWrapLayout) return layout.lineTopY(line)
        if (!owner.isWordwrap) return owner.getRowTop(line).toFloat()
        return layout.getCharLayoutOffset(line, 0, offsetBuf)[0] - owner.rowHeight
    }

    private fun lineBottomY(line: Int): Float {
        val layout = owner.layout ?: return 0f
        if (layout is HangingWrapLayout) return layout.lineBottomY(line)
        if (!owner.isWordwrap) return owner.getRowBottom(line).toFloat()
        val len = owner.text.getColumnCount(line).coerceAtLeast(0)
        return layout.getCharLayoutOffset(line, len, offsetBuf)[0]
    }

    private fun drawBlockGuides(canvas: Canvas) {
        val styles = owner.styles ?: return
        val blocks = styles.blocks ?: return
        if (blocks.isEmpty()) return
        val layout = owner.layout ?: return
        val text = owner.text
        val lineCount = text.lineCount
        if (lineCount <= 0) return
        val firstRow = owner.firstVisibleRow.coerceAtLeast(0)
        val lastRow = owner.lastVisibleRow.coerceAtLeast(firstRow)
        val firstLine = layout.getLineNumberForRow(firstRow).coerceIn(0, lineCount - 1)
        val lastLine = layout.getLineNumberForRow(lastRow).coerceIn(firstLine, lineCount - 1)
        val visibleCount = lastLine - firstLine + 1
        val tops = FloatArray(visibleCount)
        val bottoms = FloatArray(visibleCount)
        val clearWidths = FloatArray(visibleCount) { Float.POSITIVE_INFINITY }
        val offsetY = owner.offsetY
        for (line in firstLine..lastLine) {
            val k = line - firstLine
            tops[k] = lineTopY(line) - offsetY
            bottoms[k] = lineBottomY(line) - offsetY
            if (layout is HangingWrapLayout) clearWidths[k] = layout.clearWidth(line)
        }
        val indentCountMode = styles.isIndentCountMode()
        val spaceWidth = paintGeneral.spaceWidth
        val textStartX = owner.measureTextRegionOffset() - owner.offsetX
        val half = (owner.dpUnit * owner.blockLineWidth).coerceAtLeast(1f) * 0.5f
        val viewHeight = owner.height.toFloat()
        val viewWidth = owner.width.toFloat()
        val currentBlock = owner.currentCursorBlock
        for (i in blocks.indices) {
            val block = blocks[i] ?: continue
            val startLine = block.startLine
            val endLine = block.endLine
            if (endLine < firstLine || startLine > lastLine) continue
            if (startLine !in 0 until lineCount || endLine !in 0 until lineCount) continue
            if (endLine < startLine) continue
            try {
                val startLen = text.getColumnCount(startLine)
                val endLen = text.getColumnCount(endLine)
                if (startLen <= 0 || endLen <= 0) continue
                val startCol = block.startColumn.coerceIn(0, startLen)
                // 参考线固定对齐块首行第一个字母所在列；闭合括号通常也在同一列。
                val localX = if (layout is HangingWrapLayout) {
                    layout.guideOffset(startLine) ?: continue
                } else if (indentCountMode) {
                    spaceWidth * startCol
                } else {
                    layout.getCharLayoutOffset(startLine, startCol, offsetBuf)[1]
                }
                val guideX = textStartX + localX
                if (guideX + half < 0f || guideX - half > viewWidth) continue
                val top = if (startLine >= firstLine) bottoms[startLine - firstLine] else 0f
                val bottom = if (endLine <= lastLine) {
                    if (block.toBottomOfEndLine) bottoms[endLine - firstLine] else tops[endLine - firstLine]
                } else viewHeight
                val clippedTop = top.coerceAtLeast(0f)
                val clippedBottom = bottom.coerceAtMost(viewHeight)
                if (clippedBottom <= clippedTop) continue
                val color = owner.colorScheme.getColor(
                    if (i == currentBlock) EditorColorScheme.BLOCK_LINE_CURRENT else EditorColorScheme.BLOCK_LINE
                )
                if ((color ushr 24) == 0) continue
                // 只在空白区画线。退格的注释、多行字符串及闭合括号不会被竖线穿过。
                val x = kotlin.math.round(guideX - half)
                val right = x + kotlin.math.round(half * 2f).coerceAtLeast(1f)
                var from = clippedTop
                for (k in clearWidths.indices) {
                    if (tops[k] >= clippedBottom) break
                    if (bottoms[k] <= from || clearWidths[k] > localX + half + owner.dpUnit) continue
                    if (tops[k] > from) {
                        rect.set(x, from, right, tops[k])
                        drawColor(canvas, color, rect)
                    }
                    from = bottoms[k]
                }
                if (from < clippedBottom) {
                    rect.set(x, from, right, clippedBottom)
                    drawColor(canvas, color, rect)
                }
            } catch (_: IndexOutOfBoundsException) {
            }
        }
    }

    private fun drawScrollBarTrackVerticalOld(canvas: Canvas) {
        val dp = owner.dpUnit
        val thickness = dp * SCROLLBAR_TRACK_DP
        val pad = dp * SCROLLBAR_TRACK_PADDING_DP
        rect.set(owner.width - thickness, pad, owner.width.toFloat(), owner.height - pad)
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(EditorColorScheme.SCROLL_BAR_TRACK)
        canvas.drawRoundRect(rect, dp * 4f, dp * 4f, scrollPaint)
    }

    override fun drawScrollBarTrackVertical(canvas: Canvas) {
        // 旧版编辑器：轨道常驻显示；滑块拖动/滚动时也一起显示。
        drawScrollBarTrackVerticalOld(canvas)
    }

    override fun drawScrollBarVertical(canvas: Canvas) {
        val h = owner.height.toFloat()
        val maxY = owner.scrollMaxY
        if (maxY <= 0 || h <= 0f) return
        val dp = owner.dpUnit
        val trackPadding = dp * SCROLLBAR_TRACK_PADDING_DP
        val trackWidth = dp * SCROLLBAR_TRACK_DP
        val thumbWidth = dp * SCROLLBAR_THUMB_WIDTH_DP
        val trackTop = trackPadding
        val trackBottom = h - trackPadding
        val thumbLen = dp * SCROLLBAR_THUMB_LENGTH_DP
        val travel = (trackBottom - trackTop - thumbLen).coerceAtLeast(0f)
        val fraction = if (maxY > 0) owner.offsetY.coerceIn(0, maxY).toFloat() / maxY else 0f
        val topY = trackTop + travel * fraction.coerceIn(0f, 1f)
        val right = owner.width.toFloat()
        val thumbLeft = right - (trackWidth - thumbWidth) * 0.5f - thumbWidth
        val thumb = RectF(thumbLeft, topY, thumbLeft + thumbWidth, topY + thumbLen.coerceAtMost(trackBottom - trackTop))
        runCatching { owner.renderer.verticalScrollBarRect.set(thumb) }
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(
            if (owner.scrollbarHeld) EditorColorScheme.SCROLL_BAR_THUMB_PRESSED else EditorColorScheme.SCROLL_BAR_THUMB
        )
        val radius = thumbWidth / 2f
        canvas.drawRoundRect(thumb, radius, radius, scrollPaint)
    }

    private fun drawScrollBarTrackHorizontalOld(canvas: Canvas) {
        val dp = owner.dpUnit
        val thickness = dp * SCROLLBAR_TRACK_DP
        val start = owner.measureTextRegionOffset() + dp * SCROLLBAR_TRACK_PADDING_DP
        val endPad = dp * SCROLLBAR_TRACK_PADDING_DP
        rect.set(start, owner.height - thickness, owner.width - endPad, owner.height.toFloat())
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(EditorColorScheme.SCROLL_BAR_TRACK)
        canvas.drawRoundRect(rect, dp * 4f, dp * 4f, scrollPaint)
    }

    override fun drawScrollBarTrackHorizontal(canvas: Canvas) {
        drawScrollBarTrackHorizontalOld(canvas)
    }

    override fun drawScrollBarHorizontal(canvas: Canvas) {
        val w = owner.width.toFloat()
        val maxX = owner.scrollMaxX
        if (maxX <= 0 || w <= 0f) return
        val dp = owner.dpUnit
        val trackStart = owner.measureTextRegionOffset() + dp * SCROLLBAR_TRACK_PADDING_DP
        val trackEnd = w - dp * SCROLLBAR_TRACK_PADDING_DP
        val trackHeight = dp * SCROLLBAR_TRACK_DP
        val thumbThickness = dp * SCROLLBAR_THUMB_WIDTH_DP
        val thumbLen = dp * SCROLLBAR_THUMB_LENGTH_DP
        val travel = (trackEnd - trackStart - thumbLen).coerceAtLeast(0f)
        val fraction = owner.offsetX.coerceIn(0, maxX).toFloat() / maxX
        val left = trackStart + travel * fraction.coerceIn(0f, 1f)
        val top = owner.height - (trackHeight - thumbThickness) * 0.5f - thumbThickness
        val thumb = RectF(left, top, left + thumbLen.coerceAtMost(trackEnd - trackStart), top + thumbThickness)
        runCatching { owner.renderer.horizontalScrollBarRect.set(thumb) }
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(
            if (owner.scrollbarHeld) EditorColorScheme.SCROLL_BAR_THUMB_PRESSED else EditorColorScheme.SCROLL_BAR_THUMB
        )
        val radius = thumbThickness / 2f
        canvas.drawRoundRect(thumb, radius, radius, scrollPaint)
    }

    companion object {
        private const val SCROLLBAR_TRACK_DP = 11f
        private const val SCROLLBAR_TRACK_PADDING_DP = 4f
        private const val SCROLLBAR_THUMB_WIDTH_DP = 10f
        private const val SCROLLBAR_THUMB_LENGTH_DP = 28f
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
            val text = insertedContent.toString()
            if (s.multiCursorOffsets.isNotEmpty() && s.replaceMultiCursor(text) > 0) {
                lastTextRevision = s.textRevision
                view?.invalidate()
                return
            }
            val start = offsetFor(doc, startLine, startColumn)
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
            if (s.multiCursorOffsets.isNotEmpty()) {
                val backward = end <= doc.selection.caret
                if (s.deleteMultiCursor(backward) > 0) {
                    lastTextRevision = s.textRevision
                    view?.invalidate()
                    return
                }
            }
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
        v.setBlockLineEnabled(true)
        v.props.drawSideBlockLine = true
        v.setBlockLineWidth(1.1f)
        v.setHighlightBracketPair(true)
        v.setSoftKeyboardEnabled(true)
        v.setHardwareAcceleratedDrawAllowed(false)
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
        colorScheme = EditorColorScheme()
    }

    fun bind(
        view: SoraCodeEditor,
        state: VirtualEditorState,
        fontSizeSp: Int,
        wrap: Boolean,
        lineNumbers: Boolean,
        @Suppress("UNUSED_PARAMETER") initialLine: Int,
        focusRequest: Int,
        findOpen: Boolean,
        textRevision: Long,
        plugin: SyntaxPlugin?,
        codeColors: CodeColors?,
        lang: Lang,
        editorBackground: Color,
        editorText: Color,
        editorMuted: Color,
        editorAccent: Color
    ) {
        val stateChanged = this.state !== state
        this.state = state
        view.attachCursorState(state)
        state.onMultiCursorApply = {
            val doc = state.document
            val caret = doc.selection.caret.coerceIn(0, doc.length)
            val line = doc.lineOfOffset(caret)
            suppress = true
            try { view.setText(doc.substring(0, doc.length)); view.setSelection(line, (caret - doc.lineStart(line)).coerceAtLeast(0), false) }
            finally { suppress = false }
            lastTextRevision = state.textRevision
        }
        colorScheme?.let { scheme ->
            if (view.colorScheme !== scheme) view.colorScheme = scheme
            val bg = editorBackground.toArgb()
            val fg = editorText.toArgb()
            val muted = editorMuted.toArgb()
            val dark = editorText.luminance() > 0.5f
            scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, bg)
            scheme.setColor(EditorColorScheme.TEXT_NORMAL, fg)
            scheme.setColor(EditorColorScheme.LINE_NUMBER, muted)
            scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, bg)
            scheme.setColor(EditorColorScheme.CURRENT_LINE, if (dark) 0x14FFFFFF else 0x0F000000)
            scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, editorAccent.copy(alpha = 0.30f).toArgb())
            scheme.setColor(EditorColorScheme.SELECTION_HANDLE, editorAccent.toArgb())
            scheme.setColor(EditorColorScheme.SELECTION_INSERT, editorAccent.toArgb())
            scheme.setColor(EditorColorScheme.BLOCK_LINE, if (dark) 0xFFE0A5AC.toInt() else 0xFFB37A81.toInt())
            scheme.setColor(EditorColorScheme.BLOCK_LINE_CURRENT, if (dark) 0xFFFFBCC4.toInt() else 0xFF9E5963.toInt())
            scheme.setColor(EditorColorScheme.SIDE_BLOCK_LINE, if (dark) 0xFFE0A5AC.toInt() else 0xFFB37A81.toInt())
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB, if (dark) 0x99FFFFFF.toInt() else 0x99000000.toInt())
            scheme.setColor(EditorColorScheme.SCROLL_BAR_TRACK, if (dark) 0x22FFFFFF else 0x22000000)
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB_PRESSED, if (dark) 0xCCFFFFFF.toInt() else 0xCC000000.toInt())
            scheme.setColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND, if (dark) 0xFF235570.toInt() else 0xFFA5DBFD.toInt())
            scheme.setColor(EditorColorScheme.MATCHED_TEXT_BORDER, 0)
            view.activeFill = if (dark) 0xFF92551D.toInt() else 0xFFFFBC58.toInt()
            runCatching { view.invalidate() }
        }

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
            view.setWordwrap(wrap, true)
            lastWrap = wrap
            // 打开换行时立即触发一次滚动条显示，避免旧版样式在首次滚动前不出现。
            runCatching { view.invalidate() }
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
            syncSelection(force = stateChanged, reveal = !findOpen)
        } else {
            syncSelection(force = false, reveal = !findOpen)
        }

        if (focusRequest != lastFocusRequest) {
            lastFocusRequest = focusRequest
            if (focusRequest > 0) {
                // 查找导航只滚动正文，避免从查找/替换输入框抢走键盘焦点。
                if (!findOpen) {
                    view.requestFocus()
                    view.post { view.ensureSelectionVisible() }
                }
            }
        }
    }

    private fun attachContentListener(v: SoraCodeEditor) {
        // setText 会替换 Content，监听器必须重新挂到新 Content 上
        runCatching { v.text.removeContentListener(listener) }
        runCatching { v.text.addContentListener(listener) }
    }

    private fun syncSelection(force: Boolean, reveal: Boolean) {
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
                v.setSelection(leftLine, leftCol, reveal)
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
