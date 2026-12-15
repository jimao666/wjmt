package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.Intent
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import android.content.ClipboardManager
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Visibility
import android.widget.Toast
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.Revision
import com.suibian.sunfile.ui.components.CircularReveal
import com.suibian.sunfile.ui.components.DrawCheck
import com.suibian.sunfile.ui.editor.*
import com.suibian.sunfile.ui.theme.*
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.vm.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val AUTO_GROW_LIMIT = 256_000L
private const val GIANT_LINE_LIMIT = 8_000
private const val AUTO_DISPLAY_LIMIT = 8_000_000
private const val MANUAL_DISPLAY_LIMIT = 16_000_000
private const val PAGE_MODE_THRESHOLD = 1_000_000
private const val PAGE_LINES = 500
private const val PAGE_MAX_CHARS = 100_000
private const val BINARY_SNIFF_BYTES = 8_192

/** 粗略判断是否二进制文件：含 NUL 或不可打印字节比例过高 */
private fun looksLikeBinary(file: File): Boolean = runCatching {
    if (file.length() == 0L) return@runCatching false
    file.inputStream().use { ins ->
        val buf = ByteArray(BINARY_SNIFF_BYTES)
        val n = ins.read(buf)
        if (n <= 0) return@runCatching false
        var suspicious = 0
        for (i in 0 until n) {
            val b = buf[i]
            if (b == 0.toByte()) return@runCatching true
            if (b < 9 || b in 14..31) suspicious++
        }
        suspicious * 100 > n * 30
    }
}.getOrDefault(false)

private class LineInfo(val offsets: IntArray, val maxLine: Int)

private fun lineIndexOf(text: String, offset: Int): Int {
    var line = 1
    var i = 0
    val end = offset.coerceIn(0, text.length)
    while (i < end) { if (text[i] == '\n') line++; i++ }
    return line
}

private fun lineEndOffset(text: String, line: Int): Int {
    val start = offsetOfLine(text, line)
    val idx = text.indexOf('\n', start)
    return if (idx < 0) text.length else idx
}

private fun offsetOfLine(text: String, line: Int): Int {
    if (line <= 1) return 0
    var current = 1
    var i = 0
    while (i < text.length) {
        if (text[i] == '\n') {
            current++
            if (current == line) return i + 1
        }
        i++
    }
    return text.length
}

private fun commentPrefix(lang: Lang): String = when (lang) {
    Lang.PYTHON, Lang.SHELL, Lang.YAML, Lang.PROPERTIES, Lang.INI, Lang.RUBY, Lang.DOCKER -> "# "
    Lang.SQL, Lang.LUA -> "-- "
    Lang.HTML, Lang.XML, Lang.MARKDOWN, Lang.JSON, Lang.CSS -> ""
    else -> "// "
}

