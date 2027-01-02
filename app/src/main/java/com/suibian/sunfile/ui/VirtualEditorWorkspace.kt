package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.HistoryStore
import com.suibian.sunfile.data.Revision
import com.suibian.sunfile.data.StructuredDocument
import com.suibian.sunfile.ui.components.CircularReveal
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import com.suibian.sunfile.ui.editor.CodeColors
import com.suibian.sunfile.ui.editor.CompletionEngine
import com.suibian.sunfile.ui.editor.CompletionItem
import com.suibian.sunfile.ui.editor.CompletionResult
import com.suibian.sunfile.ui.editor.Lang
import com.suibian.sunfile.ui.editor.PagedTextStore
import com.suibian.sunfile.ui.editor.Syntax
import com.suibian.sunfile.ui.editor.SoraCodeEditorView
import com.suibian.sunfile.ui.editor.SyntaxPlugins as EditorSyntaxPlugins
import com.suibian.sunfile.ui.editor.VirtualEditorState
import com.suibian.sunfile.ui.editor.VirtualSelection
import com.suibian.sunfile.ui.theme.*
import com.suibian.sunfile.vm.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.io.File
import java.nio.charset.Charset

@Stable
class VirtualFileSession(initialFile: File) {
    var file by mutableStateOf(initialFile)
    val editor = VirtualEditorState("")
    var encoding by mutableStateOf("UTF-8")
    var newline by mutableStateOf("LF")
    var loading by mutableStateOf(true)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var cleanRevision by mutableLongStateOf(0L)
    var totalBytes by mutableStateOf(0L)
    var revisionCount by mutableIntStateOf(0)
    var placeholder by mutableStateOf(false)
    var paged by mutableStateOf<PagedTextStore?>(null)
    var pagedPage by mutableIntStateOf(0)
    var pagedPageCount by mutableIntStateOf(1)
    var pageStartLine by mutableIntStateOf(0)
    var pagedDirty by mutableStateOf(false)
    var pageTurning by mutableStateOf(false)
    var focusRequestTick by mutableIntStateOf(0)
    var syntaxPluginId by mutableStateOf<String?>(null)
    var bookmarks by mutableStateOf(setOf<Int>())
    val cursorHistory = mutableStateListOf<Int>()
    var cursorHistoryIndex by mutableIntStateOf(-1)

    val dirty: Boolean get() = pagedDirty || editor.textRevision != cleanRevision
    val lang: Lang
        get() {
            val plugin = syntaxPluginId?.takeIf { it.isNotEmpty() }?.let { EditorSyntaxPlugins.byId(it) }
            return Syntax.langForPlugin(plugin) ?: Syntax.langFor(file.name)
        }
}

private data class SideTreeItem(
    val file: File,
    val depth: Int,
    val isDir: Boolean,
    val expanded: Boolean
)

private data class SearchHit(
    val page: Int,
    val start: Int,
    val end: Int
)

// 连续、等距、等长的匹配压缩为一段；只为当前页提供惰性高亮视图。
private class SearchResults : AbstractList<SearchHit>() {
    private class Run(val base: Int, val page: Int, val start: Int, val length: Int, var step: Int = 0)
    private val runs = ArrayList<Run>()
    override var size = 0
        private set
    fun append(page: Int, start: Int, end: Int) {
        val last = runs.lastOrNull()
        if (last != null && last.page == page && last.length == end - start && size - last.base == 1)
            last.step = start - last.start
        if (last == null || last.page != page || last.length != end - start ||
            start != last.start + (size - last.base) * last.step) {
            runs.add(Run(size, page, start, end - start))
        }
        size++
    }
    override fun get(index: Int): SearchHit {
        require(index in indices)
        val pos = runs.binarySearchBy(index) { it.base }
        val run = runs[if (pos >= 0) pos else -pos - 2]
        val start = run.start + (index - run.base) * run.step
        return SearchHit(run.page, start, start + run.length)
    }
    fun ranges(page: Int): List<IntRange> {
        fun lowerBound(target: Int): Int {
            var lo = 0
            var hi = runs.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (runs[mid].page < target) lo = mid + 1 else hi = mid
            }
            return runs.getOrNull(lo)?.base ?: size
        }
        val base = lowerBound(page)
        val count = lowerBound(page + 1) - base
        return object : AbstractList<IntRange>() {
            override val size = count
            override fun get(index: Int): IntRange {
                val hit = this@SearchResults[base + index]
                return hit.start until hit.end
            }
        }
    }
}

private data class CrossHit(
    val session: VirtualFileSession,
    val page: Int,
    val offset: Int,
    val line: Int,
    val preview: String
)

internal const val VIRTUAL_EDITOR_LOAD_LIMIT = 256L * 1024 * 1024
private const val PAGED_EDITOR_THRESHOLD_BYTES = 160L * 1024
private const val MAX_CLIPBOARD_CHARS = 200_000
private const val VIRTUAL_EDITOR_CHUNK_BYTES = 1024 * 1024

private class HistorySnapshotFailure(val detail: String) : java.io.IOException("保存前历史版本写入失败：$detail")

private fun createEditorBackup(target: File) {
    if (!target.isFile || target.length() <= 0L) return
    val backup = File(target.parentFile, "${target.name}.bak")
    try {
        target.copyTo(backup, overwrite = true)
    } catch (error: Exception) {
        throw java.io.IOException("创建备份文件失败（${backup.name}）：${error.message ?: error.javaClass.simpleName}", error)
    }
}

private fun buildSideTree(root: File, expanded: Set<String>, limit: Int = 3000): List<SideTreeItem> {
    val out = ArrayList<SideTreeItem>()
    fun walk(dir: File, depth: Int) {
        if (out.size >= limit) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        val sorted = children.sortedWith(
            compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })
        )
        for (child in sorted) {
            if (out.size >= limit) return
            val isDir = runCatching { child.isDirectory }.getOrDefault(false)
            val isExpanded = isDir && child.absolutePath in expanded
            out.add(SideTreeItem(child, depth, isDir, isExpanded))
            if (isExpanded) walk(child, depth + 1)
        }
    }
    walk(root, 0)
    return out
}

