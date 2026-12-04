package com.suibian.sunfile.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import com.suibian.sunfile.ui.components.SunAlertDialog as AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.suibian.sunfile.data.PluginHub
import com.suibian.sunfile.ui.theme.Mt
import com.suibian.sunfile.ui.theme.SunColors
import com.suibian.sunfile.ui.theme.pageBackground
import com.suibian.sunfile.ui.theme.SunShapes
import com.suibian.sunfile.ui.theme.topBarBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 插件中心：动作插件、语法插件、MT 插件共用这一个列表、一个安装入口、一份清单语法。
 *
 * 列表里的胶囊标签直接写明它带来了什么：
 * 「动作」= 长按菜单里的命令；「语法」= 一种新语言的着色；两者都有就显示「动作 + 语法」。
 */
@Composable
fun PluginPage(onBack: () -> Unit, onMtPlugins: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<PluginHub.UnifiedPlugin?>(null) }
    var creating by remember { mutableStateOf(false) }
    var showSchema by remember { mutableStateOf(false) }

    val plugins by produceState(initialValue = emptyList<PluginHub.UnifiedPlugin>(), tick) {
        value = withContext(Dispatchers.IO) { PluginHub.all(context) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = File(context.cacheDir, "plugin_install.bin")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        raw.outputStream().use { output -> input.copyTo(output) }
                    }
                    // 保留扩展名，安装器按 .json / .zip 分流
                    val name = context.contentResolver
                        .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    val target = File(context.cacheDir, "plugin_install_" + (name ?: "pkg.mtp"))
                    raw.copyTo(target, overwrite = true)
                    raw.delete()
                    PluginHub.install(context, target).getOrThrow()
                }
            }
            busy = false
            result.onSuccess {
                message = it
                PluginHub.reloadSyntax(context)
                tick++
            }.onFailure {
                message = it.message ?: "安装失败"
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .pageBackground()
            .navigationBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .topBarBackground()
                .statusBarsPadding()
                .height(Mt.BarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    "返回",
                    tint = SunColors.OnTopBar,
                    modifier = Modifier.size(21.dp)
                )
            }
            Text(
                "插件",
                color = SunColors.OnTopBar,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                "新建",
                color = SunColors.OnTopBar.copy(alpha = 0.8f),
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { creating = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
            Text(
                "安装",
                color = SunColors.Accent,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { picker.launch(arrayOf("*/*")) }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )
        }

        if (busy) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(14.dp), color = SunColors.Accent, strokeWidth = 1.6.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在安装…", color = SunColors.TextTertiary, fontSize = 11.5.sp)
            }
        }

        // 概览：三类插件合并后的数量，一眼看清各自贡献
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatChip("动作", plugins.count { it.actions.isNotEmpty() })
            StatChip("语法", plugins.count { it.syntax != null })
            StatChip("MT", plugins.count { it.mt != null })
        }

        if (plugins.isEmpty() && !busy) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Outlined.Extension,
                    null,
                    tint = SunColors.TextTertiary,
                    modifier = Modifier.size(42.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text("还没有插件", color = SunColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "一个 plugin.json 就能同时定义「长按菜单动作」和「一种新语言的语法」。\n也可以直接装老的 .mtp、manifest.json 或语法 JSON，会自动归一到同一份清单。",
                    color = SunColors.TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(18.dp))
                Text(
                    "新建插件",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(SunColors.Accent)
                        .clickable { creating = true }
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "查看清单格式",
                    color = SunColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSchema = true }
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 30.dp)) {
                items(plugins, key = { it.key }) { plugin ->
                    PluginRow(
                        plugin = plugin,
                        onToggle = { on ->
                            PluginHub.setEnabled(context, plugin, on)
                            PluginHub.reloadSyntax(context)
                            tick++
                        },
                        onDelete = {
                            PluginHub.uninstall(context, plugin)
                            PluginHub.reloadSyntax(context)
                            tick++
                            message = "已卸载 ${plugin.name}"
                        },
                        onDetail = { detail = plugin },
                        onSettings = { if (plugin.mt?.hasPreference == true) onMtPlugins() }
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(SunColors.Hairline))
                }

                item {
                    Column(Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "插件语法",
                                color = SunColors.FileName,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "查看",
                                color = SunColors.Accent,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(SunShapes.Small)
                                    .clickable { showSchema = true }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "统一为 plugin.json（schema 2）：syntax 段描述语言，actions 段描述命令。",
                            color = SunColors.TextTertiary,
                            fontSize = 11.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        NewPluginDialog(
            onDismiss = { creating = false },
            onConfirm = { id, name, exts, kw, script ->
                runCatching { PluginHub.create(context, id, name, exts, kw, script) }
                    .onSuccess {
                        creating = false
                        PluginHub.reloadSyntax(context)
                        tick++
                        message = "已创建 $name"
                    }
                    .onFailure { message = it.message ?: "创建失败" }
            }
        )
    }

    if (showSchema) {
        AlertDialog(
            onDismissRequest = { showSchema = false },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("插件清单", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        PluginHub.schemaDoc(),
                        color = SunColors.TextSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        PluginHub.template(),
                        color = SunColors.FileMeta,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(PluginHub.template()))
                    Toast.makeText(context, "模板已复制", Toast.LENGTH_SHORT).show()
                }) { Text("复制模板", color = SunColors.Accent, fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showSchema = false }) {
                    Text("关闭", color = SunColors.TextSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    detail?.let { p ->
        AlertDialog(
            onDismissRequest = { detail = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text(p.name, color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    InfoLine("标识", p.id)
                    InfoLine("来源", p.sourceLabel)
                    if (p.version.isNotBlank()) InfoLine("版本", p.version)
                    if (p.author.isNotBlank()) InfoLine("作者", p.author)
                    if (p.description.isNotBlank()) InfoLine("说明", p.description)
                    if (p.extensions.isNotEmpty()) InfoLine("扩展名", p.extensions.joinToString(", "))
                    if (p.syntax != null) {
                        InfoLine("关键字", p.syntax.keywords.joinToString(" ").ifBlank { "—" })
                        InfoLine("注释", listOfNotNull(p.syntax.lineComment, p.syntax.blockStart).joinToString(" ").ifBlank { "—" })
                    }
                    if (p.actions.isNotEmpty()) {
                        InfoLine("动作", p.actions.joinToString(" · ") { it.label })
                    }
                    p.dir?.let { InfoLine("目录", it.absolutePath) }
                }
            },
            confirmButton = {
                TextButton(onClick = { detail = null }) { Text("关闭", color = SunColors.Accent, fontSize = 13.sp) }
            }
        )
    }

    message?.let { text ->
        AlertDialog(
            onDismissRequest = { message = null },
            containerColor = SunColors.Surface4,
            shape = SunShapes.Dialog,
            title = { Text("插件", color = SunColors.TextPrimary, fontSize = 15.sp) },
            text = { Text(text, color = SunColors.TextSecondary, fontSize = 12.5.sp) },
            confirmButton = {
                TextButton(onClick = { message = null }) { Text("好", color = SunColors.Accent, fontSize = 13.sp) }
            }
        )
    }
}

@Composable
private fun StatChip(label: String, count: Int) {
    Row(
        Modifier
            .clip(SunShapes.Small)
            .background(SunColors.Surface3)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = SunColors.TextTertiary, fontSize = 10.sp)
        Spacer(Modifier.width(5.dp))
        Text(count.toString(), color = SunColors.FileName, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = SunColors.TextTertiary, fontSize = 11.sp, modifier = Modifier.width(52.dp))
        Text(value, color = SunColors.TextSecondary, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun PluginRow(
    plugin: PluginHub.UnifiedPlugin,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onDetail: () -> Unit,
    onSettings: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(SunShapes.Small)
                    .background(SunColors.Surface3),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    when {
                        plugin.mt != null -> Icons.Outlined.Terminal
                        plugin.syntax != null -> Icons.Outlined.Code
                        else -> Icons.Outlined.Extension
                    },
                    null,
                    tint = when {
                        plugin.mt != null -> SunColors.Accent
                        plugin.syntax != null -> SunColors.Success
                        else -> SunColors.TextSecondary
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        plugin.name,
                        color = SunColors.TextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        plugin.sourceLabel,
                        color = SunColors.FileName,
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(SunColors.AccentSoft)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                    if (plugin.version.isNotBlank()) {
                        Spacer(Modifier.width(5.dp))
                        Text(plugin.version, color = SunColors.TextTertiary, fontSize = 9.5.sp)
                    }
                }
                if (plugin.description.isNotBlank()) {
                    Text(
                        plugin.description,
                        color = SunColors.TextSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Switch(
                checked = plugin.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = SunColors.Accent,
                    uncheckedThumbColor = SunColors.TextTertiary,
                    uncheckedTrackColor = SunColors.Surface3
                ),
                modifier = Modifier.size(width = 40.dp, height = 24.dp)
            )
        }

        Row(Modifier.padding(start = 50.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (plugin.extensions.isNotEmpty()) {
                Text(
                    plugin.extensions.take(4).joinToString(" ") { ".$it" },
                    color = SunColors.FileMeta,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                "详情",
                color = SunColors.TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { onDetail() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (plugin.mt?.hasPreference == true) {
                Spacer(Modifier.width(4.dp))
                Text(
                    "设置",
                    color = SunColors.Accent,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(SunShapes.Small)
                        .clickable { onSettings() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "卸载",
                color = SunColors.Danger,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(SunShapes.Small)
                    .clickable { onDelete() }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun NewPluginDialog(onDismiss: () -> Unit, onConfirm: (String, String, String, String, String) -> Unit) {
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var exts by remember { mutableStateOf("") }
    var keywords by remember { mutableStateOf("") }
    var script by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SunColors.Surface4,
        shape = SunShapes.Dialog,
        title = { Text("新建插件", color = SunColors.TextPrimary, fontSize = 15.sp) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                FieldLabel("唯一标识（字母/数字/点）")
                SmallField(id, { id = it }, "my.plugin")
                FieldLabel("显示名称")
                SmallField(name, { name = it }, "我的插件")
                FieldLabel("语法扩展名（逗号分隔，可留空）")
                SmallField(exts, { exts = it }, "foo, bar")
                FieldLabel("关键字（逗号分隔，可留空）")
                SmallField(keywords, { keywords = it }, "if, else, end")
                FieldLabel("动作脚本（可留空，\${files} 代表选中文件）")
                SmallField(script, { script = it }, "wc -l \${files}", mono = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(id.trim(), name.trim(), exts, keywords, script) },
                enabled = id.isNotBlank() && (exts.isNotBlank() || keywords.isNotBlank() || script.isNotBlank())
            ) {
                Text(
                    "创建",
                    color = if (id.isNotBlank()) SunColors.Accent else SunColors.TextTertiary,
                    fontSize = 13.sp
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = SunColors.TextSecondary, fontSize = 13.sp) }
        }
    )
}

@Composable
private fun FieldLabel(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text, color = SunColors.TextTertiary, fontSize = 10.sp)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SmallField(value: String, onChange: (String) -> Unit, hint: String, mono: Boolean = false) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SunShapes.Small)
            .background(SunColors.Surface3)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = SunColors.TextPrimary,
                fontSize = 12.sp,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(SunColors.Accent),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(hint, color = SunColors.TextTertiary, fontSize = 11.sp)
                }
                inner()
            }
        )
    }
}
