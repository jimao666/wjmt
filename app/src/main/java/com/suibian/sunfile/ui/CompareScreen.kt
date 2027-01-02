package com.suibian.sunfile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.Compare
import com.suibian.sunfile.data.CompareResult
import com.suibian.sunfile.data.Diff
import com.suibian.sunfile.data.DirectoryCompare
import com.suibian.sunfile.data.DirectoryPairEntry
import com.suibian.sunfile.data.FileKinds
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.SunShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 对比分析器。
 *
 * 主体是上下两个文件窗口：上面是左文件（旧），下面是右文件（新，作为主文件）。
 * 差异按行对齐后同步滚动 —— 红色标「上方存在而下方没有 / 两处不同」，
 * 绿色标「下方新增」，虚线占位块表示该侧这一行不存在。
 * 上下窗口共享同一个滚动位置，滚一个另一个跟着走，永远看到同一处差异。
 */
@Composable
fun CompareOverlay(left: File, right: File, onClose: () -> Unit) {
    var syncPreview by remember(left, right) { mutableStateOf(false) }
    var mergePreview by remember(left, right) { mutableStateOf(false) }
    var showCopyConfirm by remember(left, right) { mutableStateOf(false) }
    var copyStatus by remember(left, right) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (syncPreview) DirectorySyncPreview(left, right) { syncPreview = false }
    if (mergePreview) DirectoryMergePreview(left, right) { mergePreview = false }
    var hex by remember { mutableStateOf(false) }
    var saveTick by remember { mutableIntStateOf(0) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    val result by produceState<CompareResult?>(initialValue = null, left, right) {
        value = withContext(Dispatchers.IO) {
            runCatching { Compare.of(left, right) }
                .getOrElse { CompareResult.Failed(it.message ?: "对比失败") }
        }
    }

    OverlayShell(
        title = "对比分析器",
        subtitle = if (hex) "${left.name}  ↔  ${right.name}" else "左：${left.name}   右：${right.name}",
        onClose = onClose,
        actions = {
            if (left.isDirectory && right.isDirectory) {
                Text("补齐预览", color = SunColors.Accent, fontSize = 12.sp,
                    modifier = Modifier.clickable { syncPreview = true }.padding(8.dp))
                Text("三方合并", color = SunColors.Accent, fontSize = 12.sp,
                    modifier = Modifier.clickable { mergePreview = true }.padding(8.dp))
            }
            if (left.isFile && right.isFile && !FileKinds.isZipReadable(left) && !FileKinds.isZipReadable(right)) {
                Text("左→右", color = SunColors.Accent, fontSize = 12.sp,
                    modifier = Modifier.clickable { showCopyConfirm = true }.padding(8.dp))
            }
            if (hex) {
                Text(
                    "保存",
                    color = SunColors.Accent,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clickable { saveTick++ }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            Text(
                if (hex) "逐行" else "HEX",
                color = SunColors.TextSecondary,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .clickable {
                        hex = !hex
                        saveTick = 0
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    ) {
        if (showCopyConfirm) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showCopyConfirm = false },
                shape = SunShapes.Dialog,
                title = { Text("覆盖右侧文件？") },
                text = { Text("将用左侧「${left.name}」的完整内容替换右侧「${right.name}」。该操作不可撤销，请确认。") },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        showCopyConfirm = false
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) { runCatching { Compare.copyLeftToRight(left, right) } }
                            copyStatus = outcome.fold(
                                { if (it.complete) "已将左侧内容写入右侧文件。" else "写入失败：${it.errors.joinToString()}" },
                                { "写入拒绝：${it.message}" }
                            )
                        }
                    }) { Text("确认覆盖") }
                },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { showCopyConfirm = false }) { Text("取消") } }
            )
        }
        copyStatus?.let { status ->
            Text(status, color = SunColors.TextSecondary, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
        }
        if (hex) {
            HexCompareBody(left, right, saveTick) {
                android.widget.Toast
                    .makeText(ctx, "已写回 ${right.name}", android.widget.Toast.LENGTH_SHORT)
                    .show()
            }
            return@OverlayShell
        }
        when (val r = result) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), color = SunColors.Accent, strokeWidth = 2.dp)
            }

            is CompareResult.Failed -> Box(
                Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(r.message, color = SunColors.TextSecondary, fontSize = 12.sp)
            }

            is CompareResult.Report -> if (left.isDirectory && right.isDirectory) DirectoryCompareBody(left, right) else ReportBody(r)


            is CompareResult.TextDiff -> AnalyzerBody(r, left, right)
        }
    }
}


