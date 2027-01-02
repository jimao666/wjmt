package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.suibian.sunfile.ui.theme.SunShapes
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.FileKind
import com.suibian.sunfile.data.FileKinds
import com.suibian.sunfile.data.SpaceEntry
import com.suibian.sunfile.data.SpaceReport
import com.suibian.sunfile.data.inspectStorage
import com.suibian.sunfile.ui.theme.SunColors
import kotlinx.coroutines.CancellationException
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import java.io.File
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun StorageInsights(root: File, onClose: () -> Unit) = key(root) {
    var scan by remember { mutableIntStateOf(1) }
    var progress by remember { mutableStateOf("准备扫描") }
    var error by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<SpaceReport?>(null) }
    LaunchedEffect(scan) {
        if (scan == 0) return@LaunchedEffect
        progress = "准备扫描"
        error = null
        report = null
        try {
            report = inspectStorage(root) { progress = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            error = e.message ?: "目录不可访问"
        }
    }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(SunColors.Bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("关闭") }
            Text("空间分析", Modifier.weight(1f), color = SunColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (report == null && error == null && scan != 0) {
                TextButton(onClick = { scan = 0 }) { Text("取消扫描") }
            } else TextButton(onClick = { scan++ }) { Text("重新扫描") }
        }
        Text(root.path, Modifier.padding(horizontal = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = SunColors.TextSecondary, fontSize = 12.sp)
        val data = report
        if (data != null) ReportBody(data) else {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (scan != 0 && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (scan == 0) "已取消" else error ?: progress, Modifier.padding(14.dp), color = SunColors.TextPrimary)
                Text("只读分析 · 跳过链接和特殊文件", color = SunColors.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

private fun duplicateBytes(group: List<SpaceEntry>): Long {
    val copies = group.size.toLong() - 1L
    return if (copies > 0 && group.first().bytes > Long.MAX_VALUE / copies) Long.MAX_VALUE else group.first().bytes * copies
}

private fun prettyBytes(bytes: Long): String {
    var n = bytes.toDouble()
    val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB", "PiB", "EiB")
    var i = 0
    while (n >= 1024 && i < units.lastIndex) { n /= 1024; i++ }
    return if (i == 0) "$bytes B" else String.format(Locale.ROOT, "%.1f %s", n, units[i])
}

private val shades = listOf(0xff206a93, 0xff14786f, 0xff6855a3, 0xffac5738, 0xff3864a4, 0xff446e46, 0xff9e4667).map { Color(it) }

@Composable
private fun ReportBody(report: SpaceReport) {
    var tab by remember { mutableIntStateOf(0) }
    var stack by remember { mutableStateOf(listOf(report.root)) }
    var detail by remember { mutableStateOf<SpaceEntry?>(null) }
    var query by remember(tab) { mutableStateOf("") }
    var formatFilter by remember(tab) { mutableStateOf("") }
    val current = stack.last()
    val context = LocalContext.current
    var manifestCopied by remember(report) { mutableStateOf(false) }
    var showManifest by remember { mutableStateOf(false) }
    fun copyManifest() {
        if (manifestCopied) return
        val content = buildString {
            appendLine("path,size,sha256,format,confidence")
            report.manifest.forEach { entry ->
                fun csv(value: String) = "\"${value.replace("\"", "\"\"")}\""
                append(csv(entry.path)).append(',').append(entry.bytes).append(',').append(entry.sha256).append(',')
                    .append(csv(entry.format)).append(',').append(csv(entry.confidence)).append('\n')
            }
        }
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("SHA-256 manifest", content))
        manifestCopied = true
        Toast.makeText(context, "已复制 ${report.manifest.size} 条校验记录", Toast.LENGTH_SHORT).show()
    }
    fun visit(node: SpaceEntry) {
        if (node.children == null) detail = node else stack = stack + node
    }
    BackHandler(tab == 0 && stack.size > 1) { stack = stack.dropLast(1) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${prettyBytes(report.root.bytes)} · ${report.files.size} 个文件 · 跳过 ${report.skipped} · 读取异常 ${report.unreadable} 次",
                fontSize = 12.sp, color = SunColors.TextSecondary)
            Text("SHA-256 校验清单 ${report.manifest.size} 条 · 全文件扫描 · 本地只读",
                fontSize = 10.sp, color = SunColors.TextTertiary)
        }
        TextButton(enabled = report.manifest.isNotEmpty(), onClick = { showManifest = true }) { Text("清单详情") }
    }
    TabRow(selectedTabIndex = tab, containerColor = SunColors.Surface1, contentColor = SunColors.Accent) {
        listOf("空间分布", "重复 ${report.duplicates.size} 组", "格式签名").forEachIndexed { index, label ->
            Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label, fontSize = 13.sp) })
        }
    }
    key(tab, current) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (tab) {
                0 -> {
                    val children = current.children.orEmpty().filter { query.isBlank() || it.name.contains(query, ignoreCase = true) || (it.format?.contains(query, ignoreCase = true) == true) }
                    val mapNode = if (query.isBlank()) current else SpaceEntry(current.path, children.sumOf { it.bytes }, null, children)
                    item {
                        OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("筛选名称或格式") })
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (stack.size > 1) TextButton(onClick = { stack = stack.dropLast(1) }) { Text("上一级") }
                            Text(current.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Medium, color = SunColors.TextPrimary)
                            Text(prettyBytes(current.bytes), color = SunColors.Accent)
                        }
                        if (current.bytes > 0) {
                            SpaceMap(mapNode, ::visit)
                            Caption("按文件逻辑大小分配面积 · 点目录下钻，点文件看签名")
                        } else Caption(if (children.isEmpty()) "此目录没有可列出的项目" else "此目录没有非空文件")
                    }
                    items(children.size) { i ->
                        val node = children[i]
                        EntryRow(node, node.name, shades[i % shades.size]) { visit(node) }
                    }
                }
                1 -> {
                    item { OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("筛选重复文件路径") }) }
                    item { Caption(if (report.duplicates.isEmpty()) "未发现已确认的重复文件" else "同大小、同摘要后逐字节核对 · 只读，不删除文件") }
                    val matchingGroups = report.duplicates.withIndex().mapNotNull { (index, group) ->
                        val visible = group.filter { query.isBlank() || report.root.path.relativize(it.path).toString().contains(query, ignoreCase = true) }
                        if (visible.isNotEmpty()) index to (group to visible) else null
                    }
                    matchingGroups.forEach { (index, pair) ->
                        val (group, visible) = pair
                        if (visible.isNotEmpty()) {
                            item { Text("第 ${index + 1} 组 · ${group.size} 份 · 匹配 ${visible.size} 份 · 重复 ${prettyBytes(duplicateBytes(group))}",
                                color = SunColors.Accent, fontWeight = FontWeight.Medium, fontSize = 14.sp) }
                            items(visible) { node -> EntryRow(node, report.root.path.relativize(node.path).toString()) { detail = node } }
                        }
                    }
                }
                else -> {
                    item { OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("筛选路径") }) }
                    item {
                        val formats = report.files.map { it.format ?: "未识别" }.distinct().sorted()
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { expanded = true }) { Text(if (formatFilter.isBlank()) "所有格式" else formatFilter) }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                DropdownMenuItem(text = { Text("所有格式") }, onClick = { formatFilter = ""; expanded = false })
                                formats.forEach { format -> DropdownMenuItem(text = { Text(format) }, onClick = { formatFilter = format; expanded = false }) }
                            }
                        }
                    }
                    val visible = report.files.filter { node ->
                        (query.isBlank() || report.root.path.relativize(node.path).toString().contains(query, ignoreCase = true)) &&
                            (formatFilter.isBlank() || node.format == formatFilter)
                    }
                    item { Caption(if (visible.isEmpty()) "没有匹配文件" else "匹配 ${visible.size}/${report.files.size} 个文件 · 按文件头判断，不依赖后缀。") }
                    items(visible) { node -> EntryRow(node, report.root.path.relativize(node.path).toString()) { detail = node } }
                }
            }
        }
    }
    if (showManifest) AlertDialog(
        shape = SunShapes.Dialog,
        onDismissRequest = { showManifest = false },
        title = { Text("SHA-256 校验清单 · ${report.manifest.size} 条") },
        text = { LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(report.manifest.take(5000)) { entry ->
                Text("${entry.path}\n${entry.bytes} B · ${entry.format} · ${entry.confidence}\n${entry.sha256}", modifier = Modifier.fillMaxWidth().clickable {
                    context.getSystemService(android.content.Context.CLIPBOARD_SERVICE).let { service ->
                        (service as ClipboardManager).setPrimaryClip(ClipData.newPlainText("SHA-256", entry.sha256))
                    }
                    Toast.makeText(context, "SHA-256 已复制", Toast.LENGTH_SHORT).show()
                }.padding(vertical = 6.dp), fontSize = 11.sp, color = SunColors.TextPrimary)
            }
            if (report.manifest.size > 5000) item { Caption("为避免界面过载，仅显示前 5000 条；完整清单可复制导出") }
        } },
        confirmButton = { TextButton(onClick = { showManifest = false }) { Text("关闭") } },
        dismissButton = { TextButton(onClick = ::copyManifest) { Text("复制全部清单") } }
    )
    detail?.let { file ->
        AlertDialog(shape = SunShapes.Dialog, onDismissRequest = { detail = null }, title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                val extension = FileKinds.kindOfName(file.name)
                val extLabel = when (extension) {
                    FileKind.DIR -> "目录"
                    FileKind.TEXT -> "文本"
                    FileKind.IMAGE -> "图片"
                    FileKind.AUDIO -> "音频"
                    FileKind.VIDEO -> "视频"
                    FileKind.ARCHIVE -> "压缩包"
                    FileKind.APK -> "APK"
                    FileKind.PDF -> "PDF"
                    FileKind.OFFICE -> "Office"
                    FileKind.BINARY -> "二进制/未知"
                }
                val evidence = file.formatEvidence
                val same = when (file.format) {
                    "PNG", "JPEG", "GIF", "WebP", "BMP", "TIFF", "AVIF", "HEIF" -> extension == FileKind.IMAGE
                    "PDF" -> extension == FileKind.PDF
                    "ZIP 容器", "RAR", "7z", "GZip", "XZ", "BZip2", "TAR" -> extension == FileKind.ARCHIVE || extension == FileKind.APK
                    else -> null
                }
                Text("文件头签名：${file.format}\n证据强度：${evidence?.confidence ?: "不可读取"}\n依据：${evidence?.basis ?: "无法读取文件头"}\n扩展名分类：$extLabel${if (same == false) "（与文件头签名冲突，扩展名不可信）" else if (same == true) "（与头部分类一致，但仍不证明文件完整）" else "（未做强制一致性判断）"}\n逻辑大小：${file.bytes} B\nSHA-256：${file.sha256 ?: "不可用"}\n位置：${report.root.path.relativize(file.path)}")
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } })
    }
}