@Composable
private fun SideTreeHeader(root: File, onNavigate: (File) -> Unit) {
    val context = LocalContext.current
    val parent = root.absoluteFile.parentFile
    var children by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun enter(dir: File) {
        children = emptyList()
        loading = true
        scope.launch {
            val accessible = withContext(Dispatchers.IO) {
                runCatching { dir.isDirectory && dir.canRead() && dir.canExecute() }.getOrDefault(false)
            }
            loading = false
            if (accessible) onNavigate(dir)
            else Toast.makeText(context, "目录不存在或无权访问", Toast.LENGTH_SHORT).show()
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("文件树", color = SunColors.TextTertiary, fontSize = 10.sp, modifier = Modifier.weight(1f))
        TextButton(enabled = parent != null && !loading, onClick = { parent?.let { enter(it) } }, contentPadding = PaddingValues(horizontal = 5.dp)) {
            Icon(Icons.Default.KeyboardArrowUp, null, modifier = Modifier.size(16.dp))
            Text("上级", fontSize = 11.sp)
        }
        TextButton(enabled = !loading, contentPadding = PaddingValues(horizontal = 5.dp), onClick = {
            loading = true
            scope.launch {
                // 单独枚举直属目录，避免展开的子树占满文件树条数上限。
                val dirs = withContext(Dispatchers.IO) {
                    runCatching { root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } }.getOrNull()
                }
                loading = false
                when {
                    dirs == null -> Toast.makeText(context, "无法读取目录", Toast.LENGTH_SHORT).show()
                    dirs.isEmpty() -> Toast.makeText(context, "没有下级目录", Toast.LENGTH_SHORT).show()
                    dirs.size == 1 -> enter(dirs.first())
                    else -> children = dirs
                }
            }
        }) {
            Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(16.dp))
            Text("下级", fontSize = 11.sp)
        }
    }
    if (children.isNotEmpty()) {
        val dirs = children
        AlertDialog(
            onDismissRequest = { children = emptyList() },
            title = { Text("选择下级目录") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(count = dirs.size, key = { dirs[it].absolutePath }) { index ->
                        val dir = dirs[index]
                        Row(Modifier.fillMaxWidth().clickable { enter(dir) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Folder, null, tint = SunColors.Folder, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(dir.name, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { children = emptyList() }) { Text("取消") } }
        )
    }
}

/** 多文件版本的高性能编辑器界面；每个标签页拥有独立的全文文档、选区与撤销栈。 */
@Composable
fun VirtualEditorWorkspaceOverlay(
    file: File,
    origin: Offset,
    initialLine: Int = 0,
    vm: EditorViewModel,
    prefs: AppPrefs,
    onEditorPrefs: (Int?, Boolean?, Boolean?, Boolean?) -> Unit,
    onSmoothMode: (Boolean) -> Unit = {},
    onOpenHex: (File) -> Unit,
    onCompareRevision: (File, File) -> Unit = { _, _ -> },
    onOpenLegacy: () -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val history = remember(context) { HistoryStore(context) }
    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
    val palette = SunColors
    val codeColors = remember(palette) { CodeColors.of(palette) }

    var rootDir by remember(file) { mutableStateOf(file.parentFile ?: file) }
    val sessions = remember(file) { mutableStateListOf<VirtualFileSession>().apply { add(VirtualFileSession(file)) } }
    var activeIndex by remember(file) { mutableIntStateOf(0) }
    val session = sessions.getOrNull(activeIndex) ?: sessions.firstOrNull() ?: VirtualFileSession(file)
    val editor = session.editor
    val multiCursorOffsets = editor.multiCursorOffsets
    val doc = editor.document
    val currentRevision = editor.revision
    val currentTextRevision = editor.textRevision
    val lang = session.lang
    val dirty = session.dirty

    var visible by remember { mutableStateOf(false) }
    var sidebarOpen by remember { mutableStateOf(false) }
    var expandedDirs by remember(file) { mutableStateOf(setOf(rootDir.absolutePath)) }
    var treeItems by remember(file, rootDir) { mutableStateOf<List<SideTreeItem>>(emptyList()) }
    var treeReload by remember { mutableIntStateOf(0) }
    var fontSize by remember(file) { mutableIntStateOf(prefs.editorFontSize) }
    var wrap by remember(file) { mutableStateOf(prefs.editorWrap) }
    var lineNumbers by remember(file) { mutableStateOf(prefs.editorLineNumbers) }
    var smoothMode by remember(file) { mutableStateOf(prefs.editorSmoothMode) }
    var showSymbolBar by remember(file) { mutableStateOf(true) }
    var editToolsOpen by remember { mutableStateOf(false) }
    var saveBurst by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var showFind by remember { mutableStateOf(false) }
    var replaceOpen by remember { mutableStateOf(false) }
    var findOptions by remember { mutableStateOf(EditorFindOptions()) }
    val findHistory = remember(context) { EditorFindHistory(context) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    var matches by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searchEpoch by remember { mutableIntStateOf(0) }
    var gotoOpen by remember { mutableStateOf(false) }
    var batchOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var historyRefresh by remember { mutableIntStateOf(0) }
    var historySaveFallback by remember { mutableStateOf<Triple<VirtualFileSession, File, String>?>(null) }
    var directRestore by remember { mutableStateOf<Triple<VirtualFileSession, File, HistoryStore.RestorePreview>?>(null) }
    var restoringDisk by remember { mutableStateOf(false) }
    var previewOpen by remember { mutableStateOf(false) }
    var saveAsOpen by remember { mutableStateOf(false) }
    var exitConfirm by remember { mutableStateOf(false) }
    var closeTarget by remember { mutableStateOf<VirtualFileSession?>(null) }
    var xiaojiBubble by remember { mutableStateOf<String?>(null) }
    var xiaojiFull by remember { mutableStateOf<String?>(null) }
    var dragSelectionAnchor by remember { mutableIntStateOf(-1) }
    var handleDragAnchor by remember { mutableStateOf<Int?>(null) }
    var selectionDragging by remember { mutableStateOf(false) }
    var completion by remember(file) { mutableStateOf<CompletionResult?>(null) }
    var encodingMenu by remember { mutableStateOf(false) }
    var newFileOpen by remember { mutableStateOf(false) }
    var newDirOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var crossSearchOpen by remember { mutableStateOf(false) }
    var crossQuery by remember { mutableStateOf("") }
    var crossResults by remember { mutableStateOf<List<CrossHit>>(emptyList()) }
    var crossSearching by remember { mutableStateOf(false) }
    var chooseDirOpen by remember { mutableStateOf(false) }
    var cursorAnchor by remember { mutableStateOf<Offset?>(null) }
    var foldToggleRequest by remember { mutableIntStateOf(0) }
    var syntaxInfoOpen by remember { mutableStateOf(false) }
    var structureTreeOpen by remember { mutableStateOf(false) }
    var structureTree by remember(session, currentRevision) { mutableStateOf<com.suibian.sunfile.ui.editor.StructureTree?>(null) }
    var structuredDocument by remember(session, currentRevision) { mutableStateOf<com.suibian.sunfile.data.StructuredDocument.Result?>(null) }
    var fileActionTarget by remember { mutableStateOf<File?>(null) }
    var treeMenuPath by remember { mutableStateOf<String?>(null) }
    var compPanelSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val dirtyPulse by rememberInfiniteTransition(label = "dirtyPulse").animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "dirtyAlpha"
    )

    val syntaxRevision = EditorSyntaxPlugins.revision
    val plugin = remember(session.file.name, session.syntaxPluginId, syntaxRevision) {
        if (!session.syntaxPluginId.isNullOrEmpty()) {
            EditorSyntaxPlugins.byId(session.syntaxPluginId!!)
        } else {
            EditorSyntaxPlugins.specFor(session.file.name)
        }
    }
    val effectivePlugin = plugin
    val textStyle = remember(fontSize) {
        TextStyle(
            color = Color.Black,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.55f).sp,
            fontFamily = FontFamily.Monospace
        )
    }

    suspend fun loadPagedSession(s: VirtualFileSession, jumpLine: Int = 0, encodingOverride: String? = null) {
        s.loading = true
        s.error = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val w = FileRepo.readWindow(s.file, 0L, 4096, encodingOverride)
                val store = PagedTextStore.create(
                    s.file,
                    context.cacheDir,
                    w.encoding
                )
                val revisions = runCatching { history.revisions(s.file).size }.getOrDefault(0)
                Triple(store, revisions, w.encoding)
            }
        }
        result.onSuccess { (store, revisions, enc) ->
            val old = s.paged
            s.paged = store
            s.pagedPageCount = store.pageCount
            s.encoding = enc
            s.newline = store.newline
            s.totalBytes = s.file.length()
            s.revisionCount = revisions
            var targetPage = 0
            var localLine = 0
            if (jumpLine > 1) {
                val loc = store.locateLine(jumpLine - 1)
                targetPage = loc.first
                localLine = loc.second
            }
            val text = runCatching { store.readPage(targetPage) }.getOrDefault("")
            s.editor.setContent(text)
            s.pagedPage = targetPage
            s.pageStartLine = store.pageStartLine(targetPage)
            s.cleanRevision = s.editor.textRevision
            s.pagedDirty = false
            s.loading = false
            if (jumpLine > 1) {
                val line = localLine.coerceIn(0, (s.editor.document.lineCount - 1).coerceAtLeast(0))
                val off = s.editor.document.lineStart(line)
                s.editor.setSelection(off, off)
            }
            old?.close()
            s.focusRequestTick++
        }.onFailure { e ->
            s.loading = false
            s.error = e.message ?: "分页读取失败"
        }
    }

    suspend fun loadSession(s: VirtualFileSession, jumpLine: Int = 0, encodingOverride: String? = null) {
        if (s.file.length() > VIRTUAL_EDITOR_LOAD_LIMIT) {
            s.loading = false
            s.error = "文件超过 32MB，请用旧编辑器或十六进制编辑器打开"
            return
        }
        if (s.file.length() > PAGED_EDITOR_THRESHOLD_BYTES) {
            loadPagedSession(s, jumpLine, encodingOverride)
            return
        }
        s.paged?.close()
        s.paged = null
        s.pagedDirty = false
        s.loading = true
        s.error = null
        val first = withContext(Dispatchers.IO) {
            runCatching {
                val w = FileRepo.readWindow(s.file, 0L, VIRTUAL_EDITOR_CHUNK_BYTES, encodingOverride)
                val revisions = runCatching { history.revisions(s.file).size }.getOrDefault(0)
                w to revisions
            }
        }
        val firstResult = first.getOrElse { e ->
            s.loading = false
            s.error = e.message ?: "读取失败"
            return
        }
        val (firstWindow, revisions) = firstResult
        s.encoding = firstWindow.encoding
        var crlf = firstWindow.text.contains("\r\n")
        s.totalBytes = firstWindow.totalBytes
        s.revisionCount = revisions
        s.editor.setContent(if (crlf) firstWindow.text.replace("\r\n", "\n") else firstWindow.text)
        var loaded = firstWindow.to
        var partial = firstWindow.partial
        var failed = false
        while (partial && !failed) {
            val next = withContext(Dispatchers.IO) {
                runCatching {
                    FileRepo.readWindow(s.file, loaded, VIRTUAL_EDITOR_CHUNK_BYTES, s.encoding)
                }
            }
            next.onSuccess { w ->
                if (w.text.isEmpty() || w.to <= loaded) {
                    partial = false
                } else {
                    if (w.text.contains("\r\n")) crlf = true
                    s.editor.appendLoaded(if (w.text.contains("\r\n")) w.text.replace("\r\n", "\n") else w.text)
                    loaded = w.to
                    partial = w.partial
                }
            }.onFailure { e ->
                failed = true
                s.error = e.message ?: "读取失败"
            }
        }
        s.newline = if (crlf) "CRLF" else "LF"
        s.cleanRevision = s.editor.textRevision
        s.loading = false
        if (jumpLine > 1) {
            val line = (jumpLine - 1).coerceIn(0, (s.editor.document.lineCount - 1).coerceAtLeast(0))
            val off = s.editor.document.lineStart(line)
            s.editor.setSelection(off, off)
        }
        s.focusRequestTick++
    }

    fun placeholderSession(): VirtualFileSession = VirtualFileSession(rootDir).also {
        it.placeholder = true
        it.loading = false
    }

    fun openFile(f: File) {
        // 占位空会话在打开真实文件时移除
        val placeholderIdx = sessions.indexOfFirst { it.placeholder }
        if (placeholderIdx >= 0) {
            sessions.removeAt(placeholderIdx)
            if (activeIndex >= sessions.size) activeIndex = (sessions.size - 1).coerceAtLeast(0)
        }
        val existing = sessions.indexOfFirst { it.file.absolutePath == f.absolutePath }
        if (existing >= 0) {
            activeIndex = existing
            sessions[existing].focusRequestTick++
            sidebarOpen = false
            return
        }
        if (f.length() > VIRTUAL_EDITOR_LOAD_LIMIT) {
            Toast.makeText(context, "文件超过 32MB，请用旧编辑器或十六进制编辑器打开", Toast.LENGTH_SHORT).show()
            return
        }
        val next = VirtualFileSession(f)
        sessions.add(next)
        activeIndex = sessions.lastIndex
        sidebarOpen = false
        scope.launch { loadSession(next) }
    }

    fun closeNow() {
        scope.launch {
            visible = false
            delay(200)
            sessions.forEach {
                it.paged?.close(discardSession = it.dirty)
                it.paged = null
            }
            vm.reset()
            onClose()
        }
    }

    fun closeTab(s: VirtualFileSession) {
        val idx = sessions.indexOf(s)
        if (idx < 0) return
        // 最后一个标签关闭时不要先把 sessions 清空：组合会短暂在空列表上重组，
        // 旧实现因此触发崩溃并直接退掉整个软件。保留最后一个会话直到关闭动画完成。
        if (sessions.size <= 1) {
            closeNow()
            return
        }
        s.paged?.close(discardSession = s.dirty)
        s.paged = null
        sessions.removeAt(idx)
        if (idx < activeIndex) activeIndex--
        if (activeIndex > sessions.lastIndex) activeIndex = sessions.lastIndex
    }

    fun requestCloseTab(s: VirtualFileSession) {
        if (s.dirty) closeTarget = s else closeTab(s)
    }

    fun removeSessionForFile(deletedPath: String) {
        val affected = sessions.filter {
            !it.placeholder && (it.file.absolutePath == deletedPath || it.file.absolutePath.startsWith(deletedPath + File.separator))
        }
        if (affected.isEmpty()) return
        val activeSession = sessions.getOrNull(activeIndex)
        affected.forEach { it.paged?.close(); it.paged = null }
        sessions.removeAll { it in affected }
        if (sessions.isEmpty()) {
            sessions.add(placeholderSession())
            activeIndex = 0
        } else {
            val keep = activeSession?.takeIf { it !in affected }
            activeIndex = if (keep != null) sessions.indexOf(keep).coerceAtLeast(0) else 0
        }
        completion = null
    }

    suspend fun savePagedSession(s: VirtualFileSession, target: File, allowWithoutHistory: Boolean = false): Boolean {
        val store = s.paged ?: return false
        if (s.saving || s.pageTurning) return false
        if (target == s.file && !s.dirty) {
            Toast.makeText(context, "内容没有变化", Toast.LENGTH_SHORT).show()
            return false
        }
        if (target.exists() && target.absolutePath != s.file.absolutePath) {
            Toast.makeText(context, "同名文件已存在", Toast.LENGTH_SHORT).show()
            return false
        }
        val rev = s.editor.textRevision
        val pageText = if (rev != s.cleanRevision) s.editor.document.snapshotText() else null
        s.saving = true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (pageText != null) store.writePage(s.pagedPage, pageText)
                if (target.isFile) {
                    val previousPaged = runCatching { FileRepo.readText(target) }.getOrNull()
                        ?: runCatching { String(target.readBytes(), Charset.forName(s.encoding)) }.getOrNull()
                    if (!allowWithoutHistory && previousPaged != null) {
                        try { history.snapshotOrThrow(target, previousPaged) }
                        catch (error: Exception) { throw HistorySnapshotFailure(error.message ?: error.javaClass.simpleName) }
                    }
                }
                if (prefs.backupBeforeSave && target.isFile) createEditorBackup(target)
                store.saveTo(target, s.encoding, s.newline)
                runCatching { history.revisions(target).size }.getOrDefault(0)
            }
        }
        s.saving = false
        s.pagedDirty = store.isModified
        if (result.isSuccess) {
            s.file = target
            s.cleanRevision = rev
            s.pagedDirty = false
            s.revisionCount = result.getOrDefault(0)
            s.totalBytes = target.length()
            Toast.makeText(context, if (allowWithoutHistory) "已保存（未记录历史版本）" else "已保存", Toast.LENGTH_SHORT).show()
            return true
        }
        val failure = result.exceptionOrNull()
        if (failure is HistorySnapshotFailure) historySaveFallback = Triple(s, target, failure.detail)
        else Toast.makeText(context, "保存失败：${failure?.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        return false
    }

    suspend fun switchToPage(s: VirtualFileSession, target: Int, anchorBottom: Boolean = false) {
        val store = s.paged ?: return
        if (s.pageTurning || s.saving) return
        if (target !in 0 until store.pageCount || target == s.pagedPage) return
        s.pageTurning = true
        try {
            val rev = s.editor.textRevision
            if (rev != s.cleanRevision) {
                val text = s.editor.document.snapshotText()
                withContext(Dispatchers.IO) { store.writePage(s.pagedPage, text) }
                s.cleanRevision = rev
                s.pagedDirty = store.isModified
            }
            val text = withContext(Dispatchers.IO) { store.readPage(target) }
            s.pagedPage = target
            s.pageStartLine = store.pageStartLine(target)
            s.editor.setContent(text)
            s.cleanRevision = s.editor.textRevision
            val docNow = s.editor.document
            val off = if (anchorBottom) docNow.length else 0
            s.editor.setSelection(off, off)
            s.focusRequestTick++
            completion = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    store.prefetch(target - 1)
                    store.prefetch(target + 1)
                }
            }
        } finally {
            s.pageTurning = false
        }
    }

    suspend fun turnPage(s: VirtualFileSession, delta: Int) {
        val store = s.paged ?: return
        if (s.pageTurning) return
        val target = s.pagedPage + delta
        if (target !in 0 until store.pageCount) {
            Toast.makeText(context, if (delta > 0) "这是最后一页" else "这是第一页", Toast.LENGTH_SHORT).show()
            return
        }
        switchToPage(s, target, anchorBottom = delta < 0)
    }

    suspend fun saveSession(s: VirtualFileSession, target: File = s.file, allowWithoutHistory: Boolean = false): Boolean {
        if (s.paged != null) return savePagedSession(s, target, allowWithoutHistory)
        if (s.saving) return false
        val rev = s.editor.textRevision
        val content = s.editor.document.snapshotText()
        if (target == s.file && rev == s.cleanRevision) {
            Toast.makeText(context, "内容没有变化", Toast.LENGTH_SHORT).show()
            return false
        }
        s.saving = true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val cs = runCatching { Charset.forName(s.encoding) }.getOrDefault(Charsets.UTF_8)
                val payload = if (s.newline == "CRLF") {
                    content.replace("\r\n", "\n").replace("\n", "\r\n")
                } else {
                    content.replace("\r\n", "\n")
                }
                if (target.exists() && target.absolutePath != s.file.absolutePath) {
                    throw java.io.IOException("同名文件已存在")
                }
                val previous = runCatching { FileRepo.readText(s.file) }.getOrNull()
                    ?: runCatching { String(s.file.readBytes(), cs) }.getOrNull()
                if (!allowWithoutHistory && previous != null && previous != content) {
                    try { history.snapshotOrThrow(s.file, previous) }
                    catch (error: Exception) { throw HistorySnapshotFailure(error.message ?: error.javaClass.simpleName) }
                }
                if (prefs.backupBeforeSave && target.isFile) createEditorBackup(target)
                FileRepo.writeText(target, payload, s.encoding)
                runCatching { history.revisions(target).size }.getOrDefault(0)
            }
        }
        s.saving = false
        if (result.isSuccess) {
            val revs = result.getOrDefault(0)
            s.file = target
            s.cleanRevision = rev
            s.revisionCount = revs
            s.totalBytes = target.length()
            Toast.makeText(context, if (allowWithoutHistory) "已保存（未记录历史版本）" else "已保存", Toast.LENGTH_SHORT).show()
            return true
        }
        val failure = result.exceptionOrNull()
        if (failure is HistorySnapshotFailure) historySaveFallback = Triple(s, target, failure.detail)
        else Toast.makeText(context, "保存失败：${failure?.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        return false
    }

    fun close() {
        if (sessions.any { it.dirty }) exitConfirm = true else closeNow()
    }

    LaunchedEffect(context) {
        EditorSyntaxPlugins.ensureLoaded(context)
    }

    LaunchedEffect(file) {
        visible = true
        loadSession(sessions[0], initialLine)
    }

    LaunchedEffect(rootDir, expandedDirs, treeReload) {
        treeItems = withContext(Dispatchers.IO) { buildSideTree(rootDir, expandedDirs) }
    }

    LaunchedEffect(sidebarOpen) {
        if (sidebarOpen) treeReload++
    }

    LaunchedEffect(activeIndex) {
        showFind = false
        replaceOpen = false
        findIndex = -1
        findQuery = ""
        matches = emptyList()
        replaceQuery = ""
        completion = null
        editToolsOpen = false
        menuOpen = false
    }

    fun snapshot(): String = doc.snapshotText()

    fun selectedText(): String {
        val sel = doc.selection
        return if (sel.start < sel.end) doc.substring(sel.start, sel.end) else ""
    }

    fun paste() {
        val clip = runCatching { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
        if (clip != null) editor.replaceSelection(clip)
        else Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
    }

    fun selectWordAt(offset: Int) {
        val line = doc.lineOfOffset(offset)
        val s = doc.lineStart(line)
        val e = doc.lineEnd(line)
        var a = offset.coerceIn(s, e)
        var b = a
        while (a > s && isWorkspaceWord(doc.charAt(a - 1))) a--
        while (b < e && isWorkspaceWord(doc.charAt(b))) b++
        if (a == b) editor.setSelection(s, e) else editor.setSelection(a, b)
    }

    fun addMultiCursorToMatches() {
        val sel = doc.selection
        if (sel.collapsed) { Toast.makeText(context, "请先选中一个词", Toast.LENGTH_SHORT).show(); return }
        val query = doc.substring(sel.start, sel.end)
        val offsets = ArrayList<Int>()
        var at = 0
        while (at <= doc.length - query.length) {
            val hit = snapshot().indexOf(query, at)
            if (hit < 0) break
            offsets += hit
            at = hit + query.length
        }
        editor.multiCursorOffsets = offsets
        editor.multiCursorLength = query.length.toLong()
        Toast.makeText(context, "已添加 ${offsets.size} 个光标", Toast.LENGTH_SHORT).show()
    }

    fun clearMultiCursor() { editor.multiCursorOffsets = emptyList() }

    fun selectCurrentLine() {
        val line = doc.lineOfOffset(doc.selection.caret)
        val start = doc.lineStart(line)
        val end = doc.lineEnd(line)
        if (start == end && end == doc.length) {
            Toast.makeText(context, "当前行没有可选文字", Toast.LENGTH_SHORT).show()
            return
        }
        showFind = false
        editor.setSelection(start, if (end == start) end + 1 else end)
        session.focusRequestTick++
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
        editor.replaceRange(start, doc.lineEnd(line), "", VirtualSelection(start, start))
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
        val from = doc.lineOfOffset(sel.start) + 1
        val to = doc.lineOfOffset((sel.end - 1).coerceAtLeast(sel.start)) + 1
        val result = toggleComment(snapshot(), from, to, commentPrefix(lang))
        if (result != null) {
            val newText = result.first
            val a = result.second.first.coerceIn(0, newText.length)
            val b = (if (result.second.last < result.second.first) result.second.first else result.second.last + 1)
                .coerceIn(a, newText.length)
            editor.replaceRange(0, doc.length, newText, VirtualSelection(a, b))
        }
    }

    var findCursorRequest by remember(session, showFind, findQuery, findOptions) { mutableIntStateOf(0) }
    var nextAfterReplace by remember(session, showFind, findQuery, findOptions) { mutableStateOf<SearchHit?>(null) }
    fun revealFindCursor() { findCursorRequest++ }

    fun jumpToMatch(index: Int) {
        if (matches.isEmpty()) return
        val safe = ((index % matches.size) + matches.size) % matches.size
        findIndex = safe
        val hit = matches[safe]
        fun locate() {
            val at = hit.start.coerceIn(0, editor.document.length)
            editor.setSelection(at, at)
            revealFindCursor()
        }
        if (session.paged != null && hit.page != session.pagedPage) {
            scope.launch {
                switchToPage(session, hit.page)
                if (session.pagedPage == hit.page) locate()
            }
        } else locate()
    }

    fun replaceCurrentMatch() {
        if (findQuery.isEmpty() || matches.isEmpty()) return
        val index = findIndex.coerceIn(matches.indices)
        val hit = matches[index]
        val replacement = replaceQuery
        val pattern = runCatching { findOptions.pattern(findQuery) }.getOrNull() ?: return
        fun apply() {
            if (session.paged != null && session.pagedPage != hit.page) return
            val start = hit.start
            val end = hit.end
            val matcher = pattern.matcher(snapshot())
            if (start > editor.document.length || !matcher.find(start) || matcher.start() != start || matcher.end() != end) return
            editor.replaceRange(
                start, end, replacement,
                VirtualSelection(start + replacement.length, start + replacement.length)
            )
            // 从新文本中替换区末尾继续，避免替换内容自身也命中时反复停在原处。
            val resume = start + replacement.length + if (start == end) 1 else 0
            nextAfterReplace = SearchHit(hit.page, resume, resume)
            findIndex = -1
            revealFindCursor()
            matches = emptyList()
            searchEpoch++
        }
        val store = session.paged
        if (store != null && hit.page != session.pagedPage) {
            scope.launch {
                switchToPage(session, hit.page)
                apply()
            }
        } else {
            apply()
        }
    }

    fun runPagedBatch(store: PagedTextStore, redo: Boolean? = null, replace: ((String) -> Triple<String, Int, Int>)? = null) {
        if (session.pageTurning || session.saving || session.loading) return
        val page = session.pagedPage
        val rev = editor.textRevision
        val live = snapshot()
        scope.launch {
            if (session.pageTurning || session.saving || session.loading || session.paged !== store) return@launch
            session.pageTurning = true
            var prepared: PagedTextStore.Prepared? = null
            try {
                withContext(Dispatchers.IO) {
                    prepared = if (redo != null) store.prepareReplay(redo, page, live)
                    else store.prepareBatch(page, live, { ensureActive() }, checkNotNull(replace))
                }
                val change = prepared
                if (change == null) {
                    Toast.makeText(context, if (redo == null) "没有找到匹配内容" else "内容已修改，无法恢复", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (session.paged !== store || session.loading || session.pagedPage != page ||
                    sessions.getOrNull(activeIndex) !== session || editor.textRevision != rev || !store.commit(change)) {
                    Toast.makeText(context, "文档已变化，操作已取消", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val batch = change.batch
                session.pagedPage = batch.page
                session.pageStartLine = store.pageStartLine(batch.page)
                editor.setContent(change.text)
                session.cleanRevision = editor.textRevision
                session.pagedDirty = store.isModified
                val at = batch.offset.coerceIn(0, change.text.length)
                editor.setSelection(at, at)
                matches = emptyList()
                findIndex = -1
                searchEpoch++
                revealFindCursor()
                if (redo == null) Toast.makeText(context, "已替换 ${batch.count} 处", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                ensureActive()
                Toast.makeText(context, "分页操作失败：${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                session.pageTurning = false
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    prepared?.discard()
                    store.cleanObsolete()
                }
            }
        }
    }

    fun replaceAllMatches() {
        val query = findQuery
        if (query.isEmpty()) return
        val replacement = replaceQuery
        val pattern = runCatching { findOptions.pattern(query) }.getOrNull() ?: return
        fun replaceIn(text: String): Triple<String, Int, Int> {
            val matcher = pattern.matcher(text)
            if (!matcher.find()) return Triple(text, 0, -1)
            val first = matcher.start()
            val out = StringBuilder()
            var offset = 0
            var count = 0
            do {
                out.append(text, offset, matcher.start()).append(replacement)
                offset = matcher.end()
                count++
            } while (matcher.find())
            return Triple(out.append(text, offset, text.length).toString(), count, first)
        }
        val store = session.paged
        if (store == null) {
            val (newText, count, first) = replaceIn(snapshot())
            if (count > 0) {
                editor.replaceRange(0, editor.document.length, newText, VirtualSelection(first, first))
                revealFindCursor()
                searchEpoch++
                Toast.makeText(context, "已替换 $count 处", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "没有找到匹配内容", Toast.LENGTH_SHORT).show()
            }
            return
        }
        runPagedBatch(store, replace = ::replaceIn)
    }

    fun applyCompletion(item: CompletionItem) {
        val comp = completion ?: return
        val start = comp.replaceStart.coerceIn(0, doc.length)
        val end = comp.replaceEnd.coerceIn(start, doc.length)
        val body = item.snippetBody
        if (body != null) {
            val exp = CompletionEngine.expandSnippet(body)
            val caret = start + exp.firstCursor
            editor.replaceRange(start, end, exp.text, VirtualSelection(caret, caret))
        } else {
            val caret = start + item.insert.length
            editor.replaceRange(start, end, item.insert, VirtualSelection(caret, caret))
        }
        completion = null
    }

    fun setSmoothMode(enabled: Boolean) {
        smoothMode = enabled
        onSmoothMode(enabled)
        if (enabled) completion = null
    }

    fun jumpHistory(delta: Int) {
        val historyList = session.cursorHistory
        if (historyList.isEmpty()) return
        val current = if (session.cursorHistoryIndex < 0) historyList.lastIndex else session.cursorHistoryIndex
        val n = (current + delta).coerceIn(0, historyList.lastIndex)
        if (n == current) {
            Toast.makeText(context, if (delta < 0) "已是最早位置" else "已是最新位置", Toast.LENGTH_SHORT).show()
            return
        }
        session.cursorHistoryIndex = n
        val target = historyList[n].coerceIn(0, doc.length)
        editor.setSelection(target, target)
    }

    LaunchedEffect(session, currentRevision) {
        val off = doc.selection.caret
        val idx = session.cursorHistoryIndex
        if (idx >= 0 && session.cursorHistory.getOrNull(idx) == off) return@LaunchedEffect
        val prev = session.cursorHistory.lastOrNull()
        if (prev != null && kotlin.math.abs(off - prev) <= 1 && doc.selection.collapsed) return@LaunchedEffect
        if (idx in 0 until session.cursorHistory.lastIndex) {
            while (session.cursorHistory.size > idx + 1) session.cursorHistory.removeAt(session.cursorHistory.lastIndex)
        }
        session.cursorHistory.add(off)
        if (session.cursorHistory.size > 100) session.cursorHistory.removeAt(0)
        session.cursorHistoryIndex = session.cursorHistory.lastIndex
    }

    LaunchedEffect(showFind, findQuery, findOptions, currentTextRevision, activeIndex, session.paged, session.pagedPage, searchEpoch) {
        matches = emptyList()
        if (!showFind || findQuery.isEmpty()) {
            findIndex = -1
            return@LaunchedEffect
        }
        delay(if (doc.length > 200_000) 220 else 70)
        val pattern = runCatching { findOptions.pattern(findQuery) }.getOrNull() ?: return@LaunchedEffect
        val store = session.paged
        val currentPage = if (store == null) 0 else session.pagedPage
        val liveText = snapshot()
        matches = withContext(if (store == null) Dispatchers.Default else Dispatchers.IO) {
            val out = SearchResults()
            for (page in 0 until (store?.pageCount ?: 1)) {
                ensureActive()
                val text = if (page == currentPage) liveText else runCatching { store!!.readPage(page) }.getOrNull() ?: continue
                val matcher = pattern.matcher(text)
                while (matcher.find()) {
                    ensureActive()
                    out.append(page, matcher.start(), matcher.end())
                }
            }
            out
        }
        val resume = nextAfterReplace
        nextAfterReplace = null
        if (resume != null && matches.isNotEmpty()) {
            val pos = matches.binarySearch { hit ->
                if (hit.page == resume.page) hit.start.compareTo(resume.start) else hit.page.compareTo(resume.page)
            }
            jumpToMatch(if (pos < 0) -pos - 1 else pos)
        } else if (matches.isEmpty()) {
            findIndex = -1
        } else if (findIndex !in matches.indices && findCursorRequest == 0) {
            val caret = doc.selection.start
            val pos = matches.binarySearch { hit ->
                if (hit.page == currentPage) hit.start.compareTo(caret) else hit.page.compareTo(currentPage)
            }
            jumpToMatch(if (pos < 0) -pos - 1 else pos)
        } else if (findIndex >= matches.size) findIndex = -1
    }

    LaunchedEffect(crossSearchOpen, crossQuery, sessions.size, activeIndex, currentTextRevision) {
        if (!crossSearchOpen || crossQuery.isEmpty()) {
            crossResults = emptyList()
            crossSearching = false
            return@LaunchedEffect
        }
        crossSearching = true
        delay(80)
        val query = crossQuery
        val entries = sessions.map { s ->
            Triple(s, s.paged, s.editor.document.snapshotText())
        }
        val hits = withContext(Dispatchers.IO) {
            runCatching {
                val out = ArrayList<CrossHit>()
                for ((s, store, text) in entries) {
                    if (out.size >= 500) break
                    if (store != null) {
                        val currentPage = s.pagedPage
                        val pageHits = store.findAll(
                            query = query,
                            matchCase = false,
                            maxResults = 120,
                            overridePage = currentPage,
                            overrideText = text
                        )
                        for (m in pageHits) {
                            if (out.size >= 500) break
                            out.add(
                                CrossHit(
                                    session = s,
                                    page = m.page,
                                    offset = m.startOffset,
                                    line = store.pageStartLine(m.page) + m.startLine,
                                    preview = m.snippet
                                )
                            )
                        }
                    } else {
                        var i = 0
                        var count = 0
                        while (i <= text.length - query.length && out.size < 500 && count < 120) {
                            val at = text.indexOf(query, i, ignoreCase = true)
                            if (at < 0) break
                            val line = text.substring(0, at).count { it == '\n' }
                            val lineStart = if (at == 0) 0 else text.lastIndexOf('\n', at - 1).let { if (it < 0) 0 else it + 1 }
                            val lineEnd = text.indexOf('\n', at).let { if (it < 0) text.length else it }
                            val preview = text.substring(
                                lineStart.coerceAtLeast(0),
                                lineEnd.coerceAtMost(text.length)
                            ).trim().take(120)
                            out.add(CrossHit(s, 0, at, line, preview))
                            count++
                            i = at + query.length.coerceAtLeast(1)
                        }
                    }
                }
                out
            }.getOrDefault(emptyList())
        }
        crossResults = hits
        crossSearching = false
    }

    LaunchedEffect(currentRevision, currentTextRevision, prefs.editorCompletion, smoothMode, session) {
        if (smoothMode || !prefs.editorCompletion) {
            completion = null
            return@LaunchedEffect
        }
        val sel = doc.selection
        if (!sel.collapsed) {
            completion = null
            return@LaunchedEffect
        }
        // 超大文件不在每次输入后复制整篇文本做补全索引，避免主线程快照造成卡顿。
        if (doc.length > 300_000 || doc.lineCount > 8_000) {
            completion = null
            return@LaunchedEffect
        }
        delay(90)
        val revAt = editor.textRevision
        val caret = sel.caret
        val text = snapshot()
        val next = withContext(Dispatchers.Default) {
            runCatching {
                CompletionEngine.suggest(
                    session.lang, text, caret, 12,
                    baseDir = session.file.parentFile,
                    manual = false
                )
            }.getOrNull()
        }
        if (editor.textRevision == revAt && doc.selection.collapsed && doc.selection.caret == caret) {
            completion = next?.takeIf { it.items.isNotEmpty() }
        }
    }

    BackHandler(enabled = true) {
        when {
            xiaojiFull != null -> xiaojiFull = null
            sidebarOpen -> sidebarOpen = false
            closeTarget != null -> closeTarget = null
            exitConfirm -> exitConfirm = false
            saveAsOpen -> saveAsOpen = false
            gotoOpen -> gotoOpen = false
            batchOpen -> batchOpen = false
            historyOpen -> historyOpen = false
            previewOpen -> previewOpen = false
            showFind && replaceOpen -> replaceOpen = false
            showFind -> showFind = false
            menuOpen -> menuOpen = false
            editToolsOpen -> editToolsOpen = false
            else -> close()
        }
    }

    CircularReveal(origin = origin, visible = visible, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().pageBackground().navigationBarsPadding().imePadding()) {
                Column(Modifier.fillMaxWidth().topBarBackground().statusBarsPadding()) {
                    Row(
                        Modifier.fillMaxWidth().height(Mt.BarHeight).padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EditorIcon(Icons.Default.Menu, "侧边栏目录") { sidebarOpen = !sidebarOpen }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (session.placeholder) "未打开文件" else session.file.name,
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
                                if (session.placeholder) "从左侧文件树选择文件" else (session.file.parent ?: ""),
                                color = SunColors.TextTertiary,
                                fontSize = 9.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (lang == Lang.HTML || lang == Lang.MARKDOWN) {
                            EditorIcon(Icons.Outlined.Visibility, "预览") { previewOpen = true }
                        }
                        val pagedStore = session.paged
                        val idle = pagedStore == null || (!session.pageTurning && !session.saving && !session.loading)
                        // 文档栈不是 Compose 状态，工具栏必须订阅当前标签的版本变化。
                        val canUndo = remember(editor, currentRevision) { doc.canUndo }
                        val canRedo = remember(editor, currentRevision) { doc.canRedo }
                        val canBatchRedo = !canUndo && !canRedo && pagedStore?.canReplay(true) == true
                        EditorIcon(Icons.Default.Undo, "撤销", enabled = idle && (canUndo || pagedStore?.canReplay(false) == true)) {
                            if (!editor.undo() && pagedStore != null) runPagedBatch(pagedStore, redo = false)
                        }
                        EditorIcon(Icons.Default.Redo, "重做", enabled = idle && (canRedo || canBatchRedo)) {
                            if (!editor.redo() && !doc.canUndo && pagedStore != null) runPagedBatch(pagedStore, redo = true)
                        }
                        SaveButton(
                            saving = session.saving,
                            enabled = !session.loading && !session.placeholder,
                            burstKey = saveBurst,
                            onSave = { scope.launch { if (saveSession(session)) saveBurst++ } }
                        )
                        Box {
                            EditorIcon(Icons.Default.Edit, "编辑工具") { editToolsOpen = true }
                            DropdownMenu(
                                expanded = editToolsOpen,
                                onDismissRequest = { editToolsOpen = false },
                                modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                            ) {
                                EditorMenu("批量行操作", Icons.Default.FormatListBulleted) { editToolsOpen = false; batchOpen = true }
                                EditorMenu("跳转到行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; gotoOpen = true }
                                EditorMenu(if (lang == Lang.JSON) "JSON 结构树" else if (lang == Lang.YAML) "YAML 结构树" else "语法结构导航", Icons.Default.AccountTree) {
                                    editToolsOpen = false
                                    val source = snapshot()
                                    if (lang == Lang.JSON) {
                                        structuredDocument = com.suibian.sunfile.data.StructuredDocument.parseJson(source)
                                        structureTree = null
                                    } else if (lang == Lang.YAML) {
                                        structuredDocument = com.suibian.sunfile.data.StructuredDocument.parseYaml(source)
                                        structureTree = null
                                    } else {
                                        structuredDocument = null
                                        structureTree = com.suibian.sunfile.ui.editor.StructureTreeParser.parse(
                                            source, effectivePlugin?.lineComment, effectivePlugin?.blockStart, effectivePlugin?.blockEnd
                                        )
                                    }
                                    structureTreeOpen = true
                                }
                                EditorMenu("为相同文本添加光标", Icons.Default.AddCircleOutline) { editToolsOpen = false; addMultiCursorToMatches() }
                                EditorMenu("清除多光标", Icons.Default.ClearAll, enabled = multiCursorOffsets.isNotEmpty()) { editToolsOpen = false; clearMultiCursor() }
                                EditorMenu("字号 +", Icons.Default.Add) {
                                    editToolsOpen = false
                                    val next = (fontSize + 1).coerceAtMost(28)
                                    fontSize = next
                                    onEditorPrefs(next, null, null, null)
                                }
                                EditorMenu("字号 −", Icons.Default.Remove) {
                                    editToolsOpen = false
                                    val next = (fontSize - 1).coerceAtLeast(6)
                                    fontSize = next
                                    onEditorPrefs(next, null, null, null)
                                }
                                EditorMenu("上一个位置", Icons.Default.Undo, enabled = session.cursorHistoryIndex > 0) {
                                    editToolsOpen = false; jumpHistory(-1)
                                }
                                EditorMenu("下一个位置", Icons.Default.Redo, enabled = session.cursorHistoryIndex in 0 until session.cursorHistory.lastIndex) {
                                    editToolsOpen = false; jumpHistory(1)
                                }
                                EditorMenu("选中当前行", Icons.Default.FormatLineSpacing) { editToolsOpen = false; selectCurrentLine() }
                                EditorMenu("复制行", Icons.Default.ContentCopy) { editToolsOpen = false; copyLine() }
                                EditorMenu("删除行", Icons.Default.Delete) { editToolsOpen = false; deleteCurrentLine() }
                                EditorMenu("清空行", Icons.Default.Clear) { editToolsOpen = false; clearCurrentLine() }
                                EditorMenu("转换为大写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(true) }
                                EditorMenu("转换为小写", Icons.Default.TextFields) { editToolsOpen = false; transformLine(false) }
                                EditorMenu("切换注释", Icons.Default.Code) { editToolsOpen = false; toggleCommentLine() }
                                EditorMenu("复制文件路径", Icons.Default.ContentCopy) {
                                    editToolsOpen = false
                                    clipboard.setPrimaryClip(ClipData.newPlainText("path", session.file.absolutePath))
                                    Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        Box {
                            EditorIcon(Icons.Default.MoreVert, "更多") { menuOpen = true }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                            ) {
                                EditorMenu("查找/替换", Icons.Default.FindReplace) { menuOpen = false; showFind = true }
                                EditorMenu("全选", Icons.Default.SelectAll) { menuOpen = false; editor.selectAll() }
                                EditorMenu("粘贴", Icons.Default.ContentPaste) { menuOpen = false; paste() }
                                EditorMenu("自动换行", Icons.Default.WrapText, trailing = {
                                    EditorSwitch(wrap) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                                }) { menuOpen = false; wrap = !wrap; onEditorPrefs(null, wrap, null, null) }
                                EditorMenu("显示行号", Icons.Default.FormatLineSpacing, trailing = {
                                    EditorSwitch(lineNumbers) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                                }) { menuOpen = false; lineNumbers = !lineNumbers; onEditorPrefs(null, null, lineNumbers, null) }
                                EditorMenu("显示符号栏", Icons.Default.Code, trailing = {
                                    EditorSwitch(showSymbolBar) { menuOpen = false; showSymbolBar = !showSymbolBar }
                                }) { menuOpen = false; showSymbolBar = !showSymbolBar }
                                EditorMenu("流畅模式", Icons.Default.Bolt, trailing = {
                                    EditorSwitch(smoothMode) { menuOpen = false; setSmoothMode(!smoothMode) }
                                }) { menuOpen = false; setSmoothMode(!smoothMode) }
                                EditorMenu("切换书签", Icons.Default.Bookmark) {
                                    menuOpen = false
                                    val line = doc.lineOfOffset(doc.selection.caret)
                                    val marked = line in session.bookmarks
                                    session.bookmarks = if (marked) session.bookmarks - line else session.bookmarks + line
                                    Toast.makeText(context, "已${if (marked) "移除" else "添加"}第${line + 1}行书签", Toast.LENGTH_SHORT).show()
                                }
                                EditorMenu("跨文件搜索", Icons.Default.Search) { menuOpen = false; crossSearchOpen = true }
                                EditorMenu("历史版本", Icons.Default.History) { menuOpen = false; historyOpen = true }
                                EditorMenu("另存为…", Icons.Default.Save) { menuOpen = false; saveAsOpen = true }
                                EditorMenu("重新载入", Icons.Default.Refresh) {
                                    menuOpen = false
                                    scope.launch { loadSession(session) }
                                }
                                EditorMenu("换行符：${session.newline}", Icons.Default.FormatLineSpacing) {
                                    menuOpen = false
                                    session.newline = if (session.newline == "LF") "CRLF" else "LF"
                                    Toast.makeText(context, "保存时将使用 ${session.newline}", Toast.LENGTH_SHORT).show()
                                }
                                EditorMenu("十六进制编辑器", Icons.Default.FormatLineSpacing) {
                                    menuOpen = false
                                    onOpenHex(session.file)
                                }
                                EditorMenu("旧编辑器", Icons.Default.History) {
                                    menuOpen = false
                                    onOpenLegacy()
                                }
                                if (session.paged != null) {
                                    EditorMenu("上一页", Icons.Default.KeyboardArrowLeft) {
                                        menuOpen = false
                                        scope.launch { turnPage(session, -1) }
                                    }
                                    EditorMenu("下一页", Icons.Default.KeyboardArrowRight) {
                                        menuOpen = false
                                        scope.launch { turnPage(session, 1) }
                                    }
                                }
                                EditorMenu("格式化文档", Icons.Default.Code) {
                                    menuOpen = false
                                    val formatted = when (lang) {
                                        Lang.JSON -> Syntax.formatJson(snapshot())
                                        Lang.XML, Lang.HTML -> Syntax.formatXml(snapshot())
                                        else -> null
                                    }
                                    if (formatted != null) editor.replaceRange(0, doc.length, formatted, VirtualSelection(0, 0))
                                    else Toast.makeText(context, "不支持格式化", Toast.LENGTH_SHORT).show()
                                }
                                EditorMenu("语法插件", Icons.Default.Code) { menuOpen = false; syntaxInfoOpen = true }
                            }
                        }
                    }

                    // 多文件标签栏：文件名无底色；点击文件名切换，× 关闭；
                    // 未保存动态圆点在名称前，当前文件用下方强调线标记。
                    val visibleTabs = sessions.filterNot { it.placeholder }
                    LazyRow(
                        Modifier.fillMaxWidth().height(32.dp).topBarBackground(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(
                            count = visibleTabs.size,
                            key = { pos ->
                                visibleTabs.getOrNull(pos)?.let {
                                    it.file.absolutePath + "#" + System.identityHashCode(it)
                                } ?: pos
                            }
                        ) { pos ->
                            val s = visibleTabs.getOrNull(pos) ?: return@items
                            val i = sessions.indexOf(s)
                            if (i < 0) return@items
                            val active = i == activeIndex
                            val tabDirty = s.dirty
                            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(
                                    Modifier.weight(1f).fillMaxHeight().clickable { activeIndex = i }
                                        .padding(start = 7.dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (tabDirty) {
                                        Box(
                                            Modifier.size(6.dp).clip(CircleShape)
                                                .background(SunColors.Warning.copy(alpha = dirtyPulse))
                                        )
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Text(
                                        s.file.name,
                                        color = if (active) SunColors.Accent else SunColors.TextSecondary,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 145.dp)
                                    )
                                    Text(
                                        "×",
                                        color = SunColors.TextTertiary,
                                        fontSize = 15.sp,
                                        modifier = Modifier.clip(CircleShape).clickable {
                                            if (activeIndex != i) activeIndex = i
                                            requestCloseTab(s)
                                        }.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                                Box(
                                    Modifier.fillMaxWidth().height(2.dp)
                                        .background(if (active) SunColors.Accent else Color.Transparent)
                                )
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().height(24.dp).background(SunColors.Surface1).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val sel = doc.selection
                        val localCaretLine = doc.lineOfOffset(sel.caret)
                        val globalLineOffset = if (session.paged != null) session.pageStartLine else 0
                        val caretLine = globalLineOffset + localCaretLine + 1
                        val caretColumn = sel.caret - doc.lineStart(localCaretLine) + 1
                        val totalLines = session.paged?.let { store ->
                            store.totalLineCount() + ((doc.lineCount - 1) - store.lineCountOfPage(session.pagedPage))
                        }?.coerceAtLeast(1) ?: doc.lineCount
                        Text(
                            "$caretLine:$caretColumn   $totalLines 行   ${session.newline}   ${doc.length} 字符",
                            color = SunColors.TextTertiary,
                            style = NumberStyle
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (dirty) {
                                Text("未保存", color = SunColors.Warning, fontSize = 9.sp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Box {
                                Text(
                                    session.encoding,
                                    color = SunColors.TextTertiary,
                                    fontSize = 9.sp,
                                    modifier = Modifier.clip(SunShapes.Small).clickable { encodingMenu = true }
                                        .padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                                DropdownMenu(
                                    expanded = encodingMenu,
                                    onDismissRequest = { encodingMenu = false },
                                    modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                                ) {
                                    FileRepo.ENCODINGS.forEach { name ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    name,
                                                    color = if (name == session.encoding) SunColors.Accent else SunColors.TextPrimary,
                                                    fontSize = 12.sp
                                                )
                                            },
                                            onClick = {
                                                encodingMenu = false
                                                scope.launch { loadSession(session, encodingOverride = name) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth().background(palette.Surface1)
                ) {
                    val paneW = with(density) { maxWidth.toPx() }
                    val paneH = with(density) { maxHeight.toPx() }
                    val gap = with(density) { 8.dp.toPx() }
                    val linePx = with(density) { (fontSize * 1.55f).sp.toPx() }
                    if (session.placeholder) {
                        Text("从左侧文件树选择或新建文件开始编辑", color = SunColors.TextTertiary, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center))
                    } else if (session.loading) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                    } else if (session.error != null) {
                        Text(session.error ?: "读取失败", color = SunColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center))
                    } else {
                        val searchPage = session.paged?.let { session.pagedPage } ?: 0
                        val searchRanges = remember(showFind, matches, searchPage) {
                            if (showFind) (matches as? SearchResults)?.ranges(searchPage).orEmpty() else emptyList()
                        }
                        SoraCodeEditorView(
                            state = editor,
                            searchRanges = searchRanges,
                            activeMatch = matches.getOrNull(findIndex)?.takeIf { showFind && it.page == searchPage }
                                ?.let { it.start until it.end },
                            findOpen = showFind,
                            findCursorRequest = findCursorRequest,
                            modifier = Modifier.fillMaxSize(),
                            fontSizeSp = fontSize,
                            wrap = wrap,
                            lineNumbers = lineNumbers,
                            initialLine = if (session.paged != null) {
                                doc.lineOfOffset(doc.selection.caret)
                            } else if (session === sessions.first()) {
                                (initialLine - 1).coerceAtLeast(0)
                            } else 0,
                            focusRequest = session.focusRequestTick,
                            plugin = effectivePlugin,
                            codeColors = codeColors,
                            lang = lang,
                            editorBackground = palette.Surface1,
                            editorText = palette.TextPrimary,
                            editorMuted = palette.TextTertiary,
                            editorAccent = palette.Accent,
                            onSelectionAction = { action ->
                                val selection = doc.selection
                                when {
                                    selection.collapsed -> Toast.makeText(context, "请先选择文字", Toast.LENGTH_SHORT).show()
                                    selection.end - selection.start > MAX_CLIPBOARD_CHARS ->
                                        Toast.makeText(context, "选区过大，请缩小范围", Toast.LENGTH_SHORT).show()
                                    action == EditorSelectionAction.XIAOJI -> xiaojiBubble = selectedText()
                                    action == EditorSelectionAction.TRANSLATE -> translateEditorText(context, selectedText()) { page ->
                                        if (page == "packs") {
                                            // Editor is a leaf workspace; leave to settings page is safer than opening a second activity.
                                            Toast.makeText(context, "请从侧栏打开离线语言包管理", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    else -> {
                                        findQuery = selectedText()
                                        matches = emptyList()
                                        searchEpoch++
                                        replaceOpen = false
                                        findIndex = -1
                                        editor.setSelection(selection.start, selection.start)
                                        showFind = true
                                    }
                                }
                            },
                            onScrollEdge = { direction ->
                                val s = session
                                if (s.paged != null && !s.pageTurning) scope.launch { turnPage(s, direction) }
                            }
                        )
                    }
                    val anchor = cursorAnchor
                    val comp = completion
                    if (!session.loading && anchor != null && comp != null && comp.items.isNotEmpty() && !smoothMode) {
                        Column(
                            Modifier.align(Alignment.TopStart)
                                .onSizeChanged { compPanelSize = it }
                                .offset {
                                    val w = compPanelSize.width.toFloat()
                                    val h = compPanelSize.height.toFloat()
                                    var x = anchor.x
                                    if (x + w > paneW - gap) x = paneW - w - gap
                                    x = x.coerceAtLeast(gap)
                                    var y = anchor.y + linePx
                                    if (y + h > paneH - gap) y = anchor.y - h - gap
                                    y = y.coerceAtLeast(gap)
                                    IntOffset(x.roundToInt(), y.roundToInt())
                                }
                                .widthIn(max = 280.dp)
                                .heightIn(max = 142.dp)
                                .shadow(6.dp, RoundedCornerShape(10.dp))
                                .clip(RoundedCornerShape(10.dp))
                                .background(SunColors.Surface4)
                        ) {
                            LazyColumn(Modifier.heightIn(max = 96.dp)) {
                                items(count = comp.items.size) { i ->
                                    CompletionRow(comp.items[i], i == 0) { applyCompletion(comp.items[i]) }
                                }
                            }
                            CompletionDoc(comp.items.firstOrNull())
                        }
                    }
                    if ((selectionDragging || handleDragAnchor != null) && anchor != null &&
                        !session.loading && !session.placeholder
                    ) {
                        val selNow = doc.selection
                        val magLine = doc.lineOfOffset(selNow.caret)
                        val magLineStart = doc.lineStart(magLine)
                        val magLineText = doc.lineText(magLine)
                        val col = (selNow.caret - magLineStart).coerceIn(0, magLineText.length)
                        val from = (col - 7).coerceAtLeast(0)
                        val to = (col + 7).coerceAtMost(magLineText.length)
                        val snippet = magLineText.substring(from, to).ifEmpty { " " }
                        val magW = with(density) { 156.dp.toPx() }
                        val magH = with(density) { 54.dp.toPx() }
                        Box(
                            Modifier.align(Alignment.TopStart)
                                .offset {
                                    var x = anchor.x - magW / 2f
                                    if (x + magW > paneW - gap) x = paneW - magW - gap
                                    x = x.coerceAtLeast(gap)
                                    var y = anchor.y - magH - with(density) { 10.dp.toPx() }
                                    if (y < gap) y = anchor.y + linePx + with(density) { 8.dp.toPx() }
                                    y = y.coerceAtLeast(gap)
                                    IntOffset(x.roundToInt(), y.roundToInt())
                                }
                                .width(156.dp)
                                .height(54.dp)
                                .shadow(8.dp, RoundedCornerShape(12.dp))
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFFCFCFC))
                                .border(1.dp, SunColors.Accent, RoundedCornerShape(12.dp))
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                snippet,
                                color = Color.Black,
                                fontSize = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                }

                if (showFind) {
                    EditorFindPanel(
                        findQuery, replaceQuery, replaceOpen, findOptions, findHistory,
                        findIndex, matches.size, showSymbolBar,
                        onFind = { if (findQuery != it) { findQuery = it; findIndex = -1; matches = emptyList() } },
                        onReplace = { replaceQuery = it },
                        onOptions = { findOptions = it; findIndex = -1; matches = emptyList() },
                        onMove = { delta -> jumpToMatch(if (findIndex < 0 && delta < 0) -1 else findIndex + delta) },
                        onSingle = { if (replaceOpen) replaceCurrentMatch() else replaceOpen = true },
                        onAll = { replaceAllMatches() },
                        onClose = { showFind = false; replaceOpen = false }
                    )
                }

                val bookmarkLines = session.bookmarks.sorted()
                if (bookmarkLines.isNotEmpty()) {
                    LazyRow(
                        Modifier.fillMaxWidth().height(26.dp).background(SunColors.Surface1),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(count = bookmarkLines.size) { i ->
                            val line = bookmarkLines[i]
                            Row(
                                Modifier.clip(RoundedCornerShape(5.dp)).background(SunColors.AccentSoft)
                                    .clickable {
                                        val safeLine = line.coerceIn(0, (doc.lineCount - 1).coerceAtLeast(0))
                                        val off = doc.lineStart(safeLine)
                                        editor.setSelection(off, off)
                                    }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Bookmark, null, tint = SunColors.Warning, modifier = Modifier.size(11.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("行 ${line + 1}", color = SunColors.TextSecondary, fontSize = 10.sp)
                            }
                        }
                    }
                }

                if (showSymbolBar && !showFind) {
                    val symbols = listOf("\n", "{", "}", "[", "]", "(", ")", "<", ">", "=", "\"", "'", ";", ":", ".", ",", "+", "-", "*", "/", "|", "&", "_", "!", "?")
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().background(palette.Surface2).padding(vertical = 2.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(count = symbols.size) { i ->
                            val symbol = symbols[i]
                            Box(
                                modifier = Modifier.size(width = 34.dp, height = 24.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFFF5F5F5))
                                    .clickable { editor.replaceSelection(if (symbol == "\n") "\n" else symbol) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(if (symbol == "\n") "↵" else symbol, color = Color.Black, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }

            if (sidebarOpen) {
                Box(Modifier.matchParentSize().background(Color(0x55000000)).clickable {
                    sidebarOpen = false
                    session.focusRequestTick++
                })
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.width(292.dp).fillMaxHeight().background(SunColors.Surface1)
                            .statusBarsPadding().navigationBarsPadding().clickable { }
                            .padding(vertical = 6.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f).clickable { chooseDirOpen = true }) {
                                Text("文件", color = SunColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                                Text(rootDir.absolutePath, color = SunColors.TextTertiary, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                sidebarOpen = false
                                session.focusRequestTick++
                            }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.Close, "关闭侧边栏", tint = SunColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            TextButton(onClick = { newFileOpen = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                                Text("+ 文件", color = SunColors.Accent, fontSize = 11.sp)
                            }
                            TextButton(onClick = { newDirOpen = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                                Text("+ 文件夹", color = SunColors.Accent, fontSize = 11.sp)
                            }
                        }
                        Text("已打开", color = SunColors.TextTertiary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
                        val openVisibleSessions = sessions.filterNot { it.placeholder }
                        LazyRow(
                            Modifier.fillMaxWidth().padding(bottom = 4.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(
                                count = openVisibleSessions.size,
                                key = { pos ->
                                    openVisibleSessions.getOrNull(pos)?.let {
                                        it.file.absolutePath + "#" + System.identityHashCode(it)
                                    } ?: pos
                                }
                            ) { pos ->
                                val s = openVisibleSessions.getOrNull(pos) ?: return@items
                                val i = sessions.indexOf(s)
                                if (i < 0) return@items
                                val active = i == activeIndex
                                Row(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .background(if (active) SunColors.AccentSoft else Color.Transparent)
                                        .clickable { activeIndex = i; sidebarOpen = false }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        s.file.name,
                                        color = if (active) SunColors.Accent else SunColors.TextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 120.dp)
                                    )
                                    if (s.dirty) {
                                        Spacer(Modifier.width(4.dp))
                                        Box(Modifier.size(4.dp).clip(CircleShape).background(SunColors.Warning))
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = SunColors.TextTertiary.copy(alpha = 0.2f))
                        androidx.compose.runtime.key(rootDir, treeReload) {
                            SideTreeHeader(rootDir) { dir ->
                                treeMenuPath = null
                                rootDir = dir
                                expandedDirs = setOf(dir.absolutePath)
                            }
                        }
                        val visibleTree = treeItems
                        val treeScroll = remember(rootDir) { androidx.compose.foundation.lazy.LazyListState() }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = treeScroll) {
                            items(count = visibleTree.size, key = { visibleTree[it].file.absolutePath }) { i ->
                                val item = visibleTree[i]
                                Row(
                                    Modifier.fillMaxWidth().padding(start = (10 + item.depth * 14).dp, end = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        Modifier.weight(1f).clickable {
                                            if (item.isDir) {
                                                expandedDirs = if (item.file.absolutePath in expandedDirs) {
                                                    expandedDirs - item.file.absolutePath
                                                } else {
                                                    expandedDirs + item.file.absolutePath
                                                }
                                            } else {
                                                openFile(item.file)
                                            }
                                        }.padding(top = 5.dp, bottom = 5.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            if (item.isDir) {
                                                if (item.expanded) Icons.Outlined.FolderOpen else Icons.Outlined.Folder
                                            } else {
                                                Icons.Default.InsertDriveFile
                                            },
                                            null,
                                            tint = if (item.isDir) SunColors.Folder else SunColors.TextTertiary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            item.file.name,
                                            color = if (!session.placeholder && item.file.absolutePath == session.file.absolutePath) SunColors.Accent else SunColors.TextPrimary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Box {
                                        IconButton(onClick = { treeMenuPath = item.file.absolutePath }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Default.MoreVert, "文件操作", tint = SunColors.TextTertiary, modifier = Modifier.size(15.dp))
                                        }
                                        DropdownMenu(
                                            expanded = treeMenuPath == item.file.absolutePath,
                                            onDismissRequest = { treeMenuPath = null },
                                            modifier = Modifier.background(SunColors.Surface4, SunShapes.Medium)
                                        ) {
                                            DropdownMenuItem(text = { Text("重命名", fontSize = 12.sp) }, onClick = {
                                                treeMenuPath = null
                                                fileActionTarget = item.file
                                                renameOpen = true
                                            })
                                            DropdownMenuItem(text = { Text("删除", color = SunColors.Danger, fontSize = 12.sp) }, onClick = {
                                                treeMenuPath = null
                                                fileActionTarget = item.file
                                                deleteOpen = true
                                            })
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = SunColors.TextTertiary.copy(alpha = 0.2f))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            TextButton(
                                onClick = { fileActionTarget = session.file; renameOpen = true },
                                enabled = !session.placeholder,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("重命名", color = SunColors.TextSecondary, fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = { fileActionTarget = session.file; deleteOpen = true },
                                enabled = !session.placeholder,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("删除", color = SunColors.Danger, fontSize = 11.sp)
                            }
                        }
                        TextButton(onClick = { close() }, modifier = Modifier.fillMaxWidth()) {
                            Text("关闭编辑器", color = SunColors.Danger, fontSize = 12.sp)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().clickable { sidebarOpen = false })
                }
            }
        }
    }

    if (syntaxInfoOpen) {
        val plugins = EditorSyntaxPlugins.all()
        AlertDialog(
            onDismissRequest = { syntaxInfoOpen = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("语法", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            session.syntaxPluginId = null
                            syntaxInfoOpen = false
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = session.syntaxPluginId.isNullOrEmpty(),
                            onClick = { session.syntaxPluginId = null; syntaxInfoOpen = false }
                        )
                        Text(
                            "自动（按文件扩展名）",
                            color = if (session.syntaxPluginId.isNullOrEmpty()) SunColors.Accent else SunColors.TextPrimary,
                            fontSize = 13.sp
                        )
                    }
                    plugins.forEach { syntax ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                session.syntaxPluginId = syntax.id
                                syntaxInfoOpen = false
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = session.syntaxPluginId == syntax.id,
                                onClick = { session.syntaxPluginId = syntax.id; syntaxInfoOpen = false }
                            )
                            val typeLabel = Syntax.langForPlugin(syntax)?.label ?: "通用"
                            Text(
                                "MT · ${syntax.name}  [$typeLabel]",
                                color = if (session.syntaxPluginId == syntax.id) SunColors.Accent else SunColors.TextPrimary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { syntaxInfoOpen = false }) {
                    Text("关闭", color = SunColors.Accent, fontSize = 13.sp)
                }
            }
        )
    }

    if (structureTreeOpen) {
        val tree = structureTree
        val documentTree = structuredDocument
        AlertDialog(
            onDismissRequest = { structureTreeOpen = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("语法结构导航", color = SunColors.TextPrimary) },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                    Text(if (documentTree != null) "JSON 使用严格语法解析并显示路径、类型与源码范围；YAML 为受限子集解析。只读导航，不执行代码。" else
                        "按当前语言注释规则解析括号/代码块并定位源码范围；这是通用结构树，不冒充语言编译器 AST。安装语法插件后可用插件语法信息辅助解析。", color = SunColors.TextSecondary, fontSize = 11.sp)
                    (documentTree?.diagnostics ?: emptyList()).take(8).forEach { Text("⚠ $it", color = SunColors.Danger, fontSize = 11.sp) }
                    tree?.diagnostics?.take(8)?.forEach { Text("⚠ $it", color = SunColors.Danger, fontSize = 11.sp) }
                    val guide = Color(0xFFB8C2D1)
                    @Composable fun Guide(depth: Int, leaf: Boolean = true) {
                        Row(Modifier.height(32.dp)) {
                            repeat(depth) { level ->
                                androidx.compose.foundation.Canvas(Modifier.width(14.dp).fillMaxHeight()) {
                                    val x = size.width / 2f
                                    val y = size.height / 2f
                                    drawLine(guide, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1.dp.toPx())
                                    if (level == depth - 1) drawLine(guide, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(size.width, y), 1.dp.toPx())
                                }
                            }
                        }
                    }
                    @Composable fun TreeLine(label: String, depth: Int, onClick: () -> Unit) {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                            Guide(depth)
                            Spacer(Modifier.width(4.dp))
                            Text(label, color = SunColors.TextPrimary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                    @Composable fun NodeRow(node: com.suibian.sunfile.ui.editor.StructureNode, depth: Int) {
                        TreeLine("${node.kind} · ${node.label}  (${node.startLine + 1}–${node.endLine + 1})", depth) {
                            val at = node.startOffset.coerceIn(0, doc.length)
                            editor.setSelection(at, at)
                            structureTreeOpen = false
                        }
                        node.children.forEach { NodeRow(it, depth + 1) }
                    }
                    documentTree?.nodes?.forEach { node ->
                        TreeLine("${node.kind} · ${node.path} ${node.summary}".take(260), node.depth + 1) {
                            val at = node.startOffset.coerceIn(0, doc.length)
                            editor.setSelection(at, node.endOffset.coerceIn(at, doc.length)); structureTreeOpen = false
                        }
                    }
                    tree?.roots?.forEach { NodeRow(it, 0) }
                    if (documentTree?.nodes.isNullOrEmpty() && tree?.roots.isNullOrEmpty()) Text("没有发现结构节点", color = SunColors.TextSecondary)
                }
            },
            confirmButton = { TextButton(onClick = { structureTreeOpen = false }) { Text("关闭") } }
        )
    }

    if (chooseDirOpen) {
        InputDialog(
            title = "选择目录", label = "目录路径", initial = rootDir.absolutePath, confirmText = "打开",
            allowPath = true,
            onDismiss = { chooseDirOpen = false },
            onConfirm = { path ->
                chooseDirOpen = false
                val dir = File(path.trim())
                if (dir.isDirectory) {
                    rootDir = dir
                    expandedDirs = setOf(dir.absolutePath)
                    treeReload++
                } else {
                    Toast.makeText(context, "目录不存在", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    historySaveFallback?.let { pending ->
        AlertDialog(
            onDismissRequest = { historySaveFallback = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("历史版本未能写入", color = SunColors.TextPrimary) },
            text = { Text("历史版本没有写入，原因：${pending.third}。当前内容尚未写入原文件。可以取消后检查存储空间/权限，或继续保存；继续后本次覆盖不会保留保存前的历史版本。", color = SunColors.TextSecondary, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    historySaveFallback = null
                    scope.launch {
                        if (saveSession(pending.first, pending.second, allowWithoutHistory = true) && pending.first === session) saveBurst++
                    }
                }) { Text("仍然保存", color = SunColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { historySaveFallback = null }) { Text("取消", color = SunColors.TextSecondary) } }
        )
    }

    if (saveAsOpen) {
        InputDialog(
            title = "另存为", label = "文件名", initial = session.file.name, confirmText = "保存",
            onDismiss = { saveAsOpen = false },
            onConfirm = { name ->
                saveAsOpen = false
                val target = File(session.file.parentFile, name)
                scope.launch { saveSession(session, target) }
            }
        )
    }

    if (gotoOpen) {
        InputDialog(
            title = "跳转到行", label = "行号（1 - ${doc.lineCount}）", initial = "", confirmText = "跳转",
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
                if (lines.isNotEmpty()) {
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
                    if (newText != oldText) editor.replaceRange(0, doc.length, newText, VirtualSelection(0, 0))
                }
            },
            onDismiss = { batchOpen = false }
        )
    }

    if (historyOpen) {
        val targetSession = session
        val targetFile = session.file
        val revisions = androidx.compose.runtime.produceState(emptyList<Revision>(), targetFile, session.revisionCount, historyRefresh) {
            value = withContext(Dispatchers.IO) { history.revisions(targetFile) }
        }.value
        HistorySheet(
            revisions = revisions, revisionCount = revisions.size,
            onPreview = { rev -> history.readOrNull(rev) },
            onRestore = { content ->
                if (targetSession.file != targetFile || targetSession.paged != null || targetSession.loading || targetSession.saving) {
                    Toast.makeText(context, "当前编辑状态不支持载入整份历史版本", Toast.LENGTH_LONG).show()
                } else {
                    val targetEditor = targetSession.editor
                    targetEditor.replaceRange(0, targetEditor.document.length, content, VirtualSelection(0, 0))
                    historyOpen = false
                    Toast.makeText(context, "已载入历史版本，可撤销，保存后生效", Toast.LENGTH_LONG).show()
                }
            },
            onCompare = { rev ->
                scope.launch {
                    val exported = withContext(Dispatchers.IO) { history.exportSnapshot(rev, context.cacheDir) }
                    if (exported == null) Toast.makeText(context, "历史版本缺失或损坏，无法对比", Toast.LENGTH_LONG).show()
                    else { historyOpen = false; onCompareRevision(exported, targetFile) }
                }
            },
            onClear = { history.clear(targetFile); targetSession.revisionCount = 0; historyOpen = false },
            onDismiss = { historyOpen = false },
            onLabel = { revision, label ->
                val ok = withContext(Dispatchers.IO) { history.setLabel(revision, label) }
                if (ok) historyRefresh++
                ok
            },
            onRestoreDirect = { revision ->
                if (targetSession.dirty || targetSession.saving || targetSession.loading || targetSession.pageTurning) {
                    Toast.makeText(context, "请先保存未保存的改动，再恢复磁盘文件", Toast.LENGTH_LONG).show()
                } else {
                    val preview = withContext(Dispatchers.IO) { history.prepareRestore(targetFile, revision) }
                    if (preview != null && targetSession.file == targetFile) directRestore = Triple(targetSession, targetFile, preview)
                    else Toast.makeText(context, "无法预览恢复：文件不是受支持的 UTF-8 文本，或历史快照不可用", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    directRestore?.let { (targetSession, targetFile, preview) ->
        HistoryRestoreDialog(preview, restoringDisk, onDismiss = { directRestore = null }) {
            if (restoringDisk) return@HistoryRestoreDialog
            if (targetSession !in sessions || targetSession.file != targetFile || targetSession.dirty ||
                targetSession.saving || targetSession.loading || targetSession.pageTurning) {
                directRestore = null
                Toast.makeText(context, "编辑器状态已变化，请保存改动后重新预览", Toast.LENGTH_LONG).show()
            } else {
                val version = targetSession.editor.textRevision
                restoringDisk = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) { history.restore(preview) }
                    restoringDisk = false
                    directRestore = null
                    historyRefresh++
                    if (result.success) {
                        historyOpen = false
                        if (targetSession in sessions && targetSession.file == targetFile && !targetSession.dirty &&
                            !targetSession.saving && !targetSession.loading && !targetSession.pageTurning && targetSession.editor.textRevision == version) {
                            loadSession(targetSession, encodingOverride = "UTF-8")
                            Toast.makeText(context, "磁盘恢复完成", Toast.LENGTH_LONG).show()
                        } else Toast.makeText(context, "磁盘恢复完成，编辑器中的改动已保留", Toast.LENGTH_LONG).show()
                    } else Toast.makeText(context, "恢复失败：${result.reason}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    if (previewOpen) {
        val content = snapshot()
        PreviewOverlay(
            file = session.file,
            content = content,
            markdown = lang == Lang.MARKDOWN,
            onClose = { previewOpen = false }
        )
    }

    if (crossSearchOpen) {
        AlertDialog(
            onDismissRequest = { crossSearchOpen = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("跨文件搜索（已打开文件）", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier.fillMaxWidth().background(Color(0xFFF5F5F5), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        if (crossQuery.isEmpty()) Text("搜索内容", color = SunColors.TextTertiary, fontSize = 12.sp)
                        BasicTextField(
                            value = crossQuery,
                            onValueChange = { crossQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 12.5.sp, color = Color.Black),
                            cursorBrush = SolidColor(SunColors.Accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    if (crossSearching) {
                        Text("搜索中…", color = SunColors.TextTertiary, fontSize = 11.sp)
                    } else if (crossQuery.isNotEmpty() && crossResults.isEmpty()) {
                        Text("没有匹配结果", color = SunColors.TextTertiary, fontSize = 11.sp)
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(count = crossResults.size) { i ->
                            val hit = crossResults[i]
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    val idx = sessions.indexOf(hit.session)
                                    if (idx >= 0) {
                                        crossSearchOpen = false
                                        val store = hit.session.paged
                                        val applyHit = {
                                            activeIndex = idx
                                            val target = hit.session.editor
                                            val length = target.document.length
                                            target.setSelection(
                                                hit.offset.coerceIn(0, length),
                                                (hit.offset + crossQuery.length).coerceIn(0, length)
                                            )
                                            hit.session.focusRequestTick++
                                        }
                                        if (store != null && hit.page != hit.session.pagedPage) {
                                            scope.launch {
                                                activeIndex = idx
                                                switchToPage(hit.session, hit.page)
                                                applyHit()
                                            }
                                        } else {
                                            applyHit()
                                        }
                                    }
                                }.padding(vertical = 6.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    "${hit.session.file.name} : 第 ${hit.line + 1} 行",
                                    color = SunColors.Accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(hit.preview, color = SunColors.TextSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider(color = SunColors.TextTertiary.copy(alpha = 0.15f))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { crossSearchOpen = false }) { Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp) }
            }
        )
    }

    if (newFileOpen) {
        InputDialog(
            title = "新建文件", label = "文件名", initial = "", confirmText = "创建",
            onDismiss = { newFileOpen = false },
            onConfirm = { name ->
                newFileOpen = false
                scope.launch {
                    val created = withContext(Dispatchers.IO) {
                        runCatching { FileRepo.createFile(rootDir, name) }
                    }
                    created.onSuccess { f ->
                        treeReload++
                        expandedDirs = expandedDirs + rootDir.absolutePath
                        openFile(f)
                    }.onFailure { e ->
                        Toast.makeText(context, e.message ?: "创建失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (newDirOpen) {
        InputDialog(
            title = "新建文件夹", label = "文件夹名", initial = "", confirmText = "创建",
            onDismiss = { newDirOpen = false },
            onConfirm = { name ->
                newDirOpen = false
                scope.launch {
                    val created = withContext(Dispatchers.IO) {
                        runCatching { FileRepo.createDir(rootDir, name) }
                    }
                    created.onSuccess {
                        treeReload++
                        expandedDirs = expandedDirs + rootDir.absolutePath + created.getOrThrow().absolutePath
                    }.onFailure { e ->
                        Toast.makeText(context, e.message ?: "创建失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (renameOpen) {
        val old = fileActionTarget ?: session.file
        InputDialog(
            title = "重命名", label = "新名称", initial = old.name, confirmText = "重命名",
            onDismiss = { renameOpen = false; fileActionTarget = null },
            onConfirm = { name ->
                renameOpen = false
                fileActionTarget = null
                scope.launch {
                    val renamed = withContext(Dispatchers.IO) {
                        runCatching { FileRepo.rename(old, name) }
                    }
                    renamed.onSuccess { target ->
                        sessions.forEach { s ->
                            if (!s.placeholder && s.file.absolutePath == old.absolutePath) s.file = target
                        }
                        treeReload++
                        Toast.makeText(context, "已重命名", Toast.LENGTH_SHORT).show()
                    }.onFailure { e ->
                        Toast.makeText(context, e.message ?: "重命名失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    if (deleteOpen) {
        val target = fileActionTarget ?: session.file
        AlertDialog(
            onDismissRequest = { deleteOpen = false; fileActionTarget = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("删除？", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = { Text("确认删除 ${target.name}？此操作不可撤销。", color = SunColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    deleteOpen = false
                    fileActionTarget = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { FileRepo.delete(target) }.isSuccess
                        }
                        if (ok) {
                            val path = target.absolutePath
                            removeSessionForFile(path)
                            treeReload++
                            Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "删除失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("删除", color = SunColors.Danger, fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false; fileActionTarget = null }) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
            }
        )
    }

    closeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { closeTarget = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("关闭 ${target.file.name}？", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = { Text("这个文件还有未保存的修改。", color = SunColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (saveSession(target)) {
                            closeTarget = null
                            closeTab(target)
                        }
                    }
                }) { Text("保存并关闭", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { closeTarget = null; closeTab(target) }) { Text("不保存", color = SunColors.Danger, fontSize = 13.sp) }
                    TextButton(onClick = { closeTarget = null }) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
                }
            }
        )
    }

    if (exitConfirm) {
        AlertDialog(
            onDismissRequest = { exitConfirm = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("还有未保存的修改", color = SunColors.TextPrimary, fontSize = 16.sp) },
            text = { Text("关闭前要保存所有已修改的文件吗？", color = SunColors.TextSecondary, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        var ok = true
                        for (s in sessions.toList()) {
                            if (s.dirty && !saveSession(s)) {
                                ok = false
                                break
                            }
                        }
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

    xiaojiBubble?.let { snippet ->
        val originSession = remember(snippet) { session }
        val originEditor = originSession.editor
        val originRevision = remember(snippet) { originEditor.textRevision }
        val originSelection = remember(snippet) { originEditor.document.selection }
        val originPage = remember(snippet) { originSession.pagedPage }
        EditorXiaojiBubble(snippet, prefs, { xiaojiBubble = null }, onMerge = { merged ->
            val currentDoc = originEditor.document
            if (session !== originSession || originEditor.textRevision != originRevision ||
                originSession.pagedPage != originPage || originSelection.end > currentDoc.length ||
                currentDoc.substring(originSelection.start, originSelection.end) != snippet) {
                Toast.makeText(context, "原文件或选区内容已变化，请重新选择后预览", Toast.LENGTH_LONG).show()
            } else {
                originEditor.replaceRange(originSelection.start, originSelection.end, merged,
                    VirtualSelection(originSelection.start, originSelection.start + merged.length))
                xiaojiBubble = null
                Toast.makeText(context, "已应用所选变更，可撤销，尚未保存", Toast.LENGTH_LONG).show()
            }
        }) { xiaojiFull = it }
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

private fun isWorkspaceWord(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'
