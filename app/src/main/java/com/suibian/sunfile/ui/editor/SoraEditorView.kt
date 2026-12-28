package com.suibian.sunfile.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * 官方 Sora Editor（LGPL-2.1）的 Android View。
 * 只在这里做滚动边缘监听，不复制 MP-Manager 的 GPL 代码。
 */
class SoraCodeEditor(context: Context) : CodeEditor(context) {
    var onScrollEdge: ((Int) -> Unit)? = null
    private var awayFromEdge = false
    private var lastEdge = 0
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

    override fun createLayout(clearWordwrapCache: Boolean) {
        if (!isWordwrap) {
            super.createLayout(clearWordwrapCache)
            return
        }
        val expected = HangingWrapLayout.computeViewport(this)
        val previous = layout as? HangingWrapLayout
        if (!clearWordwrapCache && previous != null && previous.canReuse(text, expected)) return
        syncCachedLineNumberWidth()
        val next = HangingWrapLayout(this, text, isAntiWordBreaking(), isWordwrapRtlDisplaySupport())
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
                lang = lang,
                editorBackground = editorBackground,
                editorText = editorText,
                editorMuted = editorMuted,
                editorAccent = editorAccent
            )
            view.onScrollEdge = { dir -> onScrollEdge(dir) }
        }
    )
}

/**
 * 参考线：只画块体里真正有内容的行；空行/纯空白行处断开（MP 式结构）。
 * 自动换行与不换行都画；块的竖直范围按布局行坐标计算，续行缩进由布局负责。
 */
private class WrapGuideRenderer(private val owner: SoraCodeEditor) : EditorRenderer(owner) {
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

    private fun isBlankLine(text: Content, line: Int): Boolean {
        val contentLine = runCatching { text.getLine(line) }.getOrNull() ?: return true
        val len = contentLine.length
        for (i in 0 until len) {
            val c = contentLine[i]
            if (c != ' ' && c != '\t') return false
        }
        return true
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
        val blanks = BooleanArray(visibleCount)
        val offsetY = owner.offsetY
        for (line in firstLine..lastLine) {
            val k = line - firstLine
            tops[k] = lineTopY(line) - offsetY
            bottoms[k] = lineBottomY(line) - offsetY
            blanks[k] = isBlankLine(text, line)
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
                val endCol = block.endColumn.coerceIn(0, endLen)
                val localX = if (indentCountMode) {
                    spaceWidth * minOf(startCol, endCol)
                } else {
                    val x0 = layout.getCharLayoutOffset(startLine, startCol, offsetBuf)[1]
                    val x1 = layout.getCharLayoutOffset(endLine, endCol, offsetBuf)[1]
                    minOf(x0, x1)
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
                val bodyStart = maxOf(startLine + 1, firstLine)
                val bodyEnd = minOf(if (block.toBottomOfEndLine) endLine else endLine - 1, lastLine)
                if (bodyStart > bodyEnd) continue
                val color = owner.colorScheme.getColor(
                    if (i == currentBlock) EditorColorScheme.BLOCK_LINE_CURRENT else EditorColorScheme.BLOCK_LINE
                )
                if ((color ushr 24) == 0) continue
                var runTop = Float.NaN
                var runBottom = 0f
                for (line in bodyStart..bodyEnd) {
                    val k = line - firstLine
                    val blank = blanks[k]
                    if (blank) {
                        if (!runTop.isNaN() && runBottom > runTop) {
                            rect.set(guideX - half, runTop.coerceAtLeast(clippedTop), guideX + half, runBottom.coerceAtMost(clippedBottom))
                            drawColor(canvas, color, rect)
                        }
                        runTop = Float.NaN
                        continue
                    }
                    val lt = maxOf(tops[k], clippedTop)
                    val lb = minOf(bottoms[k], clippedBottom)
                    if (lb <= lt) {
                        if (!runTop.isNaN() && runBottom > runTop) {
                            rect.set(guideX - half, runTop.coerceAtLeast(clippedTop), guideX + half, runBottom.coerceAtMost(clippedBottom))
                            drawColor(canvas, color, rect)
                        }
                        runTop = Float.NaN
                        continue
                    }
                    if (runTop.isNaN()) {
                        runTop = lt
                        runBottom = lb
                    } else if (lt <= runBottom + 0.5f) {
                        if (lb > runBottom) runBottom = lb
                    } else {
                        rect.set(guideX - half, runTop.coerceAtLeast(clippedTop), guideX + half, runBottom.coerceAtMost(clippedBottom))
                        drawColor(canvas, color, rect)
                        runTop = lt
                        runBottom = lb
                    }
                }
                if (!runTop.isNaN() && runBottom > runTop) {
                    rect.set(guideX - half, runTop.coerceAtLeast(clippedTop), guideX + half, runBottom.coerceAtMost(clippedBottom))
                    drawColor(canvas, color, rect)
                }
            } catch (_: IndexOutOfBoundsException) {
            }
        }
    }

