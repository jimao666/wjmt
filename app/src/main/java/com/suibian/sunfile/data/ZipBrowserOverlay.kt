package com.suibian.sunfile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.AppPrefs
import com.suibian.sunfile.data.ArchiveCancelled
import com.suibian.sunfile.data.ArchiveEdit
import com.suibian.sunfile.data.FileEntry
import com.suibian.sunfile.data.FileKinds
import com.suibian.sunfile.data.FileRepo
import com.suibian.sunfile.data.SortMode
import com.suibian.sunfile.data.SortSpec
import com.suibian.sunfile.data.ZipArchive
import com.suibian.sunfile.ui.components.MaterialFileIcon
import com.suibian.sunfile.ui.components.SunAlertDialog
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class ZipNode(
    val name: String,
    val full: String,
    val isDir: Boolean,
    val size: Long,
    val time: Long
)

private data class ExtractRequest(val names: List<String>?)

private data class ExtractUi(
    val current: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L
)

/**
 * ZIP 压缩包管理界面：左侧包内目录，右侧本地目录。
 * 密码只保存在本次界面会话中，离开即失效。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ZipBrowserOverlay(
    file: File,
    destDir: File,
    otherDir: File,
    activePaneIndex: Int,
    prefs: AppPrefs,
    onClose: () -> Unit,
    onOpenEntry: (File, String) -> Unit,
    onArchiveChanged: () -> Unit = {},
    onExtracted: (Int, File, List<String>) -> Unit = { _, _, _ -> },
    opVersion: Int = 0
) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val scope = rememberCoroutineScope()

    var password by remember(file) { mutableStateOf("") }
    var needsPassword by remember(file) { mutableStateOf(false) }
    var wrongPassword by remember(file) { mutableStateOf(false) }
    var passwordDraft by remember(file) { mutableStateOf("") }
    var corrupt by remember(file) { mutableStateOf(false) }
    var corruptDetail by remember(file) { mutableStateOf("") }
    var meta by remember(file) { mutableStateOf<ZipArchive.Meta?>(null) }
    var allItems by remember(file) { mutableStateOf<List<ZipArchive.Item>?>(null) }
    var prefix by remember(file) { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var sortMode by remember { mutableStateOf(SortMode.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember(file) { mutableStateOf<Set<String>>(emptySet()) }
    var menuNode by remember { mutableStateOf<ZipNode?>(null) }
    var propertiesNode by remember { mutableStateOf<ZipNode?>(null) }
    var renameNode by remember { mutableStateOf<ZipNode?>(null) }
    var moveNode by remember { mutableStateOf<ZipNode?>(null) }
    var renameText by remember { mutableStateOf("") }
    var pendingWrite by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var unsaved by remember { mutableStateOf(false) }
    var exitConfirm by remember { mutableStateOf(false) }
    var newFileOpen by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }

    // 解压进度
    val extractFlow = remember { MutableStateFlow<ExtractUi?>(null) }
    val extractUi by extractFlow.collectAsState()
    var extractJob by remember { mutableStateOf<Job?>(null) }
    var cancelRequested by remember { mutableStateOf(false) }
    var cleanup by remember { mutableStateOf<Pair<File, List<File>>?>(null) }
    var extractTargetDialog by remember { mutableStateOf<ExtractRequest?>(null) }

    // 右侧本地面板
    var localDir by remember(file) { mutableStateOf(otherDir) }
    var localEntries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var localSelected by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun archiveWritable(): Boolean = meta?.writable == true
    fun encrypted(): Boolean = meta?.encrypted == true
    fun readOnly(): Boolean = meta?.readOnly == true

    // 读取压缩包目录
    LaunchedEffect(file, password, refreshTick, opVersion) {
        allItems = null
        val m = withContext(Dispatchers.IO) { ZipArchive.meta(file, password.ifEmpty { null }) }
        meta = m
        if (m.corrupt) {
            corrupt = true
            corruptDetail = m.error
            return@LaunchedEffect
        }
        if (m.encrypted) {
            if (password.isEmpty()) {
                needsPassword = true
                return@LaunchedEffect
            }
            val ok = withContext(Dispatchers.IO) { ZipArchive.verifyPassword(file, password) }
            if (!ok) {
                wrongPassword = true
                needsPassword = true
                return@LaunchedEffect
            }
        }
        wrongPassword = false
        needsPassword = false
        val result = runCatching { withContext(Dispatchers.IO) { ZipArchive.items(file, password.ifEmpty { null }) } }
        result.onSuccess { allItems = it }
            .onFailure {
                if (m.encrypted) {
                    needsPassword = true
                    wrongPassword = true
                } else {
                    corrupt = true
                    corruptDetail = it.message ?: "压缩包已损坏"
                }
            }
    }

    // 本地面板
    LaunchedEffect(localDir) {
        localEntries = withContext(Dispatchers.IO) {
            runCatching { FileRepo.listDetailed(localDir, false, SortSpec(SortMode.NAME, true)).entries }
                .getOrDefault(emptyList())
        }
        localSelected = emptySet()
    }

    // 离开时会话密码随界面销毁；这里主动清空，避免闭包残留。
    DisposableEffect(file) {
        onDispose {
            password = ""
            extractJob?.cancel()
        }
    }

    val items = allItems
    val nodes = remember(items, prefix, query, sortMode, sortAsc) {
        val children = zipChildren(items.orEmpty(), prefix)
            .filter { query.isBlank() || it.name.contains(query, true) }
        val sorted = when (sortMode) {
            SortMode.NAME -> children.sortedBy { it.name.lowercase() }
            SortMode.SIZE -> children.sortedBy { it.size }
            SortMode.DATE -> children.sortedBy { it.time }
            SortMode.TYPE -> children.sortedWith(
                compareBy<ZipNode> { it.isDir.not() }.thenBy { it.name.lowercase() }
            )
        }
        (if (sortAsc) sorted else sorted.reversed())
            .sortedByDescending { it.isDir } // 文件夹始终在前
    }
    val totalEntries = items?.size ?: 0
    val writable = archiveWritable()

    fun modify(label: String, action: () -> Unit) {
        if (prefs.archiveAutoWrite) action() else pendingWrite = label to action
    }

    fun startExtract(names: List<String>?, targetDir: File, targetPane: Int) {
        if (extractJob != null) return
        cancelRequested = false
        extractFlow.value = ExtractUi()
        val outputs = java.util.Collections.synchronizedList(ArrayList<File>())
        extractJob = scope.launch {
            try {
                val extracted = withContext(Dispatchers.IO) {
                    ZipArchive.extract(
                        file = file,
                        names = names,
                        destDir = targetDir,
                        password = password.ifEmpty { null },
                        onProgress = { p ->
                            extractFlow.value = ExtractUi(p.currentFile, p.done, p.total, p.doneBytes, p.totalBytes)
                        },
                        onFile = { out -> outputs.add(out) },
                        isCancelled = { cancelRequested }
                    )
                }
                val namesOut = extracted.map { it.name }
                Toast.makeText(context, "解压完成（${extracted.size} 个文件）", Toast.LENGTH_SHORT).show()
                if (namesOut.isEmpty()) {
                    Toast.makeText(context, "没有可解压的文件", Toast.LENGTH_SHORT).show()
                }
                val topLevel = namesOut.map { it.substringBefore('/') }.distinct()
                onExtracted(targetPane, targetDir, topLevel)
            } catch (_: ArchiveCancelled) {
                cleanup = targetDir to outputs.toList()
            } catch (e: Exception) {
                Toast.makeText(context, "解压失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            } finally {
                extractFlow.value = null
                extractJob = null
            }
        }
    }

    fun writeArchive(label: String, action: () -> Unit) {
        // 只有真正执行写回时才标记未保存；取消确认不应留下脏标记。
        modify(label) { unsaved = true; action() }
    }

    fun afterWrite(ok: Boolean, message: String) {
        Toast.makeText(context, if (ok) message else "更新失败：压缩包可能只读或已损坏", Toast.LENGTH_SHORT).show()
        if (ok) {
            unsaved = false
            refreshTick++
            onArchiveChanged()
        }
    }

    val titleSub = buildString {
        append("${totalEntries} 个条目 · ${Fmt.size(file.length())}")
        if (encrypted()) append(" · 加密")
        if (readOnly()) append(" · 只读")
    }

    OverlayShell(
        title = file.name,
        subtitle = if (allItems == null && !corrupt) "读取中…" else titleSub,
        onClose = {
            when {
                prefs.archiveExitWarn && unsaved -> exitConfirm = true
                prefix.isNotEmpty() -> prefix = parentZipPrefix(prefix)
                else -> onClose()
            }
        },
        onBack = {
            if (prefix.isNotEmpty()) {
                prefix = parentZipPrefix(prefix)
                true
            } else false
        },
        actions = {
            IconButton(onClick = { searchOpen = !searchOpen; if (!searchOpen) query = "" }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Search, "搜索", tint = SunColors.OnTopBar, modifier = Modifier.size(19.dp))
            }
            Box {
                var sortOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { sortOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Outlined.Sort, "排序", tint = SunColors.OnTopBar, modifier = Modifier.size(19.dp))
                }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    SortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(if (mode == sortMode) "${mode.label} ${if (sortAsc) "↑" else "↓"}" else mode.label) },
                            onClick = {
                                if (sortMode == mode) sortAsc = !sortAsc else { sortMode = mode; sortAsc = true }
                                sortOpen = false
                            }
                        )
                    }
                }
            }
            IconButton(
                onClick = { if (writable) { newFileName = ""; newFileOpen = true } },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(Icons.Outlined.Edit, "新建文件", tint = if (writable) SunColors.OnTopBar else SunColors.OnTopBarMuted, modifier = Modifier.size(19.dp))
            }
            IconButton(
                onClick = {
                    if (writable) {
                        if (localSelected.isEmpty()) Toast.makeText(context, "先在右侧选择文件", Toast.LENGTH_SHORT).show()
                        else writeArchive("添加的文件") {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    ArchiveEdit.zipAdd(file, localSelected.map { File(it) }, prefix, prefs.archiveBackup) > 0
                                }
                                afterWrite(ok, "已添加文件")
                            }
                        }
                    }
                },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(Icons.Outlined.Archive, "添加到压缩包", tint = if (writable) SunColors.OnTopBar else SunColors.OnTopBarMuted, modifier = Modifier.size(19.dp))
            }
            IconButton(onClick = { extractTargetDialog = ExtractRequest(null) }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Unarchive, "全部解压", tint = SunColors.Accent, modifier = Modifier.size(19.dp))
            }
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            if (searchOpen) {
                androidx.compose.foundation.text.BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    textStyle = androidx.compose.ui.text.TextStyle(color = SunColors.TextPrimary, fontSize = 12.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
                    modifier = Modifier.fillMaxWidth().background(SunColors.Surface3)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                // ---------------- 左：压缩包内 ----------------
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (prefix.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().height(32.dp).background(SunColors.Surface2)
                                .clickable { prefix = parentZipPrefix(prefix) }.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("..", color = SunColors.Accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.width(6.dp))
                            Text("/" + prefix.trimEnd('/'), color = SunColors.TextTertiary, fontSize = 9.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    when {
                        corrupt -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("压缩包已损坏", color = SunColors.TextSecondary, fontSize = 12.sp)
                        }
                        allItems == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = SunColors.Accent, strokeWidth = 2.dp)
                        }
                        nodes.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(if (query.isBlank()) "这个目录是空的" else "没有匹配的文件", color = SunColors.TextTertiary, fontSize = 11.sp)
                        }
                        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
                            items(nodes, key = { it.full }) { node ->
                                val checked = node.full in selected
                                Row(
                                    Modifier.fillMaxWidth().height(48.dp)
                                        .background(if (checked) SunColors.AccentSoft else Color.Transparent)
                                        .combinedClickable(
                                            onClick = {
                                                if (selected.isNotEmpty()) {
                                                    selected = if (checked) selected - node.full else selected + node.full
                                                } else if (node.isDir) {
                                                    prefix = node.full.trimEnd('/') + "/"
                                                } else {
                                                    scope.launch {
                                                        val dir = File(context.cacheDir, "archive/${file.nameWithoutExtension}-${System.nanoTime()}")
                                                        dir.mkdirs()
                                                        val out = withContext(Dispatchers.IO) {
                                                            runCatching {
                                                                ZipArchive.extract(file, listOf(node.full), dir, password.ifEmpty { null }).firstOrNull()
                                                            }.getOrNull()
                                                        }
                                                        if (out != null) onOpenEntry(out, node.full)
                                                        else Toast.makeText(context, "无法解压这个文件", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            onLongClick = { menuNode = node }
                                        )
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (selected.isNotEmpty()) {
                                        Box(
                                            Modifier.size(16.dp).clip(RoundedCornerShape(4.dp))
                                                .background(if (checked) SunColors.Accent else SunColors.Surface3),
                                            contentAlignment = Alignment.Center
                                        ) { if (checked) Text("✓", color = Color.White, fontSize = 10.sp) }
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    MaterialFileIcon(node.name, node.isDir, 21.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(node.name, color = SunColors.FileName, fontSize = 11.5.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (!node.isDir) Text(Fmt.timeShort(node.time), color = SunColors.FileMeta, fontSize = 8.5.sp)
                                    }
                                    if (!node.isDir) Text(Fmt.size(node.size), color = SunColors.FileMeta, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }

                Box(Modifier.width(1.dp).fillMaxHeight().background(SunColors.PaneDivider))

                // ---------------- 右：本地目录 ----------------
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        Modifier.fillMaxWidth().height(32.dp).background(SunColors.Surface2)
                            .clickable { localDir = localDir.parentFile ?: localDir }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Folder, null, tint = SunColors.Accent, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(localDir.name.ifBlank { localDir.absolutePath }, color = SunColors.TextSecondary,
                            fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
                        items(localEntries, key = { it.path }) { entry ->
                            val checked = entry.path in localSelected
                            Row(
                                Modifier.fillMaxWidth().height(44.dp)
                                    .background(if (checked) SunColors.AccentSoft else Color.Transparent)
                                    .clickable {
                                        if (entry.isDir) localDir = entry.file
                                        else localSelected = if (checked) localSelected - entry.path else localSelected + entry.path
                                    }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MaterialFileIcon(entry.name, entry.isDir, 19.dp)
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.name, color = SunColors.FileName, fontSize = 10.5.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (!entry.isDir) Text(Fmt.size(entry.size), color = SunColors.FileMeta, fontSize = 8.5.sp)
                                }
                                if (checked) Text("✓", color = SunColors.Accent, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 多选批量操作栏
            if (selected.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("已选 ${selected.size}", color = SunColors.Accent, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    Text("提取", color = SunColors.TextPrimary, fontSize = 10.5.sp,
                        modifier = Modifier.clickable { extractTargetDialog = ExtractRequest(selected.toList()) }.padding(8.dp))
                    Text("复制到右侧", color = SunColors.TextPrimary, fontSize = 10.5.sp,
                        modifier = Modifier.clickable { startExtract(selected.toList(), localDir, 1 - activePaneIndex) }.padding(8.dp))
                    Text("删除", color = SunColors.Danger, fontSize = 10.5.sp,
                        modifier = Modifier.clickable {
                            if (writable) writeArchive("选中的 ${selected.size} 项") {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { ArchiveEdit.zipDelete(file, selected, prefs.archiveBackup) }
                                    afterWrite(ok, "已删除")
                                    selected = emptySet()
                                }
                            }
                        }.padding(8.dp))
                    Text("取消", color = SunColors.TextSecondary, fontSize = 10.5.sp,
                        modifier = Modifier.clickable { selected = emptySet() }.padding(8.dp))
                }
            }
        }
    }

    // 密码框：错误可重试，取消直接退出
    if (needsPassword) {
        SunAlertDialog(
            onDismissRequest = { onClose() },
            title = { Text("压缩包已加密", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text("输入密码后加载目录列表；密码只在本次会话内有效。", color = SunColors.TextTertiary, fontSize = 10.5.sp)
                    Spacer(Modifier.height(10.dp))
                    SunTextField(
                        value = passwordDraft,
                        onValueChange = { passwordDraft = it },
                        label = "压缩包密码",
                        password = true,
                        modifier = Modifier.fillMaxWidth(),
                        onDone = { password = passwordDraft; wrongPassword = false }
                    )
                    if (wrongPassword) Text("密码错误，请重试", color = SunColors.Danger, fontSize = 10.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { password = passwordDraft; wrongPassword = false }) {
                    Text("确定", color = SunColors.Accent, fontSize = 13.sp)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { onClose() }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 损坏提示：确定后退出浏览页
    if (corrupt) {
        SunAlertDialog(
            onDismissRequest = { corrupt = false; onClose() },
            title = { Text("压缩包已损坏", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = { Text("无法打开这个压缩包。\n$corruptDetail", color = SunColors.TextSecondary, fontSize = 11.sp) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { corrupt = false; onClose() }) {
                    Text("确定", color = SunColors.Accent, fontSize = 13.sp)
                }
            }
        )
    }

    // 单条长按菜单：根据条目类型与压缩包可写能力过滤
    menuNode?.let { node ->
        val canWrite = writable
        val canEdit = !node.isDir && canWrite && isTextLike(node.name) && !encrypted()
        val canOpenWith = !node.isDir
        val canExtract = items != null
        val canRename = canWrite && !encrypted()
        val canDelete = canWrite && !encrypted()
        val canMove = canWrite && !encrypted()
        val canShare = !node.isDir
        val actions: List<Triple<String, Boolean, () -> Unit>> = listOf(
            Triple("打开", true, {
                menuNode = null
                if (node.isDir) prefix = node.full.trimEnd('/') + "/"
                else scope.launch {
                    val dir = File(context.cacheDir, "archive/${file.nameWithoutExtension}-${System.nanoTime()}")
                    dir.mkdirs()
                    val out = withContext(Dispatchers.IO) {
                        runCatching { ZipArchive.extract(file, listOf(node.full), dir, password.ifEmpty { null }).firstOrNull() }.getOrNull()
                    }
                    if (out != null) onOpenEntry(out, node.full)
                }
            }),
            Triple("打开方式", canOpenWith, {
                menuNode = null
                scope.launch {
                    val dir = File(context.cacheDir, "archive/${file.nameWithoutExtension}-${System.nanoTime()}")
                    dir.mkdirs()
                    val out = withContext(Dispatchers.IO) {
                        runCatching { ZipArchive.extract(file, listOf(node.full), dir, password.ifEmpty { null }).firstOrNull() }.getOrNull()
                    }
                    if (out != null) onOpenEntry(out, node.full)
                }
            }),
            Triple("编辑", canEdit, {
                menuNode = null
                scope.launch {
                    val dir = File(context.cacheDir, "archive/${file.nameWithoutExtension}-${System.nanoTime()}")
                    dir.mkdirs()
                    val out = withContext(Dispatchers.IO) {
                        runCatching { ZipArchive.extract(file, listOf(node.full), dir, password.ifEmpty { null }).firstOrNull() }.getOrNull()
                    }
                    if (out != null) onOpenEntry(out, node.full)
                }
            }),
            Triple("提取", canExtract, {
                menuNode = null
                extractTargetDialog = ExtractRequest(listOf(node.full))
            }),
            Triple("复制到右侧", canExtract, {
                menuNode = null
                startExtract(listOf(node.full), localDir, 1 - activePaneIndex)
            }),
            Triple("重命名", canRename, {
                menuNode = null
                renameNode = node
                renameText = node.full
            }),
            Triple("删除", canDelete, {
                menuNode = null
                writeArchive(node.name) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { ArchiveEdit.zipDelete(file, setOf(node.full), prefs.archiveBackup) }
                        afterWrite(ok, "已删除 ${node.name}")
                    }
                }
            }),
            Triple("包内移动", canMove, {
                menuNode = null
                moveNode = node
                renameText = node.full
            }),
            Triple("分享", canShare, {
                menuNode = null
                scope.launch {
                    val dir = File(context.cacheDir, "archive/share")
                    dir.mkdirs()
                    val out = withContext(Dispatchers.IO) {
                        runCatching { ZipArchive.extract(file, listOf(node.full), dir, password.ifEmpty { null }).firstOrNull() }.getOrNull()
                    }
                    if (out != null) shareFile(context, out)
                }
            }),
            Triple("属性", true, { menuNode = null; propertiesNode = node }),
            Triple("复制路径", true, {
                menuNode = null
                clipboard.setPrimaryClip(ClipData.newPlainText("path", "/${node.full}"))
                Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
            }),
            Triple("添加收藏", true, {
                menuNode = null
                val sp = context.getSharedPreferences("archive_favorites", Context.MODE_PRIVATE)
                val set = (sp.getStringSet("items", emptySet()) ?: emptySet()).toMutableSet()
                set.add(file.absolutePath + "!/" + node.full)
                sp.edit().putStringSet("items", set).apply()
                Toast.makeText(context, "已收藏", Toast.LENGTH_SHORT).show()
            }),
            Triple("压缩", false, {})
        )
        SunAlertDialog(
            onDismissRequest = { menuNode = null },
            title = { Text(node.name, color = SunColors.TextPrimary, fontSize = 13.sp, maxLines = 1) },
            text = {
                Column(Modifier.heightIn(max = 430.dp)) {
                    actions.forEach { (label, enabled, action) ->
                        Text(
                            label,
                            color = if (enabled) SunColors.TextPrimary else SunColors.TextTertiary.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = enabled) { if (enabled) action() }
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { menuNode = null }) {
                    Text("关闭", color = SunColors.Accent, fontSize = 12.sp)
                }
            }
        )
    }

    // 属性
    propertiesNode?.let { node ->
        SunAlertDialog(
            onDismissRequest = { propertiesNode = null },
            title = { Text("属性", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    PropLine("路径", "/${node.full}")
                    PropLine("大小", if (node.isDir) "文件夹" else Fmt.size(node.size))
                    PropLine("修改时间", if (node.time > 0) Fmt.time(node.time) else "未知")
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { propertiesNode = null }) {
                    Text("关闭", color = SunColors.Accent, fontSize = 12.sp)
                }
            }
        )
    }

    // 重命名 / 包内移动
    if (renameNode != null || moveNode != null) {
        val node = renameNode ?: moveNode
        val isMove = moveNode != null
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renameNode = null; moveNode = null },
            containerColor = SunColors.Surface4,
            title = { Text(if (isMove) "包内移动" else "重命名", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text("完整路径（含目录）", color = SunColors.TextTertiary, fontSize = 9.5.sp)
                    Spacer(Modifier.height(6.dp))
                    SunTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = "路径",
                        mono = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val target = renameText.trim().trimStart('/')
                    val targetNode = node
                    if (target.isNotBlank() && targetNode != null) {
                        writeArchive(targetNode.name) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    if (isMove) ArchiveEdit.zipMove(file, targetNode.full, target, prefs.archiveBackup)
                                    else ArchiveEdit.zipRename(file, targetNode.full, target, prefs.archiveBackup)
                                }
                                afterWrite(ok, if (isMove) "已移动" else "已重命名")
                            }
                        }
                    }
                    renameNode = null
                    moveNode = null
                }) { Text("确定", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { renameNode = null; moveNode = null }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 包内新建文件
    if (newFileOpen) {
        SunAlertDialog(
            onDismissRequest = { newFileOpen = false },
            title = { Text("新建文件", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text("位置：/${prefix}", color = SunColors.TextTertiary, fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(8.dp))
                    SunTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = "文件名",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val name = newFileName.trim()
                    if (name.isNotBlank()) {
                        writeArchive(name) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    ArchiveEdit.zipAddBytes(file, listOf((prefix + name) to ByteArray(0)), prefs.archiveBackup)
                                }
                                afterWrite(ok, "已新建 $name")
                            }
                        }
                    }
                    newFileOpen = false
                }) { Text("创建", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { newFileOpen = false }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 修改确认
    pendingWrite?.let { (label, action) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingWrite = null },
            containerColor = SunColors.Surface4,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            title = { Text("提示", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Text("文件\"$label\"已被修改，你希望在压缩文件中更新它吗？",
                    color = SunColors.TextSecondary, fontSize = 11.5.sp, lineHeight = 17.sp)
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val act = action
                    pendingWrite = null
                    act()
                }) { Text("确定", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingWrite = null }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 解压目标
    extractTargetDialog?.let { request ->
        val names = request.names
        SunAlertDialog(
            onDismissRequest = { extractTargetDialog = null },
            title = { Text("解压到", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text("当前面板：${destDir.absolutePath}", color = SunColors.TextSecondary, fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().clickable {
                            extractTargetDialog = null
                            startExtract(names, destDir, activePaneIndex)
                        }.padding(vertical = 10.dp))
                    Text("对面面板：${localDir.absolutePath}", color = SunColors.TextSecondary, fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().clickable {
                            extractTargetDialog = null
                            startExtract(names, localDir, 1 - activePaneIndex)
                        }.padding(vertical = 10.dp))
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { extractTargetDialog = null }) {
                    Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // 解压进度
    extractUi?.let { ui ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            containerColor = SunColors.Surface4,
            title = { Text("正在解压", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column {
                    Text(ui.current.ifBlank { "准备中…" }, color = SunColors.TextSecondary, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text("${ui.done} / ${ui.total} 个文件 · ${Fmt.size(ui.doneBytes)} / ${Fmt.size(ui.totalBytes)}",
                        color = SunColors.TextTertiary, fontSize = 9.5.sp)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { if (ui.totalBytes > 0) (ui.doneBytes.toFloat() / ui.totalBytes).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth(),
                        color = SunColors.Accent
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { cancelRequested = true }) {
                    Text("取消", color = SunColors.Danger, fontSize = 13.sp)
                }
            }
        )
    }

    // 取消后的清理选择
    cleanup?.let { (dir, outputs) ->
        SunAlertDialog(
            onDismissRequest = {},
            title = { Text("已取消解压", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = { Text("已经解压了 ${outputs.size} 个文件，要保留还是清理？", color = SunColors.TextSecondary, fontSize = 11.5.sp) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { cleanup = null }) {
                    Text("保留", color = SunColors.Accent, fontSize = 13.sp)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    outputs.forEach { runCatching { it.delete() } }
                    Toast.makeText(context, "已清理", Toast.LENGTH_SHORT).show()
                    cleanup = null
                }) { Text("清理", color = SunColors.Danger, fontSize = 13.sp) }
            }
        )
    }

    // 退出前提醒未保存
    if (exitConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { exitConfirm = false },
            containerColor = SunColors.Surface4,
            title = { Text("还有未确认的修改", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = { Text("退出后未写回压缩包的修改会丢失。", color = SunColors.TextSecondary, fontSize = 11.5.sp) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    exitConfirm = false
                    pendingWrite = null
                    onClose()
                }) { Text("直接退出", color = SunColors.Danger, fontSize = 13.sp) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { exitConfirm = false }) {
                    Text("继续编辑", color = SunColors.Accent, fontSize = 13.sp)
                }
            }
        )
    }
}

@Composable
private fun PropLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = SunColors.TextTertiary, fontSize = 10.sp, modifier = Modifier.width(68.dp))
        Text(value, color = SunColors.TextPrimary, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
    }
}

private fun zipChildren(items: List<ZipArchive.Item>, prefix: String): List<ZipNode> {
    val normalizedPrefix = prefix.replace('\\', '/').trim('/').let { if (it.isEmpty()) "" else "$it/" }
    val map = LinkedHashMap<String, ZipNode>()
    for (e in items) {
        val entryName = e.name.replace('\\', '/').trimStart('/')
        val rest = if (normalizedPrefix.isEmpty()) entryName else {
            if (!entryName.startsWith(normalizedPrefix)) continue
            entryName.removePrefix(normalizedPrefix)
        }
        if (rest.isEmpty()) continue
        val slash = rest.indexOf('/')
        if (slash >= 0) {
            val dir = rest.substring(0, slash)
            if (dir.isNotEmpty()) {
                val full = normalizedPrefix + dir + "/"
                map.putIfAbsent("D:$full", ZipNode(dir, full, true, 0, e.time))
            }
        } else if (e.isDir) {
            val dir = rest.trimEnd('/')
            if (dir.isNotEmpty()) {
                val full = normalizedPrefix + dir + "/"
                map.putIfAbsent("D:$full", ZipNode(dir, full, true, 0, e.time))
            }
        } else {
            map["F:${normalizedPrefix}$rest"] = ZipNode(rest, normalizedPrefix + rest, false, e.size, e.time)
        }
    }
    return map.values.toList()
}

private fun parentZipPrefix(prefix: String): String {
    val trimmed = prefix.removeSuffix("/")
    val idx = trimmed.lastIndexOf('/')
    return if (idx < 0) "" else prefix.substring(0, idx + 1)
}

private fun isTextLike(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf(
        "txt", "md", "markdown", "kt", "kts", "java", "php", "html", "htm", "css", "js", "ts",
        "json", "xml", "yml", "yaml", "ini", "properties", "gradle", "smali", "sh", "py", "c",
        "h", "cpp", "hpp", "rs", "go", "lua", "sql", "log", "csv", "toml"
    )
}