@Composable
private fun DirectoryCompareBody(left: File, right: File) {
    val entries by produceState<List<DirectoryPairEntry>?>(null, left, right) {
        value = withContext(Dispatchers.IO) { runCatching { DirectoryCompare.pairEntries(left, right) }.getOrNull() }
    }
    val list = entries
    if (list == null) return
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(SunColors.Surface2).padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(left.name, Modifier.weight(1f), color = SunColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(right.name, Modifier.weight(1f), color = SunColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
            itemsIndexed(list) { _, item ->
                val background = when (item.state) {
                    "diff", "type" -> SunColors.Warning.copy(alpha = 0.10f)
                    "left" -> SunColors.Danger.copy(alpha = 0.08f)
                    "right" -> Color(0xFF2FA36B).copy(alpha = 0.08f)
                    else -> Color.Transparent
                }
                Column(Modifier.fillMaxWidth().background(background).padding(horizontal = 8.dp, vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.path, Modifier.weight(1f), color = SunColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(when (item.state) { "same" -> "相同"; "diff" -> "内容不同"; "left" -> "仅左侧"; "right" -> "仅右侧"; "type" -> "类型不同"; else -> item.state }, color = SunColors.Accent, fontSize = 9.sp)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                        Text(item.left.ifEmpty { "—" }, Modifier.weight(1f).padding(end = 5.dp), color = if (item.state == "left") SunColors.Danger else SunColors.TextPrimary, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text(item.right.ifEmpty { "—" }, Modifier.weight(1f).padding(start = 5.dp), color = if (item.state == "right") Color(0xFF2FA36B) else SunColors.TextPrimary, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** 文件夹 / 压缩包 / 二进制：清单式报告 */
@Composable
private fun ReportBody(r: CompareResult.Report) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item {
            Text(
                r.title,
                color = SunColors.TextPrimary,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        itemsIndexed(r.body.split('\n')) { _, line ->
            Text(
                line.ifEmpty { " " },
                color = when {
                    line.startsWith("仅左侧") -> SunColors.Danger
                    line.startsWith("仅右侧") -> Color(0xFF2FA36B)
                    line.startsWith("大小不同") || line.startsWith("类型不同") -> SunColors.Accent
                    else -> SunColors.TextSecondary
                },
                fontSize = 10.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun AnalyzerBody(diff: CompareResult.TextDiff, left: File, right: File) {
    val rows = diff.rows
    val (add, del, same) = remember(rows) { Diff.stats(rows) }
    val topState = rememberLazyListState()
    val bottomState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var diffIndex by remember(rows) { mutableIntStateOf(0) }

    val diffRows = remember(rows) { rows.indices.filter { rows[it].op != Diff.Op.SAME } }
    LaunchedEffect(diffRows.size) {
        if (diffRows.isEmpty()) diffIndex = 0 else diffIndex = diffIndex.coerceIn(0, diffRows.size - 1)
    }

    // 双向同步滚动：谁在动就把另一个跟过去
    SyncScroll(topState, bottomState)
    SyncScroll(bottomState, topState)

    fun jumpTo(rowIndex: Int) {
        if (rowIndex !in rows.indices) return
        scope.launch {
            topState.scrollToItem(rowIndex)
            bottomState.scrollToItem(rowIndex)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // ---- 状态条 ----
        Row(
            Modifier
                .fillMaxWidth()
                .height(38.dp)
                .background(SunColors.Surface2)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "差异 ${add + del} 处",
                color = SunColors.Danger,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace
            )
            Text("新增 $add", color = Color(0xFF2FA36B), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
            Text("删除 $del", color = SunColors.Danger, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
            Text("相同 $same 行", color = SunColors.TextTertiary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.weight(1f))
            if (diffRows.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = "上一处",
                    tint = SunColors.Accent,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable {
                            diffIndex = (diffIndex - 1 + diffRows.size) % diffRows.size
                            jumpTo(diffRows[diffIndex])
                        }
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                        .size(18.dp)
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "下一处",
                    tint = SunColors.Accent,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable {
                            diffIndex = (diffIndex + 1) % diffRows.size
                            jumpTo(diffRows[diffIndex])
                        }
                        .padding(horizontal = 7.dp, vertical = 5.dp)
                        .size(18.dp)
                )
            }
        }

        // ---- 左右并排：左侧对比文件，右侧主文件 ----
        Row(Modifier.weight(1f).fillMaxWidth().pageBackground()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                WindowHeader(name = left.name, tag = "对比", accent = SunColors.TextSecondary)
                LazyColumn(
                    state = topState,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(rows) { _, row ->
                        val gone = row.op == Diff.Op.ADD
                        DiffLine(
                            text = if (gone) "" else row.text,
                            line = row.oldLine,
                            side = Side.TOP,
                            kind = when {
                                gone -> LineKind.PLACEHOLDER
                                row.op == Diff.Op.DEL -> LineKind.CHANGED
                                else -> LineKind.SAME
                            }
                        )
                    }
                }
            }
            Box(Modifier.fillMaxHeight().width(1.dp).background(SunColors.Hairline))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                WindowHeader(name = right.name, tag = "主文件", accent = SunColors.FileName)
                LazyColumn(
                    state = bottomState,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(rows) { _, row ->
                        val gone = row.op == Diff.Op.DEL
                        DiffLine(
                            text = if (gone) "" else row.text,
                            line = row.newLine,
                            side = Side.BOTTOM,
                            kind = when {
                                gone -> LineKind.PLACEHOLDER
                                row.op == Diff.Op.ADD -> LineKind.CHANGED
                                else -> LineKind.SAME
                            }
                        )
                    }
                }
            }
        }

        if (diff.truncated) {
            Text(
                "文件较大，仅对比前 1.5 MB",
                color = SunColors.TextTertiary,
                fontSize = 9.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SunColors.Surface2)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
    }
}

private enum class Side { TOP, BOTTOM }

private enum class LineKind { SAME, CHANGED, PLACEHOLDER }

@Composable
private fun WindowHeader(name: String, tag: String, accent: Color) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(SunColors.Surface1)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            tag,
            color = SunColors.TextTertiary,
            fontSize = 8.5.sp,
            modifier = Modifier
                .clip(SunShapes.Pill)
                .background(SunColors.Surface3)
                .padding(horizontal = 6.dp, vertical = 1.dp)
        )
    }
}

/**
 * 一行差异：红色 = 上方存在而下方没有；绿色 = 下方新增。
 * 占位行用极浅的红色块表示「这一侧本来没有这一行」，保证上下逐行对齐。
 */
@Composable
private fun DiffLine(text: String, line: Int, side: Side, kind: LineKind) {
    val red = SunColors.Danger
    val green = Color(0xFF2FA36B)
    val bg = when (kind) {
        LineKind.SAME -> Color.Transparent
        LineKind.CHANGED -> if (side == Side.TOP) red.copy(alpha = 0.16f) else green.copy(alpha = 0.16f)
        LineKind.PLACEHOLDER -> red.copy(alpha = 0.06f)
    }
    val bar = when (kind) {
        LineKind.SAME -> Color.Transparent
        LineKind.CHANGED -> if (side == Side.TOP) red else green
        LineKind.PLACEHOLDER -> red.copy(alpha = 0.35f)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(19.dp)
            .background(bg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(2.5.dp).fillMaxSize().background(bar))
        Text(
            if (line > 0) line.toString() else "",
            color = SunColors.TextTertiary,
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            modifier = Modifier.width(36.dp).padding(start = 5.dp)
        )
        Text(
            if (kind == LineKind.PLACEHOLDER) "· · · 这一侧没有该行" else text.ifEmpty { " " },
            color = when (kind) {
                LineKind.PLACEHOLDER -> SunColors.TextTertiary.copy(alpha = 0.7f)
                LineKind.CHANGED -> SunColors.TextPrimary
                LineKind.SAME -> SunColors.TextSecondary
            },
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            modifier = Modifier.padding(end = 8.dp)
        )
    }
}

/** 两个列表的滚动位置互相同步，不会打架 */
@Composable
private fun SyncScroll(from: LazyListState, to: LazyListState) {
    LaunchedEffect(from, to) {
        snapshotFlow { from.firstVisibleItemIndex to from.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (to.firstVisibleItemIndex != index || to.firstVisibleItemScrollOffset != offset) {
                    runCatching { to.scrollToItem(index, offset) }
                }
            }
    }
}
