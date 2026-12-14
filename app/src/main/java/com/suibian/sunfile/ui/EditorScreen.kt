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
private const val EDIT_DISPLAY_LIMIT = 2_000_000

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
    var showSymbolBar by remember(file) { mutableStateOf(true) }
    var compDrag by remember(file) { mutableFloatStateOf(0f) }
    var lineInfo by remember(file) { mutableStateOf(LineInfo(intArrayOf(0), 0)) }
    LaunchedEffect(value.text) {
        val t = value.text
        if (t.length > 60_000) delay(250)
        val computed = withContext(Dispatchers.Default) {
            val offsets = IntArray(1 + t.count { it == '\n' })
            var n = 1
            var longest = 0
            var cur = 0
            t.forEachIndexed { i, c ->
                if (c == '\n') {
                    if (cur > longest) longest = cur
                    cur = 0
                    offsets[n++] = i + 1
                } else cur++
            }
            if (cur > longest) longest = cur
            LineInfo(offsets, longest)
        }
        if (t == value.text) lineInfo = computed
        if (computed.maxLine > GIANT_LINE_LIMIT && !giantToastShown) {
            giantToastShown = true
            Toast.makeText(context, "检测到超长行，已自动换行以保证流畅", Toast.LENGTH_SHORT).show()
        }
    }
    val lineStarts = lineInfo.offsets
    val totalLines = lineStarts.size
    val caret = value.selection.end
    val caretLine = lineStarts.binarySearch(caret).let { if (it < 0) -it - 1 else it + 1 }
    val caretColumn = caret - lineStarts[caretLine - 1] + 1
    fun lineOfOffset(off: Int): Int {
        val arr = lineStarts
        var lo = 0; var hi = arr.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (arr[mid] <= off) lo = mid else hi = mid - 1 }
        return lo + 1
    }
    var layout by remember(file) { mutableStateOf<TextLayoutResult?>(null) }
    var reveal by remember(file) { mutableStateOf<Int?>(null) }
    var initialPending by remember(file, initialLine) { mutableStateOf(true) }
    var preferredMatch by remember(file) { mutableStateOf<Int?>(null) }    var preferredMatch by remember(file) { mutableStateOf<Int?>(null) }
    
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
    fun commit(next: TextFieldValue) {
        val old = value
        value = next
        if (old.text == next.text) return
        val delta = EditorDelta.between(old, next)
        redo.clear()
        undo.add(delta)
        while (undo.size > 1 && (undo.size > 150 || undo.sumOf { it.cost } > 4_000_000)) undo.removeAt(0)
        completion = null
        showFloatMenu = false
        lineAnchor = -1
        vm.updateText(next.text)
    }
    fun travel(back: Boolean) {
        val source = if (back) undo else redo
        val destination = if (back) redo else undo
        val d = source.lastOrNull() ?: return
        val from = if (back) d.after else d.before
        val to = if (back) d.before else d.after
        if (!value.text.startsWith(from, d.at)) {
            undo.clear(); redo.clear(); return
        }
        val t = value.text.replaceRange(d.at, d.at + from.length, to)
        source.removeAt(source.lastIndex)
        destination.add(d)
        value = TextFieldValue(t, if (back) d.oldSelection else d.newSelection)
        showFloatMenu = false
        completion = null
        snippetStops = emptyList()
        lineAnchor = -1
        reveal = value.selection.end
        vm.updateText(t)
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
        val anchorLine = lineAnchor
        if (anchorLine > 0 && anchorLine != line) {
            val a = minOf(anchorLine, line)
            val b = maxOf(anchorLine, line)
            value = value.copy(selection = TextRange(offsetOfLine(t, a), lineEndOffset(t, b)))
            lineAnchor = -1
        } else {
            lineAnchor = line
            value = value.copy(selection = TextRange(offsetOfLine(t, line), lineEndOffset(t, line)))
        }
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
        if (first || state.text != value.text) {
            val target = if (first) offsetOfLine(state.text, initialLine)
                else value.selection.end.coerceIn(0, state.text.length)
            value = TextFieldValue(state.text, TextRange(target))
            reveal = target
            undo.clear(); redo.clear()
            completion = null
            snippetStops = emptyList()
            showFloatMenu = false
            lineAnchor = -1
        }
    }

    val matches = remember(value.text, findQuery, showFind) {
        if (!showFind || findQuery.isEmpty()) emptyList() else buildList {
            var i = value.text.indexOf(findQuery, 0, ignoreCase = true)
            while (i >= 0) {
                add(i)
                i = value.text.indexOf(findQuery, i + findQuery.length, ignoreCase = true)
            }
        }
    }

    fun jumpTo(index: Int) {
        if (matches.isEmpty()) return
        val safe = ((index % matches.size) + matches.size) % matches.size
        findIndex = safe
        val start = matches[safe]
        reveal = start
        showFloatMenu = false
        completion = null
        value = value.copy(selection = TextRange(start, (start + findQuery.length).coerceAtMost(value.text.length)))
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
    val heavyMode = heavy || giantLine || state.totalBytes > 200_000
    val wrapMode = wrap || giantLine || state.totalBytes > 1_000_000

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
        if (value.text != state.baseline) {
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
                            if (value.text != state.baseline) {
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
                        onSave = { vm.save(value.text) { ok -> if (ok) burstKey++ } }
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
                            EditorMenu("查找/替换", Icons.Default.FindReplace) { menuOpen = false; showFloatMenu = false; preferredMatch = value.selection.min; showFind = true }
                            EditorMenu("跳转到行", Icons.Default.FormatLineSpacing) { menuOpen = false; gotoOpen = true }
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
                            EditorMenu(if (showSymbolBar) "隐藏符号栏" else "显示符号栏", Icons.Default.Code) { menuOpen = false; showSymbolBar = !showSymbolBar }
                            EditorMenu("复制文件路径", Icons.Default.ContentCopy) { menuOpen = false; clipboard.setPrimaryClip(ClipData.newPlainText("path", (state.file ?: file).absolutePath)); Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show() }
                            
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
                    Text("$caretLine:$caretColumn   $totalLines 行   ${value.text.length} 字符", color = SunColors.TextTertiary, style = NumberStyle)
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
                                onLongPressLine = { line -> if (line in 1..totalLines) selectLines(line) },
                                modifier = Modifier.width(42.dp).fillMaxHeight().background(gutterBgColor).pointerInput(totalLines, lineHpx, wrapMode, layout) {
                                    detectTapGestures(onLongPress = { pos ->
                                        if (lineHpx > 0f) {
                                            val line = if (wrapMode && layout != null) {
                                                val row = ((pos.y + vScroll.value - topPadPx) / lineHpx).toInt().coerceAtLeast(0)
                                                val off = runCatching {
                                                    layout.getOffsetForPosition(Offset(0f, row * lineHpx + lineHpx * 0.5f))
                                                }.getOrNull() ?: return@detectTapGestures
                                                lineOfOffset(off)
                                            } else {
                                                ((pos.y + vScroll.value - topPadPx) / lineHpx).toInt() + 1
                                            }
                                            if (line in 1..totalLines) selectLines(line)
                                        }
                                    })
                                }
                            )
                        }
                        
                        // 👇 纯净的 BasicTextField，不拦截手势，让系统自己去选词
                        // 系统长按工具条被 LocalTextToolbar 接管，改为显示自定义浮条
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
                            modifier = Modifier.weight(1f).fillMaxSize().heightIn(min = minFieldHeight)
                                .verticalScroll(vScroll)
                                .then(if (wrapMode) Modifier else Modifier.horizontalScroll(hScroll))
                                .onFocusChanged { if (!it.isFocused) completion = null }
                                .onPreviewKeyEvent { onKeyEvent(it) }
                                .padding(horizontal = 10.dp, vertical = topPad)
                        )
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
                                .pointerInput(comp) {
                                    // 下滑手势关闭面板（对标 MT）
                                    detectVerticalDragGestures(
                                        onVerticalDrag = { change, drag ->
                                            compDrag = (compDrag + drag).coerceAtLeast(0f)
                                            change.consume()
                                        },
                                        onDragEnd = {
                                            if (compDrag > 140f) completion = null
                                            compDrag = 0f
                                        },
                                        onDragCancel = { compDrag = 0f }
                                    )
                                }
                                .clip(SunShapes.Medium)
                                .background(SunColors.Surface4)
                        ) {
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
                    Row(
                        Modifier
                            .widthIn(max = maxWidth - 16.dp)
                            .onSizeChanged { menuSize = it }
                            .shadow(8.dp, RoundedCornerShape(16.dp))
                            .background(SunColors.Surface4, RoundedCornerShape(16.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            value = value.copy(selection = TextRange(0, value.text.length))
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("全选", fontSize = 12.5.sp, color = SunColors.TextPrimary) }
                        TextButton(onClick = {
                            clipboard.setPrimaryClip(ClipData.newPlainText("text", selectedText()))
                            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                            hide()
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("复制", fontSize = 12.5.sp, color = SunColors.TextPrimary) }
                        TextButton(onClick = {
                            clipboard.setPrimaryClip(ClipData.newPlainText("text", selectedText()))
                            commit(TextFieldValue(value.text.removeRange(sel.min, sel.max), TextRange(sel.min)))
                            hide()
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("剪切", fontSize = 12.5.sp, color = SunColors.TextPrimary) }
                        TextButton(onClick = {
                            val clip = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                            if (clip != null) replaceSelection(clip) else Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("粘贴", fontSize = 12.5.sp, color = SunColors.TextPrimary) }
                        TextButton(onClick = {
                            findQuery = selectedText()
                            replaceOpen = false
                            preferredMatch = sel.min
                            showFind = true
                            hide()
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("搜索", fontSize = 12.5.sp, color = SunColors.Accent) }
                        TextButton(onClick = {
                            val send = Intent(Intent.ACTION_PROCESS_TEXT).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_PROCESS_TEXT, selectedText())
                                putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
                            }
                            hide()
                            runCatching { context.startActivity(Intent.createChooser(send, "翻译")) }
                                .onFailure { Toast.makeText(context, "没有可用的翻译应用", Toast.LENGTH_SHORT).show() }
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) { Text("翻译", fontSize = 12.5.sp, color = SunColors.Accent) }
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
                    val top = (topPadPx + rect.top - lineHpx * 2f).toInt()
                    val bottom = (topPadPx + rect.bottom + lineHpx * 2f - viewH).toInt()
                    vScroll.scrollTo(
                        when {
                            top > vScroll.value -> top.coerceAtLeast(0)
                            bottom > vScroll.value -> bottom.coerceAtLeast(0)
                            else -> vScroll.value
                        }
                    )
                    if (!wrapMode) hScroll.scrollTo((rect.left - with(density) { 40.dp.toPx() }).toInt().coerceAtLeast(0))
                }

                LaunchedEffect(state.hasMore, state.loadingMore) {
                    if (!state.hasMore) return@LaunchedEffect
                    snapshotFlow { vScroll.value to vScroll.maxValue }.collect { (v, max) ->
                        val live = vm.state.value
                        if (max > 0 && v >= max - lineHpx * 6 && live.hasMore && live.loadedBytes < AUTO_GROW_LIMIT && !live.loadingMore && value.text.length < EDIT_DISPLAY_LIMIT) {
                            vm.loadMore { chunk ->
                        if (value.text.length + chunk.length > EDIT_DISPLAY_LIMIT) {
                            if (!limitToastShown) { limitToastShown = true; Toast.makeText(context, "内容过大，已停止继续载入", Toast.LENGTH_SHORT).show() }
                        } else {
                            val t = value.text + chunk
                            value = value.copy(text = t, selection = value.selection)
                            vm.updateText(t)
                        }
                    }
                        }
                    }
                }
            }

            // ---------------- 继续载入 ----------------
            if (state.hasMore && !state.loading && (state.loadingMore || state.loadedBytes >= AUTO_GROW_LIMIT)) {
                Row(
                    Modifier.fillMaxWidth().height(28.dp).background(SunColors.Surface1).clickable(enabled = !state.loadingMore) {
                        vm.loadMore { chunk ->
                        if (value.text.length + chunk.length > EDIT_DISPLAY_LIMIT) {
                            if (!limitToastShown) { limitToastShown = true; Toast.makeText(context, "内容过大，已停止继续载入", Toast.LENGTH_SHORT).show() }
                        } else {
                            val t = value.text + chunk
                            value = value.copy(text = t, selection = value.selection)
                            vm.updateText(t)
                        }
                    }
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
                                        if (start >= 0 && start + findQuery.length <= value.text.length) {
                                            val newText = value.text.replaceRange(start, start + findQuery.length, replaceQuery)
                                            val at = start + replaceQuery.length
                                            snippetStops = emptyList()
                                            commit(TextFieldValue(newText, TextRange(at)))
                                            reveal = at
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
                                        val newText = value.text.replace(findQuery, replaceQuery, ignoreCase = true)
                                        if (newText != value.text) {
                                            val at = ((matches.firstOrNull() ?: 0) + replaceQuery.length).coerceAtMost(newText.length)
                                            snippetStops = emptyList()
                                            commit(TextFieldValue(newText, TextRange(at)))
                                            reveal = at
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
            value = TextFieldValue(value.text, TextRange(offset))
            reveal = offset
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
                TextButton(onClick = { vm.save(value.text) { ok -> if (ok) { exitConfirm = false; scope.launch { visible = false; delay(200); vm.reset(); onClose() } } } }) { Text("保存并退出", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { exitConfirm = false; scope.launch { visible = false; delay(200); vm.reset(); onClose() } }) { Text("直接退出", color = SunColors.Danger, fontSize = 13.sp) }
            }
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
    onLongPressLine: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val labelPx = with(density) { 9.sp.toPx() }
    val normalColor = SunColors.TextTertiary.copy(alpha = 0.55f).toArgb()
    val activeColor = SunColors.Accent.toArgb()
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
            val last = min(totalLines - 1, first + visible)
            for (i in first..last) {
                if (i < 0) continue
                val y = topPaddingPx + i * lineHeightPx - scroll + baselinePx
                if (y < -lineHeightPx || y > size.height + lineHeightPx) continue
                paint.color = if (i == activeLine) activeColor else normalColor
                drawContext.canvas.nativeCanvas.drawText((i + 1).toString(), x, y, paint)
            }
        } else {
            // 自动换行：视觉行 → 逻辑行映射，逻辑行的首个视觉行才画行号
            val firstRow = ((scroll - topPaddingPx) / lineHeightPx).toInt().coerceAtLeast(0)
            val visibleRows = (size.height / lineHeightPx).toInt() + 2
            for (row in firstRow until min(layout.lineCount, firstRow + visibleRows)) {
                val y = topPaddingPx + row * lineHeightPx - scroll
                if (y + lineHeightPx < 0f || y > size.height) continue
                val off = layout.getOffsetForPosition(Offset(0f, row * lineHeightPx + lineHeightPx * 0.5f))
                var lo = 0
                var hi = lineStarts.size - 1
                while (lo < hi) {
                    val mid = (lo + hi + 1) ushr 1
                    if (lineStarts[mid] <= off) lo = mid else hi = mid - 1
                }
                val line = lo + 1
                if (layout.getLineForOffset(lineStarts[line - 1]) != row) continue
                paint.color = if (line - 1 == activeLine) activeColor else normalColor
                drawContext.canvas.nativeCanvas.drawText(line.toString(), x, y + baselinePx, paint)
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