private fun toggleComment(text: String, fromLine: Int, toLine: Int, prefix: String): Pair<String, IntRange>? {
    if (prefix.isBlank()) return null
    val lines = text.split('\n').toMutableList()
    if (lines.isEmpty()) return null
    val a = (fromLine - 1).coerceIn(0, lines.lastIndex)
    val b = (toLine - 1).coerceIn(0, lines.lastIndex)
    val token = prefix.trimEnd()
    val targets = (a..b).filter { lines[it].isNotBlank() }
    if (targets.isEmpty()) return null
    val commented = targets.all { lines[it].trimStart().startsWith(token) }
    for (i in a..b) {
        if (lines[i].isBlank()) continue
        lines[i] = if (commented) {
            val idx = lines[i].indexOf(token)
            if (idx < 0) lines[i] else {
                val removed = lines[i].removeRange(idx, idx + token.length)
                if (removed.getOrNull(idx) == ' ') removed.removeRange(idx, idx + 1) else removed
            }
        } else {
            val indent = lines[i].takeWhile { it == ' ' || it == '\t' }
            indent + prefix + lines[i].removePrefix(indent)
        }
    }
    val newText = lines.joinToString("\n")
    val start = offsetOfLine(newText, a + 1)
    val end = lineEndOffset(newText, b + 1)
    return newText to (start until maxOf(start + 1, end))
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val KeepViewportResponder = object : BringIntoViewResponder {
    override fun calculateRectForParent(rect: androidx.compose.ui.geometry.Rect) = rect
    override suspend fun bringChildIntoView(calculatedRect: () -> androidx.compose.ui.geometry.Rect?) {}
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun EditorOverlay(
    file: File,
    origin: Offset,
    initialLine: Int = 0,
    vm: EditorViewModel,
    prefs: AppPrefs,
    onEditorPrefs: (Int?, Boolean?, Boolean?, Boolean?) -> Unit,
    onOpenHex: (File) -> Unit,
    onCompareRevision: (File, File) -> Unit = { _, _ -> },
    onClose: () -> Unit
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        vm.toast.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    var visible by remember { mutableStateOf(false) }
    val palette = SunColors
    val codeColors = remember(palette) { CodeColors.of(palette) }

    var value by remember(file) { mutableStateOf(TextFieldValue("")) }
    var fontSize by remember(file) { mutableIntStateOf(prefs.editorFontSize) }
    val liveFontSize by rememberUpdatedState(fontSize)
    var zoomPreview by remember { mutableFloatStateOf(1f) }
    var wrap by remember(file) { mutableStateOf(prefs.editorWrap) }
    var lineNumbers by remember(file) { mutableStateOf(prefs.editorLineNumbers) }
    var giantToastShown by remember(file) { mutableStateOf(false) }
    var limitToastShown by remember(file) { mutableStateOf(false) }
    var manualLimitToastShown by remember(file) { mutableStateOf(false) }
    // 分页模式：大文件按页渲染（500 行 / 100K 字符），全文保存在 StringBuilder
    var pagedMode by remember(file) { mutableStateOf(false) }
    val fullSb = remember(file) { StringBuilder() }
    var pageStart by remember(file) { mutableIntStateOf(0) }
    var fullVersion by remember(file) { mutableIntStateOf(0) }
    var editedDirty by remember(file) { mutableStateOf(false) }
    var pendingPageTarget by remember(file) { mutableIntStateOf(-1) }
    var truncAction by remember(file) { mutableStateOf<(() -> Unit)?>(null) }
    var binaryFile by remember(file) { mutableStateOf<Boolean?>(null) }
    var indentGuides by remember(file) { mutableStateOf(true) }
    var showSymbolBar by remember(file) { mutableStateOf(true) }
    var batchOpOpen by remember { mutableStateOf(false) }
    var bookmarks by remember(file) { mutableStateOf(setOf<Int>()) }
    var compDrag by remember(file) { mutableFloatStateOf(0f) }
    var lineInfo by remember(file) { mutableStateOf(LineInfo(intArrayOf(0), 0)) }
    LaunchedEffect(value.text, fullVersion) {
        val paged = pagedMode
        if ((paged && fullSb.length > 60_000) || (!paged && value.text.length > 60_000)) delay(250)
        val computed = withContext(Dispatchers.Default) {
            fun scan(seq: CharSequence, len: Int): LineInfo {
                val offsets = IntArray(1 + seq.count { it == '\n' })
                var n = 1
                var longest = 0
                var cur = 0
                for (i in 0 until len) {
                    val c = seq[i]
                    if (c == '\n') { if (cur > longest) longest = cur; cur = 0; offsets[n++] = i + 1 } else cur++
                }
                if (cur > longest) longest = cur
                return LineInfo(offsets, longest)
            }
            if (paged) scan(fullSb, fullSb.length) else scan(value.text, value.text.length)
        }
        lineInfo = computed
        if (computed.maxLine > GIANT_LINE_LIMIT && !giantToastShown) {
            giantToastShown = true
            Toast.makeText(context, "检测到超长行，已自动换行以保证流畅", Toast.LENGTH_SHORT).show()
        }
    }
    val lineStarts = lineInfo.offsets
    val totalLines = lineStarts.size
    val caret = pageStart + value.selection.end
    val caretLine = lineStarts.binarySearch(caret).let { if (it < 0) -it - 1 else it + 1 }
    val caretColumn = caret - lineStarts[caretLine - 1] + 1
    fun lineOfOffset(off: Int): Int {
        val arr = lineStarts
        var lo = 0; var hi = arr.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (arr[mid] <= off) lo = mid else hi = mid - 1 }
        return lo + 1
    }
    val pageStartLine = lineOfOffset(pageStart)
    var layout by remember(file) { mutableStateOf<TextLayoutResult?>(null) }
    var reveal by remember(file) { mutableStateOf<Int?>(null) }
    var initialPending by remember(file, initialLine) { mutableStateOf(true) }
    var preferredMatch by remember(file) { mutableStateOf<Int?>(null) }
    
    var showFind by remember { mutableStateOf(false) }
    var replaceOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    
    var menuOpen by remember { mutableStateOf(false) }
    var gotoOpen by remember { mutableStateOf(false) }
    var saveAsOpen by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var commandOpen by remember { mutableStateOf(false) }
    var pluginInfo by remember { mutableStateOf(false) }
    var exitConfirm by remember { mutableStateOf(false) }
    var lineAnchor by remember { mutableIntStateOf(-1) }
    var previewOpen by remember { mutableStateOf(false) }
    var encodingMenu by remember { mutableStateOf(false) }

    var showFloatMenu by remember(file) { mutableStateOf(false) }
    val toolbar = remember(file) {
        object : TextToolbar {
            override val status: TextToolbarStatus
                get() = if (showFloatMenu) TextToolbarStatus.Shown else TextToolbarStatus.Hidden
            override fun hide() { showFloatMenu = false }
            override fun showMenu(
                rect: androidx.compose.ui.geometry.Rect,
                onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?
            ) { showFloatMenu = true }
        }
    }

    var burstKey by remember { mutableIntStateOf(0) }
    var completion by remember { mutableStateOf<CompletionResult?>(null) }
    var completionIndex by remember { mutableIntStateOf(0) }
    var snippetStops by remember { mutableStateOf<List<IntRange>>(emptyList()) }
    var snippetIndex by remember { mutableIntStateOf(0) }
    var zoomAnchor by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager

    LaunchedEffect(value.selection) {
        if (value.selection.collapsed) showFloatMenu = false
    }

    // Record edits only, never cursor moves, load events or VM echoes.
    val undo = remember(file) { mutableStateListOf<EditorDelta>() }
    val redo = remember(file) { mutableStateListOf<EditorDelta>() }

    fun editedLen(): Int = if (pagedMode) fullSb.length else value.text.length
    fun editedFullString(): String = if (pagedMode) fullSb.toString() else value.text
    fun syncFull() { if (pagedMode) vm.updateText(fullSb.toString()) }

    fun sbIndexOf(q: String, from: Int): Int {
        var i = from.coerceAtLeast(0)
        val n = fullSb.length
        val ql = q.length
        while (i + ql <= n) {
            if (fullSb.regionMatches(i, q, 0, ql, ignoreCase = true)) return i
            i++
        }
        return -1
    }

    /** 载入包含 targetFullOffset 的页（500 行 / 100K 字符封顶），光标落在目标处 */
    fun loadPage(targetFullOffset: Int) {
        if (!pagedMode) return
        val len = fullSb.length
        val target = targetFullOffset.coerceIn(0, len)
        val line = lineOfOffset(target)
        val startLine = ((line - 1) / PAGE_LINES) * PAGE_LINES + 1
        val s = if (startLine - 1 < lineStarts.size) lineStarts[startLine - 1] else 0
        val endLine = min(lineStarts.size, startLine - 1 + PAGE_LINES)
        var e = if (endLine >= lineStarts.size) len else lineStarts[endLine]
        if (e - s > PAGE_MAX_CHARS) {
            e = s + PAGE_MAX_CHARS
            val nl = fullSb.indexOf('\n', e)
            if (nl >= 0 && nl - e < 2_000) e = nl + 1
        }
        // 修复分页边界越界
        if (e > fullSb.length) e = fullSb.length
        pageStart = s
        completion = null
        snippetStops = emptyList()
        val caretAt = target.coerceIn(s, e)
        value = TextFieldValue(fullSb.substring(s, e), TextRange(caretAt - s))
    }

    fun commit(next: TextFieldValue) {
        val old = value
        value = next
        if (old.text == next.text) return
        val delta = EditorDelta.between(old, next)
        redo.clear()
        if (pagedMode) {
            val at = pageStart + delta.at
            undo.add(
                EditorDelta(
                    at, delta.before, delta.after,
                    TextRange((pageStart + delta.oldSelection.min).coerceAtLeast(0), (pageStart + delta.oldSelection.max).coerceAtLeast(0)),
                    TextRange(pageStart + delta.newSelection.min, pageStart + delta.newSelection.max)
                )
            )
            fullSb.replace(at, at + delta.before.length, delta.after)
            fullVersion++
            editedDirty = true
            // 修复替换后超出页边界自动重加载
            if (next.text.length > PAGE_MAX_CHARS + 20_000) loadPage(pageStart + next.selection.end)
        } else {
            undo.add(delta)
            vm.updateText(next.text)
        }
        while (undo.size > 1 && (undo.size > 150 || undo.sumOf { it.cost } > 4_000_000)) undo.removeAt(0)
        completion = null
        showFloatMenu = false
        lineAnchor = -1
    }

    /** 整体替换全文（格式化 / 全部替换 / 切换注释），两种模式都记撤销 */
    fun setFullText(next: String, cursorFull: Int) {
        if (pagedMode) {
            undo.add(EditorDelta(0, fullSb.toString(), next, TextRange(0), TextRange(cursorFull.coerceIn(0, next.length))))
            redo.clear()
            fullSb.setLength(0)
            fullSb.append(next)
            fullVersion++
            editedDirty = true
            loadPage(cursorFull)
            syncFull()
        } else {
            commit(TextFieldValue(next, TextRange(cursorFull.coerceIn(0, next.length))))
        }
    }

    /** 追加一段载入内容：自动段到上限静默停止，手动段到硬上限提示 */
    fun appendChunk(chunk: String, manual: Boolean) {
        val cap = if (manual) MANUAL_DISPLAY_LIMIT else AUTO_DISPLAY_LIMIT
        if (editedLen() + chunk.length > cap) {
            if (manual && !manualLimitToastShown) {
                manualLimitToastShown = true
                Toast.makeText(context, "已达编辑器安全上限（16MB），无法继续载入", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (pagedMode) {
            val atEnd = pageStart + value.text.length >= fullSb.length
            fullSb.append(chunk)
            fullVersion++
            editedDirty = true
            if (atEnd) {
                if (value.text.length + chunk.length <= PAGE_MAX_CHARS) {
                    value = value.copy(text = value.text + chunk, selection = value.selection)
                } else loadPage(pageStart + value.selection.end)
            }
            syncFull()
        } else {
            val t = value.text + chunk
            value = value.copy(text = t, selection = value.selection)
            vm.updateText(t)
        }
    }

    fun saveGuarded(onSaved: (Boolean) -> Unit) {
        if (pagedMode) syncFull()
        val text = editedFullString()
        if (state.hasMore) {
            truncAction = { vm.save(text) { ok -> if (ok) { editedDirty = false; onSaved(ok) } } }
        } else {
            vm.save(text) { ok -> if (ok) { editedDirty = false; onSaved(ok) } }
        }
    }

    fun travel(back: Boolean) {
        val source = if (back) undo else redo
        val destination = if (back) redo else undo
        val d = source.lastOrNull() ?: return
        val from = if (back) d.after else d.before
        val to = if (back) d.before else d.after
        val cursor = (if (back) d.oldSelection.end else d.newSelection.end).coerceIn(0, editedLen())
        if (pagedMode) {
            if (d.at > fullSb.length || !fullSb.startsWith(from, d.at)) {
                undo.clear(); redo.clear(); return
            }
            fullSb.replace(d.at, d.at + from.length, to)
            fullVersion++
            editedDirty = true
            source.removeAt(source.lastIndex)
            destination.add(d)
            loadPage(cursor)
            reveal = (cursor - pageStart).coerceIn(0, value.text.length)
            syncFull()
        } else {
            if (!value.text.startsWith(from, d.at)) {
                undo.clear(); redo.clear(); return
            }
            val t = value.text.replaceRange(d.at, d.at + from.length, to)
            source.removeAt(source.lastIndex)
            destination.add(d)
            value = TextFieldValue(t, if (back) d.oldSelection else d.newSelection)
            reveal = cursor
            vm.updateText(t)
        }
        showFloatMenu = false
        completion = null
        snippetStops = emptyList()
        lineAnchor = -1
    }

    fun replaceSelection(insert: String) {
        val sel = value.selection
        val at = sel.min + insert.length
        snippetStops = emptyList()
        commit(TextFieldValue(value.text.replaceRange(sel.min, sel.max, insert), TextRange(at)))
        reveal = at
        showFloatMenu = false
    }

    fun selectLines(line: Int) {
        if (line !in 1..totalLines) return
        showFloatMenu = true
        val t = value.text
        val base = pageStartLine
        val pageLocalTotal = totalLines - base + 1
        val pl = line - base + 1
        if (pl !in 1..pageLocalTotal) return
        val anchorFull = lineAnchor
        if (anchorFull > 0 && anchorFull != line) {
            val a = minOf(anchorFull, line)
            val b = maxOf(anchorFull, line)
            val pa = (a - base + 1).coerceIn(1, pageLocalTotal)
            val pb = (b - base + 1).coerceIn(1, pageLocalTotal)
            value = value.copy(selection = TextRange(offsetOfLine(t, pa), lineEndOffset(t, pb)))
            lineAnchor = -1
        } else {
            lineAnchor = line
            value = value.copy(selection = TextRange(offsetOfLine(t, pl), lineEndOffset(t, pl)))
        }
    }

    // 分页对齐：等行表就绪后把页对到目标位置（打开时指定行、跳转等）
    LaunchedEffect(lineInfo, pagedMode, pendingPageTarget) {
        val pend = pendingPageTarget
        if (pend < 0) return@LaunchedEffect
        if (!pagedMode) { pendingPageTarget = -1; return@LaunchedEffect }
        if (lineStarts.size <= 1 && fullSb.length > 1) return@LaunchedEffect
        pendingPageTarget = -1
        loadPage(pend)
        reveal = (pend - pageStart).coerceIn(0, value.text.length)
    }

    LaunchedEffect(file) {
        visible = true
        val bin = withContext(Dispatchers.IO) { looksLikeBinary(file) }
        binaryFile = bin
        if (!bin) vm.open(file)
    }

    LaunchedEffect(file, state.syncToken, state.loading, state.file, initialLine) {
        if (state.loading || state.file == null || state.error != null) return@LaunchedEffect
        if (initialPending && state.file != file) return@LaunchedEffect
        val first = initialPending
        initialPending = false
        val current = if (pagedMode) fullSb.toString() else value.text
        if (first || state.text != current) {
            val text = state.text
            val target = if (first) offsetOfLine(text, initialLine)
                else (pageStart + value.selection.end).coerceIn(0, text.length)
            if (text.length > PAGE_MODE_THRESHOLD || state.totalBytes > PAGE_MODE_THRESHOLD) {
                pagedMode = true
                fullSb.setLength(0)
                fullSb.append(text)
                fullVersion++
                loadPage(target)
                pendingPageTarget = target
            } else {
                pagedMode = false
                pageStart = 0
                value = TextFieldValue(text, TextRange(target))
            }
            reveal = (target - pageStart).coerceIn(0, text.length)
            undo.clear(); redo.clear()
            completion = null
            snippetStops = emptyList()
            showFloatMenu = false
            lineAnchor = -1
            editedDirty = false
        }
    }

    // 查找匹配：异步去抖扫描，避免大文件在 UI 线程卡顿（分页模式扫全文）
    var matches by remember(file) { mutableStateOf<List<Int>>(emptyList()) }
    LaunchedEffect(showFind, findQuery, fullVersion, value.text) {
        if (!showFind || findQuery.isEmpty()) {
            matches = emptyList()
            return@LaunchedEffect
        }
        val query = findQuery
        if (editedLen() > 200_000) delay(220)
        matches = withContext(Dispatchers.Default) {
            runCatching {
                buildList {
                    if (pagedMode) {
                        var i = sbIndexOf(query, 0)
                        while (i >= 0 && size < 5000) { add(i); i = sbIndexOf(query, i + query.length) }
                        // 新增：匹配数达上限提示
                        if (size == 5000) Toast.makeText(context, "已扫描到前5000条匹配结果", Toast.LENGTH_SHORT).show()
                    } else {
                        var i = value.text.indexOf(query, 0, ignoreCase = true)
                        while (i >= 0 && size < 5000) { add(i); i = value.text.indexOf(query, i + query.length, ignoreCase = true) }
                        if (size == 5000) Toast.makeText(context, "已扫描到前5000条匹配结果", Toast.LENGTH_SHORT).show()
                    }
                }
            }.getOrDefault(emptyList())
        }
    }

    fun jumpTo(index: Int) {
        if (matches.isEmpty()) return
        val safe = ((index % matches.size) + matches.size) % matches.size
        findIndex = safe
        val start = matches[safe]
        if (pagedMode && (start < pageStart || start > pageStart + value.text.length)) {
            loadPage((start + findQuery.length / 2).coerceAtMost(fullSb.length))
        }
        val s0 = (start - pageStart).coerceIn(0, value.text.length)
        value = value.copy(selection = TextRange(s0, (s0 + findQuery.length).coerceAtMost(value.text.length)))
        reveal = s0
        showFloatMenu = false
        completion = null
    }
    LaunchedEffect(showFind, findQuery, matches, preferredMatch) {
        if (!showFind) return@LaunchedEffect
        val from = preferredMatch
        preferredMatch = null
        if (matches.isEmpty()) findIndex = 0
        else if (from != null) jumpTo(matches.indexOfFirst { it >= from }.coerceAtLeast(0))
        else if (findIndex !in matches.indices) jumpTo(0)
    }

    fun refreshSuggestions(tv: TextFieldValue, manual: Boolean = false) {
        if (!prefs.editorCompletion || !tv.selection.collapsed) {
            completion = null
            return
        }
        fun once() = runCatching {
            CompletionEngine.suggest(
                state.lang, tv.text, tv.selection.start, 12,
                baseDir = (state.file ?: file).parentFile,
                manual = manual
            )
        }
        val next = once().getOrNull() ?: run {
            CompletionEngine.resetCache()
            once().getOrNull()
        }
        if (next?.typed != completion?.typed || next?.replaceEnd != completion?.replaceEnd) {
            completionIndex = 0
        }
        completion = next?.takeIf { it.items.isNotEmpty() }
    }

    fun applyCompletionImpl(item: CompletionItem) {
        val c = completion ?: return
        val start = c.replaceStart.coerceIn(0, value.text.length)
        val end = c.replaceEnd.coerceIn(start, value.text.length)
        val body = item.snippetBody
        if (body != null) {
            val exp = CompletionEngine.expandSnippet(body)
            val newText = value.text.substring(0, start) + exp.text + value.text.substring(end)
            val stops = exp.stops.map { (start + it.first)..(start + it.last) }
            snippetStops = stops
            snippetIndex = 0
            val sel = stops.firstOrNull()?.let { r -> selectionOf(r, newText.length) }
                ?: TextRange((start + exp.firstCursor).coerceIn(0, newText.length))
            commit(TextFieldValue(newText, sel))
            completion = null
            return
        }
        val newText = value.text.substring(0, start) + item.insert + value.text.substring(end)
        val caret = (start + item.insert.length - item.caretBack).coerceIn(0, newText.length)
        commit(TextFieldValue(newText, TextRange(caret)))
        completion = null
    }

    val heavy = value.text.length > 60_000 || state.totalBytes > 2L * 1024 * 1024
    // 超长行/超大文件：禁用高亮与捏合缩放、强制换行，避免单段 Paragraph 撑爆内存闪退
    val giantLine = lineInfo.maxLine > GIANT_LINE_LIMIT
    val heavyMode = (!pagedMode && (heavy || state.totalBytes > 200_000)) || giantLine
    val wrapMode = wrap || giantLine

    fun applyCompletion(item: CompletionItem) {
        runCatching { applyCompletionImpl(item) }
    }

    fun jumpSnippet(): Boolean {
        if (snippetStops.isEmpty()) return false
        if (snippetIndex >= snippetStops.size) {
            snippetStops = emptyList()
            snippetIndex = 0
            return false
        }
        val r = snippetStops[snippetIndex]
        // 修复Snippet占位区偏移错误
        snippetIndex++
        value = value.copy(selection = selectionOf(r, value.text.length))
        return true
    }

    fun onKeyEvent(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (e.isCtrlPressed && (e.key == Key.Z || e.key == Key.Y)) {
            travel(e.key == Key.Z && !e.isShiftPressed)
            return true
        }
        val c = completion
        if (c == null) {
            return when {
                e.key == Key.Tab && snippetStops.isNotEmpty() -> jumpSnippet()
                e.key == Key.Escape && snippetStops.isNotEmpty() -> {
                    snippetStops = emptyList()
                    snippetIndex = 0
                    true
                }
                else -> false
            }
        }
        return when (e.key) {
            Key.Tab, Key.Enter -> {
                if (c.items.isNotEmpty()) {
                    applyCompletion(c.items[completionIndex.coerceIn(0, c.items.lastIndex)])
                    true
                } else false
            }
            Key.DirectionDown -> {
                if (c.items.isEmpty()) false else {
                    completionIndex = (completionIndex + 1) % c.items.size
                    true
                }
            }
            Key.DirectionUp -> {
                if (c.items.isEmpty()) false else {
                    completionIndex = (completionIndex - 1 + c.items.size) % c.items.size
                    true
                }
            }
            Key.Escape -> {
                completion = null
                true
            }
            else -> false
        }
    }

    fun close() {
        if (editedFullString() != state.baseline) {
            exitConfirm = true
        } else {
            scope.launch {
                visible = false
                delay(200)
                vm.reset()
                onClose()
            }
        }
    }

    BackHandler {
        when {
            showFloatMenu -> showFloatMenu = false
            showFind -> { showFind = false; replaceOpen = false }
            completion != null -> completion = null
            menuOpen -> menuOpen = false
            else -> close()
        }
    }

    val lineHeight = (fontSize * 1.55f).sp
    val density = LocalDensity.current
    val lineHpx = with(density) { lineHeight.toPx() }
    val topPadPx = with(density) { 8.dp.toPx() }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    
    val textColor = Color.Black
    val codeBgColor = Color.White
    val gutterBgColor = Color(0xFFF5F5F5)

    val textStyle = remember(fontSize, textColor) {
        TextStyle(
            color = textColor,
            fontSize = fontSize.sp,
            lineHeight = lineHeight,
            fontFamily = FontFamily.Monospace
        )
    }
    val plugin = remember(state.plugin) { SyntaxPlugins.byId(state.plugin) }
    val highlight = remember(state.lang, state.plugin, codeColors) {
    if (plugin != null) Syntax.pluginTransformation(plugin, codeColors)
    else Syntax.CodeHighlightTransformation(state.lang, codeColors)
}

    CircularReveal(origin = origin, visible = visible, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().pageBackground().navigationBarsPadding().imePadding()
        ) {
            // ---------------- 顶栏 & 状态栏 ----------------
            Column(Modifier.fillMaxWidth().topBarBackground().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().height(Mt.BarHeight).padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { close() }, modifier = Modifier.size(46.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = SunColors.TextPrimary, modifier = Modifier.size(21.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                state.file?.name ?: file.name,
                                color = SunColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (editedDirty || (!pagedMode && value.text != state.baseline)) {
                                Spacer(Modifier.width(5.dp))
                                Box(Modifier.size(5.dp).clip(CircleShape).background(SunColors.Warning))
                            }
                        }
                        Text(
                            (state.file ?: file).parent ?: "", color = SunColors.TextTertiary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (state.lang == Lang.HTML || state.lang == Lang.MARKDOWN) {
                        EditorIcon(Icons.Outlined.Visibility, "预览") { previewOpen = true }
                    }
                    
                    EditorIcon(Icons.Default.Undo, "撤销", enabled = undo.isNotEmpty()) { travel(true) }
                    EditorIcon(Icons.Default.Redo, "重做", enabled = redo.isNotEmpty()) { travel(false) }
                    SaveButton(
                        saving = state.saving, enabled = true, burstKey = burstKey,
                        onSave = { saveGuarded { ok -> if (ok) burstKey++ } }
                    )
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.MoreVert, "更多", tint = SunColors.TextSecondary, modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                        ) {
                            EditorMenu("查找/替换", Icons.Default.FindReplace) { menuOpen = false; showFloatMenu = false; preferredMatch = pageStart + value.selection.min; showFind = true }
                            EditorMenu("跳转到行", Icons.Default.FormatLineSpacing) { menuOpen = false; gotoOpen = true }
                            EditorMenu("批量行操作", Icons.Default.FormatListBulleted) { menuOpen = false; batchOpOpen = true }
                            EditorMenu(if (wrap) "关闭自动换行" else "开启自动换行", Icons.Default.WrapText) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                            EditorMenu(if (lineNumbers) "隐藏行号" else "显示行号", Icons.Default.FormatLineSpacing) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                            EditorMenu("字号 +", Icons.Default.FormatLineSpacing) { menuOpen = false; fontSize = (fontSize + 1).coerceAtMost(28); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("字号 −", Icons.Default.FormatLineSpacing) { menuOpen = false; fontSize = (fontSize - 1).coerceAtLeast(6); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("历史版本", Icons.Default.History) { menuOpen = false; showHistory = true }
                            EditorMenu("另存为…", Icons.Default.Save) { menuOpen = false; saveAsOpen = true }
                            EditorMenu("重新载入", Icons.Default.History) { menuOpen = false; vm.reload() }
                            EditorMenu("换行符：${state.newline}", Icons.Default.FormatLineSpacing) { menuOpen = false; vm.setNewline(if (state.newline == "LF") "CRLF" else "LF") }
                            EditorMenu("切换注释", Icons.Default.Code) {
                                menuOpen = false
                                val sel = value.selection
                                val result = toggleComment(value.text, lineIndexOf(value.text, sel.min), lineIndexOf(value.text, (sel.max - 1).coerceAtLeast(sel.min)), commentPrefix(state.lang))
                                if (result != null) commit(TextFieldValue(result.first, selectionOf(result.second, result.first.length)))
                            }
                            EditorMenu("选中当前行", Icons.Default.FormatLineSpacing) { menuOpen = false; selectLines(caretLine) }
                            EditorMenu("切换书签", Icons.Default.Bookmark) {
                                menuOpen = false
                                bookmarks = if (caretLine in bookmarks) bookmarks - caretLine else bookmarks + caretLine
                                Toast.makeText(context, "已${if(caretLine in bookmarks) "移除" else "添加"}第${caretLine}行书签", Toast.LENGTH_SHORT).show()
                            }
                            EditorMenu(if (showSymbolBar) "隐藏符号栏" else "显示符号栏", Icons.Default.Code) { menuOpen = false; showSymbolBar = !showSymbolBar }
                            EditorMenu("复制文件路径", Icons.Default.ContentCopy) { menuOpen = false; clipboard.setPrimaryClip(ClipData.newPlainText("path", (state.file ?: file).absolutePath)); Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show() }
                            EditorMenu(if (indentGuides) "隐藏结构线" else "显示结构线", Icons.Default.FormatIndentDecrease) { menuOpen = false; indentGuides = !indentGuides }
                            
                            // 👇 十六进制编辑器（交给 MainScreen 去处理路由，防止重叠）
                            EditorMenu("十六进制编辑器", Icons.Default.FormatLineSpacing) { 
                                menuOpen = false
                                onOpenHex(state.file ?: file)
                            }
                            
                            EditorMenu("格式化文档", Icons.Default.Code) {
                                menuOpen = false
                                val formatted = when (state.lang) {
                                    Lang.JSON -> Syntax.formatJson(value.text)
                                    Lang.XML, Lang.HTML -> Syntax.formatXml(value.text)
                                    else -> null
                                }
                                if (formatted != null) { commit(TextFieldValue(formatted, TextRange(0))); Toast.makeText(context, "已格式化", Toast.LENGTH_SHORT).show() }
                                else Toast.makeText(context, "不支持格式化", Toast.LENGTH_SHORT).show()
                            }
                            EditorMenu("语法插件…", Icons.Default.Code) { menuOpen = false; pluginInfo = true }
                        }
                    }
                }
                
                Row(
                    Modifier.fillMaxWidth().height(24.dp).background(SunColors.Surface1).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("$caretLine:$caretColumn   $totalLines 行   ${state.newline}   ${editedLen()} 字符" + if (pagedMode) "  ·  已分页" else "", color = SunColors.TextTertiary, style = NumberStyle)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (value.text != state.baseline) {
                            Text("未保存", color = SunColors.Warning, fontSize = 9.sp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Box {
                            Text(
                                state.encoding, color = SunColors.TextTertiary, fontSize = 9.sp,
                                modifier = Modifier.clip(SunShapes.Small).clickable { encodingMenu = true }.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                            DropdownMenu(expanded = encodingMenu, onDismissRequest = { encodingMenu = false }, modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)) {
                                FileRepo.ENCODINGS.forEach { name ->
                                    DropdownMenuItem(text = { Text(name, color = if (name == state.encoding) SunColors.Accent else SunColors.TextPrimary, fontSize = 12.sp) }, onClick = { encodingMenu = false; vm.setEncoding(name) })
                                }
                            }
                        }
                    }
                }
            }

            // ---------------- 编辑区 ----------------
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().clipToBounds().background(codeBgColor)
                    .bringIntoViewResponder(KeepViewportResponder)
                    .pointerInput(lineHpx) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            var acc = 1f
                            var anchorY = -1f
                            var anchorLine = 0f
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.size >= 2) {
                                    if (anchorY < 0f) {
                                        val cy = event.changes.map { it.position.y }.average().toFloat()
                                        anchorY = cy
                                        anchorLine = (vScroll.value + cy - topPadPx) / lineHpx
                                    }
                                    val z = event.calculateZoom()
                                    if (!heavyMode && z != 1f && z > 0f) {
                                        acc = (acc * z).coerceIn(0.18f, 4.5f)
                                        zoomPreview = acc
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                                if (event.changes.none { it.pressed }) break
                            }
                            val next = (liveFontSize * acc).roundToInt().coerceIn(6, 30)
                            zoomPreview = 1f
                            if (next != liveFontSize) {
                                if (anchorY >= 0f) zoomAnchor = anchorLine to anchorY
                                fontSize = next
                                onEditorPrefs(next, null, null, null)
                            }
                        }
                    }
            ) {
                val topPad = 8.dp
                val minFieldHeight = (maxHeight - topPad * 2).coerceAtLeast(40.dp)

                when {
                    state.loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(22.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                    state.error != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("无法打开文件", color = SunColors.TextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(state.error ?: "", color = SunColors.TextTertiary, fontSize = 10.5.sp)
                    }
                    binaryFile == true -> Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.Memory, null, tint = SunColors.TextSecondary, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("二进制文件", color = SunColors.TextPrimary, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("该文件不是文本内容（如 dex、so、图片），已停止文本渲染以避免闪退。", color = SunColors.TextTertiary, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(14.dp))
                        Row {
                            TextButton(onClick = { onOpenHex(state.file ?: file) }) { Text("用十六进制编辑器打开", color = SunColors.Accent, fontSize = 12.sp) }
                            TextButton(onClick = { scope.launch { visible = false; delay(200); vm.reset(); onClose() } }) { Text("返回", color = SunColors.TextSecondary, fontSize = 12.sp) }
                        }
                    }
                    else -> Row(Modifier.fillMaxSize().graphicsLayer { scaleX = zoomPreview; scaleY = zoomPreview }) {
                        
                        if (lineNumbers) {
                            val topPadPx = with(density) { topPad.toPx() }
                            val measurer = rememberTextMeasurer()
                            val baselinePx = remember(textStyle, measurer) {
                                runCatching { measurer.measure(AnnotatedString("0"), textStyle).firstBaseline }.getOrDefault(lineHpx * 0.78f)
                            }
                            LineGutter(
                                scrollState = vScroll, lineHeightPx = lineHpx, topPaddingPx = topPadPx, baselinePx = baselinePx,
                                totalLines = totalLines, activeLine = caretLine - 1,
                                layout = if (wrapMode) layout else null,
                                lineStarts = lineStarts,
                                pageOffsetBase = pageStart,
                                pageStartLine = pageStartLine,
                                pageLen = value.text.length,
                                bookmarks = bookmarks,
                                onLongPressLine = { line -> if (line in 1..totalLines) selectLines(line) },
                                modifier = Modifier.width(42.dp).fillMaxHeight().background(gutterBgColor).pointerInput(totalLines, lineHpx, wrapMode, layout, pageStart) {
                                    val l = layout
                                    detectTapGestures(onLongPress = { pos ->
                                        if (lineHpx > 0f) {
                                            val line = if (wrapMode && l != null) {
                                                val row = ((pos.y + vScroll.value - topPadPx) / lineHpx).toInt().coerceAtLeast(0)
                                                val off = runCatching {
                                                    l.getOffsetForPosition(Offset(0f, row * lineHpx + lineHpx * 0.5f))
                                                }.getOrNull() ?: return@detectTapGestures
                                                lineOfOffset(pageStart + off)
                                            } else {
                                                pageStartLine + ((pos.y + vScroll.value - topPadPx) / lineHpx).toInt()
                                            }
                                            if (line in 1..totalLines) selectLines(line)
                                        }
                                    })
                                }
                            )
                        }
                        
                        // 👇 纯净的 BasicTextField，不拦截手势，让系统自己去选词
                        // 系统长按工具条被 LocalTextToolbar 接管，改为显示自定义浮条
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (indentGuides) {
                                IndentGuides(
                                    scrollState = vScroll, lineHeightPx = lineHpx, topPaddingPx = topPadPx,
                                    layout = if (wrapMode) layout else null,
                                    text = value.text,
                                    charStyle = textStyle,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                            BasicTextField(
                                value = value,
                                onValueChange = { nv ->
                                    val oldText = value.text
                                    val smart = if (heavyMode) nv else Syntax.smartEdit(nv, value)
                                    if (snippetStops.isNotEmpty() && smart.text != oldText) {
                                        snippetStops = shiftStops(oldText, smart.text, snippetStops)
                                    }
                                    commit(smart)
                                    if (!heavyMode) refreshSuggestions(smart) else completion = null
                                },
                                textStyle = textStyle,
                                cursorBrush = SolidColor(SunColors.Accent),
                                visualTransformation = if (heavyMode) androidx.compose.ui.text.input.VisualTransformation.None else highlight,
                                onTextLayout = { layout = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Default),
                                modifier = Modifier.fillMaxSize().heightIn(min = minFieldHeight)
                                    .verticalScroll(vScroll)
                                    .then(if (wrapMode) Modifier else Modifier.horizontalScroll(hScroll))
                                    .onFocusChanged { if (!it.isFocused) completion = null }
                                    .onPreviewKeyEvent { onKeyEvent(it) }
                                    .padding(horizontal = 10.dp, vertical = topPad)
                            )
                            }
                        }
                    }
                }
                // 补全按钮
                if (completion == null && prefs.editorCompletion && !heavyMode && value.selection.collapsed) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 6.dp).size(28.dp).clip(CircleShape).background(SunColors.AccentSoft).clickable { refreshSuggestions(value, manual = true) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("⌁", color = SunColors.Accent, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                    }
                }

                // 补全面板（限制高度，可滚动）
                val comp = completion
                if (comp != null && comp.items.isNotEmpty()) {
                    LaunchedEffect(comp) { compDrag = 0f }
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp) // 限制高度
                                .offset { IntOffset(0, compDrag.roundToInt()) }
                                .clip(SunShapes.Medium)
                                .background(SunColors.Surface4)
                        ) {
                            // 顶部拖拽把手：按住下滑关闭面板（对标 MT）
                            Box(
                                Modifier.fillMaxWidth().height(16.dp).pointerInput(comp) {
                                    detectVerticalDragGestures(
                                        onVerticalDrag = { change, drag ->
                                            compDrag = (compDrag + drag).coerceAtLeast(0f)
                                            change.consume()
                                        },
                                        onDragEnd = {
                                            if (compDrag > 120f) completion = null
                                            compDrag = 0f
                                        },
                                        onDragCancel = { compDrag = 0f }
                                    )
                                },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(Modifier.width(36.dp).height(3.dp).clip(CircleShape).background(SunColors.TextTertiary.copy(alpha = 0.45f)))
                            }
                            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                                items(comp.items.size) { i ->
                                    val item = comp.items[i]
                                    CompletionRow(
                                        item = item,
                                        active = i == completionIndex,
                                        onClick = { applyCompletion(item) }
                                    )
                                }
                            }
                            CompletionDoc(comp.items.getOrNull(completionIndex.coerceIn(0, comp.items.lastIndex)))
                        }
                    }
                }

                // 👇 长按浮条：贴着光标上方，系统风格大圆角 + 阴影
                val selectionRect = layout?.let { l ->
                    runCatching { l.getCursorRect(value.selection.min.coerceIn(0, value.text.length)) }.getOrNull()
                }
                var menuSize by remember(file) { mutableStateOf(IntSize.Zero) }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showFloatMenu,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopStart).offset {
                        val m = 8.dp.toPx()
                        val gap = 12.dp.toPx()
                        val w = menuSize.width.toFloat()
                        val h = menuSize.height.toFloat()
                        val paneW = maxWidth.toPx()
                        val paneH = maxHeight.toPx()
                        val rect = selectionRect
                        if (rect == null || w <= 0f || h <= 0f) {
                            IntOffset(((paneW - w) / 2f).roundToInt(), 16.dp.toPx().roundToInt())
                        } else {
                            val scrollY = vScroll.value
                            val scrollX = hScroll.value
                            val padH = 10.dp.toPx()
                            val cx = padH + rect.left - scrollX
                            val cy = topPadPx + rect.top - scrollY
                            var x = cx - w / 2f
                            x = x.coerceIn(m, (paneW - w - m).coerceAtLeast(m))
                            val above = cy - h - gap
                            val below = (topPadPx + rect.bottom - scrollY + gap).coerceAtLeast(m)
                            val y = if (above >= m) above else below.coerceAtMost((paneH - h - m).coerceAtLeast(m))
                            IntOffset(x.roundToInt(), y.roundToInt())
                        }
                    }
                ) {
                    val sel = value.selection
                    fun selectedText() = value.text.substring(sel.min, sel.max)
                    fun hide() { showFloatMenu = false }
                    @Composable fun MenuItem(label: String, color: Color, action: () -> Unit) =
                        Text(
                            label, fontSize = 12.5.sp, color = color,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { action() }
                                .padding(horizontal = 9.dp, vertical = 7.dp)
                        )
                    Row(
                        Modifier
                            .widthIn(max = maxWidth - 16.dp)
                            .onSizeChanged { menuSize = it }
                            .shadow(8.dp, RoundedCornerShape(16.dp))
                            .background(SunColors.Surface4, RoundedCornerShape(16.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MenuItem("全选", SunColors.TextPrimary) {
                            value = value.copy(selection = TextRange(0, value.text.length))
                        }
                        MenuItem("复制", SunColors.TextPrimary) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("text", selectedText()))
                            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                            hide()
                        }
                        MenuItem("剪切", SunColors.TextPrimary) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("text", selectedText()))
                            commit(TextFieldValue(value.text.removeRange(sel.min, sel.max), TextRange(sel.min)))
                            hide()
                        }
                        MenuItem("粘贴", SunColors.TextPrimary) {
                            val clip = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                            if (clip != null) replaceSelection(clip) else Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                        }
                        MenuItem("搜索", SunColors.Accent) {
                            findQuery = selectedText()
                            replaceOpen = false
                            preferredMatch = pageStart + sel.min
                            showFind = true
                            hide()
                        }
                        MenuItem("翻译", SunColors.Accent) {
                            val send = Intent(Intent.ACTION_PROCESS_TEXT).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_PROCESS_TEXT, selectedText())
                                putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
                            }
                            hide()
                            runCatching { context.startActivity(Intent.createChooser(send, "翻译")) }
                                .onFailure { Toast.makeText(context, "没有可用的翻译应用", Toast.LENGTH_SHORT).show() }
                        }
                    }
                }

                // 👇 定位滚动：跳转行号、查找、替换后把目标位置带到可视区
                LaunchedEffect(reveal, layout, lineHpx) {
                    val r = reveal ?: return@LaunchedEffect
                    val l = layout ?: return@LaunchedEffect
                    if (lineHpx <= 0f) return@LaunchedEffect
                    val rect = runCatching { l.getCursorRect(r.coerceIn(0, value.text.length)) }.getOrNull() ?: return@LaunchedEffect
                    reveal = null
                    withFrameNanos { }
                    val viewH = with(density) { maxHeight.toPx() } - topPadPx * 2
                    val cyTop = topPadPx + rect.top
                    val cyBottom = topPadPx + rect.bottom
                    val target = when {
                        cyTop - lineHpx * 2f < vScroll.value -> (cyTop - lineHpx * 2f).toInt().coerceAtLeast(0)
                        cyBottom + lineHpx * 2f > vScroll.value + viewH -> (cyBottom + lineHpx * 2f - viewH).toInt().coerceAtLeast(0)
                        else -> vScroll.value
                    }
                    vScroll.scrollTo(target)
                    if (!wrapMode) hScroll.scrollTo((rect.left - with(density) { 40.dp.toPx() }).toInt().coerceAtLeast(0))
                }

                // 双指缩放结束后按锚点行恢复视口
                LaunchedEffect(zoomAnchor, fontSize) {
                    val a = zoomAnchor ?: return@LaunchedEffect
                    withFrameNanos { }
                    val newLineH = with(density) { (fontSize * 1.55f).sp.toPx() }
                    val target = (a.first * newLineH - a.second + topPadPx).toInt()
                    vScroll.scrollTo(target.coerceAtLeast(0))
                    zoomAnchor = null
                }

                // 光标移动时保持在可视区内（分页时按页首行校正）
                LaunchedEffect(caretLine, caretColumn) {
                    val viewH = with(density) { maxHeight.toPx() } - topPadPx * 2
                    if (viewH <= 0f || lineHpx <= 0f) return@LaunchedEffect
                    val pageFirstLine = lineOfOffset(pageStart)
                    val caretY = topPadPx + (caretLine - pageFirstLine).coerceAtLeast(0) * lineHpx
                    val top = vScroll.value
                    when {
                        caretY < top -> vScroll.scrollTo(caretY.toInt().coerceAtLeast(0))
                        caretY + lineHpx > top + viewH -> vScroll.scrollTo((caretY + lineHpx - viewH).toInt().coerceAtLeast(0))
                    }
                }

                LaunchedEffect(state.hasMore, state.loadingMore) {
                    if (!state.hasMore) return@LaunchedEffect
                    snapshotFlow { vScroll.value to vScroll.maxValue }.collect { (v, max) ->
                        val live = vm.state.value
                        if (max > 0 && v >= max - lineHpx * 6 && live.hasMore && !live.loadingMore && editedLen() < AUTO_DISPLAY_LIMIT) {
                            vm.loadMore { chunk -> appendChunk(chunk, manual = false) }
                        }
                    }
                }
            }

            // ---------------- 继续载入 ----------------
            if (state.hasMore && !state.loading) {
                Row(
                    Modifier.fillMaxWidth().height(28.dp).background(SunColors.Surface1).clickable(enabled = !state.loadingMore) {
                        vm.loadMore { chunk -> appendChunk(chunk, manual = true) }
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                ) {
                    if (state.loadingMore) {
                        CircularProgressIndicator(Modifier.size(10.dp), color = SunColors.Accent, strokeWidth = 1.5.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("载入中…", color = SunColors.TextTertiary, fontSize = 9.5.sp)
                    } else {
                        Text("载入下一段 · 剩 ${Fmt.size(state.totalBytes - state.loadedBytes)}", color = SunColors.Accent, fontSize = 9.5.sp)
                    }
                }
            }

            // ---------------- 底部查找替换 / 符号栏 ----------------
            if (showFind) {
                Column(
                    Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it; findIndex = 0; preferredMatch = 0 },
                            textStyle = TextStyle(fontSize = 13.sp, color = Color.Black),
                            singleLine = true,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp).background(Color(0xFFF5F5F5), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                            decorationBox = { innerTextField ->
                                if (findQuery.isEmpty()) Text("查找", fontSize = 13.sp, color = Color.Gray)
                                innerTextField()
                            }
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (matches.isEmpty()) "0/0" else "${if (matches.isEmpty()) 0 else findIndex.coerceIn(matches.indices) + 1}/${matches.size}", color = Color.Gray, fontSize = 11.sp)
                        IconButton(onClick = { if (matches.isNotEmpty()) jumpTo(findIndex - 1) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "上一个", tint = Color.DarkGray, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { if (matches.isNotEmpty()) jumpTo(findIndex + 1) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, "下一个", tint = Color.DarkGray, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { replaceOpen = !replaceOpen }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.FindReplace, "替换", tint = if (replaceOpen) SunColors.Accent else Color.DarkGray, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { showFind = false; replaceOpen = false }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, "关闭", tint = Color.Gray, modifier = Modifier.size(18.dp))
                        }
                    }
                    
                    if (replaceOpen) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            BasicTextField(
                                value = replaceQuery,
                                onValueChange = { replaceQuery = it },
                                textStyle = TextStyle(fontSize = 13.sp, color = Color.Black),
                                singleLine = true,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp).background(Color(0xFFF5F5F5), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                                decorationBox = { innerTextField ->
                                    if (replaceQuery.isEmpty()) Text("替换为", fontSize = 13.sp, color = Color.Gray)
                                    innerTextField()
                                }
                            )
                            Spacer(Modifier.width(6.dp))
                            TextButton(
                                onClick = {
                                    if (findQuery.isNotEmpty() && matches.isNotEmpty() && findIndex in matches.indices) {
                                        val start = matches[findIndex]
                                        if (start >= 0 && start + findQuery.length <= editedLen()) {
                                            if (pagedMode && (start < pageStart || start + findQuery.length > pageStart + value.text.length)) {
                                                redo.clear()
                                                undo.add(EditorDelta(start, findQuery, replaceQuery, TextRange(start), TextRange(start + replaceQuery.length)))
                                                fullSb.replace(start, start + findQuery.length, replaceQuery)
                                                fullVersion++
                                                editedDirty = true
                                                loadPage(start + replaceQuery.length)
                                                syncFull()
                                            } else {
                                                val s0 = start - pageStart
                                                snippetStops = emptyList()
                                                commit(TextFieldValue(value.text.replaceRange(s0, s0 + findQuery.length, replaceQuery), TextRange(s0 + replaceQuery.length)))
                                            }
                                            val at = start + replaceQuery.length
                                            reveal = (at - pageStart).coerceIn(0, value.text.length)
                                            preferredMatch = at
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) { Text("替换", color = SunColors.Accent, fontSize = 12.sp) }
                            
                            TextButton(
                                onClick = {
                                    if (findQuery.isNotEmpty()) {
                                        val oldText = editedFullString()
                                        val newText = oldText.replace(findQuery, replaceQuery, ignoreCase = true)
                                        if (newText != oldText) {
                                            val at = ((matches.firstOrNull() ?: 0) + replaceQuery.length).coerceAtMost(newText.length)
                                            snippetStops = emptyList()
                                            setFullText(newText, at)
                                            reveal = (at - pageStart).coerceIn(0, value.text.length)
                                            preferredMatch = at
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) { Text("全部", color = SunColors.Accent, fontSize = 12.sp) }
                        }
                    }
                }
            } else if (showSymbolBar) {
                val symbols = listOf("{", "}", "[", "]", "(", ")", "<", ">", "=", "\"", "'", ";", ":", ".", ",", "+", "-", "*", "/", "|", "&", "_", "!", "?")
                LazyRow(
                    modifier = Modifier.fillMaxWidth().background(Color.White).padding(vertical = 2.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(symbols) { symbol ->
                        Box(
                            modifier = Modifier.size(width = 32.dp, height = 24.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFF5F5F5))
                                .clickable {
                                    replaceSelection(symbol)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(symbol, color = Color.Black, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }

    // ---------------- 弹窗部分 ----------------
    if (batchOpOpen) {
        BatchOperationDialog(
            totalLines = totalLines,
            selectedRange = value.selection.let { sel ->
                if (sel.collapsed) 0..totalLines else lineIndexOf(value.text, sel.min)..lineIndexOf(value.text, sel.max)
            },
            onConfirm = { op, scope ->
                batchOpOpen = false
                val fullText = editedFullString()
                val lines = fullText.split('\n').toMutableList()
                val processRange = if (scope == 0) 0..lines.lastIndex else {
                    val selRange = if (value.selection.collapsed) 0..lines.lastIndex 
                    else {
                        val selStartLine = lineIndexOf(value.text, value.selection.min) - 1
                        val selEndLine = lineIndexOf(value.text, value.selection.max) - 1
                        selStartLine..selEndLine
                    }
                    selRange.first.coerceIn(0, lines.lastIndex)..selRange.last.coerceIn(0, lines.lastIndex)
                }
                when(op) {
                    0 -> { // 批量加前缀
                        val prefix = "// "
                        processRange.forEach { if (lines[it].isNotBlank()) lines[it] = prefix + lines[it] }
                    }
                    1 -> { // 批量加后缀
                        val suffix = ";"
                        processRange.forEach { lines[it] = lines[it] + suffix }
                    }
                    2 -> { // 整行排序
                        val sortedPart = lines.subList(processRange.first, processRange.last + 1).sorted()
                        for (i in sortedPart.indices) lines[processRange.first + i] = sortedPart[i]
                    }
                    3 -> { // 整行去重
                        val seen = mutableSetOf<String>()
                        val newPart = lines.subList(processRange.first, processRange.last + 1).filter { seen.add(it) }
                        for (i in newPart.indices) lines[processRange.first + i] = newPart[i]
                        lines.subList(processRange.first + newPart.size, processRange.last + 1).clear()
                    }
                }
                val newText = lines.joinToString("\n")
                if (newText != fullText) {
                    setFullText(newText, 0)
                }
            },
            onDismiss = { batchOpOpen = false }
        )
    }

    if (showHistory) {
        HistorySheet(
            revisions = vm.revisions(), revisionCount = state.revisionCount,
            onPreview = { rev -> vm.revisionContent(rev) },
            onRestore = { rev -> vm.restoreToEditor(rev); showHistory = false },
            onCompare = { rev -> showHistory = false; onCompareRevision(rev.snapshot, state.file ?: file) },
            onClear = { vm.clearHistory(); showHistory = false },
            onDismiss = { showHistory = false }
        )
    }

    if (gotoOpen) {
        InputDialog(title = "跳转到行", label = "行号（1 - $totalLines）", initial = "", confirmText = "跳转", onDismiss = { gotoOpen = false }, onConfirm = { text ->
            val line = text.trim().toIntOrNull()
            if (line == null || line !in 1..totalLines) {
                Toast.makeText(context, "请输入已加载范围内的行号：1–$totalLines", Toast.LENGTH_SHORT).show()
                return@InputDialog
            }
            gotoOpen = false
            val offset = lineStarts[line - 1]
            showFloatMenu = false
            completion = null
            if (pagedMode && (offset < pageStart || offset > pageStart + value.text.length)) loadPage(offset)
            val s0 = (offset - pageStart).coerceIn(0, value.text.length)
            value = TextFieldValue(value.text, TextRange(s0))
            reveal = s0
        })
    }

    if (saveAsOpen) {
        InputDialog(title = "另存为", label = "文件名", initial = (state.file ?: file).name, confirmText = "保存", onDismiss = { saveAsOpen = false }, onConfirm = { name ->
            saveAsOpen = false
            vm.saveAs(name, value.text) { ok -> if (ok) burstKey++ }
        })
    }

    if (exitConfirm) {
        AlertDialog(
            onDismissRequest = { exitConfirm = false }, containerColor = SunColors.Surface4, shape = SunShapes.Dialog,
            title = { Text("还有未保存的修改", color = SunColors.TextPrimary, fontSize = 17.sp) },
            text = { Text("退出后本次修改会丢失，是否先保存？", color = SunColors.TextSecondary, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = { saveGuarded { ok -> if (ok) { exitConfirm = false; scope.launch { visible = false; delay(200); vm.reset(); onClose() } } } }) { Text("保存并退出", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { exitConfirm = false; scope.launch { visible = false; delay(200); vm.reset(); onClose() } }) { Text("直接退出", color = SunColors.Danger, fontSize = 13.sp) }
            }
        )
    }

    if (truncAction != null) {
        val act = truncAction
        AlertDialog(
            onDismissRequest = { truncAction = null }, containerColor = SunColors.Surface4, shape = SunShapes.Dialog,
            title = { Text("文件未完全载入", color = SunColors.TextPrimary, fontSize = 17.sp) },
            text = { Text("已载入 ${Fmt.size(state.loadedBytes)} / 共 ${Fmt.size(state.totalBytes)}。\n\n保存只会写入已载入部分，未载入的内容会丢失！", color = SunColors.TextSecondary, fontSize = 12.sp) },
            confirmButton = { TextButton(onClick = { val a = act; truncAction = null; a?.invoke() }) { Text("仍要保存", color = SunColors.Danger, fontSize = 13.sp) } },
            dismissButton = { TextButton(onClick = { truncAction = null }) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) } }
        )
    }

    if (previewOpen) {
        Dialog(
            onDismissRequest = { previewOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            com.suibian.sunfile.ui.PreviewOverlay(
                file = state.file ?: file, 
                content = value.text, 
                markdown = state.lang == Lang.MARKDOWN, 
                onClose = { previewOpen = false }
            )
        }
    }
}

/** MT新增：批量行操作弹窗 */
@Composable
private fun BatchOperationDialog(
    totalLines: Int,
    selectedRange: IntRange,
    onConfirm: (opIndex: Int, scope: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var opIndex by remember { mutableIntStateOf(0) }
    var scopeIndex by remember { mutableIntStateOf(0) }
    val ops = listOf("批量添加行前缀", "批量添加行后缀", "整行排序", "整行去重")
    val scopes = listOf("全部行", "选中范围")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("WJ批量行操作", color = SunColors.TextPrimary, fontSize = 17.sp) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("选择操作类型", color = SunColors.TextSecondary, fontSize = 13.sp)
                LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                    items(ops.size) { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = opIndex == i,
                                onClick = { opIndex = i },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Text(
                                ops[i],
                                color = SunColors.TextPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Text("选择操作范围", color = SunColors.TextSecondary, fontSize = 13.sp)
                LazyColumn(modifier = Modifier.heightIn(max = 120.dp)) {
                    items(scopes.size) { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = scopeIndex == i,
                                onClick = { scopeIndex = i },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            Text(
                                scopes[i],
                                color = SunColors.TextPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(opIndex, scopeIndex) }) {
                Text("执行", color = SunColors.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
            }
        }
    )
}

private data class EditorDelta(
    val at: Int, val before: String, val after: String,
    val oldSelection: TextRange, val newSelection: TextRange
) {
    val cost get() = before.length + after.length
    companion object {
        fun between(old: TextFieldValue, next: TextFieldValue): EditorDelta {
            val a = old.text
            val b = next.text
            val n = minOf(a.length, b.length)
            var i = 0
            while (i < n && a[i] == b[i]) i++
            var k = 0
            while (k < n - i && a[a.lastIndex - k] == b[b.lastIndex - k]) k++
            return EditorDelta(i, a.substring(i, a.length - k), b.substring(i, b.length - k), old.selection, next.selection)
        }
    }
}


@Composable
private fun LineGutter(
    scrollState: androidx.compose.foundation.ScrollState,
    lineHeightPx: Float,
    topPaddingPx: Float,
    baselinePx: Float,
    totalLines: Int,
    activeLine: Int,
    layout: TextLayoutResult? = null,
    lineStarts: IntArray = intArrayOf(0),
    pageOffsetBase: Int = 0,
    pageStartLine: Int = 1,
    pageLen: Int = 0,
    bookmarks: Set<Int> = emptySet(),
    onLongPressLine: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val labelPx = with(density) { 9.sp.toPx() }
    val normalColor = SunColors.TextTertiary.copy(alpha = 0.55f).toArgb()
    val activeColor = SunColors.Accent.toArgb()
    val bookmarkColor = SunColors.Warning.toArgb()
    Canvas(modifier) {
        if (lineHeightPx <= 0f) return@Canvas
        val scroll = scrollState.value
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = labelPx
            textAlign = Paint.Align.RIGHT
        }
        val x = size.width - 7.dp.toPx()
        if (layout == null) {
            val first = ((scroll - topPaddingPx) / lineHeightPx).toInt().coerceAtLeast(0)
            val visible = (size.height / lineHeightPx).toInt() + 2
            val last = min(totalLines - pageStartLine, first + visible)
            for (i in first..last) {
                if (i < 0) continue
                val y = topPaddingPx + i * lineHeightPx - scroll + baselinePx
                if (y < -lineHeightPx || y > size.height + lineHeightPx) continue
                val realLine = pageStartLine + i
                paint.color = when {
                    realLine == activeLine -> activeColor
                    realLine in bookmarks -> bookmarkColor
                    else -> normalColor
                }
                drawContext.canvas.nativeCanvas.drawText(realLine.toString(), x, y, paint)
            }
        } else {
            // 自动换行：视觉行 → 逻辑行映射（页内偏移），逻辑行首行才画行号
            val firstRow = ((scroll - topPaddingPx) / lineHeightPx).toInt().coerceAtLeast(0)
            val visibleRows = (size.height / lineHeightPx).toInt() + 2
            for (row in firstRow until min(layout.lineCount, firstRow + visibleRows)) {
                val y = topPaddingPx + row * lineHeightPx - scroll
                if (y + lineHeightPx < 0f || y > size.height) continue
                val off = layout.getOffsetForPosition(Offset(0f, row * lineHeightPx + lineHeightPx * 0.5f))
                val fullOff = pageOffsetBase + off
                var lo = 0
                var hi = lineStarts.size - 1
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (lineStarts[mid] <= fullOff) lo = mid else hi = mid - 1
                }
                val line = lo + 1
                val linePageStart = (lineStarts[line - 1] - pageOffsetBase).coerceIn(0, pageLen)
                if (layout.getLineForOffset(linePageStart) != row) continue
                paint.color = when {
                    line - 1 == activeLine -> activeColor
                    line in bookmarks -> bookmarkColor
                    else -> normalColor
                }
                drawContext.canvas.nativeCanvas.drawText(line.toString(), x, y + baselinePx, paint)
            }
        }
    }
}

@Composable
private fun IndentGuides(
    scrollState: androidx.compose.foundation.ScrollState,
    lineHeightPx: Float,
    topPaddingPx: Float,
    layout: TextLayoutResult?,
    text: String,
    charStyle: TextStyle,
    modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val charW = remember(charStyle, measurer) {
        runCatching { measurer.measure(AnnotatedString("0"), charStyle).size.width.toFloat() }.getOrDefault(0f)
    }
    val starts = remember(text) {
        val arr = IntArray(1 + text.count { it == '\n' })
        var n = 1
        text.forEachIndexed { i, c -> if (c == '\n') arr[n++] = i + 1 }
        arr
    }
    if (charW <= 0f || lineHeightPx <= 0f) return
    val guideColor = SunColors.TextTertiary.copy(alpha = 0.22f)
    Canvas(modifier) {
        val scroll = scrollState.value
        val strokeW = 1.dp.toPx()
        val padH = 10.dp.toPx()
        fun indentOf(lineIdx: Int): Int {
            if (lineIdx < 0 || lineIdx >= starts.size) return 0
            var j = starts[lineIdx]
            var indent = 0
            while (j < text.length) {
                val c = text[j]
                if (c == ' ') indent++
                else if (c == '\t') indent += 4
                else break
                j++
            }
            return indent
        }
        fun drawGuides(pageLineIdx: Int, rowTop: Float) {
            val indent = indentOf(pageLineIdx)
            var k = 4
            while (k <= indent) {
                val gx = padH + k * charW - strokeW / 2f
                drawLine(color = guideColor, start = Offset(gx, rowTop + 2f), end = Offset(gx, rowTop + lineHeightPx - 2f), strokeWidth = strokeW)
                k += 4
            }
        }
        val firstRow = ((scroll - topPaddingPx) / lineHeightPx).toInt().coerceAtLeast(0)
        val visibleRows = (size.height / lineHeightPx).toInt() + 2
        if (layout == null) {
            val last = min(starts.size - 1, firstRow + visibleRows)
            for (i in firstRow..last) {
                if (i < 0) continue
                val y = topPaddingPx + i * lineHeightPx - scroll
                if (y + lineHeightPx < 0f || y > size.height) continue
                drawGuides(i, y)
            }
        } else {
            for (row in firstRow until min(layout.lineCount, firstRow + visibleRows)) {
                val y = topPaddingPx + row * lineHeightPx - scroll
                if (y + lineHeightPx < 0f || y > size.height) continue
                val off = runCatching { layout.getOffsetForPosition(Offset(0f, row * lineHeightPx + lineHeightPx * 0.5f)) }.getOrNull() ?: continue
                var lo = 0
                var hi = starts.size - 1
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (starts[mid] <= off) lo = mid else hi = mid - 1
                }
                if (layout.getLineForOffset(starts[lo]) != row) continue
                drawGuides(lo, y)
            }
        }
    }
}

@Composable
private fun EditorIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) {
        Icon(
            icon, label,
            tint = if (enabled) SunColors.TextSecondary else SunColors.TextTertiary.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun EditorMenu(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = SunColors.TextPrimary, fontSize = 12.5.sp) },
        leadingIcon = { Icon(icon, null, tint = SunColors.TextSecondary, modifier = Modifier.size(17.dp)) },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(36.dp)
    )
}

@Composable
private fun SaveButton(saving: Boolean, enabled: Boolean, burstKey: Int, onSave: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(burstKey) {
        if (burstKey > 0) { progress.snapTo(0f); progress.animateTo(1f, tween(700, easing = LinearOutSlowInEasing)) }
    }
    val success = burstKey > 0 && progress.value < 1f
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(enabled = !saving && enabled) { onSave() }, contentAlignment = Alignment.Center) {
        when {
            saving -> CircularProgressIndicator(Modifier.size(16.dp), color = SunColors.Accent, strokeWidth = 2.dp)
            success -> {
                DrawCheck(checked = true, modifier = Modifier.size(19.dp), background = SunColors.Success)
                Burst(progress = progress.value, color = SunColors.Success, modifier = Modifier.size(40.dp))
            }
            else -> Icon(Icons.Default.Save, "保存", tint = if (enabled) SunColors.Accent else SunColors.TextTertiary.copy(alpha = 0.4f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Burst(progress: Float, color: Color, modifier: Modifier = Modifier) {
    if (progress <= 0f || progress >= 1f) return
    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.minDimension * 0.5f
        repeat(8) { i ->
            val angle = (Math.PI / 4 * i).toFloat()
            val r = maxR * (0.35f + progress * 0.65f)
            val alpha = (1f - progress).coerceIn(0f, 1f)
            drawCircle(color = color.copy(alpha = alpha * 0.9f), radius = 1.6.dp.toPx() * (1f - progress * 0.5f), center = Offset(center.x + cos(angle) * r, center.y + sin(angle) * r))
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(
    revisions: List<Revision>, revisionCount: Int,
    onPreview: (Revision) -> String, onRestore: (Revision) -> Unit,
    onCompare: (Revision) -> Unit, onClear: () -> Unit, onDismiss: () -> Unit
) {
    var preview by remember { mutableStateOf<Pair<Revision, String>?>(null) }
    com.suibian.sunfile.ui.components.SunDialog(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("修改历史", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                    Text("$revisionCount 个版本", color = SunColors.TextTertiary, fontSize = 9.5.sp)
                }
                if (revisions.isNotEmpty()) TextButton(onClick = onClear) { Text("清空", color = SunColors.Danger, fontSize = 12.sp) }
            }
            if (revisions.isEmpty()) {
                Text("还没有历史版本，首次保存后会生成", color = SunColors.TextTertiary, fontSize = 11.5.sp, modifier = Modifier.padding(20.dp))
            } else {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    revisions.forEach { rev ->
                        Row(Modifier.fillMaxWidth().clickable { preview = rev to onPreview(rev) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(Fmt.time(rev.time), color = SunColors.TextPrimary, fontSize = 12.sp)
                                Text(Fmt.size(rev.size), color = SunColors.TextTertiary, fontSize = 9.5.sp, style = NumberStyle)
                            }
                            TextButton(onClick = { onCompare(rev) }) { Text("对比", color = SunColors.TextSecondary, fontSize = 12.sp) }
                            TextButton(onClick = { onRestore(rev) }) { Text("恢复", color = SunColors.Accent, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }

    preview?.let { (rev, content) ->
        AlertDialog(
            onDismissRequest = { preview = null }, containerColor = SunColors.Surface4, shape = SunShapes.Dialog,
            title = { Text("版本预览 · ${Fmt.time(rev.time)}", color = SunColors.TextPrimary, fontSize = 14.sp) },
            text = { Text(content.take(4000), color = SunColors.TextSecondary, fontSize = 10.5.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { onRestore(rev); preview = null }) { Text("恢复此版本", color = SunColors.Accent, fontSize = 13.sp) } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) } }
        )
    }
}

@Composable
private fun CompletionRow(item: CompletionItem, active: Boolean, onClick: () -> Unit) {
    val bg = if (active) SunColors.AccentSoft else Color.Transparent
    val badge = when (item.kind) {
        CompletionKind.KEYWORD -> SunColors.Accent
        CompletionKind.SNIPPET -> SunColors.Success
        CompletionKind.SYMBOL -> SunColors.Folder
        CompletionKind.MEMBER -> SunColors.Accent
        CompletionKind.TYPE -> SunColors.Warning
        CompletionKind.WORD -> SunColors.TextTertiary
        CompletionKind.PATH -> SunColors.FileName
    }
    Row(Modifier.fillMaxWidth().height(30.dp).background(bg).clickable { onClick() }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(badge.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text(item.kind.tag, color = badge, fontSize = 7.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = buildAnnotatedString {
                append(item.label)
                item.hits.forEach { h ->
                    if (h in item.label.indices) addStyle(SpanStyle(color = SunColors.Accent, fontWeight = FontWeight.SemiBold), h, h + 1)
                }
            },
            color = SunColors.TextPrimary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        Text(item.menu, color = badge.copy(alpha = 0.85f), fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
private fun CompletionDoc(item: CompletionItem?) {
    if (item == null || item.documentation.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(SunColors.Surface3).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(item.kind.label + " · " + item.detail, color = SunColors.TextTertiary, fontSize = 8.5.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(item.documentation, color = SunColors.TextSecondary, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CommandPalette(commands: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        if (query.isBlank()) commands
        else commands.filter { fuzzyHit(query, it.first) != null }.sortedBy { fuzzyHit(query, it.first) ?: Int.MAX_VALUE }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(SunShapes.Medium).background(SunColors.Surface4).padding(vertical = 12.dp)) {
            BasicTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                textStyle = TextStyle(color = SunColors.TextPrimary, fontSize = 14.sp),
                cursorBrush = SolidColor(SunColors.Accent), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Spacer(Modifier.height(1.dp).fillMaxWidth().background(SunColors.Hairline))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(filtered.size) { i ->
                    val (label, action) = filtered[i]
                    Row(Modifier.fillMaxWidth().clickable { onDismiss(); action() }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = SunColors.TextPrimary, fontSize = 13.5.sp)
                    }
                }
            }
        }
    }
}

private fun fuzzyHit(query: String, text: String): Int? {
    var i = 0
    var score = 0
    var last = -1
    for (ch in text.lowercase()) {
        if (i < query.length && ch == query.lowercase()[i]) {
            if (last >= 0) score += 1
            score += if (last < 0 || last == 0) 0 else 0
            last = i
            i++
        }
    }
    return if (i == query.length) score else null
}

private fun selectionOf(r: IntRange, length: Int): TextRange {
    val a = r.first.coerceIn(0, length)
    val b = (if (r.last < r.first) r.first else r.last + 1).coerceIn(a, length)
    return TextRange(a, b)
}

private fun shiftStops(old: String, new: String, stops: List<IntRange>): List<IntRange> {
    if (stops.isEmpty()) return stops
    var prefix = 0
    while (prefix < old.length && prefix < new.length && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (suffix < old.length - prefix && suffix < new.length - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
    val changedEnd = old.length - suffix
    val delta = new.length - old.length

    fun map(p: Int): Int = when {
        p >= changedEnd -> p + delta
        p >= prefix -> prefix
        else -> p
    }.coerceIn(0, new.length)

    return stops.map { r ->
        val a = map(r.first)
        val b = map(r.last)
        a..b.coerceAtLeast(a)
    }
}