@Composable
private fun Caption(text: String) = Text(text, Modifier.padding(vertical = 6.dp), color = SunColors.TextSecondary, fontSize = 12.sp)

@Composable
private fun EntryRow(node: SpaceEntry, title: String, dot: Color? = null, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SunShapes.Medium).background(SunColors.Surface1).clickable(onClick = click)
        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(10.dp).background(dot, SunShapes.Small))
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, color = SunColors.TextPrimary, fontSize = 14.sp)
            Text(node.format ?: "目录 · ${node.children?.size} 项", color = SunColors.TextSecondary, fontSize = 12.sp)
        }
        Text(prettyBytes(node.bytes) + if (node.children != null) "  ›" else "", color = SunColors.TextSecondary, fontSize = 13.sp)
    }
}

internal data class SpaceTile(val left: Float, val top: Float, val width: Float, val height: Float)

/** Split the longer axis near half the total weight, preserving the sorted item order. */
internal fun spaceTiles(weights: List<Long>, width: Float, height: Float): List<SpaceTile> {
    require(weights.size <= 100_000) { "树图项目过多" }
    require(width.isFinite() && height.isFinite() && width >= 0f && height >= 0f && weights.all { it >= 0 })
    val positive = weights.filter { it > 0 }
    val result = mutableListOf<SpaceTile>()
    fun split(from: Int, to: Int, box: SpaceTile) {
        if (to == from + 1) { result.add(box); return }
        val total = (from until to).sumOf { positive[it].toDouble() }
        var left = positive[from].toDouble()
        var middle = from + 1
        while (middle < to - 1 && abs(total / 2 - left - positive[middle]) < abs(total / 2 - left)) {
            left += positive[middle++]
        }
        val ratio = (left / total).toFloat()
        if (box.width >= box.height) {
            val cut = box.width * ratio
            split(from, middle, box.copy(width = cut))
            split(middle, to, box.copy(left = box.left + cut, width = box.width - cut))
        } else {
            val cut = box.height * ratio
            split(from, middle, box.copy(height = cut))
            split(middle, to, box.copy(top = box.top + cut, height = box.height - cut))
        }
    }
    if (positive.isNotEmpty() && positive.sumOf { it.toDouble() } > 0.0) split(0, positive.size, SpaceTile(0f, 0f, width, height))
    return result
}

