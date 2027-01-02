package com.suibian.sunfile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.data.DirectoryMerge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun DirectoryMergePreview(left: File, right: File, dismiss: () -> Unit) {
    var basePath by remember(left, right) { mutableStateOf("") }
    var plan by remember { mutableStateOf<DirectoryMerge.Plan?>(null) }
    var status by remember { mutableStateOf("选择一个共同基准目录后生成三方合并预览。") }
    var showApply by remember { mutableStateOf(false) }
    var choices by remember(plan) { mutableStateOf<Map<String, DirectoryMerge.Choice>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(shape = SunShapes.Dialog, 
        onDismissRequest = { if (!busy && !showApply) dismiss() },
        title = { Text("三方目录合并预览") },
        text = {
            Column {
                Text("只预览，不写入。基准目录应是左右两个版本分叉前的共同版本；冲突必须人工处理。", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(basePath, { basePath = it; plan = null }, label = { Text("基准目录") }, modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                Row {
                    TextButton(enabled = !busy && basePath.isNotBlank(), onClick = {
                        busy = true; plan = null; status = "正在扫描三侧…"
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    DirectoryMerge.preview(File(basePath.trim()), left, right)
                                }
                                plan = result
                                status = "${result.entries.size} 个路径 · 自动合并 ${result.autoMerged} · 冲突/不可合并 ${result.conflicts}"
                            } catch (e: Exception) { status = "预览失败：${e.message}" }
                            finally { busy = false }
                        }
                    }) { Text(if (busy) "扫描中…" else "生成预览") }
                    TextButton(enabled = !busy, onClick = dismiss) { Text("关闭") }
                }
                Text(status, style = MaterialTheme.typography.bodySmall)
                plan?.let { result ->
                    val resolved = result.entries.count { it.hasAllConflictChoices(choices) }
                    if (result.autoMerged + resolved > 0) TextButton(enabled = !busy && result.complete, onClick = { showApply = true }) {
                        Text("应用 ${result.autoMerged} 个自动合并 + $resolved 个已解决文件")
                    }
                    if (!result.complete) Text("扫描有警告，不能视为全量合并结果。", color = MaterialTheme.colorScheme.error)
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(result.warnings) { Text("⚠ $it", style = MaterialTheme.typography.bodySmall) }
                        result.entries.forEach { entry ->
                            item(key = "entry:${entry.path}") {
                                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Text("${entry.state} · ${entry.path}", style = MaterialTheme.typography.labelLarge)
                                    if (entry.reason.isNotBlank()) Text(entry.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    if (entry.conflictBlocks.isNotEmpty()) {
                                        Text("须为此文件的每块选择左或右；其余非冲突编辑会保留。", style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (entry.state == DirectoryMerge.State.AUTO_MERGED) {
                                        Text("自动合并预览：", style = MaterialTheme.typography.bodySmall)
                                        MergeSnippet(entry.mergedText.orEmpty())
                                    }
                                }
                            }
                            items(entry.conflictBlocks, key = { "block:${it.choiceKey(entry.path)}" }) { block ->
                                val key = block.choiceKey(entry.path)
                                val selected = choices[key]
                                val location = when {
                                    block.startLine == block.endLine && block.startLine == 0 -> "基准开头插入"
                                    block.startLine == block.endLine -> "基准第 ${block.startLine} 行后插入"
                                    else -> "基准第 ${block.startLine + 1}–${block.endLine} 行"
                                }
                                Column(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 8.dp)) {
                                    Text("${entry.path} · $location", style = MaterialTheme.typography.labelMedium)
                                    Text("左侧", style = MaterialTheme.typography.labelSmall)
                                    MergeSnippet(block.left.joinToString(""))
                                    Text("右侧", style = MaterialTheme.typography.labelSmall)
                                    MergeSnippet(block.right.joinToString(""))
                                    Row {
                                        TextButton(enabled = !busy, onClick = { choices = choices + (key to DirectoryMerge.Choice.LEFT) }) {
                                            Text(if (selected == DirectoryMerge.Choice.LEFT) "✓ 左侧" else "选择左侧")
                                        }
                                        TextButton(enabled = !busy, onClick = { choices = choices + (key to DirectoryMerge.Choice.RIGHT) }) {
                                            Text(if (selected == DirectoryMerge.Choice.RIGHT) "✓ 右侧" else "选择右侧")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {}
    )
    if (showApply) {
        val approved = plan
        val selected = choices
        val resolved = approved?.entries?.count { it.hasAllConflictChoices(selected) } ?: 0
        AlertDialog(shape = SunShapes.Dialog, 
            onDismissRequest = { showApply = false },
            title = { Text("应用已选合并项？") },
            text = { Text("更新左侧的 ${approved?.autoMerged ?: 0} 个自动合并文件和 $resolved 个已解决文件；保留双方非冲突编辑。使用有界事务、SHA-256 三侧快照校验与恢复日志；未决冲突、二进制、新增/删除会跳过。") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val current = approved ?: return@TextButton
                showApply = false; busy = true
                scope.launch {
                    try {
                        val applied = withContext(Dispatchers.IO) { DirectoryMerge.applyChoices(current, selected) }
                        if (applied.transaction.complete) plan = null
                        status = if (applied.transaction.complete) "成功应用 ${applied.transaction.written} 个文件；跳过 ${applied.skipped.size} 项。"
                            else "事务失败：${applied.transaction.errors.joinToString()}（已回滚=${applied.transaction.rolledBack}）"
                    } catch (e: Exception) { status = "合并应用失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("确认应用") } },
            dismissButton = { TextButton(onClick = { showApply = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun MergeSnippet(text: String) {
    Text(
        text = when {
            text.isEmpty() -> "（无内容）"
            text.length > 2000 -> text.take(2000) + "…"
            else -> text
        },
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        maxLines = 8,
        overflow = TextOverflow.Ellipsis
    )
}
