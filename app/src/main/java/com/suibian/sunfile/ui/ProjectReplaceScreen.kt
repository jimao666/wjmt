package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.suibian.sunfile.data.ProjectReplace
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun ProjectReplaceScreen(root: File, onClose: () -> Unit) {
    var query by remember(root) { mutableStateOf("") }
    var replacement by remember(root) { mutableStateOf("") }
    var result by remember(root) { mutableStateOf<ProjectReplace.Preview?>(null) }
    var selected by remember(result) { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember(root) { mutableStateOf("尚未扫描") }
    var job by remember { mutableStateOf<Job?>(null) }
    var applying by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<ProjectReplace.Hit?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val history = remember(context) { com.suibian.sunfile.data.HistoryStore(context) }
    var recovery by remember(root) { mutableStateOf<com.suibian.sunfile.data.FileTransactions.RecoveryPreview?>(null) }
    var recoveryBusy by remember(root) { mutableStateOf(false) }
    var recoveryResult by remember(root) { mutableStateOf<com.suibian.sunfile.data.FileTransactions.Result?>(null) }
    LaunchedEffect(root) {
        recovery = withContext(Dispatchers.IO) { com.suibian.sunfile.data.FileTransactions.pendingRecovery(File(root, ".sunfile-transactions")) }
    }
    val busy = job?.isActive == true || applying || recoveryBusy
    BackHandler { job?.cancel(); onClose() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(12.dp)) {
            Row {
                TextButton(onClick = { job?.cancel(); onClose() }) { Text("返回") }
                Text("工程替换 · 只读预览", modifier = Modifier.padding(12.dp))
            }
            Text(root.path, maxLines = 2)
            recovery?.let { pending ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text("发现未完成批量替换 · ${pending.entries} 项", style = MaterialTheme.typography.titleSmall)
                        pending.targets.take(4).forEach { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                        Row {
                            TextButton(enabled = !busy, onClick = {
                                recoveryBusy = true
                                scope.launch {
                                    recoveryResult = withContext(Dispatchers.IO) {
                                        com.suibian.sunfile.data.FileTransactions.recoverPending(File(root, ".sunfile-transactions"))
                                    }
                                    recoveryBusy = false
                                    recovery = withContext(Dispatchers.IO) {
                                        com.suibian.sunfile.data.FileTransactions.pendingRecovery(File(root, ".sunfile-transactions"))
                                    }
                                }
                            }) { Text(if (recoveryBusy) "恢复中" else "检查并恢复原文") }
                            TextButton(enabled = !busy, onClick = { recoveryResult = null }) { Text("稍后") }
                        }
                        recoveryResult?.let { Text(it.errors.joinToString("\\n"), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            Text("区分大小的字面量匹配，仅严格 UTF-8；跳过链接、二进制和 >1 MiB 文件。排除 .git、.gradle、build、node_modules。逐文件勾选，显示匹配次数、首处上下文与完整替换结果；所有文件按原文SHA-256校验后用有界事务提交。最多512个文件、单原文1 MiB、替换结果2 MiB、事务数据16 MiB。")
            OutlinedTextField(query, { query = it; result = null }, enabled = !busy, label = { Text("查找") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            OutlinedTextField(replacement, { replacement = it; result = null }, enabled = !busy, label = { Text("替换为（可空）") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            Row {
                TextButton(enabled = !busy && query.isNotEmpty(), onClick = {
                    val q = query
                    val r = replacement
                    result = null
                    status = "正在扫描…"
                    job = scope.launch {
                        try {
                            val owner = currentCoroutineContext()
                            val preview = withContext(Dispatchers.IO) { ProjectReplace.preview(root, q, r) { !owner.isActive } }
                            result = preview
                            status = "已读 ${preview.filesRead} 个文件 · ${preview.hits.size} 个命中文件 · ${preview.matches} 次匹配 · ${preview.warnings.size} 条跳过/限制"
                        } catch (e: CancellationException) { status = "已取消"; throw e }
                        catch (e: Exception) { status = "预览失败：${e.message}" }
                        finally { job = null }
                    }
                }) { Text("扫描预览") }
                TextButton(enabled = busy, onClick = { job?.cancel() }) { Text("取消") }
            }
            Text(status)
            val preview = result
            if (preview != null && preview.hits.isNotEmpty()) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("已选 ${selected.size} / ${preview.hits.size}", Modifier.weight(1f))
                    TextButton(onClick = {
                        selected = if (selected.size == preview.hits.size) emptySet() else preview.hits.mapTo(linkedSetOf()) { it.path }
                    }) { Text(if (selected.size == preview.hits.size) "取消全选" else "全选") }
                    TextButton(enabled = !busy && selected.isNotEmpty(), onClick = {
                        val chosen = preview.hits.filter { it.path in selected }
                        try {
                            chosen.forEach { hit ->
                                val file = File(root, hit.path).canonicalFile
                                require(file.toPath().startsWith(root.canonicalFile.toPath())) { "目标越出项目目录" }
                            }
                        } catch (e: Exception) { status = "计划无效：${e.message}"; return@TextButton }
                        status = "正在核对并保存回滚快照…"
                        applying = true
                        job = scope.launch {
                            try {
                                val worker = currentCoroutineContext()
                                val applied = withContext(Dispatchers.IO) {
                                    ProjectReplace.applySelected(root, chosen, history) { !worker.isActive }
                                }
                                val batch = applied.result
                                if (batch.complete) {
                                    status = if (applied.revisionFailures.isEmpty()) "已安全替换 ${batch.written} 个文件；替换前原文历史已保存" else
                                        "文件已安全替换，但部分历史快照写入失败；建议立即备份"
                                    selected = emptySet()
                                    result = null
                                } else {
                                    status = if (batch.rolledBack) "事务停止并已回滚：${batch.errors.joinToString()}"
                                        else "事务停止，回滚不完整；请检查文件：${batch.errors.joinToString()}"
                                }
                            } catch (e: CancellationException) {
                                status = "事务已取消；检查结果后再继续"
                                throw e
                            } catch (e: Exception) {
                                status = "事务预检查失败，未确认写入：${e.message}"
                            } finally { applying = false; job = null }
                        }
                    }) { Text("确认替换") }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(result?.hits.orEmpty(), key = { it.path }) { hit ->
                    val checked = hit.path in selected
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = {
                            selected = if (it) selected + hit.path else selected - hit.path
                        })
                        Spacer(Modifier.width(4.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text("${hit.path} · ${hit.count} 次 · ${hit.oldSize} → ${hit.newSize} 字节", style = MaterialTheme.typography.titleSmall)
                            Text("首处上下文：${hit.before}")
                            Text("首处结果：${hit.after}")
                            TextButton(onClick = { detail = hit }) { Text("查看完整替换结果") }
                        }
                    }
                }
                items(result?.warnings.orEmpty().take(300)) { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
                if ((result?.warnings?.size ?: 0) > 300) item { Text("其余警告已省略") }
            }
        }
    }
    detail?.let { hit ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text("完整替换预览 · ${hit.path} · ${hit.count} 次") },
            text = { Text(String(hit.replacement, Charsets.UTF_8), Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { detail = null }) { Text("关闭") } }
        )
    }
}
