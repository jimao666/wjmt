package com.suibian.sunfile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.suibian.sunfile.data.OfflineLanguagePacks
import com.suibian.sunfile.data.NeuralTranslator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

@Composable
internal fun OfflineLanguagePacksScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { File(context.filesDir, "offline-language-packs") }
    var indexUrl by remember { mutableStateOf("") }
    var packs by remember { mutableStateOf(OfflineLanguagePacks.installed(dir)) }
    var neuralModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var showDownload by remember { mutableStateOf(false) }
    var sourceTag by remember { mutableStateOf("en") }
    var targetTag by remember { mutableStateOf("zh") }
    var metered by remember { mutableStateOf(false) }
    var removeNeural by remember { mutableStateOf<String?>(null) }
    var remote by remember { mutableStateOf<List<OfflineLanguagePacks.RemotePack>>(emptyList()) }
    var selected by remember { mutableStateOf<OfflineLanguagePacks.RemotePack?>(null) }
    var removeSelected by remember { mutableStateOf<OfflineLanguagePacks.PackInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("未连接索引。粘贴可信的 HTTPS 语言包索引地址，或从本地导入 ZIP 语言包。") }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true; status = "正在复制并校验本地语言包…"
            scope.launch {
                val temp = File.createTempFile("language-import-", ".zip", context.cacheDir)
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { it.write(input.readNBytes(32 * 1024 * 1024 + 1)) } }
                            ?: error("无法读取所选文件")
                        require(temp.length() in 1..(32L * 1024 * 1024)) { "语言包为空或超过32 MiB" }
                        val info = OfflineLanguagePacks.importArchive(temp, dir)
                        packs = OfflineLanguagePacks.installed(dir)
                        status = "已导入 ${info.name} · ${info.phrases} 条；本地包未核对外部签名"
                    }
                } catch (e: Exception) { status = "导入失败：${e.message}" }
                finally { runCatching { temp.delete() }; busy = false }
            }
        }
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(14.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("返回") }
            Text("离线语言包", style = MaterialTheme.typography.titleLarge)
        }
        Text("神经模型支持列表中的语言，首次需联网下载到本机；短语包是人工规则，不等同完整机器翻译。在线AI会发送所选文本到配置服务。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(indexUrl, { indexUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS 索引 URL") }, enabled = !busy, singleLine = true)
        Row {
            TextButton(enabled = !busy, onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) { Text("导入本地ZIP") }
            val indexTrusted = remember(indexUrl) { runCatching { URL(indexUrl).let { it.protocol == "https" && it.userInfo == null && it.host.isNotBlank() } }.getOrDefault(false) }
        TextButton(enabled = !busy && indexTrusted, onClick = {
                busy = true; status = "加载索引…"
                scope.launch {
                    try {
                        remote = withContext(Dispatchers.IO) {
                            val connection = URL(indexUrl).openConnection() as java.net.HttpURLConnection
                            connection.connectTimeout = 10000; connection.readTimeout = 10000; connection.instanceFollowRedirects = false
                            try { require(connection.responseCode == 200); connection.inputStream.use { OfflineLanguagePacks.parseIndex(it.readNBytes(256 * 1024 + 1)) } }
                            finally { connection.disconnect() }
                        }
                        status = "索引已验证 ${remote.size} 个包"
                    } catch (e: Exception) { status = "索引失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("加载索引") }
            TextButton(enabled = !busy, onClick = { showDownload = true }) { Text("下载神经模型") }
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        packs = OfflineLanguagePacks.installed(dir)
                        neuralModels = withContext(Dispatchers.IO) { com.suibian.sunfile.data.NeuralTranslator.downloadedLanguages() }
                        status = "本机短语包 ${packs.size} 个 · 神经模型 ${neuralModels.size} 个"
                    } catch (e: Exception) { status = "刷新失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("刷新本机") }
        }
        Text(status, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f)) {
            item { Text("离线神经模型（按语言对下载）", style = MaterialTheme.typography.titleMedium) }
            items(neuralModels, key = { "neural:$it" }) { language ->
                ListItem(headlineContent = { Text("ML Kit 模型 · $language") }, supportingContent = { Text("本机已下载；推理本地执行。删除会清除该语言模型") },
                    trailingContent = { TextButton(enabled = !busy, onClick = { removeNeural = language }) { Text("删除模型") } })
            }
            item { Text("神经模型语言代码：${com.suibian.sunfile.data.NeuralTranslator.supportedLanguages().joinToString()}", style = MaterialTheme.typography.bodySmall) }
            item { Text("短语资源可下载", style = MaterialTheme.typography.titleMedium) }
            items(remote, key = { it.id }) { pack ->
                ListItem(headlineContent = { Text(pack.name) }, supportingContent = { Text("${pack.from} → ${pack.to} · SHA-256 ${pack.sha256.take(12)}…") },
                    trailingContent = { TextButton(enabled = !busy && packs.none { it.id == pack.id }, onClick = { selected = pack }) { Text("下载") } })
            }
            item { Text("已安装", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp)) }
            items(packs, key = { it.id }) { pack ->
                ListItem(headlineContent = { Text(pack.name) }, supportingContent = { Text("${pack.from} → ${pack.to} · ${pack.phrases} 条") },
                    trailingContent = { TextButton(enabled = !busy, onClick = { removeSelected = pack }) { Text("移除") } })
            }
        }
    }
    if (showDownload) {
        val languages = com.suibian.sunfile.data.NeuralTranslator.supportedLanguages()
        AlertDialog(onDismissRequest = { if (!busy) showDownload = false }, title = { Text("下载离线神经模型") },
            text = {
                Column {
                    OutlinedTextField(sourceTag, { sourceTag = it }, label = { Text("源语言代码") }, singleLine = true)
                    OutlinedTextField(targetTag, { targetTag = it }, label = { Text("目标语言代码") }, singleLine = true)
                    Text("支持：${languages.joinToString()}", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(metered, { metered = it }); Text("允许蜂窝网络下载模型")
                    }
                    Text("模型下载可能使用网络流量；模型就绪后，translateInstalled 仅调用设备端推理，不触发下载。", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                busy = true; status = "正在下载语言对模型…"
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { com.suibian.sunfile.data.NeuralTranslator.downloadModels(sourceTag, targetTag, metered) }
                        neuralModels = withContext(Dispatchers.IO) { com.suibian.sunfile.data.NeuralTranslator.downloadedLanguages() }
                        status = "已准备 ${sourceTag.trim()} → ${targetTag.trim()} 所需模型"
                        showDownload = false
                    } catch (e: Exception) { status = "模型下载失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text(if (busy) "处理中…" else "下载模型") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { showDownload = false }) { Text("取消") } })
    }
    removeNeural?.let { language ->
        AlertDialog(onDismissRequest = { removeNeural = null }, title = { Text("删除本机神经模型？") },
            text = { Text("将移除设备上的 $language 模型；下次离线翻译需要重新下载。") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                removeNeural = null; busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { com.suibian.sunfile.data.NeuralTranslator.deleteLanguageModel(language) }
                        neuralModels = withContext(Dispatchers.IO) { com.suibian.sunfile.data.NeuralTranslator.downloadedLanguages() }
                        status = "已删除 $language 神经模型"
                    } catch (e: Exception) { status = "删除失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("确认删除") } },
            dismissButton = { TextButton(onClick = { removeNeural = null }) { Text("取消") } })
    }
    removeSelected?.let { pack ->
        AlertDialog(onDismissRequest = { removeSelected = null }, title = { Text("移除语言包？") },
            text = { Text("将删除本机文件 ${pack.file.name}。操作不可撤销；正在打开的查询不会继续访问该包。") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                removeSelected = null; busy = true
                scope.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) { OfflineLanguagePacks.remove(dir, pack.id) }
                        packs = OfflineLanguagePacks.installed(dir)
                        status = if (removed) "已移除 ${pack.name}" else "包已不存在"
                    } catch (e: Exception) { status = "移除失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("删除本机包") } },
            dismissButton = { TextButton(onClick = { removeSelected = null }) { Text("取消") } })
    }
    selected?.let { pack ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("下载语言包？") },
            text = { Text("将从 ${URL(pack.url).host} 下载“${pack.name}”，最多 32 MiB；下载后核对 SHA-256 和 ZIP 清单。") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                selected = null; busy = true; status = "下载及校验中…"
                scope.launch {
                    try {
                        val info = withContext(Dispatchers.IO) { OfflineLanguagePacks.download(pack, dir) }
                        packs = OfflineLanguagePacks.installed(dir)
                        status = "已安装 ${info.name} · ${info.phrases} 条短语（离线词库）"
                    } catch (e: Exception) { status = "下载失败：${e.message}" }
                    finally { busy = false }
                }
            }) { Text("确认下载") } }, dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } })
    }
}
