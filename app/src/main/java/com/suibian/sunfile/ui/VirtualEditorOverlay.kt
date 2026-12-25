package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.ui.components.CircularReveal
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import com.suibian.sunfile.ui.editor.CodeColors
import com.suibian.sunfile.ui.editor.CompletionEngine
import com.suibian.sunfile.ui.editor.CompletionItem
import com.suibian.sunfile.ui.editor.CompletionResult
import com.suibian.sunfile.ui.editor.Lang
import com.suibian.sunfile.ui.editor.Syntax
import com.suibian.sunfile.ui.editor.SyntaxPlugins as EditorSyntaxPlugins
import com.suibian.sunfile.ui.editor.VirtualCodeEditor
import com.suibian.sunfile.ui.editor.VirtualEditorState
import com.suibian.sunfile.ui.editor.VirtualSelection
import com.suibian.sunfile.ui.theme.*
import com.suibian.sunfile.vm.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 保持旧调用入口不变；默认使用新编辑器，设置里可切回旧编辑器。 */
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
    var legacy by remember(file) { mutableStateOf(false) }
    // 32MB 以内默认使用全文虚拟化编辑器；菜单可切到旧编辑器，超大文件回退旧编辑器。
    if (!legacy && file.length() <= VIRTUAL_EDITOR_LOAD_LIMIT) {
        VirtualEditorWorkspaceOverlay(
            file = file, origin = origin, initialLine = initialLine, vm = vm, prefs = prefs,
            onEditorPrefs = onEditorPrefs, onSmoothMode = onSmoothMode,
            onOpenHex = onOpenHex, onCompareRevision = onCompareRevision,
            onOpenLegacy = { legacy = true }, onClose = onClose
        )
    } else {
        LegacyEditorOverlay(
            file = file, origin = origin, initialLine = initialLine, vm = vm, prefs = prefs,
            onEditorPrefs = onEditorPrefs, onSmoothMode = onSmoothMode,
            onOpenHex = onOpenHex, onCompareRevision = onCompareRevision, onClose = onClose
        )
    }
}

/**
 * 新的自绘 + 行虚拟化编辑器界面。外层沿用旧编辑器的工具/保存/查找习惯，
 * 文本、光标和选区由 [VirtualCodeEditor] 全文模型维护，不再按页截断。
 */
