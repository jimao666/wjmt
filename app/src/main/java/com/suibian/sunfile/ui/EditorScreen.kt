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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.draw.scale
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextAlign
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.Revision
import com.suibian.sunfile.ui.components.CircularReveal
import com.suibian.sunfile.ui.components.DrawCheck
import com.suibian.sunfile.ui.editor.*
import com.suibian.sunfile.ui.editor.SyntaxPlugins as EditorSyntaxPlugins
import com.suibian.sunfile.ui.theme.*
import com.suibian.sunfile.util.Fmt
import com.suibian.sunfile.vm.EditorViewModel
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 编辑器到小记助手的轻量桥接，避免 EditorOverlay 与页面导航互相耦合。 */
object XiaojiEntry {
    var onOpen: ((String) -> Unit)? = null
    fun open(text: String) {
        val handler = onOpen
        if (handler != null) handler(text)
    }
}

private const val AUTO_GROW_LIMIT = 256_000L
private const val GIANT_LINE_LIMIT = 8_000
private const val AUTO_DISPLAY_LIMIT = 64_000_000
private const val MANUAL_DISPLAY_LIMIT = 128_000_000
private const val PAGE_MODE_THRESHOLD = 2_000_000
private const val PAGE_LINES = 500
private const val PAGE_MAX_CHARS = 100_000
private const val BINARY_SNIFF_BYTES = 8_192
private const val INDEX_CHUNK_CHARS = 128_000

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
    onSmoothMode: (Boolean) -> Unit = {},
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
    var smoothMode by remember(file) { mutableStateOf(prefs.editorSmoothMode) }
    var giantToastShown by remember(file) { mutableStateOf(false) }
    var limitToastShown by remember(file) { mutableStateOf(false) }
    var manualLimitToastShown by remember(file) { mutableStateOf(false) }
    var pagedMode by remember(file) { mutableStateOf(false) }
    val fullSb = remember(file) { StringBuilder() }
    var pageStart by remember(file) { mutableIntStateOf(0) }
    var pageVisualStart by remember(file) { mutableIntStateOf(0) }
    var loadProgress by remember(file) { mutableStateOf(0f) }
    var loadingChunk by remember(file) { mutableStateOf(false) }
    var scrollbarVisible by remember(file) { mutableStateOf(false) }
    var scrollbarTimer by remember(file) { mutableIntStateOf(0) }
    var fullVersion by remember(file) { mutableIntStateOf(0) }
    var editedDirty by remember(file) { mutableStateOf(false) }
    var pendingPageTarget by remember(file) { mutableIntStateOf(-1) }
    var truncAction by remember(file) { mutableStateOf<(() -> Unit)?>(null) }
    var showSymbolBar by remember(file) { mutableStateOf(true) }
    var batchOpOpen by remember { mutableStateOf(false) }
    var bookmarks by remember(file) { mutableStateOf(setOf<Int>()) }
    var compDrag by remember(file) { mutableFloatStateOf(0f) }
    var lineInfo by remember(file) { mutableStateOf(LineInfo(intArrayOf(0), 0)) }
    var editToolsOpen by remember { mutableStateOf(false) }

    // Selection-only changes must not trigger a whole-document line-index scan.
    // Snapshot the mutable paged buffer on the UI thread before dispatching the scan;
    // reading StringBuilder from Default while edits mutate it is not thread-safe.
    LaunchedEffect(file, state.syncToken, state.loading, value.text, fullVersion) {
        if ((pagedMode && fullSb.length > 60_000) || (!pagedMode && value.text.length > 60_000)) delay(200)
        val snapshot = if (pagedMode) fullSb.toString() else value.text
        val computed = withContext(Dispatchers.Default) {
            val offsets = IntArray(1 + snapshot.count { it == '\n' })
            var n = 1
            var longest = 0
            var cur = 0
            for (i in 0 until snapshot.length) {
                val c = snapshot[i]
                if (c == '\n') { if (cur > longest) longest = cur; cur = 0; offsets[n++] = i + 1 } else cur++
            }
            if (cur > longest) longest = cur
            LineInfo(offsets, longest)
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
    val pageEnd = pageStart + value.text.length
    val pageLineCount = lineOfOffset((pageEnd - 1).coerceAtLeast(pageStart)) - pageStartLine + 1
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
    var xiaojiBubble by remember { mutableStateOf<String?>(null) }
    var xiaojiFull by remember { mutableStateOf<String?>(null) }
    var xiaojiQuestion by remember { mutableStateOf("") }
    var xiaojiReply by remember { mutableStateOf("") }
    var xiaojiAsking by remember { mutableStateOf(false) }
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
    val cursorHistory = remember(file) { mutableStateListOf<Int>() }
    var cursorHistoryIndex by remember(file) { mutableIntStateOf(-1) }
    var cursorHistoryGuard by remember(file) { mutableStateOf(false) }

    // 光标位置历史：只在真正落到新位置时记录；跳转期间用 guard 屏蔽，避免污染历史栈
    LaunchedEffect(value.selection) {
        if (value.selection.collapsed) showFloatMenu = false
        if (cursorHistoryGuard) {
            cursorHistoryGuard = false
            return@LaunchedEffect
        }
        val off = pageStart + value.selection.end
        if (cursorHistoryIndex >= 0 && cursorHistory.getOrNull(cursorHistoryIndex) == off) return@LaunchedEffect
        if (cursorHistoryIndex < cursorHistory.lastIndex) {
            while (cursorHistory.size > cursorHistoryIndex + 1) cursorHistory.removeAt(cursorHistory.lastIndex)
        }
        cursorHistory.add(off)
        if (cursorHistory.size > 100) cursorHistory.removeAt(0)
        cursorHistoryIndex = cursorHistory.lastIndex
    }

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

    fun loadPage(targetFullOffset: Int) {
        if (!pagedMode) return
        val len = fullSb.length
        if (len == 0) return
        val target = targetFullOffset.coerceIn(0, len)
        val pageIdx = target / PAGE_MAX_CHARS
        var s = pageIdx * PAGE_MAX_CHARS
        var e = min(len, s + PAGE_MAX_CHARS)
        // Adjust to line boundaries without losing target or allowing empty/duplicate spans.
        if (s > 0 && s <= target) {
            val nl = fullSb.indexOf('\n', s)
            if (nl >= 0 && nl + 1 <= target && nl - s < 2000) s = nl + 1
        }
        if (e < len && e > target) {
            val nl = fullSb.lastIndexOf('\n', e - 1)
            if (nl >= s && nl + 1 > target && e - nl <= 2000) e = nl + 1
        }
        if (e <= s) e = min(len, s + PAGE_MAX_CHARS)
        pageStart = s
        pageVisualStart = 0
        completion = null
        snippetStops = emptyList()
        val caretAt = target.coerceIn(s, e)
        value = TextFieldValue(fullSb.substring(s, e), TextRange(caretAt - s))
        reveal = (caretAt - s).coerceIn(0, value.text.length)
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

    fun setFullText(next: String, cursorFull: Int) {
        if (pagedMode) {
            undo.add(EditorDelta(0, fullSb.toString(), next, TextRange(0), TextRange(cursorFull.coerceIn(0, next.length))))
            redo.clear()
            fullSb.setLength(0)
            fullSb.append(next)
            fullVersion++
            editedDirty = true
            loadPage(cursorFull)
        } else {
            commit(TextFieldValue(next, TextRange(cursorFull.coerceIn(0, next.length))))
        }
    }

    fun appendChunk(chunk: String, manual: Boolean) {
        val cap = if (manual) MANUAL_DISPLAY_LIMIT else AUTO_DISPLAY_LIMIT
        if (editedLen() + chunk.length > cap) {
            if (manual && !manualLimitToastShown) {
                manualLimitToastShown = true
                Toast.makeText(context, "已达编辑器安全上限（128MB），无法继续载入", Toast.LENGTH_SHORT).show()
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

    fun setSmoothModeValue(enabled: Boolean) {
        smoothMode = enabled
        onSmoothMode(enabled)
        if (enabled) {
            completion = null
            snippetStops = emptyList()
        }
    }

    fun jumpCursorHistory(delta: Int) {
        if (cursorHistory.isEmpty()) {
            cursorHistory.add(pageStart + value.selection.end)
            cursorHistoryIndex = 0
            return
        }
        if (cursorHistoryIndex < 0) cursorHistoryIndex = cursorHistory.lastIndex
        val n = (cursorHistoryIndex + delta).coerceIn(0, cursorHistory.lastIndex)
        if (n == cursorHistoryIndex) {
            Toast.makeText(context, if (delta < 0) "已是最早位置" else "已是最新位置", Toast.LENGTH_SHORT).show()
            return
        }
        cursorHistoryIndex = n
        val target = cursorHistory[n].coerceIn(0, editedLen())
        cursorHistoryGuard = true
        if (pagedMode && (target < pageStart || target > pageStart + value.text.length)) loadPage(target)
        val local = (target - pageStart).coerceIn(0, value.text.length)
        value = TextFieldValue(value.text, TextRange(local))
        reveal = local
    }

    fun copyLine() {
        val lines = value.text.split('\n')
        val a = lineIndexOf(value.text, value.selection.min) - 1
        val b = lineIndexOf(value.text, value.selection.max) - 1
        clipboard.setPrimaryClip(ClipData.newPlainText("line", lines.subList(a, b + 1).joinToString("\n")))
        Toast.makeText(context, "已复制 ${b - a + 1} 行", Toast.LENGTH_SHORT).show()
    }

    fun cutLine() {
        val lines = value.text.split('\n')
        val a = lineIndexOf(value.text, value.selection.min) - 1
        val b = lineIndexOf(value.text, value.selection.max) - 1
        clipboard.setPrimaryClip(ClipData.newPlainText("line", lines.subList(a, b + 1).joinToString("\n")))
        val removeFrom = offsetOfLine(value.text, a + 1)
        val removeTo = minOf(value.text.length, lineEndOffset(value.text, b + 1) + if (b + 1 < lines.size) 1 else 0)
        commit(TextFieldValue(value.text.removeRange(removeFrom, removeTo), TextRange(removeFrom.coerceAtMost(value.text.length))))
        Toast.makeText(context, "已剪切 ${b - a + 1} 行", Toast.LENGTH_SHORT).show()
    }

    fun deleteLine() {
        val lines = value.text.split('\n')
        val a = lineIndexOf(value.text, value.selection.min) - 1
        val b = lineIndexOf(value.text, value.selection.max) - 1
        val removeFrom = offsetOfLine(value.text, a + 1)
        val removeTo = minOf(value.text.length, lineEndOffset(value.text, b + 1) + if (b + 1 < lines.size) 1 else 0)
        commit(TextFieldValue(value.text.removeRange(removeFrom, removeTo), TextRange(removeFrom.coerceAtMost(value.text.length))))
        Toast.makeText(context, "已删除 ${b - a + 1} 行", Toast.LENGTH_SHORT).show()
    }

    fun clearLine() {
        val lines = value.text.split('\n').toMutableList()
        val a = lineIndexOf(value.text, value.selection.min) - 1
        val b = lineIndexOf(value.text, value.selection.max) - 1
        for (i in a..b) lines[i] = ""
        commit(TextFieldValue(lines.joinToString("\n"), TextRange(0)))
        Toast.makeText(context, "已清空 ${b - a + 1} 行", Toast.LENGTH_SHORT).show()
    }

    fun transformLine(upper: Boolean) {
        val lines = value.text.split('\n').toMutableList()
        val a = lineIndexOf(value.text, value.selection.min) - 1
        val b = lineIndexOf(value.text, value.selection.max) - 1
        for (i in a..b) lines[i] = if (upper) lines[i].uppercase() else lines[i].lowercase()
        commit(TextFieldValue(lines.joinToString("\n"), TextRange(0)))
        Toast.makeText(context, if (upper) "已转换为大写" else "已转换为小写", Toast.LENGTH_SHORT).show()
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

    // 自动加载剩余块，保证总行数跟 MT 一致
    // 按需加载：先展示首段；滚动接近尾部或窗口需要更多字符时再拉下一段，不阻塞主线程。
    fun ensureLoaded(fullOffset: Int, allowMore: Boolean = false) {
        if (state.hasMore && !state.loadingMore && allowMore && editedLen() < AUTO_DISPLAY_LIMIT) {
            vm.loadMore { chunk -> appendChunk(chunk, manual = false) }
        }
    }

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
        vm.open(file)
    }

    LaunchedEffect(file, state.syncToken, state.loading, state.file, initialLine) {
        if (state.loading || state.file == null || state.error != null) return@LaunchedEffect
        if (initialPending && state.file != file) return@LaunchedEffect
        val first = initialPending
        initialPending = false
        val incoming = state.text
        if (first) {
            val length = maxOf(
                incoming.length,
                state.loadedBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                state.totalBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            )
            smoothMode = length > 1_000_000
            if (smoothMode) onSmoothMode(true)
        }
        // Only compare contents when the document could have changed. In paged mode, loading
        // additional chunks is not a document replacement and must not copy or reset the buffer.
        val contentChanged = if (!pagedMode) incoming != value.text
            else editedLen() != incoming.length
        if (first || contentChanged) {
            val text = incoming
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
                pageVisualStart = 0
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
        if (pagedMode && (start < pageStart || start + findQuery.length > pageStart + value.text.length)) {
            if (start + findQuery.length > pageStart + value.text.length) ensureLoaded(start + findQuery.length, allowMore = true)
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
        if (smoothMode || !prefs.editorCompletion || !tv.selection.collapsed) {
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
    val giantLine = lineInfo.maxLine > GIANT_LINE_LIMIT
    // 分页模式限制了可见编辑片段；超长行仍使用语法高亮，仅保留自动换行的安全策略。
    val heavyMode = false
    val wrapMode = wrap || giantLine

    fun applyCompletion(item: CompletionItem) {
        if (smoothMode) return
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

    BackHandler(enabled = true) {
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
    // 滚动条：滚动时显示，停止后隐藏；提供可拖动滑块，不覆盖正文（右侧/底部 8dp）
    var scrollDragActive by remember { mutableStateOf(false) }
    LaunchedEffect(vScroll.value, hScroll.value) {
        scrollbarVisible = true
        scrollbarTimer++
        val token = scrollbarTimer
        delay(900)
        if (token == scrollbarTimer && !scrollDragActive) scrollbarVisible = false
    }

    val textColor = Color.Black
    val codeBgColor = Color.White
    val gutterBgColor = Color(0xFFF5F5F5)

    val textStyle = remember(fontSize, textColor) {
        TextStyle(
            color = textColor,
            fontSize = fontSize.sp,
            lineHeight = lineHeight,
            fontFamily = FontFamily.Monospace,
            lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.None
            )
        )
    }
    EditorSyntaxPlugins.ensureLoaded(context)
    val syntaxRevision = EditorSyntaxPlugins.revision
    val syntaxFileName = (state.file ?: file).name
    val plugin = remember(state.plugin, syntaxFileName, syntaxRevision) {
        if (!state.plugin.isNullOrEmpty()) EditorSyntaxPlugins.byId(state.plugin) else EditorSyntaxPlugins.specFor(syntaxFileName)
    }
    val transformation = remember(plugin, syntaxRevision, codeColors, smoothMode) {
        // 流畅模式关闭实时语法着色，避免长文本输入时主线程卡顿。
        if (!smoothMode && plugin != null) IncrementalSyntaxTransformation(plugin, codeColors)
        else null
    }

    CircularReveal(origin = origin, visible = visible, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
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

                    // 👇 铅笔图标：批量操作及编辑工具
                    Box {
                        IconButton(onClick = { editToolsOpen = true }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Edit, "编辑工具", tint = SunColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(
                            expanded = editToolsOpen,
                            onDismissRequest = { editToolsOpen = false },
                            modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                        ) {
                            EditorMenu("批量行操作", Icons.Default.FormatListBulleted) { editToolsOpen = false; batchOpOpen = true }
                            EditorMenu("跳转到行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; gotoOpen = true }
                            EditorMenu("字号 +", Icons.Default.Add) { editToolsOpen = false; fontSize = (fontSize + 1).coerceAtMost(28); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("字号 −", Icons.Default.Remove) { editToolsOpen = false; fontSize = (fontSize - 1).coerceAtLeast(6); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("选中当前行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; selectLines(caretLine) }
                            EditorMenu("上一个位置", Icons.Default.Undo, enabled = cursorHistoryIndex > 0) { editToolsOpen = false; jumpCursorHistory(-1) }
                            EditorMenu("下一个位置", Icons.Default.Redo, enabled = cursorHistoryIndex in 0 until cursorHistory.lastIndex) { editToolsOpen = false; jumpCursorHistory(1) }
                            EditorMenu("复制行", Icons.Default.ContentCopy) { editToolsOpen = false; copyLine() }
                            EditorMenu("剪切行", Icons.Default.ContentCut) { editToolsOpen = false; cutLine() }
                            EditorMenu("删除行", Icons.Default.Delete) { editToolsOpen = false; deleteLine() }
                            EditorMenu("清空行", Icons.Default.Clear) { editToolsOpen = false; clearLine() }
                            EditorMenu("转换为大写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(true) }
                            EditorMenu("转换为小写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(false) }
                            EditorMenu("复制文件路径", Icons.Default.ContentCopy) {
                                editToolsOpen = false
                                clipboard.setPrimaryClip(ClipData.newPlainText("path", (state.file ?: file).absolutePath))
                                Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    // 👇 更多菜单：移出已搬到铅笔里的项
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
                            EditorMenu("自动换行", Icons.Default.WrapText, trailing = { EditorSwitch(wrap) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) } }) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                            EditorMenu("显示行号", Icons.Default.FormatLineSpacing, trailing = { EditorSwitch(lineNumbers) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) } }) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                            EditorMenu("历史版本", Icons.Default.History) { menuOpen = false; showHistory = true }
                            EditorMenu("另存为…", Icons.Default.Save) { menuOpen = false; saveAsOpen = true }
                            EditorMenu("重新载入", Icons.Default.History) { menuOpen = false; vm.reload() }
                            EditorMenu("换行符：${state.newline}", Icons.Default.FormatLineSpacing) { menuOpen = false; vm.setNewline(if (state.newline == "LF") "CRLF" else "LF") }
                            EditorMenu("切换注释", Icons.Default.Code) {
                                menuOpen = false
                                val sel = value.selection
                                val result = toggleComment(value.text, lineIndexOf(value.text, sel.min), lineIndexOf(value.text, (sel.max - 1).coerceAtLeast(sel.min)), commentPrefix(state.lang))
                                if (result != null) {
                                    commit(TextFieldValue(result.first, selectionOf(result.second, result.first.length)))
                                } else {
                                    Toast.makeText(context, "当前语言不支持行注释切换", Toast.LENGTH_SHORT).show()
                                }
                            }
                            EditorMenu("切换书签", Icons.Default.Bookmark) {
                                menuOpen = false
                                bookmarks = if (caretLine in bookmarks) bookmarks - caretLine else bookmarks + caretLine
                                Toast.makeText(context, "已${if(caretLine in bookmarks) "移除" else "添加"}第${caretLine}行书签", Toast.LENGTH_SHORT).show()
                            }
                            EditorMenu("显示符号栏", Icons.Default.Code, trailing = { EditorSwitch(showSymbolBar) { menuOpen = false; showSymbolBar = !showSymbolBar } }) { menuOpen = false; showSymbolBar = !showSymbolBar }
                            EditorMenu("流畅模式", Icons.Default.Bolt, trailing = { EditorSwitch(smoothMode) { menuOpen = false; setSmoothModeValue(!smoothMode) } }) { menuOpen = false; setSmoothModeValue(!smoothMode) }
                            EditorMenu("十六进制编辑器", Icons.Default.FormatLineSpacing) { menuOpen = false; onOpenHex(state.file ?: file) }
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
                            EditorMenu("语法…", Icons.Default.Code) { menuOpen = false; pluginInfo = true }
                        }
                    }
                }

                val currentLayout = layout
val displayTotal = totalLines
                Row(
                    Modifier.fillMaxWidth().height(24.dp).background(SunColors.Surface1).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("$caretLine:$caretColumn   $displayTotal 行   ${state.newline}   ${editedLen()} 字符" + if (pagedMode) "  ·  已分页" else "", color = SunColors.TextTertiary, style = NumberStyle)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (editedDirty || (!pagedMode && value.text != state.baseline)) {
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

                // 可见行范围（1-based 含首尾），用于局部高亮。
                // derivedStateOf：滚动跨行时才产生新值，未跨行不触发重组。
                val visibleLineRange by remember(layout, maxHeight, lineInfo) {
                    derivedStateOf {
                        val l = layout
                        if (l == null) IntRange(1, 200)
                        else {
                            val viewH = with(density) { maxHeight.toPx() } - topPadPx * 2
                            val firstRow = l.getLineForVerticalPosition((vScroll.value - topPadPx).coerceAtLeast(0f))
                            val lastRow = l.getLineForVerticalPosition((vScroll.value - topPadPx + viewH).coerceAtLeast(0f))
                            val firstLine = lineOfOffset(pageStart + l.getLineStart(firstRow))
                            val lastLine = lineOfOffset(pageStart + l.getLineEnd(lastRow))
                            IntRange(firstLine, lastLine)
                        }
                    }
                }
                // 把可见行范围同步给分词器（Volatile var，不触发重组）
                transformation?.visibleLines = visibleLineRange
                // 订阅后台分词结果
                val emptyRendered = remember { mutableStateOf<AnnotatedString?>(null) }
                val renderedByTransformation by (transformation?.renderedState ?: emptyRendered)
                // 可见范围变化或后台结果更新时重建 effectiveHighlight（新对象），
                // 让 BasicTextField 检测到 visualTransformation 变化并重新 filter。
                val effectiveHighlight = remember(transformation, renderedByTransformation, visibleLineRange) {
                    if (transformation == null) VisualTransformation.None
                    else VisualTransformation { text -> transformation.filter(text) }
                }

                when {
                    state.loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(22.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                    state.error != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("无法打开文件", color = SunColors.TextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(state.error ?: "", color = SunColors.TextTertiary, fontSize = 10.5.sp)
                    }
                    else -> Row(Modifier.fillMaxSize().graphicsLayer { scaleX = zoomPreview; scaleY = zoomPreview }) {

                        if (lineNumbers) {
                            val topPadPx = with(density) { topPad.toPx() }
                            val measurer = rememberTextMeasurer()
                            val baselinePx = remember(lineHpx) { lineHpx * 0.78f }
                            LineGutter(
                                scrollState = vScroll, lineHeightPx = lineHpx, topPaddingPx = topPadPx, baselinePx = baselinePx,
                                totalLines = totalLines,
                                activeLine = caretLine - 1,
                                layout = layout,
                                pageStartLine = pageStartLine,
                                pageVisualStart = pageVisualStart,
                                pageLineCount = pageLineCount,
                                lineStartList = lineStarts, pageStart = pageStart,
                                bookmarks = bookmarks,
                                onLongPressLine = { line -> if (line in 1..totalLines) selectLines(line) },
                                modifier = Modifier.width(42.dp).fillMaxHeight().background(gutterBgColor).pointerInput(totalLines, lineHpx, wrapMode, layout, pageStart) {
                                    val l = layout
                                    detectTapGestures(onLongPress = { pos ->
                                        if (lineHpx > 0f) {
                                            val line = if (wrapMode && l != null) {
                                                val row = l.getLineForVerticalPosition((pos.y + vScroll.value - topPadPx).coerceAtLeast(0f))
                                                lineOfOffset(pageStart + l.getLineStart(row))
                                            } else {
                                                val row = l?.getLineForVerticalPosition((pos.y + vScroll.value - topPadPx).coerceAtLeast(0f))
                                                    ?: ((pos.y + vScroll.value - topPadPx) / lineHpx).toInt().coerceAtLeast(0)
                                                pageStartLine + row
                                            }
                                            if (line in 1..totalLines) selectLines(line)
                                        }
                                    })
                                }
                            )
                        }

                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                            BasicTextField(
                                value = value,
                                onValueChange = { nv ->
                                    val oldText = value.text
                                    val smart = if (smoothMode) nv else Syntax.smartEdit(nv, value)
                                    if (!smoothMode && snippetStops.isNotEmpty() && smart.text != oldText) {
                                        snippetStops = shiftStops(oldText, smart.text, snippetStops)
                                    }
                                    commit(smart)
                                    if (!smoothMode && !heavyMode) refreshSuggestions(smart) else completion = null
                                },
                                textStyle = textStyle,
                                cursorBrush = SolidColor(SunColors.Accent),
                                visualTransformation = effectiveHighlight,
                                onTextLayout = { layout = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Default),
                                modifier = Modifier.fillMaxSize().heightIn(min = minFieldHeight)
                                    .verticalScroll(vScroll)
                                    .then(if (wrapMode) Modifier else Modifier.horizontalScroll(hScroll))
                                    .padding(end = 10.dp, bottom = 10.dp)
                                    .onFocusChanged { if (!it.isFocused) completion = null }
                                    .onPreviewKeyEvent { onKeyEvent(it) }
                                    .padding(horizontal = 10.dp, vertical = topPad)
                            )
                            }
                        }
                    }
                }
                if (state.loadingMore && pagedMode) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                        color = SunColors.Accent
                    )
                }
                if (completion == null && !smoothMode && prefs.editorCompletion && !heavyMode && value.selection.collapsed) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 6.dp).size(28.dp).clip(CircleShape).background(SunColors.AccentSoft).clickable { refreshSuggestions(value, manual = true) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("⌁", color = SunColors.Accent, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                    }
                }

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
                                .heightIn(max = 220.dp)
                                .offset { IntOffset(0, compDrag.roundToInt()) }
                                .clip(SunShapes.Medium)
                                .background(SunColors.Surface4)
                        ) {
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
                        MenuItem("小记 AI", SunColors.Accent) {
                            val snippet = selectedText()
                            hide()
                            if (snippet.length <= 2000) {
                                // 短文本先用气泡就地对话，不打断编辑。
                                xiaojiBubble = snippet
                                xiaojiQuestion = ""
                                xiaojiReply = ""
                                xiaojiAsking = false
                            } else if (editedDirty || (!pagedMode && value.text != state.baseline)) {
                                // 超长文本需要整页助手；先保存，保存成功才离开编辑器。
                                saveGuarded { ok ->
                                    if (ok) xiaojiFull = snippet
                                    else Toast.makeText(context, "保存失败，仍停留在编辑器", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                xiaojiFull = snippet
                            }
                        }
                    }
                }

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

                LaunchedEffect(zoomAnchor, fontSize) {
                    val a = zoomAnchor ?: return@LaunchedEffect
                    withFrameNanos { }
                    val newLineH = with(density) { (fontSize * 1.55f).sp.toPx() }
                    val target = (a.first * newLineH - a.second + topPadPx).toInt()
                    vScroll.scrollTo(target.coerceAtLeast(0))
                    zoomAnchor = null
                }

                LaunchedEffect(caretLine, caretColumn, layout, wrapMode) {
                    val l = layout ?: return@LaunchedEffect
                    if (value.selection.end < 0 || value.selection.end > value.text.length) return@LaunchedEffect
                    val viewH = with(density) { maxHeight.toPx() } - topPadPx * 2
                    if (viewH <= 0f) return@LaunchedEffect
                    val rect = runCatching { l.getCursorRect(value.selection.end.coerceIn(0, value.text.length)) }.getOrNull() ?: return@LaunchedEffect
                    val top = topPadPx + rect.top - vScroll.value
                    val bottom = topPadPx + rect.bottom - vScroll.value
                    if (top < 0f || bottom > viewH) {
                        val target = if (top < 0f) vScroll.value + top - lineHpx else vScroll.value + bottom - viewH + lineHpx
                        vScroll.scrollTo(target.toInt().coerceAtLeast(0))
                    }
                    if (!wrapMode) {
                        val left = 10.dp.value * density.density + rect.left - hScroll.value
                        if (left < 0f || left > with(density) { maxWidth.toPx() }) hScroll.scrollTo((hScroll.value + left - 40f).toInt().coerceAtLeast(0))
                    }
                }

                if ((scrollbarVisible || scrollDragActive) && vScroll.maxValue > 0) {
                    VerticalEditorScrollbar(
                        scrollState = vScroll,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(8.dp).padding(top = 4.dp, bottom = 4.dp),
                        onDrag = { scrollDragActive = it }
                    )
                    if (!wrapMode && hScroll.maxValue > 0) {
                        HorizontalEditorScrollbar(
                            scrollState = hScroll,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(8.dp).padding(start = when { lineNumbers -> 50.dp; else -> 0.dp }, end = 10.dp),
                            onDrag = { scrollDragActive = it }
                        )
                    }
                }

                // 分页自动续页：只根据页尾与已加载文档判断，避免重复触发
                LaunchedEffect(vScroll.value, vScroll.maxValue, pagedMode, fullVersion, state.hasMore, state.loadingMore) {
                    if (!pagedMode || state.loadingMore) return@LaunchedEffect
                    val atEnd = vScroll.maxValue > 0 && vScroll.value >= vScroll.maxValue - lineHpx * 4
                    if (!atEnd) return@LaunchedEffect
                    val next = (pageStart + value.text.length).coerceAtMost(fullSb.length)
                    if (next < fullSb.length) {
                        val before = pageStart
                        val candidate = ((next / PAGE_MAX_CHARS) + 1).coerceAtLeast((before / PAGE_MAX_CHARS) + 1) * PAGE_MAX_CHARS
                        if (candidate < fullSb.length) { loadPage(candidate); vScroll.scrollTo(0) }
                        else { loadPage(next); vScroll.scrollTo(0) }
                    } else if (state.hasMore && editedLen() < AUTO_DISPLAY_LIMIT) {
                        val anchor = pageStart + value.text.length
                        vm.loadMore { chunk -> appendChunk(chunk, manual = false); loadPage(anchor) }
                    }
                }
            }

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
                        IconButton(onClick = {
                            if (matches.isNotEmpty()) jumpTo(findIndex - 1)
                            else Toast.makeText(context, "没有匹配结果", Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "上一个", tint = Color.DarkGray, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = {
                            if (matches.isNotEmpty()) jumpTo(findIndex + 1)
                            else Toast.makeText(context, "没有匹配结果", Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.size(28.dp)) {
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
                                            Toast.makeText(context, "已替换 1 处", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "没有可替换的位置", Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "请先查找并定位匹配项", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) { Text("替换", color = SunColors.Accent, fontSize = 12.sp) }

                            TextButton(
                                onClick = {
                                    if (findQuery.isNotEmpty()) {
                                        val oldText = editedFullString()
                                        // Count actual non-overlapping hits; String.replace has no count API.
                                        var hits = 0
                                        var at = oldText.indexOf(findQuery, 0, ignoreCase = true)
                                        while (at >= 0) { hits++; at = oldText.indexOf(findQuery, at + findQuery.length, ignoreCase = true) }
                                        val newText = oldText.replace(findQuery, replaceQuery, ignoreCase = true)
                                        if (hits > 0 && newText != oldText) {
                                            val cursor = ((matches.firstOrNull() ?: 0) + replaceQuery.length).coerceAtMost(newText.length)
                                            snippetStops = emptyList()
                                            setFullText(newText, cursor)
                                            reveal = (cursor - pageStart).coerceIn(0, value.text.length)
                                            preferredMatch = cursor
                                            Toast.makeText(context, "已替换 $hits 处", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(context, "没有可替换的内容", Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "请先输入查找内容", Toast.LENGTH_SHORT).show()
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
        xiaojiFull?.let { text ->
            BackHandler { xiaojiFull = null }
            XiaojiAiPage(
                onBack = { xiaojiFull = null },
                initialText = text,
                requestKey = text.hashCode()
            )
        }
    }
    xiaojiBubble?.let { snippet ->
        Dialog(
            onDismissRequest = { xiaojiBubble = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().clip(SunShapes.Dialog).background(SunColors.Surface4).padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("小记 AI", color = SunColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "×", color = SunColors.TextTertiary, fontSize = 18.sp,
                        modifier = Modifier.clickable { xiaojiBubble = null }.padding(4.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("已选中 ${snippet.length} 字符", color = SunColors.TextTertiary, fontSize = 10.sp)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2).padding(10.dp)
                ) {
                    Text(
                        snippet, color = SunColors.TextPrimary, fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace, lineHeight = 15.sp,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }
                Spacer(Modifier.height(8.dp))
                BasicTextField(
                    value = xiaojiQuestion,
                    onValueChange = { xiaojiQuestion = it },
                    textStyle = TextStyle(color = SunColors.TextPrimary, fontSize = 12.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(SunColors.Surface3).padding(horizontal = 10.dp, vertical = 8.dp)
                )
                if (xiaojiReply.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth().heightIn(max = 160.dp)
                            .clip(RoundedCornerShape(8.dp)).background(SunColors.Surface2).padding(10.dp)
                    ) {
                        Text(
                            xiaojiReply, color = SunColors.TextPrimary, fontSize = 11.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.verticalScroll(rememberScrollState())
                        )
                    }
                }
                if (xiaojiAsking) {
                    Spacer(Modifier.height(6.dp))
                    Text("小记正在思考…", color = SunColors.TextTertiary, fontSize = 10.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        clipboard.setPrimaryClip(ClipData.newPlainText("text", if (xiaojiReply.isNotEmpty()) xiaojiReply else snippet))
                        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    }) { Text("复制", color = SunColors.TextSecondary, fontSize = 12.sp) }
                    TextButton(onClick = {
                        val q = xiaojiQuestion.trim()
                        if (q.isEmpty() || xiaojiAsking) return@TextButton
                        val profileStore = context.getSharedPreferences("xiaoji_ai_profiles", android.content.Context.MODE_PRIVATE)
                        val profiles = loadProfiles(profileStore)
                        val activeId = profileStore.getLong("active", profiles.firstOrNull()?.id ?: 0L)
                        val profile = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
                            ?: AiProfile(0L, "默认供应商", prefs.aiBaseUrl, prefs.aiApiKey, prefs.aiModel,
                                prefs.aiTemperature, prefs.aiMaxTokens, prefs.aiMaxRetries)
                        if (profile.baseUrl.isBlank() || profile.model.isBlank()) {
                            Toast.makeText(context, "请先在小记设置里配置接口地址和模型", Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        xiaojiAsking = true
                        xiaojiReply = ""
                        scope.launch {
                            val body = JSONObject().apply {
                                put("model", profile.model)
                                put("stream", false)
                                put("temperature", profile.temperature.toDouble())
                                put("max_tokens", profile.maxTokens)
                                when (profile.reasoning) {
                                    "低" -> put("reasoning_effort", "low")
                                    "中" -> put("reasoning_effort", "medium")
                                    "高" -> put("reasoning_effort", "high")
                                }
                                put("messages", JSONArray().apply {
                                    put(JSONObject().put("role", "user").put("content",
                                        "选中的代码：\n```\n$snippet\n```\n\n问题：$q"))
                                })
                            }
                            val base = profile.baseUrl.trim().trimEnd('/')
                            val result = withContext(Dispatchers.IO) {
                                requestChat(base, profile.apiKey, body) { }
                            }
                            xiaojiAsking = false
                            xiaojiReply = if (result.ok) result.fullText else "请求失败：${result.error}"
                        }
                    }) { Text("发送", color = SunColors.Accent, fontSize = 12.sp) }
                    TextButton(onClick = {
                        xiaojiBubble = null
                        val combined = buildString {
                            append(snippet)
                            if (xiaojiQuestion.isNotBlank()) append("\n\n").append(xiaojiQuestion.trim())
                        }
                        xiaojiFull = combined
                    }) { Text("打开小记助手", color = SunColors.Accent, fontSize = 12.sp) }
                }
            }
            }
        }
    }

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
                    0 -> { val prefix = "// "; processRange.forEach { if (lines[it].isNotBlank()) lines[it] = prefix + lines[it] } }
                    1 -> { val suffix = ";"; processRange.forEach { lines[it] = lines[it] + suffix } }
                    2 -> { val sortedPart = lines.subList(processRange.first, processRange.last + 1).sorted(); for (i in sortedPart.indices) lines[processRange.first + i] = sortedPart[i] }
                    3 -> {
                        val seen = mutableSetOf<String>()
                        val newPart = lines.subList(processRange.first, processRange.last + 1).filter { seen.add(it) }
                        for (i in newPart.indices) lines[processRange.first + i] = newPart[i]
                        lines.subList(processRange.first + newPart.size, processRange.last + 1).clear()
                    }
                }
                val newText = lines.joinToString("\n")
                if (newText != fullText) setFullText(newText, 0)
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
            if (pagedMode) {
                if (offset > pageStart + value.text.length) ensureLoaded(offset, allowMore = true)
                loadPage(offset)
            }
            val s0 = (offset - pageStart).coerceIn(0, value.text.length)
            value = TextFieldValue(value.text, TextRange(s0))
            reveal = s0
        })
    }

    if (saveAsOpen) {
        InputDialog(title = "另存为", label = "文件名", initial = (state.file ?: file).name, confirmText = "保存", onDismiss = { saveAsOpen = false }, onConfirm = { name ->
            saveAsOpen = false
            vm.saveAs(name, editedFullString()) { ok ->
                if (ok) {
                    burstKey++
                    // 另存为后文件路径与语法可能变化：按新路径重新载入，把光标定位回原位置。
                    val target = File((state.file ?: file).parentFile, name)
                    val caretFull = pageStart + value.selection.end
                    vm.open(target)
                    reveal = caretFull.coerceIn(0, if (pagedMode) fullSb.length else value.text.length)
                }
            }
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

    // 语法列表采用 MT 内置语法/编辑器语言，不再展示独立语法插件安装说明。
    if (pluginInfo) {
        AlertDialog(
            onDismissRequest = { pluginInfo = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("语法", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            vm.setSyntaxPlugin(null)
                            pluginInfo = false
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = state.plugin.isNullOrEmpty(),
                            onClick = { vm.setSyntaxPlugin(null); pluginInfo = false }
                        )
                        Text("自动（按文件扩展名）", color = if (state.plugin.isNullOrEmpty()) SunColors.Accent else SunColors.TextPrimary, fontSize = 13.sp)
                    }
                    EditorSyntaxPlugins.all().forEach { syntax ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.setSyntaxPlugin(syntax.id)
                                pluginInfo = false
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = state.plugin == syntax.id,
                                onClick = { vm.setSyntaxPlugin(syntax.id); pluginInfo = false }
                            )
                            Text("MT · ${syntax.name}", color = if (state.plugin == syntax.id) SunColors.Accent else SunColors.TextPrimary, fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pluginInfo = false }) { Text("关闭", color = SunColors.Accent, fontSize = 13.sp) } }
        )
    }
}
}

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
                            RadioButton(selected = opIndex == i, onClick = { opIndex = i }, modifier = Modifier.padding(vertical = 4.dp))
                            Text(ops[i], color = SunColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("选择操作范围", color = SunColors.TextSecondary, fontSize = 13.sp)
                LazyColumn(modifier = Modifier.heightIn(max = 120.dp)) {
                    items(scopes.size) { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = scopeIndex == i, onClick = { scopeIndex = i }, modifier = Modifier.padding(vertical = 4.dp))
                            Text(scopes[i], color = SunColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(opIndex, scopeIndex) }) { Text("执行", color = SunColors.Accent, fontSize = 13.sp) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) } }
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

private fun lineStartsForGutter(offset: Int, starts: IntArray): Int {
    var lo = 0; var hi = starts.lastIndex
    while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (starts[mid] <= offset) lo = mid else hi = mid - 1 }
    return lo
}

@Composable
private fun VerticalEditorScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
    onDrag: (Boolean) -> Unit
) {
    BoxWithConstraints(modifier.background(Color(0x22000000), RoundedCornerShape(4.dp)).pointerInput(scrollState.maxValue) {
        detectVerticalDragGestures(
            onDragStart = { onDrag(true) },
            onDragEnd = { onDrag(false) },
            onDragCancel = { onDrag(false) },
            onVerticalDrag = { change, drag ->
                change.consume()
                val range = scrollState.maxValue.coerceAtLeast(1)
                val delta = drag * range / size.height.coerceAtLeast(1)
                scrollState.dispatchRawDelta(delta)
            }
        )
    }) {
        val fraction = if (scrollState.maxValue > 0) (scrollState.value.toFloat() / scrollState.maxValue).coerceIn(0f, 1f) else 0f
        val thumbH = 28.dp.coerceAtMost(maxHeight)
        val travel = (maxHeight - thumbH).coerceAtLeast(0.dp)
        Box(Modifier.width(maxWidth).height(thumbH).offset(y = travel * fraction).padding(1.dp).background(Color(0x88000000), RoundedCornerShape(4.dp)))
    }
}

@Composable
private fun HorizontalEditorScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
    onDrag: (Boolean) -> Unit
) {
    BoxWithConstraints(modifier.background(Color(0x22000000), RoundedCornerShape(4.dp)).pointerInput(scrollState.maxValue) {
        detectHorizontalDragGestures(
            onDragStart = { onDrag(true) },
            onDragEnd = { onDrag(false) },
            onDragCancel = { onDrag(false) },
            onHorizontalDrag = { change, drag ->
                change.consume()
                val range = scrollState.maxValue.coerceAtLeast(1)
                val delta = drag * range / size.width.coerceAtLeast(1)
                scrollState.dispatchRawDelta(delta)
            }
        )
    }) {
        val fraction = if (scrollState.maxValue > 0) (scrollState.value.toFloat() / scrollState.maxValue).coerceIn(0f, 1f) else 0f
        val thumbW = 28.dp.coerceAtMost(maxWidth)
        val travel = (maxWidth - thumbW).coerceAtLeast(0.dp)
        Box(Modifier.height(maxHeight).width(thumbW).offset(x = travel * fraction).padding(1.dp).background(Color(0x88000000), RoundedCornerShape(4.dp)))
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
    pageStartLine: Int = 1,
    pageVisualStart: Int = 0,
    pageLineCount: Int = 1,
    lineStartList: IntArray = intArrayOf(0),
    pageStart: Int = 0,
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
            val last = minOf(pageLineCount - 1, first + visible)
            for (i in first..last) {
                if (i < 0) continue
                val y = topPaddingPx + i * lineHeightPx - scroll + baselinePx
                if (y < -lineHeightPx || y > size.height + lineHeightPx) continue
                val realLine = pageStartLine + i
                paint.color = when {
                    realLine - 1 == activeLine -> activeColor
                    realLine in bookmarks -> bookmarkColor
                    else -> normalColor
                }
                drawContext.canvas.nativeCanvas.drawText(realLine.toString(), x, y, paint)
            }
        } else {
            val firstRow = layout.getLineForVerticalPosition((scroll - topPaddingPx).coerceAtLeast(0f))
            val lastRow = layout.getLineForVerticalPosition((scroll - topPaddingPx + size.height).coerceAtLeast(0f))
            var lastNumber = -1
            for (row in firstRow..lastRow) {
                if (row < 0 || row >= layout.lineCount) continue
                val off = layout.getLineStart(row)
                val localLine = lineStartsForGutter(pageStart + off, lineStartList) - lineStartsForGutter(pageStart, lineStartList) + 1
                if (localLine == lastNumber) continue
                lastNumber = localLine
                val logical = pageStartLine + localLine - 1
                val y = topPaddingPx + layout.getLineTop(row) + baselinePx - scroll
                if (y < -lineHeightPx || y > size.height + lineHeightPx) continue
                paint.color = when {
                    logical - 1 == activeLine -> activeColor
                    logical in bookmarks -> bookmarkColor
                    else -> normalColor
                }
                drawContext.canvas.nativeCanvas.drawText(logical.toString(), x, y, paint)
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
private fun EditorMenu(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label, color = if (enabled) SunColors.TextPrimary else SunColors.TextTertiary.copy(alpha = 0.4f), fontSize = 12.5.sp) },
        leadingIcon = { Icon(icon, null, tint = if (enabled) SunColors.TextSecondary else SunColors.TextTertiary.copy(alpha = 0.35f), modifier = Modifier.size(17.dp)) },
        trailingIcon = trailing,
        enabled = enabled,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(36.dp)
    )
}

@Composable
private fun EditorSwitch(checked: Boolean, onCheckedChange: () -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = { onCheckedChange() },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = SunColors.Accent,
            uncheckedThumbColor = SunColors.TextTertiary,
            uncheckedTrackColor = SunColors.Surface4
        ),
        modifier = Modifier.scale(0.7f)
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
