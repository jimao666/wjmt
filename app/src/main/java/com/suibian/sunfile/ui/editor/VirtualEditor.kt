package com.suibian.sunfile.ui.editor

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.style.TextIndent
import java.util.LinkedHashMap
import com.suibian.sunfile.ui.theme.SunColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val MAX_LAYOUT_CHARS = 20_000
private val EditorHandleColor = Color(0xFF2F80FF)
private val SearchMatchColor = Color(0x55FFC107)
private const val MAX_PROXY_CHARS = 6_000

/** Compose 侧状态包装：文档本身不依赖 Compose，方便做纯 JVM 测试。 */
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

private data class InputProxy(
    val start: Int,
    val text: String,
    val selection: TextRange
)

private data class ProxyDiff(val prefix: Int, val suffix: Int)

private fun proxyDiff(old: String, new: String): ProxyDiff {
    val n = min(old.length, new.length)
    var prefix = 0
    while (prefix < n && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (suffix < old.length - prefix && suffix < new.length - prefix &&
        old[old.length - 1 - suffix] == new[new.length - 1 - suffix]
    ) suffix++
    return ProxyDiff(prefix, suffix)
}

/** 隐藏输入框只保留光标附近几行，IME 看到的是小窗口，不是整篇文档。 */
private fun buildProxy(doc: VirtualDocument, caret: Int): InputProxy {
    val safeCaret = caret.coerceIn(0, doc.length)
    val line = doc.lineOfOffset(safeCaret)
    val fromLine = (line - 2).coerceAtLeast(0)
    val toLine = (line + 2).coerceAtMost(doc.lineCount - 1)
    val start = doc.lineStart(fromLine)
    val end = if (toLine + 1 < doc.lineCount) doc.lineStart(toLine + 1) else doc.length
    val text = doc.substring(start, end)
    val sel = doc.selection
    val a = sel.anchor - start
    val c = sel.caret - start
    val selection = if (a in 0..text.length && c in 0..text.length) {
        TextRange(a, c)
    } else {
        val local = c.coerceIn(0, text.length)
        TextRange(local, local)
    }
    return InputProxy(start, text, selection)
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun HiddenEditorInput(
    state: VirtualEditorState,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var proxy by remember(state) {
        mutableStateOf(buildProxy(state.document, state.document.selection.caret))
    }

    // 外部修改（撤销、查找替换、全选、工具栏插入）后，把隐藏窗口重新对齐到光标。
    // 如果在窗口内部只是打字，这里通常什么都不做，避免打断中文 IME 组合输入。
    LaunchedEffect(state, state.revision) {
        val doc = state.document
        val sel = doc.selection
        val cur = proxy
        val start = cur.start
        val windowOk = start in 0..doc.length &&
            start + cur.text.length <= doc.length &&
            doc.rangeEquals(start, cur.text)
        val a = sel.anchor - start
        val c = sel.caret - start
        val desired = if (a in 0..cur.text.length && c in 0..cur.text.length) {
            TextRange(a, c)
        } else {
            val local = c.coerceIn(0, cur.text.length)
            TextRange(local, local)
        }
        if (!windowOk || cur.selection != desired) {
            proxy = buildProxy(doc, sel.caret)
        }
    }

    fun applyInputChange(nv: TextFieldValue) {
        val doc = state.document
        val cur = proxy
        val start = cur.start
        if (!doc.rangeEquals(start, cur.text)) {
            proxy = buildProxy(doc, doc.selection.caret)
            return
        }
        if (nv.text == cur.text) {
            // 方向键/Shift 选择只改隐藏输入框选区，不产生文档文本变化。
            val anchor = (start + nv.selection.start).coerceIn(0, doc.length)
            val caret = (start + nv.selection.end).coerceIn(0, doc.length)
            state.setSelection(anchor, caret)
            proxy = cur.copy(selection = TextRange(anchor - start, caret - start))
            return
        }

        val diff = proxyDiff(cur.text, nv.text)
        val oldLen = cur.text.length
        val newLen = nv.text.length
        val inserted = nv.text.substring(diff.prefix, newLen - diff.suffix)
        if (!doc.selection.collapsed) {
            // 大选区（尤其“全选”）不在隐藏输入框的窗口里：把这次输入当作替换整段选区。
            state.replaceSelection(inserted)
            proxy = buildProxy(doc, doc.selection.caret)
            return
        }
        val absStart = start + diff.prefix
        val absEnd = start + oldLen - diff.suffix
        if (newLen > MAX_PROXY_CHARS) {
            // 粘贴大段文本时不要把整段内容塞进隐藏 BasicTextField；
            // 直接写分块文档，再把代理窗口收缩到光标附近几行。
            val absCaret = (start + nv.selection.end).coerceIn(0, doc.length - (absEnd - absStart) + inserted.length)
            state.replaceRange(absStart, absEnd, inserted, VirtualSelection(absCaret, absCaret))
            proxy = buildProxy(doc, doc.selection.caret)
            return
        }
        val after = VirtualSelection(start + nv.selection.start, start + nv.selection.end)
        state.replaceRange(absStart, absEnd, inserted, after)
        // 保留隐藏输入框自己的文本和选区；窗口起点不变时它已经与文档对应，
        // 这样 IME 组合输入不会因为每次按键重建 widget 而被中断。
        proxy = InputProxy(start, nv.text, nv.selection)
    }

    BasicTextField(
        value = TextFieldValue(proxy.text, proxy.selection),
        onValueChange = { applyInputChange(it) },
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = Modifier
            .width(1.dp)
            .height(1.dp)
            .focusRequester(focusRequester)
            .onFocusChanged {
                onFocusChanged(it.isFocused)
                if (it.isFocused) keyboardController?.show()
            }
    )
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun VirtualCodeEditor(
    state: VirtualEditorState,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = TextStyle(
        color = Color.Black,
        fontSize = 14.sp,
        lineHeight = (14 * 1.55f).sp,
        fontFamily = FontFamily.Monospace
    ),
    lineNumbers: Boolean = true,
    wrap: Boolean = true,
    gutterWidth: Dp = 46.dp,
    plugin: SyntaxPlugin? = null,
    codeColors: CodeColors? = null,
    initialLine: Int = 0,
    onLongPressOffset: (Int) -> Unit = {},
    onDragSelectOffset: (Int) -> Unit = {},
    onCursorAnchor: (Offset) -> Unit = {},
    toggleFoldRequest: Int = 0,
    onContentTap: () -> Unit = {},
    onHandleDragStart: (Int) -> Unit = {},
    onHandleDrag: (Int) -> Unit = {},
    onHandleDragEnd: () -> Unit = {},
    lineNumberOffset: Int = 0,
    onScrollEdge: (Int) -> Unit = {},
    focusRequest: Int = 0,
    searchMatches: List<IntRange> = emptyList(),
    onTapInsideSelection: () -> Unit = {},
    onSelectionGesture: (Boolean) -> Unit = {}
) {
    val doc = state.document
    // 读取 revision/textRevision 让组合跟随文档变化；具体文本只在可见行计算。
    val revision = state.revision
    val textRevision = state.textRevision
    val caret = doc.selection.caret
    val activeLine = doc.lineOfOffset(caret)
    val lineCount = doc.lineCount

    val listState = rememberLazyListState()
    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
    val density = LocalDensity.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var inputFocused by remember(state) { mutableStateOf(false) }
    var focusRequestTick by remember(state) { mutableStateOf(0) }
    LaunchedEffect(focusRequestTick) {
        if (focusRequestTick <= 0) return@LaunchedEffect
        withFrameNanos { }
        focusRequester.requestFocus()
        delay(40)
        keyboardController?.show()
        delay(80)
        if (!inputFocused) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    LaunchedEffect(state, focusRequest) {
        if (focusRequest > 0) focusRequestTick++
    }
    val highlighter = remember(state, plugin) { plugin?.let { IncrementalHighlighter(it) } }
    val syntaxFallback = remember(codeColors) {
        codeColors?.let { syntaxFallbackColors(it) } ?: emptyMap()
    }
    var syntaxTokens by remember(state, plugin, codeColors) { mutableStateOf<List<SyntaxToken>>(emptyList()) }
    val maxLineChars = remember(state, textRevision) { doc.maxLineLength() }
    // 超长行强制自动换行，避免用户关掉自动换行时长行横向滚动
    val effectiveWrap = wrap || maxLineChars > 80
    var scrollbarVisible by remember(state) { mutableStateOf(false) }
    var scrollbarDragging by remember(state) { mutableStateOf(false) }
    val longLineGuard = maxLineChars > 20_000 || doc.length > 4_000_000
    val largeDocGuard = lineCount > 8_000 || doc.length > 800_000
    // 大文件不做全量折叠/高亮扫描：它们依赖整篇文本，是 1 万行以上编辑卡顿的主要来源之一。
    val foldDisabledForScale = lineCount > 8_000 || doc.length > 400_000
    val tokenizeDelay = if (doc.length > 400_000) 120L else 30L
    var foldRegions by remember(state) { mutableStateOf<List<FoldRegion>>(emptyList()) }
    var foldedStarts by remember(state) { mutableStateOf<Set<Int>>(emptySet()) }
    val foldByStart = remember(foldRegions) { foldRegions.associateBy { it.startLine } }

    val gutterDp = if (lineNumbers) {
        val digits = lineCount.coerceAtLeast(1).toString().length
        if (foldDisabledForScale) {
            // 大文件关闭折叠后，行号栏只保留行号宽度，不再预留折叠箭头
            (8f + digits * 5.8f).dp
        } else {
            maxOf(gutterWidth, (18f + digits * 5.8f).dp)
        }
    } else 0.dp
    val gutterPx = with(density) { gutterDp.toPx() }
    val numberPaint = remember(density, lineNumbers) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.RIGHT
            textSize = with(density) { 9.sp.toPx() }
        }
    }
    val selectionColor = SunColors.Accent.copy(alpha = 0.22f)
    val activeLineColor = SunColors.Accent.copy(alpha = 0.06f)
    val cursorColor = SunColors.Accent
    val gutterBg = Color(0xFFF5F5F5)
    val numberNormal = SunColors.TextTertiary.copy(alpha = 0.55f).toArgb()
    val numberActive = SunColors.Accent.toArgb()

    LaunchedEffect(state, plugin, textRevision) {
        foldedStarts = emptySet()
        if (doc.length == 0 || longLineGuard || foldDisabledForScale) {
            foldRegions = emptyList()
            return@LaunchedEffect
        }
        delay(120)
        val text = doc.snapshotText()
        val lineComment = plugin?.lineComment
        val blockStart = plugin?.blockStart
        val blockEnd = plugin?.blockEnd
        val foldStart = plugin?.foldStart
        val foldEnd = plugin?.foldEnd
        val next = withContext(Dispatchers.Default) {
            runCatching {
                computeFoldRegions(text, lineComment, blockStart, blockEnd, foldStart, foldEnd)
            }.getOrDefault(emptyList())
        }
        foldRegions = next
    }
    // 没有折叠时使用逻辑行号，避免为百万行分配显示映射数组
    val displayLines: List<Int>? = if (foldedStarts.isEmpty()) null else remember(lineCount, foldRegions, foldedStarts) {
        val out = ArrayList<Int>(lineCount)
        var i = 0
        while (i < lineCount) {
            out.add(i)
            val region = foldByStart[i]
            if (region != null && i in foldedStarts) i = region.endLine + 1 else i++
        }
        out
    }
    val displayIndexByLine: IntArray? = if (displayLines == null) null else remember(displayLines, lineCount) {
        val arr = IntArray(lineCount) { -1 }
        for (i in displayLines.indices) {
            val line = displayLines[i]
            if (line in arr.indices) arr[line] = i
        }
        arr
    }
    LaunchedEffect(activeLine, foldRegions, foldedStarts) {
        val hiddenBy = foldRegions.firstOrNull {
            it.startLine in foldedStarts && activeLine > it.startLine && activeLine <= it.endLine
        }
        if (hiddenBy != null) foldedStarts = foldedStarts - hiddenBy.startLine
    }
    // 滚动到页首/页尾时通知上层翻页（带“离开边缘”迟滞，避免加载后立即翻页）
    LaunchedEffect(state) {
        var awayFromEdge = false
        var lastEdge = 0
        snapshotFlow {
            val total = displayLines?.size ?: lineCount
            val first = listState.firstVisibleItemIndex
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val atTop = first == 0 && listState.firstVisibleItemScrollOffset == 0
            val atBottom = total > 0 && last == total - 1 && !listState.canScrollForward
            Triple(atTop, atBottom, total)
        }.collect { (atTop, atBottom, total) ->
            if (total <= 1) return@collect
            if (!atTop && !atBottom) {
                awayFromEdge = true
                lastEdge = 0
            } else if (awayFromEdge) {
                val dir = if (atBottom) 1 else -1
                if (lastEdge != dir) {
                    lastEdge = dir
                    awayFromEdge = false
                    onScrollEdge(dir)
                }
            }
        }
    }

    LaunchedEffect(state, toggleFoldRequest) {
        if (toggleFoldRequest <= 0) return@LaunchedEffect
        val line = doc.lineOfOffset(doc.selection.caret)
        val region = foldByStart[line] ?: foldRegions.firstOrNull {
            doc.selection.caret > doc.lineStart(it.startLine) &&
                doc.selection.caret <= doc.lineEnd(it.endLine)
        }
        if (region != null) {
            foldedStarts = if (region.startLine in foldedStarts) {
                foldedStarts - region.startLine
            } else {
                foldedStarts + region.startLine
            }
        }
    }

    // 只对当前可见行（加少量上下文）做语法分词；文档改动或滚动结束后再刷新。
    LaunchedEffect(state, plugin, codeColors, textRevision, foldedStarts) {
        val engine = highlighter
        if (engine == null || longLineGuard || largeDocGuard) {
            syntaxTokens = emptyList()
            return@LaunchedEffect
        }
        snapshotFlow {
            val info = listState.layoutInfo
            val firstPos = info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val lastPos = info.visibleItemsInfo.lastOrNull()?.index ?: firstPos
            val first = displayLines?.getOrNull(firstPos) ?: firstPos
            val last = displayLines?.getOrNull(lastPos) ?: lastPos
            first to last
        }.distinctUntilChanged().collectLatest { (firstLine, lastLine) ->
            delay(tokenizeDelay)
            if (doc.length == 0) {
                syntaxTokens = emptyList()
                return@collectLatest
            }
            val safeFirst = firstLine.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
            val safeLast = lastLine.coerceIn(safeFirst, (doc.lineCount - 1).coerceAtLeast(0))
            val start = doc.lineStart(safeFirst)
            val end = if (safeLast + 1 < doc.lineCount) doc.lineStart(safeLast + 1) else doc.length
            val text = doc.snapshotText()
            val next = withContext(Dispatchers.Default) {
                runCatching {
                    engine.tokenizeViewport(text, start..end, CancellationToken())
                }.getOrNull()
            }
            syntaxTokens = next ?: emptyList()
        }
    }

    var initialScrollDone by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state, lineCount, initialLine) {
        if (!initialScrollDone && lineCount > 0) {
            initialScrollDone = true
            if (initialLine > 0) {
                val target = displayIndexByLine?.getOrElse(initialLine.coerceIn(0, lineCount - 1)) { 0 }
                    ?: initialLine.coerceIn(0, lineCount - 1)
                listState.scrollToItem(target.coerceAtLeast(0))
            }
        }
    }

    val bottomPadding = with(density) { (textStyle.lineHeight * 2).toDp() }
    // 文件底部多留两行操作空间；键盘弹起/视口变矮时把光标行滚到键盘上方。
    LaunchedEffect(state, activeLine, bottomPadding) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .distinctUntilChanged()
            .collectLatest { viewportH ->
                if (viewportH <= 0) return@collectLatest
                val target = (displayIndexByLine?.getOrElse(activeLine.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))) { -1 }
                    ?: activeLine.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0)))
                val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
                val paddingPx = with(density) { bottomPadding.toPx() }
                val visibleBottom = (viewportH - paddingPx).coerceAtLeast(0f)
                if (info == null || info.offset < 0 || info.offset + info.size > visibleBottom) {
                    listState.scrollToItem((target - 2).coerceAtLeast(0))
                }
            }
    }

    // 光标被外部移动（跳转行、查找、撤销）时把对应行滚入视口。
    LaunchedEffect(state, revision) {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isNotEmpty()) {
            val top = visible.first().index
            val bottom = visible.last().index
            val activeDisplay = (displayIndexByLine?.getOrElse(activeLine.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))) { -1 }
                ?: activeLine.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0)))
            if (activeDisplay >= 0 && (activeDisplay < top || activeDisplay > bottom)) {
                listState.scrollToItem(activeDisplay)
            }
        }
    }

    val sampleCharWidth = remember(textStyle, textMeasurer) {
        val latin = runCatching { textMeasurer.measure("M", textStyle).size.width }.getOrDefault(8)
        val wide = runCatching { textMeasurer.measure("中", textStyle).size.width }.getOrDefault(latin)
        maxOf(latin, wide, 1).toFloat()
    }
    val spaceCharWidth = remember(textStyle, textMeasurer) {
        runCatching { textMeasurer.measure(" ", textStyle).size.width }.getOrDefault(8)
            .toFloat().coerceAtLeast(1f)
    }
    var horizontalOffset by remember(state) { mutableFloatStateOf(0f) }
    var selectionDragging by remember(state) { mutableStateOf(false) }
    var insertHandleInfo by remember(state) { mutableStateOf<Pair<Int, Offset>?>(null) }
    var startHandleInfo by remember(state) { mutableStateOf<Pair<Int, Offset>?>(null) }
    var endHandleInfo by remember(state) { mutableStateOf<Pair<Int, Offset>?>(null) }
    val rowLayouts = remember(state) {
        object : LinkedHashMap<Int, TextLayoutResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, TextLayoutResult>?): Boolean =
                size > 512
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val textWidthPx = (viewportWidthPx - gutterPx).coerceAtLeast(1f)
        val maxHorizontal = if (effectiveWrap) 0f else (maxLineChars * sampleCharWidth - textWidthPx).coerceAtLeast(0f)
        fun hitTestFromRow(rowLine: Int, localX: Float, localY: Float): Int? {
            val info = listState.layoutInfo
            val owner = info.visibleItemsInfo.firstOrNull {
                (displayLines?.getOrNull(it.index) ?: it.index) == rowLine
            } ?: return null
            val globalX = localX
            val globalY = owner.offset + localY
            val item = info.visibleItemsInfo.firstOrNull {
                globalY >= it.offset && globalY < it.offset + it.size
            } ?: return null
            val targetLine = displayLines?.getOrNull(item.index) ?: item.index
            val lineLayout = rowLayouts[targetLine] ?: return null
            val x = (globalX - gutterPx + horizontalOffset).coerceAtLeast(0f)
            val y = (globalY - item.offset).coerceIn(
                0f, (lineLayout.size.height.toFloat() - 0.01f).coerceAtLeast(0f)
            )
            val local = runCatching { lineLayout.getOffsetForPosition(Offset(x, y)) }.getOrDefault(0)
            val lineStart = doc.lineStart(targetLine)
            val lineLen = doc.lineLength(targetLine)
            return (lineStart + local.coerceIn(0, lineLen)).coerceIn(0, doc.length)
        }
        LaunchedEffect(maxHorizontal) {
            if (horizontalOffset > maxHorizontal) horizontalOffset = maxHorizontal
        }
        LaunchedEffect(state) {
            var last: Pair<Int, Int>? = null
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .collectLatest { now ->
                    if (last != null && now != last) {
                        scrollbarVisible = true
                        delay(900)
                        scrollbarVisible = false
                    }
                    last = now
                }
        }
        LaunchedEffect(state) {
            var last = horizontalOffset
            snapshotFlow { horizontalOffset }.collectLatest { now ->
                if (now != last) {
                    last = now
                    scrollbarVisible = true
                    delay(900)
                    scrollbarVisible = false
                }
            }
        }
        Box(
            Modifier.fillMaxSize().pointerInput(maxHorizontal) {
                if (maxHorizontal <= 0f) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var horizontal = false
                    var totalX = 0f
                    var totalY = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val delta = change.positionChange()
                        totalX += delta.x
                        totalY += delta.y
                        if (!selectionDragging && !horizontal &&
                            abs(totalX) > viewConfiguration.touchSlop &&
                            abs(totalX) > abs(totalY)
                        ) {
                            horizontal = true
                        }
                        if (horizontal && !selectionDragging) {
                            horizontalOffset = (horizontalOffset - delta.x).coerceIn(0f, maxHorizontal)
                            change.consume()
                        }
                    }
                }
            }
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomPadding)
            ) {
                items(
                    count = displayLines?.size ?: lineCount,
                    key = { displayLines?.get(it) ?: it }
                ) { position ->
                    val line = displayLines?.get(position) ?: position
                    val foldRegion = foldByStart[line]
                    VirtualLineRow(
                        state = state,
                        line = line,
                        revision = revision,
                        textRevision = textRevision,
                        activeLine = activeLine,
                        textStyle = textStyle,
                        textMeasurer = textMeasurer,
                        lineNumbers = lineNumbers,
                        wrap = effectiveWrap,
                        gutterPx = gutterPx,
                        gutterWidthDp = gutterWidth,
                        textWidthPx = textWidthPx.toInt().coerceAtLeast(1),
                        numberPaint = numberPaint,
                        numberNormal = numberNormal,
                        numberActive = numberActive,
                        gutterBg = gutterBg,
                        selectionColor = selectionColor,
                        activeLineColor = activeLineColor,
                        cursorColor = cursorColor,
                        plugin = plugin,
                        syntaxTokens = syntaxTokens,
                        syntaxFallback = syntaxFallback,
                        lineNumberOffset = lineNumberOffset,
                        searchMatches = searchMatches,
                        showCursor = true,
                        horizontalOffset = horizontalOffset,
                        charWidthPx = spaceCharWidth,
                        foldStart = foldRegion != null,
                        foldCollapsed = foldRegion != null && line in foldedStarts,
                        onToggleFold = {
                            foldedStarts = if (line in foldedStarts) foldedStarts - line else foldedStarts + line
                        },
                        onTapOffset = { offset ->
                            val sel = state.document.selection
                            if (!sel.collapsed && offset in sel.start..sel.end) {
                                // 点选区内部不取消选区，保留复制/粘贴菜单
                                onTapInsideSelection()
                            } else {
                                onContentTap()
                                state.setSelection(offset, offset)
                                focusRequestTick++
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        },
                        onLongPressOffset = { offset ->
                            focusRequestTick++
                            focusRequester.requestFocus()
                            keyboardController?.show()
                            onLongPressOffset(offset)
                        },
                        onDragSelectOffset = onDragSelectOffset,
                        onHandleDragStart = { kind ->
                            focusRequestTick++
                            focusRequester.requestFocus()
                            keyboardController?.show()
                            onHandleDragStart(kind)
                        },
                        onInsertHandleAnchor = { lineNo, point -> insertHandleInfo = lineNo to point },
                        onStartHandleAnchor = { lineNo, point -> startHandleInfo = lineNo to point },
                        onEndHandleAnchor = { lineNo, point -> endHandleInfo = lineNo to point },
                        onHandleDrag = onHandleDrag,
                        onHandleDragEnd = onHandleDragEnd,
                        hitTestFromRow = { rowLine, x, y -> hitTestFromRow(rowLine, x, y) },
                        onSelectionGesture = { dragging ->
                            selectionDragging = dragging
                            if (!dragging) {
                                focusRequestTick++
                                focusRequester.requestFocus()
                                keyboardController?.show()
                            }
                        },
                        onLayoutReady = { rowLine, l -> rowLayouts[rowLine] = l },
                        onCursorAnchor = onCursorAnchor,
                        rowOffsetYProvider = { rowLine ->
                            listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                (displayLines?.getOrNull(it.index) ?: it.index) == rowLine
                            }?.offset ?: 0
                        }
                    )
                }
            }
            val showScrollbars = scrollbarVisible || scrollbarDragging
            if (showScrollbars && (displayLines?.size ?: lineCount) > 1) {
                VirtualVerticalScrollbar(
                    listState = listState,
                    onDragging = { scrollbarDragging = it },
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(12.dp)
                        .padding(top = 4.dp, bottom = 4.dp)
                )
            }
            if (showScrollbars && !effectiveWrap && maxHorizontal > 0f) {
                VirtualHorizontalScrollbar(
                    offset = horizontalOffset,
                    maxOffset = maxHorizontal,
                    onDelta = { delta ->
                        horizontalOffset = (horizontalOffset + delta).coerceIn(0f, maxHorizontal)
                    },
                    onDragging = { scrollbarDragging = it },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(12.dp)
                        .padding(start = if (lineNumbers) 50.dp else 0.dp, end = 10.dp)
                )
            }
            // 顶层绘制蓝色水滴手柄，允许显示在字体下方而不是被当前行裁剪
            val handleSelection = doc.selection
            val handleStartLine = doc.lineOfOffset(handleSelection.start)
            val handleEndLine = doc.lineOfOffset(handleSelection.end)
            val handleCaretLine = doc.lineOfOffset(handleSelection.caret)
            Canvas(Modifier.matchParentSize()) {
                fun drawDrop(center: Offset) {
                    val radius = 5.5.dp.toPx()
                    val tip = Offset(center.x, center.y - 5.dp.toPx())
                    val drop = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(center.x - radius * 0.70f, center.y - radius * 0.35f)
                        lineTo(center.x + radius * 0.70f, center.y - radius * 0.35f)
                        close()
                    }
                    drawPath(drop, EditorHandleColor)
                    drawCircle(EditorHandleColor, radius = radius, center = center)
                }
                if (handleSelection.collapsed) {
                    insertHandleInfo?.takeIf { it.first == handleCaretLine }?.second?.let { drawDrop(it) }
                } else {
                    startHandleInfo?.takeIf { it.first == handleStartLine }?.second?.let { drawDrop(it) }
                    endHandleInfo?.takeIf { it.first == handleEndLine }?.second?.let { drawDrop(it) }
                }
            }
            HiddenEditorInput(state, focusRequester) { inputFocused = it }
        }
    }
}