@Composable
fun VirtualEditorOverlay(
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
    val vmState by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = SunColors
    val codeColors = remember(palette) { CodeColors.of(palette) }
    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager

    var visible by remember { mutableStateOf(false) }
    var fontSize by remember(file) { mutableIntStateOf(prefs.editorFontSize) }
    var wrap by remember(file) { mutableStateOf(prefs.editorWrap) }
    var lineNumbers by remember(file) { mutableStateOf(prefs.editorLineNumbers) }
    var smoothMode by remember(file) { mutableStateOf(prefs.editorSmoothMode) }
    var editToolsOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }
    var replaceOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    var matches by remember(file) { mutableStateOf<List<Int>>(emptyList()) }
    var findTruncated by remember { mutableStateOf(false) }
    var gotoOpen by remember { mutableStateOf(false) }
    var batchOpen by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var previewOpen by remember { mutableStateOf(false) }
    var exitConfirm by remember { mutableStateOf(false) }
    var selectionMenu by remember { mutableStateOf(false) }
    var dragSelectionAnchor by remember { mutableIntStateOf(-1) }
    var showSymbolBar by remember { mutableStateOf(true) }
    var saveAsOpen by remember { mutableStateOf(false) }
    var completion by remember(file) { mutableStateOf<CompletionResult?>(null) }

    val editor = remember(file) { VirtualEditorState("") }
    val doc = editor.document
    val currentRevision = editor.revision
    val currentTextRevision = editor.textRevision
    var loadedToken by remember(file) { mutableIntStateOf(-1) }
    var cleanRevision by remember(file) { mutableLongStateOf(0L) }
    val dirty = currentTextRevision != cleanRevision

    LaunchedEffect(file) {
        visible = true
        vm.open(file)
    }

    // 初次打开/重新载入/恢复历史：把 ViewModel 的全文放进新文档模型。
    LaunchedEffect(vmState.syncToken, vmState.loading, vmState.saving) {
        if (vmState.loading || vmState.saving || vmState.file == null || vmState.error != null) return@LaunchedEffect
        if (vmState.syncToken != loadedToken) {
            val first = loadedToken < 0
            loadedToken = vmState.syncToken
            val text = vmState.text
            editor.setContent(text)
            cleanRevision = editor.textRevision
            if (first && initialLine > 1) {
                val line = (initialLine - 1).coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
                val off = doc.lineStart(line)
                editor.setSelection(off, off)
            }
        }
    }

    // 新编辑器不按页截断：后台逐块把整份文件载入文档；加载不算用户修改。
    LaunchedEffect(vmState.hasMore, vmState.loadingMore, vmState.loading) {
        if (!vmState.loading && vmState.hasMore && !vmState.loadingMore) {
            vm.loadMore { chunk ->
                val wasDirty = editor.textRevision != cleanRevision
                editor.appendLoaded(chunk)
                if (!wasDirty) cleanRevision = editor.textRevision
            }
        }
    }

    EditorSyntaxPlugins.ensureLoaded(context)
    val syntaxRevision = EditorSyntaxPlugins.revision
    val syntaxFileName = (vmState.file ?: file).name
    val plugin = remember(vmState.plugin, syntaxFileName, syntaxRevision) {
        if (!vmState.plugin.isNullOrEmpty()) EditorSyntaxPlugins.byId(vmState.plugin)
        else EditorSyntaxPlugins.specFor(syntaxFileName)
    }
    val effectivePlugin = if (smoothMode) null else plugin
    val textStyle = remember(fontSize) {
        TextStyle(
            color = Color.Black,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.55f).sp,
            fontFamily = FontFamily.Monospace
        )
    }

    fun snapshot(): String = doc.snapshotText()

    fun save(onDone: (Boolean) -> Unit = {}) {
        val rev = editor.textRevision
        vm.save(snapshot()) { ok ->
            if (ok) {
                cleanRevision = rev
                onDone(true)
            } else onDone(false)
        }
    }

    fun closeNow() {
        scope.launch {
            visible = false
            delay(200)
            vm.reset()
            onClose()
        }
    }

    fun close() {
        if (editor.textRevision != cleanRevision) exitConfirm = true else closeNow()
    }

    fun setSmoothMode(enabled: Boolean) {
        smoothMode = enabled
        onSmoothMode(enabled)
        if (enabled) completion = null
    }

    fun selectedText(): String {
        val sel = doc.selection
        return if (sel.start < sel.end) doc.substring(sel.start, sel.end) else ""
    }

    fun copySelection() {
        val text = selectedText()
        if (text.isEmpty()) return
        clipboard.setPrimaryClip(ClipData.newPlainText("text", text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    fun cutSelection() {
        val text = selectedText()
        if (text.isEmpty()) return
        clipboard.setPrimaryClip(ClipData.newPlainText("text", text))
        editor.replaceSelection("")
        Toast.makeText(context, "已剪切", Toast.LENGTH_SHORT).show()
    }

    fun paste() {
        val clip = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
        if (clip == null) Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
        else editor.replaceSelection(clip)
    }

    fun translateSelection() {
        val text = selectedText()
        if (text.isEmpty()) return
        val send = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        }
        runCatching { context.startActivity(Intent.createChooser(send, "翻译")) }
            .onFailure { Toast.makeText(context, "没有可用的翻译应用", Toast.LENGTH_SHORT).show() }
        selectionMenu = false
    }

    fun openXiaoji() {
        val text = selectedText()
        if (text.isEmpty()) return
        selectionMenu = false
        val handler = XiaojiEntry.onOpen
        if (handler != null) handler(text)
        else Toast.makeText(context, "小记助手当前不可用", Toast.LENGTH_SHORT).show()
    }

    fun selectCurrentLine() {
        val caret = doc.selection.caret
        val line = doc.lineOfOffset(caret)
        editor.setSelection(doc.lineStart(line), doc.lineEnd(line))
    }

    fun selectWordAt(offset: Int) {
        val line = doc.lineOfOffset(offset)
        val s = doc.lineStart(line)
        val e = doc.lineEnd(line)
        var a = offset.coerceIn(s, e)
        var b = a
        while (a > s && isVirtualEditorWord(doc.charAt(a - 1))) a--
        while (b < e && isVirtualEditorWord(doc.charAt(b))) b++
        if (a == b) editor.setSelection(s, e) else editor.setSelection(a, b)
    }

    LaunchedEffect(currentRevision) {
        if (doc.selection.collapsed) selectionMenu = false
    }

    fun copyLine() {
        val line = doc.lineOfOffset(doc.selection.caret)
        clipboard.setPrimaryClip(ClipData.newPlainText("line", doc.lineText(line)))
        Toast.makeText(context, "已复制当前行", Toast.LENGTH_SHORT).show()
    }

    fun deleteCurrentLine() {
        val line = doc.lineOfOffset(doc.selection.caret)
        val start = doc.lineStart(line)
        val end = if (line + 1 < doc.lineCount) doc.lineStart(line + 1) else doc.length
        val newLength = doc.length - (end - start)
        val caret = start.coerceIn(0, newLength)
        editor.replaceRange(start, end, "", VirtualSelection(caret, caret))
    }

    fun clearCurrentLine() {
        val line = doc.lineOfOffset(doc.selection.caret)
        val start = doc.lineStart(line)
        val end = doc.lineEnd(line)
        editor.replaceRange(start, end, "", VirtualSelection(start, start))
    }

    fun transformLine(upper: Boolean) {
        val line = doc.lineOfOffset(doc.selection.caret)
        val start = doc.lineStart(line)
        val end = doc.lineEnd(line)
        val text = doc.substring(start, end)
        val changed = if (upper) text.uppercase() else text.lowercase()
        if (changed != text) editor.replaceRange(start, end, changed, VirtualSelection(start + changed.length, start + changed.length))
    }

    fun toggleCommentLine() {
        val sel = doc.selection
        val from = doc.lineOfOffset(sel.minOf()) + 1
        val to = doc.lineOfOffset((sel.maxOf() - 1).coerceAtLeast(sel.minOf())) + 1
        val result = toggleComment(snapshot(), from, to, commentPrefix(vmState.lang))
        if (result != null) {
            val newText = result.first
            val a = result.second.first.coerceIn(0, newText.length)
            val b = (if (result.second.last < result.second.first) result.second.first else result.second.last + 1)
                .coerceIn(a, newText.length)
            editor.replaceRange(0, doc.length, newText, VirtualSelection(a, b))
        }
    }

    fun jumpToMatch(index: Int) {
        if (matches.isEmpty()) return
        val safe = ((index % matches.size) + matches.size) % matches.size
        findIndex = safe
        val start = matches[safe]
        editor.setSelection(start, (start + findQuery.length).coerceAtMost(doc.length))
    }

    fun applyCompletion(item: CompletionItem) {
        val comp = completion ?: return
        val start = comp.replaceStart.coerceIn(0, doc.length)
        val end = comp.replaceEnd.coerceIn(start, doc.length)
        val body = item.snippetBody
        if (body != null) {
            val exp = CompletionEngine.expandSnippet(body)
            val insert = exp.text
            val caret = start + exp.firstCursor
            editor.replaceRange(start, end, insert, VirtualSelection(caret, caret))
        } else {
            val caret = start + item.insert.length
            editor.replaceRange(start, end, item.insert, VirtualSelection(caret, caret))
        }
        completion = null
    }

    LaunchedEffect(showFind, findQuery, currentTextRevision) {
        if (!showFind || findQuery.isEmpty()) {
            matches = emptyList()
            findTruncated = false
            return@LaunchedEffect
        }
        delay(if (doc.length > 200_000) 220 else 70)
        val query = findQuery
        val text = snapshot()
        val found = withContext(Dispatchers.Default) {
            runCatching {
                val out = ArrayList<Int>()
                var i = 0
                while (i <= text.length - query.length) {
                    val at = text.indexOf(query, i, ignoreCase = true)
                    if (at < 0) break
                    out.add(at)
                    if (out.size >= 5000) return@runCatching out to true
                    i = at + query.length.coerceAtLeast(1)
                }
                out to false
            }.getOrDefault(emptyList<Int>() to false)
        }
        matches = found.first
        findTruncated = found.second
        if (findIndex !in matches.indices) findIndex = 0
    }

    // 光标附近单词变化时后台计算补全，浮窗放在编辑区下方。
    LaunchedEffect(currentRevision, currentTextRevision, prefs.editorCompletion, smoothMode, vmState.lang) {
        if (smoothMode || !prefs.editorCompletion) {
            completion = null
            return@LaunchedEffect
        }
        val sel = doc.selection
        if (!sel.collapsed) {
            completion = null
            return@LaunchedEffect
        }
        delay(90)
        val textRev = editor.textRevision
        val caret = sel.caret
        val text = snapshot()
        val next = withContext(Dispatchers.Default) {
            runCatching {
                CompletionEngine.suggest(
                    vmState.lang, text, caret, 12,
                    baseDir = (vmState.file ?: file).parentFile,
                    manual = false
                )
            }.getOrNull()
        }
        if (editor.textRevision == textRev && doc.selection.collapsed && doc.selection.caret == caret) {
            completion = next?.takeIf { it.items.isNotEmpty() }
        }
    }

    BackHandler(enabled = true) {
        when {
            exitConfirm -> exitConfirm = false
            gotoOpen -> gotoOpen = false
            batchOpen -> batchOpen = false
            showHistory -> showHistory = false
            previewOpen -> previewOpen = false
            replaceOpen -> replaceOpen = false
            showFind -> showFind = false
            menuOpen -> menuOpen = false
            editToolsOpen -> editToolsOpen = false
            else -> close()
        }
    }

    CircularReveal(origin = origin, visible = visible, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Color.White).navigationBarsPadding().imePadding()) {
            Column(Modifier.fillMaxWidth().background(SunColors.Surface1).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().height(Mt.BarHeight).padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorIcon(Icons.AutoMirrored.Filled.ArrowBack, "返回") { close() }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                vmState.file?.name ?: file.name,
                                color = SunColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (dirty) {
                                Spacer(Modifier.width(5.dp))
                                Box(Modifier.size(5.dp).clip(CircleShape).background(SunColors.Warning))
                            }
                        }
                        Text(
                            (vmState.file ?: file).parent ?: "",
                            color = SunColors.TextTertiary,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (vmState.lang == Lang.HTML || vmState.lang == Lang.MARKDOWN) {
                        EditorIcon(Icons.Outlined.Visibility, "预览") { previewOpen = true }
                    }
                    EditorIcon(Icons.Default.Undo, "撤销", enabled = remember(currentRevision) { doc.canUndo }) {
                        editor.undo()
                    }
                    EditorIcon(Icons.Default.Redo, "重做", enabled = remember(currentRevision) { doc.canRedo }) {
                        editor.redo()
                    }
                    SaveButton(
                        saving = vmState.saving,
                        enabled = !vmState.hasMore && !vmState.loadingMore,
                        burstKey = 0,
                        onSave = { save() }
                    )
                    Box {
                        IconButton(onClick = { editToolsOpen = true }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Edit, "编辑工具", tint = SunColors.TextSecondary, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(
                            expanded = editToolsOpen,
                            onDismissRequest = { editToolsOpen = false },
                            modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                        ) {
                            EditorMenu("批量行操作", Icons.Default.FormatListBulleted) { editToolsOpen = false; batchOpen = true }
                            EditorMenu("跳转到行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; gotoOpen = true }
                            EditorMenu("字号 +", Icons.Default.Add) { editToolsOpen = false; fontSize = (fontSize + 1).coerceAtMost(28); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("字号 −", Icons.Default.Remove) { editToolsOpen = false; fontSize = (fontSize - 1).coerceAtLeast(6); onEditorPrefs(fontSize, null, null, null) }
                            EditorMenu("选中当前行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; selectCurrentLine() }
                            EditorMenu("复制行", Icons.Default.ContentCopy) { editToolsOpen = false; copyLine() }
                            EditorMenu("删除行", Icons.Default.Delete) { editToolsOpen = false; deleteCurrentLine() }
                            EditorMenu("清空行", Icons.Default.Clear) { editToolsOpen = false; clearCurrentLine() }
                            EditorMenu("转换为大写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(true) }
                            EditorMenu("转换为小写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(false) }
                            EditorMenu("切换注释", Icons.Default.Code) { editToolsOpen = false; toggleCommentLine() }
                            EditorMenu("复制文件路径", Icons.Default.ContentCopy) {
                                editToolsOpen = false
                                clipboard.setPrimaryClip(ClipData.newPlainText("path", (vmState.file ?: file).absolutePath))
                                Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.MoreVert, "更多", tint = SunColors.TextSecondary, modifier = Modifier.size(19.dp))
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                        ) {
                            EditorMenu("查找/替换", Icons.Default.FindReplace) { menuOpen = false; showFind = true }
                            EditorMenu("全选", Icons.Default.SelectAll) { menuOpen = false; editor.selectAll() }
                            EditorMenu("复制选区", Icons.Default.ContentCopy) { menuOpen = false; copySelection() }
                            EditorMenu("剪切选区", Icons.Default.ContentCut) { menuOpen = false; cutSelection() }
                            EditorMenu("粘贴", Icons.Default.ContentPaste) { menuOpen = false; paste() }
                            EditorMenu("自动换行", Icons.Default.WrapText, trailing = {
                                EditorSwitch(wrap) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                            }) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                            EditorMenu("显示行号", Icons.Default.FormatLineSpacing, trailing = {
                                EditorSwitch(lineNumbers) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                            }) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                            EditorMenu("历史版本", Icons.Default.History) { menuOpen = false; showHistory = true }
                            EditorMenu("另存为…", Icons.Default.Save) { menuOpen = false; saveAsOpen = true }
                            EditorMenu("显示符号栏", Icons.Default.Code, trailing = {
                                EditorSwitch(showSymbolBar) { menuOpen = false; showSymbolBar = !showSymbolBar }
                            }) { menuOpen = false; showSymbolBar = !showSymbolBar }
                            EditorMenu("重新载入", Icons.Default.Refresh) { menuOpen = false; vm.reload() }
                            EditorMenu("换行符：${vmState.newline}", Icons.Default.FormatLineSpacing) {
                                menuOpen = false
                                vm.setNewline(if (vmState.newline == "LF") "CRLF" else "LF")
                            }
                            EditorMenu("流畅模式", Icons.Default.Bolt, trailing = {
                                EditorSwitch(smoothMode) { menuOpen = false; setSmoothMode(!smoothMode) }
                            }) { menuOpen = false; setSmoothMode(!smoothMode) }
                            EditorMenu("十六进制编辑器", Icons.Default.FormatLineSpacing) {
                                menuOpen = false
                                onOpenHex(vmState.file ?: file)
                            }
                            EditorMenu("格式化文档", Icons.Default.Code) {
                                menuOpen = false
                                val formatted = when (vmState.lang) {
                                    Lang.JSON -> Syntax.formatJson(snapshot())
                                    Lang.XML, Lang.HTML -> Syntax.formatXml(snapshot())
                                    else -> null
                                }
                                if (formatted != null) editor.replaceRange(0, doc.length, formatted, VirtualSelection(0, 0))
                                else Toast.makeText(context, "不支持格式化", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(24.dp).background(SunColors.Surface1).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val sel = doc.selection
                    val caretLine = doc.lineOfOffset(sel.caret) + 1
                    val caretColumn = sel.caret - doc.lineStart(caretLine - 1) + 1
                    Text(
                        "$caretLine:$caretColumn   ${doc.lineCount} 行   ${vmState.newline}   ${doc.length} 字符",
                        color = SunColors.TextTertiary,
                        style = NumberStyle
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (dirty) {
                            Text("未保存", color = SunColors.Warning, fontSize = 9.sp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(vmState.encoding, color = SunColors.TextTertiary, fontSize = 9.sp)
                    }
                }
            }

            if (showFind) {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 6.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.weight(1f).background(Color(0xFFF5F5F5), RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            if (findQuery.isEmpty()) Text("查找", color = Color.Gray, fontSize = 13.sp)
                            BasicTextField(
                                value = findQuery,
                                onValueChange = { findQuery = it; findIndex = 0 },
                                textStyle = TextStyle(fontSize = 13.sp, color = Color.Black),
                                singleLine = true,
                                cursorBrush = SolidColor(SunColors.Accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (matches.isEmpty()) "0/0" else "${findIndex.coerceIn(matches.indices) + 1}/${matches.size}",
                            color = Color.Gray, fontSize = 11.sp
                        )
                        IconButton(onClick = { if (matches.isNotEmpty()) jumpToMatch(findIndex - 1) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "上一个", tint = Color.DarkGray, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { if (matches.isNotEmpty()) jumpToMatch(findIndex + 1) }, modifier = Modifier.size(28.dp)) {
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
                            Box(
                                Modifier.weight(1f).background(Color(0xFFF5F5F5), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                if (replaceQuery.isEmpty()) Text("替换为", color = Color.Gray, fontSize = 13.sp)
                                BasicTextField(
                                    value = replaceQuery,
                                    onValueChange = { replaceQuery = it },
                                    textStyle = TextStyle(fontSize = 13.sp, color = Color.Black),
                                    singleLine = true,
                                    cursorBrush = SolidColor(SunColors.Accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = {
                                if (findQuery.isNotEmpty() && matches.isNotEmpty() && findIndex in matches.indices) {
                                    val start = matches[findIndex]
                                    if (start >= 0 && start + findQuery.length <= doc.length) {
                                        editor.replaceRange(start, start + findQuery.length, replaceQuery, VirtualSelection(start + replaceQuery.length, start + replaceQuery.length))
                                        findIndex = (findIndex + 1).coerceAtMost((matches.size - 1).coerceAtLeast(0))
                                    }
                                }
                            }) { Text("替换", color = SunColors.Accent, fontSize = 12.sp) }
                            TextButton(onClick = {
                                if (findQuery.isNotEmpty()) {
                                    var text = snapshot()
                                    val query = findQuery
                                    val replacement = replaceQuery
                                    val count = runCatching {
                                        var n = 0
                                        var i = 0
                                        val sb = StringBuilder()
                                        while (i <= text.length - query.length) {
                                            val at = text.indexOf(query, i, ignoreCase = true)
                                            if (at < 0) break
                                            sb.append(text, i, at).append(replacement)
                                            i = at + query.length
                                            n++
                                        }
                                        if (n == 0) 0 else {
                                            sb.append(text, i, text.length)
                                            text = sb.toString()
                                            n
                                        }
                                    }.getOrDefault(0)
                                    if (count > 0) {
                                        editor.replaceRange(0, doc.length, text, VirtualSelection(0, 0))
                                        Toast.makeText(context, "已替换 $count 处", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }) { Text("全部替换", color = SunColors.Accent, fontSize = 12.sp) }
                        }
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
                VirtualCodeEditor(
                    state = editor,
                    modifier = Modifier.fillMaxSize(),
                    textStyle = textStyle,
                    lineNumbers = lineNumbers,
                    wrap = wrap,
                    plugin = effectivePlugin,
                    codeColors = codeColors,
                    initialLine = (initialLine - 1).coerceAtLeast(0),
                    onLongPressOffset = { offset ->
                        selectWordAt(offset)
                        dragSelectionAnchor = doc.selection.start
                        selectionMenu = true
                    },
                    onDragSelectOffset = { offset ->
                        val anchor = dragSelectionAnchor
                        if (anchor >= 0) {
                            selectionMenu = true
                            editor.setSelection(anchor, offset)
                        }
                    }
                )
                if (selectionMenu && !doc.selection.collapsed) {
                    Row(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .shadow(8.dp, RoundedCornerShape(12.dp))
                            .clip(RoundedCornerShape(12.dp))
                            .background(SunColors.Surface4)
                    ) {
                        TextButton(onClick = { editor.selectAll(); selectionMenu = false }) { Text("全选", fontSize = 12.sp) }
                        TextButton(onClick = { copySelection(); selectionMenu = false }) { Text("复制", fontSize = 12.sp) }
                        TextButton(onClick = { cutSelection(); selectionMenu = false }) { Text("剪切", fontSize = 12.sp) }
                        TextButton(onClick = { paste(); selectionMenu = false }) { Text("粘贴", fontSize = 12.sp) }
                        TextButton(onClick = { translateSelection() }) { Text("翻译", fontSize = 12.sp) }
                        TextButton(onClick = { openXiaoji() }) { Text("小记助手", fontSize = 12.sp) }
                        TextButton(onClick = { selectionMenu = false }) { Text("关闭", fontSize = 12.sp) }
                    }
                }
                val comp = completion
                if (comp != null && comp.items.isNotEmpty() && !smoothMode) {
                    Column(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .widthIn(max = 520.dp)
                            .heightIn(max = 210.dp)
                            .shadow(8.dp, RoundedCornerShape(12.dp))
                            .clip(RoundedCornerShape(12.dp))
                            .background(SunColors.Surface4)
                    ) {
                        LazyColumn(Modifier.heightIn(max = 150.dp)) {
                            items(comp.items.size) { i ->
                                CompletionRow(comp.items[i], i == 0) { applyCompletion(comp.items[i]) }
                            }
                        }
                        CompletionDoc(comp.items.firstOrNull())
                    }
                }
            }
            if (showSymbolBar) {
                val symbols = listOf("{", "}", "[", "]", "(", ")", "<", ">", "=", "\"", "'", ";", ":", ".", ",", "+", "-", "*", "/", "|", "&", "_", "!", "?")
                LazyRow(
                    modifier = Modifier.fillMaxWidth().background(Color.White).padding(vertical = 2.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(symbols.size) { i ->
                        val symbol = symbols[i]
                        Box(
                            modifier = Modifier.size(width = 32.dp, height = 24.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFF5F5F5))
                                .clickable { editor.replaceSelection(symbol) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(symbol, color = Color.Black, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }

    if (saveAsOpen) {
        InputDialog(
            title = "另存为",
            label = "文件名",
            initial = (vmState.file ?: file).name,
            confirmText = "保存",
            onDismiss = { saveAsOpen = false },
            onConfirm = { name ->
                saveAsOpen = false
                val rev = editor.textRevision
                vm.saveAs(name, snapshot()) { ok ->
                    if (ok) cleanRevision = rev
                }
            }
        )
    }

    if (gotoOpen) {
        val total = doc.lineCount
        InputDialog(
            title = "跳转到行",
            label = "行号（1 - $total）",
            initial = "",
            confirmText = "跳转",
            onDismiss = { gotoOpen = false },
            onConfirm = { text ->
                val line = text.trim().toIntOrNull()
                if (line == null || line !in 1..doc.lineCount) {
                    Toast.makeText(context, "请输入有效行号：1–${doc.lineCount}", Toast.LENGTH_SHORT).show()
                } else {
                    gotoOpen = false
                    val off = doc.lineStart(line - 1)
                    editor.setSelection(off, off)
                }
            }
        )
    }

    if (batchOpen) {
        val total = doc.lineCount
        val sel = doc.selection
        val selectedRange = if (sel.collapsed) 0..(total - 1).coerceAtLeast(0)
        else doc.lineOfOffset(sel.start)..doc.lineOfOffset(sel.end)
        BatchOperationDialog(
            totalLines = total,
            selectedRange = selectedRange,
            onConfirm = { op, scopeIndex ->
                batchOpen = false
                val oldText = snapshot()
                val lines = oldText.split('\n').toMutableList()
                if (lines.isEmpty()) return@BatchOperationDialog
                val from = if (scopeIndex == 0) 0 else selectedRange.first.coerceIn(0, lines.lastIndex)
                val to = if (scopeIndex == 0) lines.lastIndex else selectedRange.last.coerceIn(from, lines.lastIndex)
                when (op) {
                    0 -> for (i in from..to) if (lines[i].isNotBlank()) lines[i] = "// " + lines[i]
                    1 -> for (i in from..to) lines[i] = lines[i] + ";"
                    2 -> {
                        val part = lines.subList(from, to + 1).sorted()
                        for (i in part.indices) lines[from + i] = part[i]
                    }
                    3 -> {
                        val seen = mutableSetOf<String>()
                        val newPart = lines.subList(from, to + 1).filter { seen.add(it) }
                        for (i in newPart.indices) lines[from + i] = newPart[i]
                        lines.subList(from + newPart.size, to + 1).clear()
                    }
                }
                val newText = lines.joinToString("\n")
                if (newText != oldText) {
                    editor.replaceRange(0, doc.length, newText, VirtualSelection(0, 0))
                }
            },
            onDismiss = { batchOpen = false }
        )
    }

    if (showHistory) {
        HistorySheet(
            revisions = vm.revisions(),
            revisionCount = vmState.revisionCount,
            onPreview = { rev -> vm.revisionContent(rev) },
            onRestore = { rev -> vm.restoreToEditor(rev); showHistory = false },
            onCompare = { rev -> showHistory = false; onCompareRevision(rev.snapshot, vmState.file ?: file) },
            onClear = { vm.clearHistory(); showHistory = false },
            onDismiss = { showHistory = false }
        )
    }

    if (previewOpen) {
        val content = remember(currentTextRevision, previewOpen) { doc.snapshotText() }
        PreviewOverlay(
            file = vmState.file ?: file,
            content = content,
            markdown = vmState.lang == Lang.MARKDOWN,
            onClose = { previewOpen = false }
        )
    }

    if (exitConfirm) {
        AlertDialog(
            onDismissRequest = { exitConfirm = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("还有未保存的修改", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = { Text("关闭前要保存吗？", color = SunColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    save { ok ->
                        if (ok) {
                            exitConfirm = false
                            closeNow()
                        }
                    }
                }) { Text("保存并退出", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { exitConfirm = false; closeNow() }) { Text("直接退出", color = SunColors.Danger, fontSize = 13.sp) }
                    TextButton(onClick = { exitConfirm = false }) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
                }
            }
        )
    }
}

private fun VirtualSelection.minOf(): Int = start
private fun VirtualSelection.maxOf(): Int = end

private fun isVirtualEditorWord(c: Char): Boolean =
    c.isLetterOrDigit() || c == '_' || c == '$'
