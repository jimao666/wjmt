package com.suibian.sunfile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.data.DirectorySync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun DirectorySyncPreview(source: File, target: File, dismiss: () -> Unit) {
    var plan by remember { mutableStateOf<DirectorySync.Plan?>(null) }
    var biPlan by remember { mutableStateOf<DirectorySync.BidirectionalPlan?>(null) }
    var biMode by remember(source, target) { mutableStateOf(false) }
    var choices by remember(source, target) { mutableStateOf<Map<String, DirectorySync.Side>>(emptyMap()) }
    var status by remember { mutableStateOf("正在预览…") }
    var busy by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    var recovery by remember(source, target) { mutableStateOf<com.suibian.sunfile.data.FileTransactions.RecoveryPreview?>(null) }
    var confirmRecovery by remember(source, target) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source, target, biMode) {
        busy = true
        finished = false
        plan = null
        biPlan = null
        try {
            recovery = withContext(Dispatchers.IO) { DirectorySync.pendingRecovery(source, target) }
            if (recovery != null) {
                status = "发现未完成的文件覆盖事务。请先审阅恢复日志。"
                return@LaunchedEffect
            }
            if (biMode) {
                biPlan = withContext(Dispatchers.IO) { DirectorySync.previewBidirectional(source, target) }
                choices = emptyMap()
                status = "左侧独有 ${biPlan!!.leftOnly.size} · 右侧独有 ${biPlan!!.rightOnly.size} · 内容冲突 ${biPlan!!.conflicts.size} · 类型冲突 ${biPlan!!.typeConflicts.size}"
            } else {
                plan = withContext(Dispatchers.IO) { DirectorySync.preview(source, target) }
                status = "新增 ${plan!!.additions.size} 项 · 跳过 ${plan!!.conflicts.size} 项"
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { status = "预览失败：${e.message}" }
        finally { busy = false }
    }
    AlertDialog(shape = SunShapes.Dialog, 
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(if (biMode) "双向同步预览" else "仅补齐缺失项 · 左 → 右") },
        text = {
            Column {
                Row {
                    TextButton(enabled = !busy && !finished && !biMode, onClick = { biMode = true }) { Text("双向同步…") }
                    TextButton(enabled = !busy && !finished && biMode, onClick = { biMode = false }) { Text("单向补齐") }
                }
                Text(if (biMode) "两侧独有文件会复制到另一侧；同路径内容不同必须逐项选保留左侧或右侧。不会自动删除；文件/目录类型冲突拒绝执行。变更使用journal回滚文件覆盖。" else
                    "源：${source.path}\\n目标：${target.path}\\n\\n只补齐缺失项，不覆盖、不删除。每个目标以 CREATE_NEW 独占创建并逐项校验，整批不是文件系统级原子事务；断电/进程崩溃可能留下不完整文件。运行期失败会尽力逆序回滚本次新建项，冲突时保留变更并报告。")
                Spacer(Modifier.height(8.dp))
                Text(status)
                recovery?.let { pending ->
                    Text("恢复日志：${pending.journal.name} · ${pending.entries} 项")
                    TextButton(enabled = !busy && pending.entries > 0 && pending.fingerprint != null, onClick = { confirmRecovery = true }) { Text("审阅并恢复原文…") }
                }
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    if (!biMode) {
                        items(plan?.additions.orEmpty().take(300)) { Text("新增 ${if (it.directory) "目录" else "文件"} ${it.path}") }
                        items(plan?.conflicts.orEmpty().take(100)) { Text(it) }
                        if ((plan?.additions?.size ?: 0) > 300) item { Text("其余新增项省略；执行包含预览统计中的全部新增项。") }
                    } else {
                        items(biPlan?.leftOnly.orEmpty().take(100)) { Text("左→右 ${if (it.directory) "目录" else "文件"} ${it.path}") }
                        items(biPlan?.rightOnly.orEmpty().take(100)) { Text("右→左 ${if (it.directory) "目录" else "文件"} ${it.path}") }
                        items(biPlan?.conflicts.orEmpty().take(100), key = { "conflict:${it.path}" }) { conflict ->
                            Column {
                                Text("内容冲突：${conflict.path}")
                                Row {
                                    TextButton(onClick = { choices = choices + (conflict.path to DirectorySync.Side.LEFT) }) { Text(if (choices[conflict.path] == DirectorySync.Side.LEFT) "✓ 左侧→右侧" else "左侧→右侧") }
                                    TextButton(onClick = { choices = choices + (conflict.path to DirectorySync.Side.RIGHT) }) { Text(if (choices[conflict.path] == DirectorySync.Side.RIGHT) "✓ 右侧→左侧" else "右侧→左侧") }
                                }
                            }
                        }
                        items(biPlan?.typeConflicts.orEmpty().take(100)) { Text("类型冲突，需手动处理：$it") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && !finished && recovery == null && if (biMode) {
                biPlan?.let { it.leftOnly.isNotEmpty() || it.rightOnly.isNotEmpty() || it.conflicts.isNotEmpty() } == true && biPlan?.typeConflicts.isNullOrEmpty() && biPlan?.conflicts.orEmpty().all { it.path in choices }
            } else plan?.additions?.isNotEmpty() == true, onClick = {
                val approved = plan
                val approvedBi = biPlan
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            if (biMode) DirectorySync.executeBidirectional(checkNotNull(approvedBi), choices)
                            else DirectorySync.execute(checkNotNull(approved))
                        }
                        recovery = withContext(Dispatchers.IO) { DirectorySync.pendingRecovery(source, target) }
                        status = if (result.errors.isEmpty()) "已处理 ${result.created} 项，执行完成"
                            else if (result.rolledBack) "执行失败，已尽力回滚：\n${result.errors.joinToString("\n")}"
                            else "执行失败，回滚不完整（残留 ${result.created} 项），请检查：\n${result.errors.joinToString("\n")}"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { status = "执行失败：${e.message}；已完成项保留" }
                    finally { busy = false; finished = true }
                }
            }) { Text(if (busy) "处理中…" else "确认补齐") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("关闭") } }
    )
    val reviewed = recovery
    if (confirmRecovery && reviewed != null) AlertDialog(shape = SunShapes.Dialog, 
        onDismissRequest = { confirmRecovery = false },
        title = { Text("恢复覆盖前的文件？") },
        text = {
            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                item { Text("仅恢复已覆盖且内容仍匹配日志的文件；保留外部改动。不会删除同步新增项。") }
                items(reviewed.targets) { Text(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                confirmRecovery = false
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { DirectorySync.recover(source, target, reviewed) }
                        recovery = withContext(Dispatchers.IO) { DirectorySync.pendingRecovery(source, target) }
                        status = if (result.rolledBack) "已恢复 ${result.written} 个文件；请关闭后重新预览同步。"
                            else "恢复未完成，已保留日志：\n${result.errors.joinToString("\n")}"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { status = "恢复失败：${e.message}" }
                    finally { busy = false; finished = true }
                }
            }) { Text("确认恢复") }
        },
        dismissButton = { TextButton(onClick = { confirmRecovery = false }) { Text("取消") } }
    )
}