@Composable
private fun VirtualVerticalScrollbar(
    listState: LazyListState,
    onDragging: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = { onDragging(true) },
            onDragEnd = { onDragging(false) },
            onDragCancel = { onDragging(false) }
        ) { change, drag ->
            change.consume()
            val info = listState.layoutInfo
            val total = info.totalItemsCount.coerceAtLeast(1)
            val avg = info.visibleItemsInfo.map { it.size }.average().let {
                if (it.isNaN() || it <= 0.0) 1f else it.toFloat()
            }
            listState.dispatchRawDelta(drag / size.height.coerceAtLeast(1) * (total * avg))
        }
    }) {
        val info = listState.layoutInfo
        val total = info.totalItemsCount
        if (total <= 1) return@Canvas
        val first = info.visibleItemsInfo.firstOrNull()?.index ?: 0
        val visible = info.visibleItemsInfo.size.coerceAtLeast(1)
        val thumbH = 28.dp.toPx().coerceAtMost(size.height)
        val maxFirst = (total - visible).coerceAtLeast(1)
        val y = (size.height - thumbH) * (first / maxFirst.toFloat()).coerceIn(0f, 1f)
        drawRoundRect(
            color = Color(0x22000000),
            topLeft = Offset(0f, 0f),
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = Color(0x88000000),
            topLeft = Offset(1.dp.toPx(), y + 1.dp.toPx()),
            size = Size((size.width - 2.dp.toPx()).coerceAtLeast(1f), (thumbH - 2.dp.toPx()).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
    }
}

@Composable
private fun VirtualHorizontalScrollbar(
    offset: Float,
    maxOffset: Float,
    onDelta: (Float) -> Unit,
    onDragging: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.pointerInput(maxOffset) {
        detectHorizontalDragGestures(
            onDragStart = { onDragging(true) },
            onDragEnd = { onDragging(false) },
            onDragCancel = { onDragging(false) }
        ) { change, drag ->
            change.consume()
            onDelta(drag / size.width.coerceAtLeast(1) * maxOffset)
        }
    }) {
        if (maxOffset <= 0f) return@Canvas
        val fraction = (offset / maxOffset).coerceIn(0f, 1f)
        val thumbW = 28.dp.toPx().coerceAtMost(size.width)
        val x = (size.width - thumbW) * fraction
        drawRoundRect(
            color = Color(0x22000000),
            topLeft = Offset(0f, 0f),
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = Color(0x88000000),
            topLeft = Offset(x + 1.dp.toPx(), 1.dp.toPx()),
            size = Size((thumbW - 2.dp.toPx()).coerceAtLeast(1f), (size.height - 2.dp.toPx()).coerceAtLeast(1f)),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
    }
}

@Composable
private fun VirtualLineRow(
    state: VirtualEditorState,
    line: Int,
    revision: Long,
    textRevision: Long,
    activeLine: Int,
    textStyle: TextStyle,
    textMeasurer: TextMeasurer,
    lineNumbers: Boolean,
    wrap: Boolean,
    gutterPx: Float,
    gutterWidthDp: Dp,
    textWidthPx: Int,
    numberPaint: Paint,
    numberNormal: Int,
    numberActive: Int,
    gutterBg: Color,
    selectionColor: Color,
    activeLineColor: Color,
    cursorColor: Color,
    plugin: SyntaxPlugin?,
    syntaxTokens: List<SyntaxToken>,
    syntaxFallback: Map<String, Color>,
    lineNumberOffset: Int,
    searchMatches: List<IntRange>,
    showCursor: Boolean,
    horizontalOffset: Float,
    charWidthPx: Float,
    foldStart: Boolean,
    foldCollapsed: Boolean,
    onToggleFold: () -> Unit,
    onTapOffset: (Int) -> Unit,
    onLongPressOffset: (Int) -> Unit,
    onDragSelectOffset: (Int) -> Unit,
    onHandleDragStart: (Int) -> Unit,
    onHandleDrag: (Int) -> Unit,
    onHandleDragEnd: () -> Unit,
    onInsertHandleAnchor: (Int, Offset) -> Unit,
    onStartHandleAnchor: (Int, Offset) -> Unit,
    onEndHandleAnchor: (Int, Offset) -> Unit,
    hitTestFromRow: (Int, Float, Float) -> Int?,
    onSelectionGesture: (Boolean) -> Unit,
    onLayoutReady: (Int, TextLayoutResult) -> Unit,
    onCursorAnchor: (Offset) -> Unit,
    rowOffsetYProvider: (Int) -> Int
) {
    val doc = state.document
    val lineStart = remember(state, textRevision, line) { doc.lineStart(line) }
    val lineText = remember(state, textRevision, line) { doc.lineText(line) }
    val actualLineLength = lineText.length
    val lineTextLen = if (actualLineLength > MAX_LAYOUT_CHARS) MAX_LAYOUT_CHARS else actualLineLength
    val displayText = if (lineText.isEmpty()) " " else if (actualLineLength > MAX_LAYOUT_CHARS) lineText.take(MAX_LAYOUT_CHARS) else lineText
    val annotatedLine = remember(state, textRevision, line, lineText, syntaxTokens, plugin, syntaxFallback) {
        if (plugin == null || syntaxTokens.isEmpty()) {
            AnnotatedString(displayText)
        } else {
            buildAnnotatedString {
                append(displayText)
                val lineEnd = lineStart + lineTextLen
                // syntaxTokens 按 start 排序；先跳过结束位置还在本行之前的前缀。
                var lo = 0
                var hi = syntaxTokens.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (syntaxTokens[mid].end <= lineStart) lo = mid + 1 else hi = mid
                }
                var i = lo
                while (i < syntaxTokens.size) {
                    val token = syntaxTokens[i]
                    if (token.start >= lineEnd) break
                    if (token.end > lineStart) {
                        val a = max(token.start, lineStart) - lineStart
                        val b = min(token.end, lineEnd) - lineStart
                        if (a < b) addStyle(styleFor(plugin, syntaxFallback, token.scope), a, b)
                    }
                    i++
                }
            }
        }
    }
    val leadingWhitespace = remember(state, textRevision, line, lineText) {
        var e = 0
        while (e < lineText.length && (lineText[e] == ' ' || lineText[e] == '\t')) e++
        lineText.substring(0, e)
    }
    val indentDensity = LocalDensity.current
    val leadingIndentPx = remember(state, textRevision, line, textStyle, leadingWhitespace) {
        if (leadingWhitespace.isEmpty()) 0f else runCatching {
            textMeasurer.measure(
                text = AnnotatedString(leadingWhitespace),
                style = textStyle,
                softWrap = false,
                maxLines = 1
            ).size.width.toFloat()
        }.getOrDefault(0f)
    }
    val restIndent = with(indentDensity) { leadingIndentPx.toSp() }
    val rowText = if (wrap && leadingIndentPx > 0f) {
        buildAnnotatedString {
            append(annotatedLine)
            addStyle(
                ParagraphStyle(
                    textIndent = TextIndent(firstLine = 0.sp, restLine = restIndent)
                ),
                0,
                annotatedLine.length
            )
        }
    } else annotatedLine
    val constraints = if (wrap) Constraints(maxWidth = textWidthPx) else Constraints(maxWidth = Constraints.Infinity)
    val layout = remember(state, textRevision, line, textStyle, textWidthPx, wrap, annotatedLine, leadingIndentPx) {
        runCatching {
            textMeasurer.measure(
                text = rowText,
                style = textStyle,
                overflow = TextOverflow.Clip,
                softWrap = wrap,
                maxLines = Int.MAX_VALUE,
                constraints = constraints
            )
        }.getOrNull()
    }
    val density = LocalDensity.current
    val heightDp = with(density) { (layout?.size?.height ?: 0).toDp() }
    val foldArrowColor = SunColors.TextTertiary
    val guideColor = if (line == activeLine) SunColors.Accent.copy(alpha = 0.50f)
        else SunColors.TextTertiary.copy(alpha = 0.34f)
    val rowDensity = LocalDensity.current
    val handlePadPx = with(rowDensity) { 6.dp.toPx() }
    val handleRadiusPx = with(rowDensity) { 18.dp.toPx() }
    val rowSelection = state.document.selection
    fun handleCenterFor(pos: Int): Offset? {
        val l = layout ?: return null
        if (pos !in lineStart..(lineStart + actualLineLength)) return null
        val local = (pos - lineStart).coerceIn(0, lineTextLen)
        val rect = runCatching { l.getCursorRect(local) }.getOrNull() ?: return null
        val cx = gutterPx - horizontalOffset + rect.left
        return Offset(cx, rect.bottom + handlePadPx)
    }
    val startHandleCenter = if (!rowSelection.collapsed) handleCenterFor(rowSelection.start) else null
    val endHandleCenter = if (!rowSelection.collapsed) handleCenterFor(rowSelection.end) else null
    val insertHandleCenter = if (rowSelection.collapsed) handleCenterFor(rowSelection.caret) else null
    val liveStartHandle by rememberUpdatedState(startHandleCenter)
    val liveEndHandle by rememberUpdatedState(endHandleCenter)
    val liveInsertHandle by rememberUpdatedState(insertHandleCenter)
    val liveHandleRadius by rememberUpdatedState(handleRadiusPx)
    val liveOnHandleDragStart by rememberUpdatedState(onHandleDragStart)
    val liveOnHandleDrag by rememberUpdatedState(onHandleDrag)
    val liveOnHandleDragEnd by rememberUpdatedState(onHandleDragEnd)
    val liveOnInsertHandleAnchor by rememberUpdatedState(onInsertHandleAnchor)
    val liveOnStartHandleAnchor by rememberUpdatedState(onStartHandleAnchor)
    val liveOnEndHandleAnchor by rememberUpdatedState(onEndHandleAnchor)
    val numberColor = if (line == activeLine) SunColors.Accent else SunColors.TextTertiary.copy(alpha = 0.55f)
    val numberStyle = textStyle.copy(
        color = numberColor,
        fontSize = 9.sp,
        lineHeight = (9 * 1.55f).sp
    )
    val numberLayout = remember(line, lineNumberOffset, numberStyle) {
        runCatching {
            textMeasurer.measure(
                text = AnnotatedString((line + 1 + lineNumberOffset).toString()),
                style = numberStyle,
                softWrap = false,
                maxLines = 1
            )
        }.getOrNull()
    }
    val liveLayout by rememberUpdatedState(layout)
    val liveLineStart by rememberUpdatedState(lineStart)
    val liveGutterPx by rememberUpdatedState(gutterPx)
    val liveHorizontalOffset by rememberUpdatedState(horizontalOffset)
    val liveFoldStart by rememberUpdatedState(foldStart)
    val liveOnToggleFold by rememberUpdatedState(onToggleFold)
    val liveOnTap by rememberUpdatedState(onTapOffset)
    val liveOnLongPress by rememberUpdatedState(onLongPressOffset)
    val liveOnDragSelect by rememberUpdatedState(onDragSelectOffset)
    val liveHitTest by rememberUpdatedState(hitTestFromRow)
    val liveOnSelectionGesture by rememberUpdatedState(onSelectionGesture)
    val liveOnLayoutReady by rememberUpdatedState(onLayoutReady)
    val liveOnCursorAnchor by rememberUpdatedState(onCursorAnchor)
    val liveRowOffsetYProvider by rememberUpdatedState(rowOffsetYProvider)
    val liveLineTextLen by rememberUpdatedState(lineTextLen)
    layout?.let { l ->
        androidx.compose.runtime.SideEffect {
            liveOnLayoutReady(line, l)
            val sel = state.document.selection
            val lineEnd = liveLineStart + liveLineTextLen
            if (sel.caret in liveLineStart..lineEnd) {
                val local = (sel.caret - liveLineStart).coerceIn(0, liveLineTextLen)
                val rect = runCatching { l.getCursorRect(local) }.getOrNull()
                if (rect != null) {
                    liveOnCursorAnchor(
                        Offset(
                            liveGutterPx - liveHorizontalOffset + rect.left,
                            liveRowOffsetYProvider(line) + rect.top
                        )
                    )
                }
            }
            fun handlePoint(pos: Int): Offset? {
                if (pos !in liveLineStart..(liveLineStart + actualLineLength)) return null
                val local = (pos - liveLineStart).coerceIn(0, liveLineTextLen)
                val rect = runCatching { l.getCursorRect(local) }.getOrNull() ?: return null
                return Offset(
                    liveGutterPx - liveHorizontalOffset + rect.left,
                    liveRowOffsetYProvider(line) + rect.bottom + handlePadPx
                )
            }
            if (sel.collapsed) {
                handlePoint(sel.caret)?.let { liveOnInsertHandleAnchor(line, it) }
            } else {
                handlePoint(sel.start)?.let { liveOnStartHandleAnchor(line, it) }
                handlePoint(sel.end)?.let { liveOnEndHandleAnchor(line, it) }
            }
        }
    }

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(if (heightDp > 0.dp) heightDp else with(density) { 22.sp.toDp() })
            .pointerInput(Unit) {
                fun offsetAt(pos: Offset): Int? {
                    val l = liveLayout ?: return null
                    val x = (pos.x - liveGutterPx + liveHorizontalOffset).coerceAtLeast(0f)
                    val y = pos.y.coerceIn(0f, (l.size.height.toFloat() - 0.01f).coerceAtLeast(0f))
                    val local = runCatching { l.getOffsetForPosition(Offset(x, y)) }.getOrDefault(0)
                    return (liveLineStart + local.coerceIn(0, liveLineTextLen)).coerceAtLeast(0)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val handle = run {
                        val sel = state.document.selection
                        val radius = liveHandleRadius
                        if (sel.collapsed) {
                            val ic = liveInsertHandle
                            if (ic != null && (down.position - ic).getDistance() <= radius) 2 else null
                        } else {
                            val sc = liveStartHandle
                            val ec = liveEndHandle
                            when {
                                sc != null && (down.position - sc).getDistance() <= radius -> 0
                                ec != null && (down.position - ec).getDistance() <= radius -> 1
                                else -> null
                            }
                        }
                    }
                    if (handle != null) {
                        liveOnHandleDragStart(handle)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            liveHitTest(line, change.position.x, change.position.y)?.let { liveOnHandleDrag(it) }
                            change.consume()
                        }
                        liveOnHandleDragEnd()
                        return@awaitEachGesture
                    }
                    var canceled = false
                    var upSeen = false
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: return@withTimeoutOrNull
                            if (!change.pressed) {
                                upSeen = true
                                return@withTimeoutOrNull
                            }
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (dx * dx + dy * dy >
                                viewConfiguration.touchSlop * viewConfiguration.touchSlop
                            ) {
                                canceled = true
                                return@withTimeoutOrNull
                            }
                        }
                    }
                    if (canceled) return@awaitEachGesture
                    if (upSeen) {
                        if (liveFoldStart && lineNumbers && down.position.x < liveGutterPx) {
                            liveOnToggleFold()
                        } else {
                            offsetAt(down.position)?.let { liveOnTap(it) }
                        }
                        return@awaitEachGesture
                    }
                    // 长按：先选词，再允许继续拖动跨行扩展选区。
                    offsetAt(down.position)?.let { liveOnLongPress(it) }
                    liveOnSelectionGesture(true)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        liveHitTest(line, change.position.x, change.position.y)?.let { liveOnDragSelect(it) }
                        change.consume()
                    }
                    liveOnSelectionGesture(false)
                }
            }
    ) {
        // 活动行和行号栏背景
        if (line == activeLine) {
            drawRect(activeLineColor, Offset(0f, 0f), Size(size.width, size.height))
        }
        if (lineNumbers && gutterPx > 0f) {
            drawRect(gutterBg, Offset(0f, 0f), Size(gutterPx, size.height))
        }
        val l = layout ?: return@Canvas
        val docNow = state.document
        val selection = docNow.selection
        val lineEnd = lineStart + actualLineLength
        val lineNlEnd = if (line + 1 < docNow.lineCount) docNow.lineStart(line + 1) else docNow.length
        val textOriginX = gutterPx - horizontalOffset
        // 缩进参考线：每 4 个空格/制表符一条淡竖线
        var indentWidth = 0
        var indentEnd = 0
        while (indentEnd < lineText.length && (lineText[indentEnd] == ' ' || lineText[indentEnd] == '\t')) {
            indentWidth += if (lineText[indentEnd] == '\t') 4 else 1
            indentEnd++
        }
        // 结构线只覆盖首行高度，折行后的续行不再穿过文字
        val firstLineBottom = runCatching { l.getLineBottom(0) }.getOrDefault(size.height)
            .coerceIn(1f, size.height)
        // 参考线 X 使用真实文本布局坐标（换行/Tab/混合字体下也不会按空格宽猜偏）
        var cols = 0
        var charIndex = 0
        var nextGuide = 4
        val leading = minOf(indentEnd, lineTextLen)
        while (charIndex < leading && nextGuide <= indentWidth) {
            cols += if (lineText[charIndex] == '\t') 4 else 1
            charIndex++
            while (nextGuide <= cols && nextGuide <= indentWidth) {
                val gx = textOriginX + runCatching { l.getHorizontalPosition(charIndex, true) }.getOrDefault(charIndex * charWidthPx)
                if (gx >= gutterPx && gx <= size.width) {
                    drawRect(guideColor, Offset(gx, 0f), Size(1.dp.toPx().coerceAtLeast(1f), firstLineBottom))
                }
                nextGuide += 4
            }
        }

        clipRect(left = gutterPx, top = 0f, right = size.width, bottom = size.height) {
            // 选区：只画落在本行文本范围内的部分；空行/换行选区用一小块矩形提示。
            if (!selection.collapsed) {
                val visStart = max(selection.start, lineStart)
                val visEnd = min(selection.end, lineNlEnd)
                if (visStart < visEnd) {
                    val a = (visStart - lineStart).coerceIn(0, lineTextLen)
                    val b = (visEnd - lineStart).coerceIn(0, lineTextLen)
                    if (a < b) {
                        val path = runCatching { l.getPathForRange(a, b) }.getOrNull()
                        if (path != null) {
                            translate(left = textOriginX, top = 0f) {
                                drawPath(path, selectionColor)
                            }
                        }
                    } else {
                        val x = textOriginX + runCatching { l.getHorizontalPosition(a, true) }.getOrDefault(0f)
                        drawRect(selectionColor, Offset(x, 0f), Size(8.dp.toPx(), size.height))
                    }
                }
            }

            // 所有查找匹配统一底色（当前页）
            if (searchMatches.isNotEmpty()) {
                for (range in searchMatches) {
                    if (range.last < lineStart || range.first > lineEnd) continue
                    val a = (max(range.first, lineStart) - lineStart).coerceIn(0, lineTextLen)
                    val b = (min(range.last + 1, lineEnd) - lineStart).coerceIn(0, lineTextLen)
                    if (a < b) {
                        val path = runCatching { l.getPathForRange(a, b) }.getOrNull()
                        if (path != null) {
                            translate(left = textOriginX, top = 0f) {
                                drawPath(path, SearchMatchColor)
                            }
                        }
                    }
                }
            }

            // 文本本体
            drawText(l, topLeft = Offset(textOriginX, 0f))

            // 光标始终显示（包括选区存在时），方便长按后继续移动位置
            if (showCursor && selection.caret in lineStart..lineEnd) {
                val local = (selection.caret - lineStart).coerceIn(0, lineTextLen)
                val rect = runCatching { l.getCursorRect(local) }.getOrNull()
                if (rect != null) {
                    drawRect(
                        cursorColor,
                        Offset(textOriginX + rect.left, rect.top),
                        Size(1.5.dp.toPx(), rect.height.coerceAtLeast(1f))
                    )
                }
            }
        }
        // 行号与正文使用同一套 TextLayoutResult 顶部对齐，避免不同字体基线估算出上下偏移
        if (lineNumbers && gutterPx > 0f) {
            val number = numberLayout
            val baseline = l.firstBaseline
            if (foldStart) {
                val midY = baseline - 4.dp.toPx()
                val leftX = 6.dp.toPx()
                val rightX = 13.dp.toPx()
                val arrow = Path().apply {
                    if (foldCollapsed) {
                        moveTo(leftX, midY - 4.dp.toPx())
                        lineTo(leftX, midY + 4.dp.toPx())
                        lineTo(rightX, midY)
                    } else {
                        moveTo(leftX, midY - 3.dp.toPx())
                        lineTo(rightX, midY - 3.dp.toPx())
                        lineTo((leftX + rightX) / 2f, midY + 4.dp.toPx())
                    }
                    close()
                }
                drawPath(arrow, if (line == activeLine) cursorColor else foldArrowColor)
            }
            if (number != null) {
                val numberX = gutterPx - 7.dp.toPx() - number.size.width
                // firstBaseline 使用正文布局的精确基线；再把行号自身基线对齐到它
                drawText(number, topLeft = Offset(numberX, baseline - number.firstBaseline))
            } else {
                numberPaint.color = if (line == activeLine) numberActive else numberNormal
                drawContext.canvas.nativeCanvas.drawText(
                    (line + 1).toString(),
                    gutterPx - 7.dp.toPx(),
                    baseline,
                    numberPaint
                )
            }
        }
    }
}
