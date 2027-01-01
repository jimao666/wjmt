package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.suibian.sunfile.data.GitOverview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun GitOverviewScreen(root: File, onClose: () -> Unit) {
    var result by remember(root) { mutableStateOf<GitOverview.Overview?>(null) }
    var error by remember(root) { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)
    LaunchedEffect(root) {
        try { result = withContext(Dispatchers.IO) { GitOverview.inspect(root) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "读取失败" }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(12.dp)) {
            Row {
                TextButton(onClick = onClose) { Text("返回") }
                Text("Git · 只读仓库概览", modifier = Modifier.padding(12.dp))
            }
            Text("只读解析 HEAD/refs/index，并比较 HEAD tree→index（暂存）和 index→工作区（未暂存）；loose与有界pack commit/tree/tag/blob、first-parent日志。不运行Git命令、不写元数据、不触网。ignore/filters、sparse checkout、子模块、重命名等未完全实现。")
            when {
                error != null -> Text("无法读取：$error")
                result == null -> CircularProgressIndicator()
                else -> result?.let { overview ->
                    Text("HEAD：${overview.head}", modifier = Modifier.padding(vertical = 12.dp))
                    Text("本地分支 ${overview.branches.size} 个 · 提交日志 ${overview.commits.size} 条（first-parent / 上限 100） · 文件清单 ${overview.headTree.size} 项")
                    overview.commits.take(20).forEach { commit ->
                        Text("${commit.objectId.take(12)} · ${commit.subject}\n${commit.author} · ${java.time.Instant.ofEpochSecond(commit.time)}",
                            modifier = Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("HEAD tree", style = MaterialTheme.typography.titleSmall)
                    Text("本地分支 ${overview.branches.size} 个 · 工作区扫描 ${overview.worktree.scannedFiles} 项 · ${if (overview.worktree.complete) "范围内完整" else "扫描不完整"}")
                    Text("索引/工作区摘要 ${overview.worktree.entries.size} 条", style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(overview.headTree, key = { "tree:${it.path}" }) { entry ->
                            Text("${entry.kind} ${entry.mode} ${entry.path}", modifier = Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        items(overview.worktree.entries, key = { "${it.path}:${it.stage}:${it.worktree}" }) { item ->
                            Text("暂存：${item.staged} · 工作区：${item.worktree} · ${item.path}" +
                                (item.indexMode?.let { " · mode $it" } ?: "") + (item.indexObject?.let { " · ${it.take(12)}" } ?: "") +
                                (item.stage?.let { " · stage $it" } ?: ""),
                                modifier = Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        item { Text("本地分支 ${overview.branches.size} 个", style = MaterialTheme.typography.titleSmall) }
                        items(overview.warnings) { Text(it, modifier = Modifier.padding(vertical = 8.dp)) }
                        items(overview.branches, key = { it.name }) { branch ->
                            Text("${branch.name}\n${branch.objectId}", modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                }
            }
        }
    }
}