    private fun drawScrollShadow(canvas: Canvas, thumb: RectF, radius: Float) {
        val dp = owner.dpUnit
        scrollPaint.style = Paint.Style.FILL
        // 外侧两层柔和阴影；先画大范围的浅色，再叠一层更靠近滑块的颜色。
        scrollPaint.color = 0x22000000
        rect.set(thumb.left - dp * 2f, thumb.top - dp * 1.5f, thumb.right + dp * 2f, thumb.bottom + dp * 1.5f)
        canvas.drawRoundRect(rect, radius + dp * 1.5f, radius + dp * 1.5f, scrollPaint)
        scrollPaint.color = 0x2E000000
        rect.set(thumb.left - dp * 0.8f, thumb.top - dp * 0.6f, thumb.right + dp * 0.8f, thumb.bottom + dp * 0.6f)
        canvas.drawRoundRect(rect, radius + dp * 0.6f, radius + dp * 0.6f, scrollPaint)
    }

    override fun drawScrollBarTrackVertical(canvas: Canvas) {
        if (!runCatching { owner.eventHandler.holdVerticalScrollBar() }.getOrDefault(false)) return
        val dp = owner.dpUnit
        val width = dp * SCROLLBAR_WIDTH_DP
        val margin = dp * SCROLLBAR_MARGIN_DP
        rect.set(owner.width - margin - width, 0f, owner.width - margin, owner.height.toFloat())
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(EditorColorScheme.SCROLL_BAR_TRACK)
        canvas.drawRoundRect(rect, width / 2f, width / 2f, scrollPaint)
    }

    override fun drawScrollBarVertical(canvas: Canvas) {
        val h = owner.height.toFloat()
        val maxY = owner.scrollMaxY
        if (maxY <= 0 || h <= 0f) return
        val all = maxY + h
        val dp = owner.dpUnit
        val width = dp * SCROLLBAR_WIDTH_DP
        val margin = dp * SCROLLBAR_MARGIN_DP
        val minLength = dp * 24f
        val length = maxOf(h / all * h, minLength).coerceAtMost(h)
        val topY = owner.offsetY.coerceIn(0, maxY).toFloat() / maxY * (h - length)
        val left = owner.width - margin - width
        val right = owner.width - margin
        val thumb = RectF(left, topY, right, topY + length)
        // 让官方触摸/拖动命中也使用新宽度、新位置的滑块矩形。
        runCatching { owner.renderer.verticalScrollBarRect.set(thumb) }
        drawScrollShadow(canvas, thumb, width / 2f)
        scrollPaint.color = owner.colorScheme.getColor(
            if (owner.scrollbarHeld) EditorColorScheme.SCROLL_BAR_THUMB_PRESSED else EditorColorScheme.SCROLL_BAR_THUMB
        )
        canvas.drawRoundRect(thumb, width / 2f, width / 2f, scrollPaint)
    }

    override fun drawScrollBarTrackHorizontal(canvas: Canvas) {
        if (!runCatching { owner.eventHandler.holdHorizontalScrollBar() }.getOrDefault(false)) return
        val dp = owner.dpUnit
        val height = dp * SCROLLBAR_WIDTH_DP
        val margin = dp * SCROLLBAR_MARGIN_DP
        rect.set(0f, owner.height - margin - height, owner.width.toFloat(), owner.height - margin)
        scrollPaint.style = Paint.Style.FILL
        scrollPaint.color = owner.colorScheme.getColor(EditorColorScheme.SCROLL_BAR_TRACK)
        canvas.drawRoundRect(rect, height / 2f, height / 2f, scrollPaint)
    }

    override fun drawScrollBarHorizontal(canvas: Canvas) {
        val w = owner.width.toFloat()
        val maxX = owner.scrollMaxX
        if (maxX <= 0 || w <= 0f) return
        val all = maxX + w
        val dp = owner.dpUnit
        val height = dp * SCROLLBAR_WIDTH_DP
        val margin = dp * SCROLLBAR_MARGIN_DP
        val minLength = dp * 24f
        val length = maxOf(w / all * w, minLength).coerceAtMost(w)
        val left = owner.offsetX.coerceIn(0, maxX).toFloat() / maxX * (w - length)
        val top = owner.height - margin - height
        val bottom = top + height
        val thumb = RectF(left, top, left + length, bottom)
        runCatching { owner.renderer.horizontalScrollBarRect.set(thumb) }
        drawScrollShadow(canvas, thumb, height / 2f)
        scrollPaint.color = owner.colorScheme.getColor(
            if (owner.scrollbarHeld) EditorColorScheme.SCROLL_BAR_THUMB_PRESSED else EditorColorScheme.SCROLL_BAR_THUMB
        )
        canvas.drawRoundRect(thumb, height / 2f, height / 2f, scrollPaint)
    }

    companion object {
        private const val SCROLLBAR_WIDTH_DP = 12f
        private const val SCROLLBAR_MARGIN_DP = 2f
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
        v.setBlockLineWidth(1.6f)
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
            scheme.setColor(EditorColorScheme.BLOCK_LINE, 0x99FF5A7A.toInt())
            scheme.setColor(EditorColorScheme.BLOCK_LINE_CURRENT, 0xCCFF5A7A.toInt())
            scheme.setColor(EditorColorScheme.SIDE_BLOCK_LINE, 0x99FF5A7A.toInt())
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB, if (dark) 0x99FFFFFF.toInt() else 0x99000000.toInt())
            scheme.setColor(EditorColorScheme.SCROLL_BAR_TRACK, if (dark) 0x22FFFFFF else 0x22000000)
            scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB_PRESSED, if (dark) 0xCCFFFFFF.toInt() else 0xCC000000.toInt())
            scheme.setColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND, 0x66FFC107)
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