@Composable
private fun SpaceMap(dir: SpaceEntry, visit: (SpaceEntry) -> Unit) {
    val entries = dir.children.orEmpty()
    val limit = 35
    val large = remember(dir) { entries.take(limit).takeWhile { it.bytes > 0 } }
    val remaining = (dir.bytes - large.sumOf { it.bytes }).coerceAtLeast(0L)
    val omittedCount = (entries.size - large.size).coerceAtLeast(0)
    var others by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(218.dp).clip(SunShapes.Large)) {
        val weights = large.map { it.bytes } + if (remaining > 0) listOf(remaining) else emptyList()
        val drawable = weights.mapIndexedNotNull { i, weight -> if (weight > 0) i to weight else null }
        spaceTiles(drawable.map { it.second }, maxWidth.value, maxHeight.value).forEachIndexed { tileIndex, tile ->
            val sourceIndex = drawable[tileIndex].first
            val entry = large.getOrNull(sourceIndex)
            val title = entry?.name ?: "其他项目"
            val size = prettyBytes(drawable[tileIndex].second)
            if (tile.width > 2 && tile.height > 2) Box(Modifier.offset(tile.left.dp, tile.top.dp)
                .size(tile.width.dp, tile.height.dp).padding(1.dp).clip(SunShapes.Dialog)
                .background(if (entry == null) Color(0xff526474) else shades[sourceIndex % shades.size])
                .semantics { contentDescription = "$title，$size" }
                .clickable { if (entry == null) others = true else visit(entry) }) {
                if (tile.width >= 44 && tile.height >= 26) Column(Modifier.padding(5.dp)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 12.sp, lineHeight = 15.sp)
                    if (tile.height >= 46) Text(size, color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                }
            }
        }
    }
    if (others) AlertDialog(shape = SunShapes.Dialog, onDismissRequest = { others = false }, title = { Text("其他项目") },
        text = { LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(omittedCount) { offset ->
                val node = entries[large.size + offset]
                EntryRow(node, node.name) { others = false; visit(node) }
            }
        } }, confirmButton = { TextButton(onClick = { others = false }) { Text("关闭") } })
}
